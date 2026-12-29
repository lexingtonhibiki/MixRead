package io.mixread.source.rule

import androidx.annotation.Keep

@Keep
object AnalyzeByRegex {

    fun getElement(res: String, regs: Array<String>, index: Int = 0): List<String>? {
        if (index >= regs.size) return null
        val regex = Regex(regs[index])
        val firstMatch = regex.find(res) ?: return null
        return if (index + 1 == regs.size) {
            ArrayList<String>(firstMatch.groupValues.size).apply {
                addAll(firstMatch.groupValues)
            }
        } else {
            val result = StringBuilder()
            for (m in regex.findAll(res)) {
                result.append(m.value)
            }
            getElement(result.toString(), regs, index + 1)
        }
    }

    fun getElements(res: String, regs: Array<String>, index: Int = 0): List<List<String>> {
        if (index >= regs.size) return emptyList()
        val regex = Regex(regs[index])
        if (regex.find(res) == null) return emptyList()
        return if (index + 1 == regs.size) {
            val items = ArrayList<List<String>>()
            for (m in regex.findAll(res)) {
                items.add(ArrayList(m.groupValues))
            }
            items
        } else {
            val result = StringBuilder()
            for (m in regex.findAll(res)) {
                result.append(m.value)
            }
            getElements(result.toString(), regs, index + 1)
        }
    }
}
