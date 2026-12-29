package io.mixread.core.engine

import io.mixread.core.model.MixReadRule
import java.util.Arrays
import java.util.regex.Pattern

/**
 * Flat CSR Aho-Corasick automaton + bounded ReDoS-safe regex side channel.
 *
 * - Single-pass O(N + Z) matching independent of dictionary size (~180 KB for ~5,500–6,000 rules).
 * - Zero `HashMap` / per-node object overhead at match time.
 * - Normalizes literal rule surfaces and input characters via [MixReadTradSimp] (1:1 UTF-16 length).
 * - Resets automaton state on blocked characters so matches never cross quotes/protected terms.
 */
class MixReadCompiledMatcher(
    val rules: Array<MixReadRule>,
) {
    private class CompiledRegex(val ruleIndex: Int, val pattern: Pattern)

    private val fail: IntArray
    private val dictSuffix: IntArray
    private val edgeStart: IntArray
    private val edgeCount: IntArray
    private val edgeChars: CharArray
    private val edgeTargets: IntArray
    private val outStart: IntArray
    private val outCount: IntArray
    private val outRuleIndices: IntArray
    private val regexRules: Array<CompiledRegex>

    val nodeCount: Int
    val totalEdges: Int
    val literalRuleCount: Int
    val regexRuleCount: Int get() = regexRules.size

    init {
        val tempEdges = ArrayList<MutableMap<Char, Int>?>(maxOf(16, rules.size * 2))
        val tempOutputs = ArrayList<MutableList<Int>?>(maxOf(16, rules.size * 2))
        tempEdges.add(null)
        tempOutputs.add(null)

        var litCount = 0
        val compiledRegex = ArrayList<CompiledRegex>()
        for (ruleIdx in rules.indices) {
            val rule = rules[ruleIdx]
            if (!rule.enabled || rule.source.isEmpty() || rule.target.isEmpty()) continue
            if (rule.isRegex) {
                if (compiledRegex.size < MixReadRegexSafety.MAX_REGEX_RULES) {
                    val pattern = MixReadRegexSafety.compileSafe(rule.source)
                    if (pattern != null) {
                        compiledRegex.add(CompiledRegex(ruleIdx, pattern))
                    }
                }
                continue
            }
            var node = 0
            val surface = rule.source
            for (i in surface.indices) {
                val ch = MixReadTradSimp.toSimplifiedChar(surface[i])
                val map = tempEdges[node] ?: HashMap<Char, Int>(2).also { tempEdges[node] = it }
                val existing = map[ch]
                node = if (existing != null) {
                    existing
                } else {
                    val next = tempEdges.size
                    tempEdges.add(null)
                    tempOutputs.add(null)
                    map[ch] = next
                    next
                }
            }
            val list = tempOutputs[node] ?: ArrayList<Int>(1).also { tempOutputs[node] = it }
            list.add(ruleIdx)
            litCount++
        }

        nodeCount = tempEdges.size
        literalRuleCount = litCount
        regexRules = compiledRegex.toTypedArray()

        var edgeTotal = 0
        var outTotal = 0
        for (n in 0 until nodeCount) {
            tempEdges[n]?.let { edgeTotal += it.size }
            tempOutputs[n]?.let { outTotal += it.size }
        }
        totalEdges = edgeTotal

        edgeStart = IntArray(nodeCount)
        edgeCount = IntArray(nodeCount)
        edgeChars = CharArray(edgeTotal)
        edgeTargets = IntArray(edgeTotal)
        outStart = IntArray(nodeCount)
        outCount = IntArray(nodeCount)
        outRuleIndices = IntArray(outTotal)

        var eCursor = 0
        var oCursor = 0
        for (n in 0 until nodeCount) {
            val map = tempEdges[n]
            edgeStart[n] = eCursor
            if (map != null && map.isNotEmpty()) {
                val size = map.size
                edgeCount[n] = size
                val keys = CharArray(size)
                var k = 0
                for (ch in map.keys) keys[k++] = ch
                Arrays.sort(keys)
                for (i in 0 until size) {
                    val ch = keys[i]
                    edgeChars[eCursor + i] = ch
                    edgeTargets[eCursor + i] = map.getValue(ch)
                }
                eCursor += size
            }
            val outs = tempOutputs[n]
            outStart[n] = oCursor
            if (outs != null && outs.isNotEmpty()) {
                val size = outs.size
                outCount[n] = size
                for (i in 0 until size) {
                    outRuleIndices[oCursor + i] = outs[i]
                }
                oCursor += size
            }
        }

        fail = IntArray(nodeCount)
        dictSuffix = IntArray(nodeCount)
        val queue = IntArray(nodeCount)
        var head = 0
        var tail = 0

        val rootStart = edgeStart[0]
        val rootCount = edgeCount[0]
        for (i in rootStart until rootStart + rootCount) {
            val child = edgeTargets[i]
            fail[child] = 0
            dictSuffix[child] = 0
            queue[tail++] = child
        }

        while (head < tail) {
            val u = queue[head++]
            val uStart = edgeStart[u]
            val uEnd = uStart + edgeCount[u]
            for (ei in uStart until uEnd) {
                val ch = edgeChars[ei]
                val v = edgeTargets[ei]
                var f = fail[u]
                var next = -1
                while (f != 0) {
                    next = nextState(f, ch)
                    if (next != -1) break
                    f = fail[f]
                }
                if (next == -1) {
                    next = nextState(0, ch)
                }
                val targetFail = if (next != -1) next else 0
                fail[v] = targetFail
                dictSuffix[v] = if (outCount[targetFail] > 0) targetFail else dictSuffix[targetFail]
                queue[tail++] = v
            }
        }
    }

    private fun nextState(state: Int, ch: Char): Int {
        val start = edgeStart[state]
        val count = edgeCount[state]
        if (count == 0) return -1
        if (count <= LINEAR_SCAN_THRESHOLD) {
            val end = start + count
            for (i in start until end) {
                if (edgeChars[i] == ch) return edgeTargets[i]
            }
            return -1
        }
        var lo = start
        var hi = start + count - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val midChar = edgeChars[mid]
            when {
                midChar < ch -> lo = mid + 1
                midChar > ch -> hi = mid - 1
                else -> return edgeTargets[mid]
            }
        }
        return -1
    }

    /**
     * Single-pass O(N + Z) literal scan over [normalizedText] (`[rangeStart, rangeEnd)`) plus
     * optional bounded regex scan over unblocked runs of [rawText].
     */
    fun scan(
        rawText: String,
        normalizedText: String,
        rangeStart: Int,
        rangeEnd: Int,
        blocked: BooleanArray,
        emit: (start: Int, end: Int, ruleIndex: Int) -> Unit,
    ) {
        if (literalRuleCount > 0) {
            var state = 0
            for (i in rangeStart until rangeEnd) {
                if (blocked[i]) {
                    state = 0
                    continue
                }
                val ch = normalizedText[i]
                var next = nextState(state, ch)
                while (next == -1 && state != 0) {
                    state = fail[state]
                    next = nextState(state, ch)
                }
                state = if (next != -1) next else 0

                var emitState = if (outCount[state] > 0) state else dictSuffix[state]
                if (emitState == 0) continue
                val endExclusive = i + 1
                while (emitState != 0) {
                    val oStart = outStart[emitState]
                    val oEnd = oStart + outCount[emitState]
                    for (oi in oStart until oEnd) {
                        val ruleIdx = outRuleIndices[oi]
                        val start = endExclusive - rules[ruleIdx].source.length
                        if (start >= rangeStart && !isMidSurrogate(rawText, start)) {
                            emit(start, endExclusive, ruleIdx)
                        }
                    }
                    emitState = dictSuffix[emitState]
                }
            }
        }

        if (regexRules.isEmpty()) return
        val matchCounts = IntArray(regexRules.size)
        var cursor = rangeStart
        while (cursor < rangeEnd) {
            while (cursor < rangeEnd && blocked[cursor]) cursor++
            val runStart = cursor
            while (cursor < rangeEnd && !blocked[cursor]) cursor++
            if (cursor <= runStart) continue
            val segment = rawText.subSequence(runStart, cursor)
            for (ri in regexRules.indices) {
                if (matchCounts[ri] >= MixReadRegexSafety.MAX_MATCHES_PER_RULE_PER_UNIT) continue
                val compiled = regexRules[ri]
                val matcher = compiled.pattern.matcher(segment)
                while (matcher.find()) {
                    val mStart = runStart + matcher.start()
                    val mEnd = runStart + matcher.end()
                    if (mEnd <= mStart || isMidSurrogate(rawText, mStart)) continue
                    emit(mStart, mEnd, compiled.ruleIndex)
                    matchCounts[ri]++
                    if (matchCounts[ri] >= MixReadRegexSafety.MAX_MATCHES_PER_RULE_PER_UNIT) break
                }
            }
        }
    }

    private fun isMidSurrogate(text: String, index: Int): Boolean =
        index > 0 && text[index].isLowSurrogate() && text[index - 1].isHighSurrogate()

    companion object {
        private const val LINEAR_SCAN_THRESHOLD = 8
    }
}
