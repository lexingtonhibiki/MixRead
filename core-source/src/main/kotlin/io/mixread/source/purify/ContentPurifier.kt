package io.mixread.source.purify

import io.mixread.source.model.PurifyRule
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

data class PurifyValidationResult(
    val isValid: Boolean,
    val reason: String? = null,
)

/**
 * Fast, safe content/title purification executor supporting literal replacement and
 * ReDoS-guarded regular expressions with per-book scoping and enable/disable toggles.
 */
object ContentPurifier {

    private const val MAX_PATTERN_LENGTH = 512
    private const val MAX_CACHE_ENTRIES = 128

    private val patternCacheLock = Any()
    private val patternCache = object : LinkedHashMap<String, Pattern>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pattern>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    private val scopeDelimiterRegex = Regex("[,;，；\\n|]+")

    fun validateRule(rule: PurifyRule): PurifyValidationResult {
        if (rule.pattern.isEmpty()) {
            return PurifyValidationResult(false, "匹配规则不能为空")
        }
        if (!rule.isRegex) {
            return PurifyValidationResult(true)
        }
        return validateRegex(rule.pattern)
    }

    fun validateRegex(pattern: String): PurifyValidationResult {
        if (pattern.isEmpty()) {
            return PurifyValidationResult(false, "正则表达式不能为空")
        }
        if (pattern.length > MAX_PATTERN_LENGTH) {
            return PurifyValidationResult(false, "正则表达式过长（上限 $MAX_PATTERN_LENGTH 字符）")
        }
        if (pattern.endsWith('|') && !pattern.endsWith("\\|")) {
            return PurifyValidationResult(false, "正则表达式不能以未转义的 | 结尾")
        }
        if (hasUnsafeNestedQuantifier(pattern)) {
            return PurifyValidationResult(false, "拒绝可能触发灾难性回溯的嵌套量词正则")
        }
        return try {
            Pattern.compile(pattern)
            PurifyValidationResult(true)
        } catch (ex: PatternSyntaxException) {
            PurifyValidationResult(false, "正则语法错误: ${ex.description}")
        }
    }

    fun purifyTitle(
        title: String,
        rules: List<PurifyRule>,
        bookName: String = "",
        origin: String = "",
    ): String = applyRules(
        text = title,
        rules = rules,
        bookName = bookName,
        origin = origin,
        forTitle = true,
    )

    fun purifyContent(
        content: String,
        rules: List<PurifyRule>,
        bookName: String = "",
        origin: String = "",
    ): String = applyRules(
        text = content,
        rules = rules,
        bookName = bookName,
        origin = origin,
        forTitle = false,
    )

    fun appliesToBook(
        rule: PurifyRule,
        bookName: String,
        origin: String,
    ): Boolean {
        val includeScopes = parseScopes(rule.scope)
        val matchedInclude = includeScopes.isEmpty() || includeScopes.any { token ->
            matchesScopeToken(token, bookName, origin)
        }
        if (!matchedInclude) return false

        val excludeScopes = parseScopes(rule.excludeScope)
        if (excludeScopes.any { token -> matchesScopeToken(token, bookName, origin) }) {
            return false
        }
        return true
    }

    private fun applyRules(
        text: String,
        rules: List<PurifyRule>,
        bookName: String,
        origin: String,
        forTitle: Boolean,
    ): String {
        if (text.isEmpty() || rules.isEmpty()) return text
        val activeRules = rules
            .asSequence()
            .filter { it.isEnabled && it.pattern.isNotEmpty() }
            .filter { if (forTitle) it.scopeTitle else it.scopeContent }
            .filter { appliesToBook(it, bookName, origin) }
            .sortedWith(compareBy<PurifyRule> { it.order }.thenBy { it.id })
            .toList()
        if (activeRules.isEmpty()) return text

        var result = text
        for (rule in activeRules) {
            result = if (!rule.isRegex) {
                result.replace(rule.pattern, rule.replacement)
            } else {
                applySafeRegex(result, rule)
            }
            if (result.isEmpty()) break
        }
        return result
    }

    private fun applySafeRegex(input: String, rule: PurifyRule): String {
        if (!validateRegex(rule.pattern).isValid) return input
        val compiled = getOrCompile(rule.pattern) ?: return input
        val deadlineNanos = System.nanoTime() + rule.effectiveTimeoutMs() * 1_000_000L
        val guarded = DeadlineCharSequence(input, deadlineNanos)
        return try {
            val matcher = compiled.matcher(guarded)
            val sb = StringBuffer(input.length)
            while (matcher.find()) {
                if (System.nanoTime() > deadlineNanos) return input
                matcher.appendReplacement(sb, sanitizeReplacement(rule.replacement, matcher.groupCount()))
            }
            matcher.appendTail(sb)
            sb.toString()
        } catch (_: RegexTimeoutException) {
            input
        } catch (_: IllegalArgumentException) {
            input
        } catch (_: IndexOutOfBoundsException) {
            input
        }
    }

    private fun sanitizeReplacement(replacement: String, groupCount: Int): String {
        // Keep `$0..$groupCount` valid backreferences; escape lone `$` that would crash appendReplacement.
        if ('$' !in replacement) return replacement.replace("\\", "\\\\")
        val out = StringBuilder(replacement.length + 4)
        var i = 0
        while (i < replacement.length) {
            val c = replacement[i]
            if (c == '\\') {
                if (i + 1 < replacement.length && (replacement[i + 1] == '$' || replacement[i + 1] == '\\')) {
                    out.append(c).append(replacement[i + 1])
                    i += 2
                } else {
                    out.append("\\\\")
                    i++
                }
            } else if (c == '$') {
                val next = replacement.getOrNull(i + 1)
                if (next != null && next.isDigit()) {
                    var j = i + 1
                    var num = 0
                    while (j < replacement.length && replacement[j].isDigit()) {
                        num = num * 10 + (replacement[j] - '0')
                        j++
                    }
                    if (num <= groupCount) {
                        out.append(replacement, i, j)
                        i = j
                    } else {
                        out.append("\\$")
                        i++
                    }
                } else {
                    out.append("\\$")
                    i++
                }
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    private fun getOrCompile(pattern: String): Pattern? = synchronized(patternCacheLock) {
        patternCache[pattern] ?: runCatching { Pattern.compile(pattern) }
            .getOrNull()
            ?.also { patternCache[pattern] = it }
    }

    private fun parseScopes(raw: String?): List<String> =
        raw?.split(scopeDelimiterRegex)
            ?.map(String::trim)
            ?.filter(String::isNotEmpty)
            .orEmpty()

    private fun matchesScopeToken(token: String, bookName: String, origin: String): Boolean =
        (bookName.isNotEmpty() && (bookName == token || bookName.contains(token))) ||
            (origin.isNotEmpty() && (origin == token || origin.contains(token)))

    /**
     * Lightweight lexical ReDoS guard rejecting nested unbounded quantifiers (`(a+)+`, `(a*)*`,
     * `(a|aa)+`, `(.+){2,}`) and oversized repetition bounds (`{100000}`).
     */
    private fun hasUnsafeNestedQuantifier(pattern: String): Boolean {
        var inCharClass = false
        var escaped = false
        // Stack holds whether the current group contains a quantifier or alternation.
        val groupHasQuantifier = ArrayDeque<Boolean>()
        val groupHasAlternation = ArrayDeque<Boolean>()
        var i = 0
        while (i < pattern.length) {
            val c = pattern[i]
            if (escaped) {
                escaped = false
                i++
                continue
            }
            if (c == '\\') {
                escaped = true
                i++
                continue
            }
            if (inCharClass) {
                if (c == ']') inCharClass = false
                i++
                continue
            }
            when (c) {
                '[' -> inCharClass = true
                '(' -> {
                    groupHasQuantifier.addLast(false)
                    groupHasAlternation.addLast(false)
                    // Skip non-capturing/lookaround prefix flags like `?:`, `?=`, `?!`, `?<=`, `?<!`
                    if (i + 1 < pattern.length && pattern[i + 1] == '?') {
                        if (i + 2 < pattern.length && pattern[i + 2] == ':') i += 2
                    }
                }
                '|' -> {
                    if (groupHasAlternation.isNotEmpty()) {
                        groupHasAlternation[groupHasAlternation.lastIndex] = true
                    }
                }
                ')' -> {
                    val innerQuant = if (groupHasQuantifier.isNotEmpty()) groupHasQuantifier.removeLast() else false
                    val innerAlt = if (groupHasAlternation.isNotEmpty()) groupHasAlternation.removeLast() else false
                    val (outerQuant, outerLen) = readQuantifierAfter(pattern, i + 1)
                    if (outerQuant && (innerQuant || innerAlt)) {
                        return true
                    }
                    if (outerQuant && groupHasQuantifier.isNotEmpty()) {
                        groupHasQuantifier[groupHasQuantifier.lastIndex] = true
                    }
                    i += outerLen
                }
                '*', '+' -> {
                    if (groupHasQuantifier.isNotEmpty()) {
                        groupHasQuantifier[groupHasQuantifier.lastIndex] = true
                    }
                }
                '{' -> {
                    val (isQuant, len, hugeBound) = parseBraceQuantifier(pattern, i)
                    if (hugeBound) return true
                    if (isQuant && groupHasQuantifier.isNotEmpty()) {
                        groupHasQuantifier[groupHasQuantifier.lastIndex] = true
                    }
                    if (len > 0) i += len - 1
                }
            }
            i++
        }
        return false
    }

    private fun readQuantifierAfter(pattern: String, index: Int): Pair<Boolean, Int> {
        if (index >= pattern.length) return false to 0
        return when (pattern[index]) {
            '*', '+' -> true to 1
            '{' -> {
                val (isQuant, len, _) = parseBraceQuantifier(pattern, index)
                isQuant to len
            }
            else -> false to 0
        }
    }

    /** Returns Triple(isUnboundedOrMultiRepeat, consumedLength, hasExcessiveBound). */
    private fun parseBraceQuantifier(pattern: String, start: Int): Triple<Boolean, Int, Boolean> {
        val close = pattern.indexOf('}', start + 1)
        if (close == -1 || close - start > 16) return Triple(false, 0, false)
        val body = pattern.substring(start + 1, close)
        val parts = body.split(',')
        if (parts.size > 2) return Triple(false, 0, false)
        val min = parts[0].toIntOrNull() ?: return Triple(false, 0, false)
        val max = if (parts.size == 2) {
            if (parts[1].isEmpty()) Int.MAX_VALUE else parts[1].toIntOrNull() ?: return Triple(false, 0, false)
        } else {
            min
        }
        val huge = min > 1000 || (max != Int.MAX_VALUE && max > 1000)
        val multi = max == Int.MAX_VALUE || max > 1
        return Triple(multi, close - start + 1, huge)
    }

    private class RegexTimeoutException : RuntimeException()

    private class DeadlineCharSequence(
        private val delegate: CharSequence,
        private val deadlineNanos: Long,
    ) : CharSequence {
        private var checks = 0

        override val length: Int get() = delegate.length

        override fun get(index: Int): Char {
            if ((++checks and 0xFF) == 0 && System.nanoTime() > deadlineNanos) {
                throw RegexTimeoutException()
            }
            return delegate[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            DeadlineCharSequence(delegate.subSequence(startIndex, endIndex), deadlineNanos)

        override fun toString(): String = delegate.toString()
    }
}
