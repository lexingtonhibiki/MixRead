package io.mixread.source.rule

/**
 * Simple in-memory variable container implementing [RuleDataInterface].
 */
class RuleData : RuleDataInterface {

    override val variableMap: HashMap<String, String> by lazy {
        hashMapOf()
    }

    override fun putBigVariable(key: String, value: String?) {
        if (value == null) {
            variableMap.remove(key)
        } else {
            variableMap[key] = value
        }
    }

    override fun getBigVariable(key: String): String? = null

    fun getVariable(): String? {
        if (variableMap.isEmpty()) return null
        return SourceJson.toJson(variableMap)
    }
}
