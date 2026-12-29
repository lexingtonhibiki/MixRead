package io.mixread.source.rule

import androidx.annotation.Keep
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import org.jsoup.select.Elements
import org.seimicrawler.xpath.JXDocument
import org.seimicrawler.xpath.JXNode

@Keep
class AnalyzeByXPath(doc: Any) {

    private var jxNode: JXDocument = parse(doc)

    private fun parse(doc: Any): JXDocument {
        if (doc is JXDocument) {
            return doc
        }
        val html = when (doc) {
            is Element -> doc.outerHtml()
            is JXNode -> doc.toString()
            else -> doc.toString()
        }
        val document: Document = if (html.trimStart().startsWith("<?xml", ignoreCase = true)) {
            Jsoup.parse(html, Parser.xmlParser())
        } else {
            strToDocument(html)
        }
        return JXDocument.create(document)
    }

    private fun strToDocument(html: String): Document {
        var trimmed = html
        if (trimmed.endsWith("</td>") || trimmed.endsWith("</tr>")) {
            trimmed = "<table>$trimmed</table>"
        }
        return Jsoup.parse(trimmed)
    }

    internal fun getElements(xPath: String): List<JXNode>? {
        if (xPath.isEmpty()) return null
        val elements = ArrayList<JXNode>()
        val ruleAnalyzes = RuleAnalyzer(xPath)
        val rules = ruleAnalyzes.splitRule("&&", "||", "%%")
        if (rules.size == 1) {
            return getResult(rules[0])
        } else {
            val results = ArrayList<List<JXNode>>()
            for (rl in rules) {
                val temp = getElements(rl)
                if (!temp.isNullOrEmpty()) {
                    results.add(temp)
                    if (ruleAnalyzes.elementsType == "||") break
                }
            }
            if (results.isNotEmpty()) {
                if ("%%" == ruleAnalyzes.elementsType) {
                    for (i in results[0].indices) {
                        for (temp in results) {
                            if (i < temp.size) elements.add(temp[i])
                        }
                    }
                } else {
                    for (temp in results) elements.addAll(temp)
                }
            }
        }
        return elements
    }

    internal fun getStringList(xPath: String): List<String> {
        val result = ArrayList<String>()
        if (xPath.isEmpty()) return result
        val ruleAnalyzes = RuleAnalyzer(xPath)
        val rules = ruleAnalyzes.splitRule("&&", "||", "%%")
        if (rules.size == 1) {
            getResult(xPath)?.forEach { jxNode ->
                result.add(jxNode.toString())
            }
            return result
        } else {
            val results = ArrayList<List<String>>()
            for (rl in rules) {
                val temp = getStringList(rl)
                if (temp.isNotEmpty()) {
                    results.add(temp)
                    if (ruleAnalyzes.elementsType == "||") break
                }
            }
            if (results.isNotEmpty()) {
                if ("%%" == ruleAnalyzes.elementsType) {
                    for (i in results[0].indices) {
                        for (temp in results) {
                            if (i < temp.size) result.add(temp[i])
                        }
                    }
                } else {
                    for (temp in results) result.addAll(temp)
                }
            }
        }
        return result
    }

    fun getString(rule: String): String? {
        if (rule.isEmpty()) return null
        val ruleAnalyzes = RuleAnalyzer(rule)
        val rules = ruleAnalyzes.splitRule("&&", "||")
        if (rules.size == 1) {
            return getResult(rule)?.joinToString("\n")
        } else {
            val textS = ArrayList<String>()
            for (rl in rules) {
                val temp = getString(rl)
                if (!temp.isNullOrEmpty()) {
                    textS.add(temp)
                    if (ruleAnalyzes.elementsType == "||") break
                }
            }
            return textS.joinToString("\n")
        }
    }

    private fun getResult(xPath: String): List<JXNode>? {
        return runCatching {
            val result = jxNode.selN(xPath)
            if (result.isNullOrEmpty()) null else result
        }.getOrNull()
    }
}
