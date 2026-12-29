package io.mixread.source.rule

import androidx.annotation.Keep
import io.mixread.source.http.CookieStore
import io.mixread.source.http.MixReadHttpClient
import io.mixread.source.http.SourceNetworkUtils
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import org.jsoup.nodes.Node
import org.mozilla.javascript.NativeObject
import org.mozilla.javascript.Scriptable
import java.lang.ref.WeakReference
import java.net.URL
import java.util.Locale
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Core Legado-compatible rule evaluator supporting CSS/Jsoup, XPath, JSONPath,
 * Regex, `@put`/`@get`, `{{}}`, `@js:` / `<js></js>` (Rhino + Hutool), and
 * optional `@webjs:` via [SourceRuntimeHooks.webViewBridge].
 */
@Keep
@Suppress("unused", "RegExpRedundantEscape", "MemberVisibilityCanBePrivate")
class AnalyzeRule(
    private var ruleData: RuleDataInterface? = null,
    private val source: RuleSource? = null,
    private val preUpdateJs: Boolean = false,
    private var isFromBookInfo: Boolean = false,
    private val httpClient: MixReadHttpClient = MixReadHttpClient.default
) : JsExtensions {

    private val book: RuleBook? get() = ruleData as? RuleBook

    private var chapter: RuleChapter? = null
    private var nextChapterUrl: String? = null
    private var content: Any? = null
    private var baseUrl: String? = null
    private var redirectUrl: URL? = null
    private var isJSON: Boolean = false
    private var isRegex: Boolean = false

    private var analyzeByXPath: AnalyzeByXPath? = null
    private var analyzeByJSoup: AnalyzeByJSoup? = null
    private var analyzeByJSonPath: AnalyzeByJSonPath? = null

    private val stringRuleCache = LinkedHashMap<String, List<SourceRule>>()
    private val regexCache = LinkedHashMap<String, Regex?>()
    private val scriptCache = LinkedHashMap<String, MixReadCompiledScript>()
    private var topScopeRef: WeakReference<Scriptable>? = null
    private var evalJSCallCount = 0

    private var coroutineContext: CoroutineContext = EmptyCoroutineContext
    private var loggedNonStandardJSON = false
    private var ruleName: String? = null

    fun setRuleName(name: String) {
        if (name.isNotBlank()) ruleName = name
    }

    fun setCoroutineContext(context: CoroutineContext): AnalyzeRule {
        coroutineContext = context.minusKey(ContinuationInterceptor)
        return this
    }

    fun setRuleData(ruleData: RuleDataInterface?): AnalyzeRule {
        this.ruleData = ruleData
        return this
    }

    fun setNextChapterUrl(nextChapterUrl: String?): AnalyzeRule {
        this.nextChapterUrl = nextChapterUrl
        return this
    }

    fun setChapter(chapter: RuleChapter?): AnalyzeRule {
        this.chapter = chapter
        return this
    }

    @JvmOverloads
    fun setContent(content: Any?, baseUrl: String? = null): AnalyzeRule {
        if (content == null) throw IllegalArgumentException("Content cannot be null")
        this.content = content
        isJSON = when (content) {
            is Node -> false
            else -> SourceJson.isJson(content.toString())
        }
        setBaseUrl(baseUrl)
        analyzeByXPath = null
        analyzeByJSoup = null
        analyzeByJSonPath = null
        return this
    }

    fun setBaseUrl(baseUrl: String?): AnalyzeRule {
        if (baseUrl != null) this.baseUrl = baseUrl
        return this
    }

    fun setRedirectUrl(url: String): URL? {
        if (SourceNetworkUtils.isDataUrl(url)) return redirectUrl
        try {
            redirectUrl = URL(url)
        } catch (e: Exception) {
            log("URL($url) error: ${e.message}")
        }
        return redirectUrl
    }

    private fun getAnalyzeByXPath(o: Any): AnalyzeByXPath =
        if (o != content) AnalyzeByXPath(o)
        else analyzeByXPath ?: AnalyzeByXPath(content!!).also { analyzeByXPath = it }

    private fun getAnalyzeByJSoup(o: Any): AnalyzeByJSoup =
        if (o != content) AnalyzeByJSoup(o)
        else analyzeByJSoup ?: AnalyzeByJSoup(content!!).also { analyzeByJSoup = it }

    private fun getAnalyzeByJSonPath(o: Any): AnalyzeByJSonPath =
        if (o != content) AnalyzeByJSonPath(o)
        else analyzeByJSonPath ?: AnalyzeByJSonPath(content!!).also { analyzeByJSonPath = it }

    private fun getWebJsResult(jsStr: String, result: Any): String {
        val bridge = SourceRuntimeHooks.webViewBridge
            ?: throw UnsupportedOperationException("WebView bridge is not configured")
        return runBlocking(coroutineContext) {
            bridge.evalWebView(
                url = baseUrl,
                html = content.toString(),
                javaScript = jsStr,
                headerMap = getSource()?.getHeaderMap(SourceRuntimeHooks.defaultUserAgent, true),
                tag = getSource()?.getKey(),
                timeoutMs = 10_000L,
                resultJson = SourceJson.toJson(result),
                isRule = true
            ).orEmpty()
        }
    }

    @JvmOverloads
    fun getStringList(rule: String?, mContent: Any? = null, isUrl: Boolean = false): List<String>? {
        if (rule.isNullOrEmpty()) return null
        return getStringList(splitSourceRuleCacheString(rule), mContent, isUrl)
    }

    @JvmOverloads
    fun getStringList(
        ruleList: List<SourceRule>,
        mContent: Any? = null,
        isUrl: Boolean = false
    ): List<String>? {
        var result: Any? = null
        val activeContent = mContent ?: this.content
        if (activeContent != null && ruleList.isNotEmpty()) {
            result = activeContent
            if (result is NativeObject || result is Map<*, *>) {
                val firstRule = ruleList.first()
                putRule(firstRule.putMap)
                firstRule.makeUpRule(result)
                result = when {
                    firstRule.mode == Mode.Js -> evalJS(firstRule.rule, result)
                    firstRule.mode == Mode.Json -> getAnalyzeByJSonPath(result).getStringList(firstRule.rule)
                    firstRule.getParamSize() > 1 -> firstRule.rule
                    result is NativeObject -> result[firstRule.rule]
                    result is Map<*, *> -> result[firstRule.rule]
                    else -> null
                }
                result = applyReplaceIfNeeded(result, firstRule)
                for (idx in 1 until ruleList.size) {
                    val cur = result ?: break
                    val sr = ruleList[idx]
                    putRule(sr.putMap)
                    sr.makeUpRule(cur)
                    val r = sr.rule
                    if (r.isNotEmpty()) {
                        result = when (sr.mode) {
                            Mode.WebJs -> getWebJsResult(r, cur).let {
                                SourceJson.parseStringList(it) ?: it
                            }
                            Mode.Js -> evalJS(r, cur)
                            Mode.Json -> getAnalyzeByJSonPath(cur).getStringList(r)
                            Mode.XPath -> getAnalyzeByXPath(cur).getStringList(r)
                            Mode.Default -> getAnalyzeByJSoup(cur).getStringList(r)
                            Mode.Regex -> r
                        }
                    }
                    result = applyReplaceIfNeeded(result, sr)
                }
            } else {
                for (sourceRule in ruleList) {
                    putRule(sourceRule.putMap)
                    sourceRule.makeUpRule(result)
                    val cur = result ?: continue
                    val rule = sourceRule.rule
                    if (rule.isNotEmpty()) {
                        result = when (sourceRule.mode) {
                            Mode.WebJs -> getWebJsResult(rule, cur).let {
                                SourceJson.parseStringList(it) ?: it
                            }
                            Mode.Js -> evalJS(rule, cur)
                            Mode.Json -> getAnalyzeByJSonPath(cur).getStringList(rule)
                            Mode.XPath -> getAnalyzeByXPath(cur).getStringList(rule)
                            Mode.Default -> getAnalyzeByJSoup(cur).getStringList(rule)
                            Mode.Regex -> rule
                        }
                    }
                    result = applyReplaceIfNeeded(result, sourceRule)
                }
            }
        }
        if (result == null) return null
        if (result is String) {
            result = result.split("\n")
        }
        if (isUrl) {
            val urlList = ArrayList<String>()
            if (result is List<*>) {
                for (item in result) {
                    val absoluteURL = SourceNetworkUtils.getAbsoluteURL(redirectUrl, item.toString())
                    if (absoluteURL.isNotEmpty() && !urlList.contains(absoluteURL)) {
                        urlList.add(absoluteURL)
                    }
                }
            }
            return urlList
        }
        return (result as? List<*>)?.map { it?.toString().orEmpty() }
    }

    private fun applyReplaceIfNeeded(value: Any?, sourceRule: SourceRule): Any? {
        if (value == null || sourceRule.replaceRegex.isEmpty()) return value
        return if (value is List<*>) {
            value.map { replaceRegex(it?.toString().orEmpty(), sourceRule) }
        } else {
            replaceRegex(value.toString(), sourceRule)
        }
    }

    @JvmOverloads
    fun getString(ruleStr: String?, mContent: Any? = null, isUrl: Boolean = false): String {
        if (ruleStr.isNullOrEmpty()) return ""
        return getString(splitSourceRuleCacheString(ruleStr), mContent, isUrl)
    }

    fun getString(ruleStr: String?, unescape: Boolean): String {
        if (ruleStr.isNullOrEmpty()) return ""
        return getString(splitSourceRuleCacheString(ruleStr), unescape = unescape)
    }

    @JvmOverloads
    fun getString(
        ruleList: List<SourceRule>,
        mContent: Any? = null,
        isUrl: Boolean = false,
        unescape: Boolean = true
    ): String {
        var result: Any? = null
        val activeContent = mContent ?: this.content
        if (activeContent != null && ruleList.isNotEmpty()) {
            result = activeContent
            if (result is NativeObject || result is Map<*, *>) {
                val firstRule = ruleList.first()
                putRule(firstRule.putMap)
                firstRule.makeUpRule(result)
                result = when {
                    firstRule.mode == Mode.Js -> evalJS(firstRule.rule, result)
                    firstRule.mode == Mode.Json -> getAnalyzeByJSonPath(result).getString(firstRule.rule)
                    firstRule.getParamSize() > 1 -> firstRule.rule
                    result is NativeObject -> result[firstRule.rule]?.toString()
                    result is Map<*, *> -> result[firstRule.rule]?.toString()
                    else -> null
                }?.let {
                    replaceRegex(it.toString(), firstRule)
                }
                for (idx in 1 until ruleList.size) {
                    val cur = result ?: break
                    val sr = ruleList[idx]
                    putRule(sr.putMap)
                    sr.makeUpRule(cur)
                    val r = sr.rule
                    if (r.isNotBlank() || sr.replaceRegex.isEmpty()) {
                        result = when (sr.mode) {
                            Mode.WebJs -> getWebJsResult(r, cur)
                            Mode.Js -> evalJS(r, cur)
                            Mode.Json -> getAnalyzeByJSonPath(cur).getString(r)
                            Mode.XPath -> getAnalyzeByXPath(cur).getString(r)
                            Mode.Default -> if (isUrl) {
                                getAnalyzeByJSoup(cur).getString0(r)
                            } else {
                                getAnalyzeByJSoup(cur).getString(r)
                            }
                            Mode.Regex -> r
                        }
                    }
                    if (result != null && sr.replaceRegex.isNotEmpty()) {
                        result = replaceRegex(result.toString(), sr)
                    }
                }
            } else {
                for (sourceRule in ruleList) {
                    putRule(sourceRule.putMap)
                    sourceRule.makeUpRule(result)
                    val cur = result ?: continue
                    val rule = sourceRule.rule
                    if (rule.isNotBlank() || sourceRule.replaceRegex.isEmpty()) {
                        result = when (sourceRule.mode) {
                            Mode.WebJs -> getWebJsResult(rule, cur)
                            Mode.Js -> evalJS(rule, cur)
                            Mode.Json -> getAnalyzeByJSonPath(cur).getString(rule)
                            Mode.XPath -> getAnalyzeByXPath(cur).getString(rule)
                            Mode.Default -> if (isUrl) {
                                getAnalyzeByJSoup(cur).getString0(rule)
                            } else {
                                getAnalyzeByJSoup(cur).getString(rule)
                            }
                            Mode.Regex -> rule
                        }
                    }
                    if (result != null && sourceRule.replaceRegex.isNotEmpty()) {
                        result = replaceRegex(result.toString(), sourceRule)
                    }
                }
            }
        }
        val resultStr = result?.toString().orEmpty()
        val str = if (unescape && resultStr.indexOf('&') >= 0) {
            SourceTextUtils.unescapeHtml(resultStr)
        } else {
            resultStr
        }
        if (isUrl) {
            return if (str.isBlank()) {
                baseUrl.orEmpty()
            } else {
                SourceNetworkUtils.getAbsoluteURL(redirectUrl, str)
            }
        }
        return str
    }

    fun getElement(ruleStr: String): Any? {
        if (ruleStr.isEmpty()) return null
        var result: Any? = null
        val activeContent = this.content
        val ruleList = splitSourceRule(ruleStr, allInOne = true)
        if (activeContent != null && ruleList.isNotEmpty()) {
            result = activeContent
            for (sourceRule in ruleList) {
                putRule(sourceRule.putMap)
                sourceRule.makeUpRule(result)
                val cur = result ?: continue
                val rule = sourceRule.rule
                result = when (sourceRule.mode) {
                    Mode.Regex -> AnalyzeByRegex.getElement(
                        cur.toString(),
                        SourceTextUtils.splitNotBlank(rule, "&&")
                    )
                    Mode.WebJs -> SourceJson.parseMap(getWebJsResult(rule, cur))
                    Mode.Js -> evalJS(rule, cur)
                    Mode.Json -> getAnalyzeByJSonPath(cur).getObject(rule)
                    Mode.XPath -> getAnalyzeByXPath(cur).getElements(rule)
                    Mode.Default -> getAnalyzeByJSoup(cur).getElements(rule)
                }
                if (result != null && sourceRule.replaceRegex.isNotEmpty()) {
                    result = replaceRegex(result.toString(), sourceRule)
                }
            }
        }
        return result
    }

    @Suppress("UNCHECKED_CAST")
    fun getElements(ruleStr: String): List<Any> {
        var result: Any? = null
        val activeContent = this.content
        val ruleList = splitSourceRule(ruleStr, allInOne = true)
        if (activeContent != null && ruleList.isNotEmpty()) {
            result = activeContent
            for (sourceRule in ruleList) {
                putRule(sourceRule.putMap)
                val cur = result ?: continue
                val rule = sourceRule.rule
                result = when (sourceRule.mode) {
                    Mode.Regex -> AnalyzeByRegex.getElements(
                        cur.toString(),
                        SourceTextUtils.splitNotBlank(rule, "&&")
                    )
                    Mode.WebJs -> SourceJson.parseMapList(getWebJsResult(rule, cur))
                    Mode.Js -> evalJS(rule, cur)
                    Mode.Json -> getAnalyzeByJSonPath(cur).getList(rule)
                    Mode.XPath -> getAnalyzeByXPath(cur).getElements(rule)
                    Mode.Default -> getAnalyzeByJSoup(cur).getElements(rule)
                }
            }
        }
        return when (result) {
            is List<*> -> result.filterNotNull()
            else -> emptyList()
        }
    }

    private fun putRule(map: Map<String, String>) {
        for ((key, value) in map) {
            put(key, getString(value))
        }
    }

    private fun splitPutRule(ruleStr: String, putMap: HashMap<String, String>): String {
        var vRuleStr = ruleStr
        for (putMatch in putPattern.findAll(vRuleStr)) {
            vRuleStr = vRuleStr.replace(putMatch.value, "")
            val putJsonStr = putMatch.groupValues[1]
            val strictMap = SourceJson.parseStringMapStrict(putJsonStr)
            if (strictMap != null) {
                putMap.putAll(strictMap)
                continue
            }
            SourceJson.parseStringMap(putJsonStr)?.let {
                if (!loggedNonStandardJSON) {
                    SourceRuntimeHooks.logger(getTag(), "@put JSON format is non-standard; parsed leniently")
                    loggedNonStandardJSON = true
                }
                putMap.putAll(it)
            }
        }
        return vRuleStr
    }

    private fun replaceRegex(result: String, rule: SourceRule): String {
        if (rule.replaceRegex.isEmpty()) return result
        val replaceRegex = rule.replaceRegex
        val replacement = rule.replacement
        val regex = compileRegexCache(replaceRegex)
        return if (rule.replaceFirst) {
            if (regex != null) {
                runCatching {
                    val match = regex.find(result)
                    if (match != null) match.value.replaceFirst(regex, replacement) else ""
                }.getOrDefault(replacement)
            } else {
                replacement
            }
        } else {
            if (regex != null) {
                runCatching { result.replace(regex, replacement) }
                    .getOrDefault(result.replace(replaceRegex, replacement))
            } else {
                result.replace(replaceRegex, replacement)
            }
        }
    }

    private fun compileRegexCache(regex: String): Regex? =
        regexCache.getOrPutLimit(regex, 16) {
            runCatching { regex.toRegex() }.getOrNull()
        }

    private fun splitSourceRuleCacheString(ruleStr: String?): List<SourceRule> {
        if (ruleStr.isNullOrEmpty()) return emptyList()
        return stringRuleCache.getOrPutLimit(ruleStr, 64) {
            splitSourceRule(ruleStr)
        }
    }

    fun splitSourceRule(ruleStr: String?, allInOne: Boolean = false): List<SourceRule> {
        if (ruleStr.isNullOrEmpty()) return emptyList()
        val ruleList = ArrayList<SourceRule>()
        var mMode: Mode = Mode.Default
        var start = 0
        if (allInOne && ruleStr.startsWith(':')) {
            mMode = Mode.Regex
            isRegex = true
            start = 1
        } else if (isRegex) {
            mMode = Mode.Regex
        }
        for (jsMatch in SourcePatterns.JS_PATTERN.findAll(ruleStr)) {
            if (jsMatch.range.first > start) {
                val tmp = ruleStr.substring(start, jsMatch.range.first).trim { it <= ' ' }
                if (tmp.isNotEmpty()) ruleList.add(SourceRule(tmp, mMode))
            }
            val code = jsMatch.groupValues[2].ifEmpty { jsMatch.groupValues[1] }
            ruleList.add(SourceRule(code, Mode.Js))
            start = jsMatch.range.last + 1
        }
        for (webJsMatch in SourcePatterns.WEB_JS_PATTERN.findAll(ruleStr)) {
            if (webJsMatch.range.first < start) continue
            if (webJsMatch.range.first > start) {
                val tmp = ruleStr.substring(start, webJsMatch.range.first).trim { it <= ' ' }
                if (tmp.isNotEmpty()) ruleList.add(SourceRule(tmp, mMode))
            }
            ruleList.add(SourceRule(webJsMatch.groupValues[1], Mode.WebJs))
            start = webJsMatch.range.last + 1
        }
        if (ruleStr.length > start) {
            val tmp = ruleStr.substring(start).trim { it <= ' ' }
            if (tmp.isNotEmpty()) ruleList.add(SourceRule(tmp, mMode))
        }
        return ruleList
    }

    private fun getOrCreateSingleSourceRule(rule: String): List<SourceRule> =
        stringRuleCache.getOrPutLimit(rule, 64) {
            listOf(SourceRule(rule))
        }

    inner class SourceRule internal constructor(
        ruleStr: String,
        internal var mode: Mode = Mode.Default
    ) {
        internal var rule: String
        internal var replaceRegex: String = ""
        internal var replacement: String = ""
        internal var replaceFirst: Boolean = false
        internal val putMap: HashMap<String, String> = HashMap()
        private val ruleParam = ArrayList<String>()
        private val ruleType = ArrayList<Int>()
        private val getRuleType = -2
        private val jsRuleType = -1
        private val defaultRuleType = 0

        init {
            rule = when {
                mode == Mode.Js || mode == Mode.Regex -> ruleStr
                ruleStr.startsWith("@CSS:", ignoreCase = true) -> {
                    mode = Mode.Default
                    ruleStr
                }
                ruleStr.startsWith("@@") -> {
                    mode = Mode.Default
                    ruleStr.substring(2)
                }
                ruleStr.startsWith("@XPath:", ignoreCase = true) -> {
                    mode = Mode.XPath
                    ruleStr.substring(7)
                }
                ruleStr.startsWith("@Json:", ignoreCase = true) -> {
                    mode = Mode.Json
                    ruleStr.substring(6)
                }
                isJSON || ruleStr.startsWith("$.") || ruleStr.startsWith("$[") -> {
                    mode = Mode.Json
                    ruleStr
                }
                ruleStr.startsWith("/") -> {
                    mode = Mode.XPath
                    ruleStr
                }
                else -> ruleStr
            }

            rule = splitPutRule(rule, putMap)

            var start = 0
            val firstMatch = evalPattern.find(rule)
            if (firstMatch != null) {
                val prefix = rule.substring(start, firstMatch.range.first)
                if (mode != Mode.Js && mode != Mode.Regex &&
                    (firstMatch.range.first == 0 || !prefix.contains("##"))
                ) {
                    mode = Mode.Regex
                }
            }
            for (evalMatch in evalPattern.findAll(rule)) {
                if (evalMatch.range.first > start) {
                    splitRegex(rule.substring(start, evalMatch.range.first))
                }
                val token = evalMatch.value
                when {
                    token.startsWith("@get:", ignoreCase = true) -> {
                        ruleType.add(getRuleType)
                        ruleParam.add(token.substring(6, token.lastIndex))
                    }
                    token.startsWith("{{") -> {
                        ruleType.add(jsRuleType)
                        ruleParam.add(token.substring(2, token.length - 2))
                    }
                    else -> splitRegex(token)
                }
                start = evalMatch.range.last + 1
            }
            if (rule.length > start) {
                splitRegex(rule.substring(start))
            }
        }

        private fun splitRegex(ruleStr: String) {
            var start = 0
            val parts = ruleStr.split("##")
            if (regexPattern.find(parts[0]) != null && mode != Mode.Js && mode != Mode.Regex) {
                mode = Mode.Regex
            }
            for (match in regexPattern.findAll(parts[0])) {
                if (match.range.first > start) {
                    ruleType.add(defaultRuleType)
                    ruleParam.add(ruleStr.substring(start, match.range.first))
                }
                val token = match.value
                ruleType.add(token.substring(1).toInt())
                ruleParam.add(token)
                start = match.range.last + 1
            }
            if (ruleStr.length > start) {
                ruleType.add(defaultRuleType)
                ruleParam.add(ruleStr.substring(start))
            }
        }

        fun makeUpRule(result: Any?) {
            val infoVal = StringBuilder()
            if (ruleParam.isNotEmpty()) {
                var index = ruleParam.size
                while (index-- > 0) {
                    val regType = ruleType[index]
                    when {
                        regType > defaultRuleType -> {
                            val list = result as? List<*>
                            if (list != null && list.size > regType) {
                                list[regType]?.let { infoVal.insert(0, it) }
                            } else {
                                infoVal.insert(0, ruleParam[index])
                            }
                        }
                        regType == jsRuleType -> {
                            val expr = ruleParam[index]
                            if (isRule(expr)) {
                                val ruleList = getOrCreateSingleSourceRule(expr)
                                infoVal.insert(0, getString(ruleList))
                            } else {
                                val jsEval: Any? = evalJS(expr, result)
                                when {
                                    jsEval == null -> Unit
                                    jsEval is String -> infoVal.insert(0, jsEval)
                                    jsEval is Double && jsEval % 1.0 == 0.0 ->
                                        infoVal.insert(0, String.format(Locale.ROOT, "%.0f", jsEval))
                                    else -> infoVal.insert(0, jsEval.toString())
                                }
                            }
                        }
                        regType == getRuleType -> infoVal.insert(0, get(ruleParam[index]))
                        else -> infoVal.insert(0, ruleParam[index])
                    }
                }
                rule = infoVal.toString()
            }
            val ruleStrS = rule.split("##")
            rule = ruleStrS[0].trim()
            if (ruleStrS.size > 1) replaceRegex = ruleStrS[1]
            if (ruleStrS.size > 2) replacement = ruleStrS[2]
            if (ruleStrS.size > 3) replaceFirst = true
        }

        private fun isRule(ruleStr: String): Boolean =
            ruleStr.startsWith('@') ||
                ruleStr.startsWith("$.") ||
                ruleStr.startsWith("$[") ||
                ruleStr.startsWith("//")

        fun getParamSize(): Int = ruleParam.size
    }

    enum class Mode {
        XPath, Json, Default, Js, Regex, WebJs
    }

    fun put(key: String, value: String): String {
        chapter?.putVariable(key, value)
            ?: book?.putVariable(key, value)
            ?: ruleData?.putVariable(key, value)
            ?: source?.put(key, value)
        return value
    }

    fun get(key: String): String {
        when (key) {
            "bookName" -> book?.let { return it.name }
            "title" -> chapter?.let { return it.title }
        }
        return chapter?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: book?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: ruleData?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: source?.get(key)?.takeIf { it.isNotEmpty() }
            ?: ""
    }

    fun evalJS(jsStr: String, result: Any? = null): Any? {
        val bindings = RhinoRuntime.newBindings { b ->
            b["java"] = this
            b["cookie"] = CookieStore
            b["cache"] = SourceCache
            b["source"] = source
            b["book"] = book
            b["result"] = result
            b["baseUrl"] = baseUrl
            b["chapter"] = chapter
            b["title"] = chapter?.title
            b["src"] = content
            b["nextChapterUrl"] = nextChapterUrl
            b["fromBookInfo"] = isFromBookInfo
        }
        val topScope = RhinoRuntime.getOrInitShareScope(source, coroutineContext) ?: topScopeRef?.get()
        val scope = RhinoRuntime.createRuntimeScope(bindings, topScope).apply {
            if (topScope == null && evalJSCallCount++ > 16) {
                topScopeRef = WeakReference(prototype)
            }
        }
        val script = scriptCache.getOrPutLimit(jsStr, 16) {
            RhinoRuntime.compileCached(jsStr)
        }
        return script.eval(scope, coroutineContext)
    }

    override fun getSource(): RuleSource? = source

    override fun getTag(): String? = source?.getTag() ?: ruleName

    override fun getHttpClient(): MixReadHttpClient = httpClient

    override fun ajax(url: Any): String? = ajax(url, null)

    override fun ajax(url: Any, callTimeout: Long?): String? {
        val urlStr = if (url is List<*>) url.firstOrNull().toString() else url.toString()
        val analyzeUrl = AnalyzeUrl(
            urlStr,
            source = source,
            ruleData = book,
            callTimeout = callTimeout,
            coroutineContext = coroutineContext,
            httpClient = httpClient
        )
        return runCatching {
            analyzeUrl.getStrResponse().body
        }.onFailure {
            coroutineContext.ensureActive()
            log("ajax($urlStr) error: ${it.message}")
        }.getOrElse {
            "${it.javaClass.simpleName}: ${it.message.orEmpty()}"
        }
    }

    companion object {
        private val putPattern = Regex("@put:(\\{[^}]+?\\})", RegexOption.IGNORE_CASE)
        private val evalPattern =
            Regex("@get:\\{[^}]+?\\}|\\{\\{[\\w\\W]*?\\}\\}", RegexOption.IGNORE_CASE)
        private val regexPattern = Regex("\\$\\d{1,2}")
    }
}
