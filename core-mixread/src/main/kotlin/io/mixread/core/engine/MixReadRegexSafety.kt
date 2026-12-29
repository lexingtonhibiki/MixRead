package io.mixread.core.engine

import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * Shared linear-time stack-based ReDoS safety filter for user-supplied regex replacement rules.
 * Pure Kotlin (zero Android dependency) used identically by `MixReadCustomPackParser` and
 * `MixReadCompiledMatcher`.
 */
object MixReadRegexSafety {
    const val MAX_REGEX_LENGTH = 120
    const val MAX_REGEX_RULES = 200
    const val MAX_MATCHES_PER_RULE_PER_UNIT = 32

    private val backReferencePattern = Regex("""(?<!\\)(?:\\\\)*\\[1-9]""")
    private val lookaroundPattern = Regex("""(?<!\\)(?:\\\\)*\(\?(?:=|!|<=|<!)""")
    private val inlineFlagPattern = Regex("""(?<!\\)(?:\\\\)*\(\?[a-zA-Z-]+[:)]""")
    private val unboundedWildcardQuantifier = Regex("""(?<!\\)(?:\\\\)*\.\*\s*[+*]|\(\.\*\)""")
    private val controlCharPattern = Regex("""[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]""")

    /** Returns `null` when [pattern] is safe to compile, or a concise Chinese error message. */
    fun validate(pattern: String): String? {
        if (pattern.isEmpty()) return "正则模式不能为空"
        if (pattern.length > MAX_REGEX_LENGTH) return "正则长度超过上限 ($MAX_REGEX_LENGTH)"
        if (controlCharPattern.containsMatchIn(pattern)) return "正则包含非法控制字符"
        if (backReferencePattern.containsMatchIn(pattern)) return "不支持反向引用 (\\1..\\9)"
        if (lookaroundPattern.containsMatchIn(pattern)) return "不支持环视断言"
        if (inlineFlagPattern.containsMatchIn(pattern)) return "不支持内联模式修饰符"
        if (unboundedWildcardQuantifier.containsMatchIn(pattern)) return "存在无界通配量词（ReDoS 风险）"
        validateGroupAndQuantifierStructure(pattern)?.let { return it }
        val compiled = try {
            Pattern.compile(pattern)
        } catch (e: PatternSyntaxException) {
            return "正则语法错误: ${e.description}"
        }
        if (compiled.matcher("").matches()) return "正则不能匹配空字符串"
        return null
    }

    /** Compile [pattern] only if it passes [validate], returning `null` otherwise. */
    fun compileSafe(pattern: String): Pattern? =
        if (validate(pattern) != null) null else runCatching { Pattern.compile(pattern) }.getOrNull()

    private class GroupFrame(
        var hasQuantifier: Boolean = false,
        var hasAlternation: Boolean = false,
    )

    /**
     * Guarantees star-height <= 1 on all quantified groups and rejects quantified alternations,
     * stacked/possessive quantifiers, >6 groups, and malformed escapes/braces/brackets.
     */
    private fun validateGroupAndQuantifierStructure(pattern: String): String? {
        val stack = ArrayDeque<GroupFrame>()
        var openGroups = 0
        var inCharClass = false
        var lastClosedGroup: GroupFrame? = null
        var prevWasQuantifier = false
        var prevAllowedLazy = false
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\\') {
                if (i + 1 >= pattern.length) return "正则语法错误: 末尾孤立转义符"
                lastClosedGroup = null
                prevWasQuantifier = false
                prevAllowedLazy = false
                i += 2
                continue
            }
            if (inCharClass) {
                if (ch == ']') inCharClass = false
                i++
                continue
            }
            when (ch) {
                '[' -> {
                    inCharClass = true
                    lastClosedGroup = null
                    prevWasQuantifier = false
                    prevAllowedLazy = false
                    i++
                }
                '(' -> {
                    openGroups++
                    if (openGroups > 6) return "分组数量超过上限 (6)"
                    stack.addLast(GroupFrame())
                    lastClosedGroup = null
                    prevWasQuantifier = false
                    prevAllowedLazy = false
                    i++
                }
                ')' -> {
                    if (stack.isEmpty()) return "正则语法错误: 多余的右括号"
                    val closed = stack.removeLast()
                    stack.lastOrNull()?.let { parent ->
                        if (closed.hasQuantifier) parent.hasQuantifier = true
                        if (closed.hasAlternation) parent.hasAlternation = true
                    }
                    lastClosedGroup = closed
                    prevWasQuantifier = false
                    prevAllowedLazy = false
                    i++
                }
                '|' -> {
                    stack.lastOrNull()?.let { it.hasAlternation = true }
                    lastClosedGroup = null
                    prevWasQuantifier = false
                    prevAllowedLazy = false
                    i++
                }
                '*', '+', '?', '{' -> {
                    if (ch == '?' && prevAllowedLazy) {
                        prevAllowedLazy = false
                        i++
                        continue
                    }
                    val (isRepeating, nextIndex) = if (ch == '{') {
                        parseBraceQuantifier(pattern, i) ?: return "正则语法错误: 非法花括号量词"
                    } else {
                        (ch == '*' || ch == '+') to (i + 1)
                    }
                    if (prevWasQuantifier) return "存在连续量词（ReDoS 风险）"
                    val closed = lastClosedGroup
                    if (closed != null && isRepeating) {
                        if (closed.hasQuantifier) return "存在嵌套量词（ReDoS 风险）"
                        if (closed.hasAlternation) return "存在带量词分支组（ReDoS 风险）"
                    }
                    stack.lastOrNull()?.let { it.hasQuantifier = true }
                    lastClosedGroup = null
                    prevWasQuantifier = true
                    prevAllowedLazy = ch != '?'
                    i = nextIndex
                }
                else -> {
                    lastClosedGroup = null
                    prevWasQuantifier = false
                    prevAllowedLazy = false
                    i++
                }
            }
        }
        if (inCharClass) return "正则语法错误: 未闭合字符类"
        if (stack.isNotEmpty()) return "正则语法错误: 未闭合括号"
        return null
    }

    private fun parseBraceQuantifier(pattern: String, start: Int): Pair<Boolean, Int>? {
        val close = pattern.indexOf('}', start + 1)
        if (close <= start + 1) return null
        val body = pattern.substring(start + 1, close)
        val comma = body.indexOf(',')
        if (comma < 0) {
            val exact = body.toIntOrNull() ?: return null
            if (exact < 0) return null
            return (exact > 1) to (close + 1)
        }
        val minStr = body.substring(0, comma)
        val maxStr = body.substring(comma + 1)
        val min = minStr.toIntOrNull() ?: return null
        if (min < 0) return null
        if (maxStr.isEmpty()) return true to (close + 1)
        val max = maxStr.toIntOrNull() ?: return null
        if (max < min) return null
        return (max > 1) to (close + 1)
    }
}
