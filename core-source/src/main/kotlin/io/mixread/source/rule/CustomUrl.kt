package io.mixread.source.rule

/**
 * Parses Legado `url,{jsonOption}` strings without Gson.
 */
@Suppress("unused")
class CustomUrl(url: String) {

    private val mUrl: String
    private val attribute = LinkedHashMap<String, Any?>()

    init {
        val urlMatch = AnalyzeUrl.paramPattern.find(url)
        mUrl = if (urlMatch != null) {
            val attr = url.substring(urlMatch.range.last + 1)
            SourceJson.parseMap(attr)?.let { attribute.putAll(it) }
            url.substring(0, urlMatch.range.first)
        } else {
            url
        }
    }

    fun putAttribute(key: String, value: Any?): CustomUrl {
        if (value == null) {
            attribute.remove(key)
        } else {
            attribute[key] = value
        }
        return this
    }

    fun getUrl(): String = mUrl

    fun getAttr(): Map<String, Any?> = attribute

    override fun toString(): String {
        if (attribute.isEmpty()) return mUrl
        return "$mUrl,${SourceJson.toJson(attribute)}"
    }
}
