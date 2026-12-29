package io.mixread.source.rule

@Suppress("RegExpRedundantEscape", "unused")
object SourcePatterns {
    val JS_PATTERN: Regex =
        Regex("<js>([\\w\\W]*?)</js>|@js:([\\w\\W]*)", RegexOption.IGNORE_CASE)
    val WEB_JS_PATTERN: Regex =
        Regex("@webjs:([\\w\\W]{5,})", RegexOption.IGNORE_CASE)
    val EXP_PATTERN: Regex = Regex("\\{\\{([\\w\\W]*?)\\}\\}")
    val DATA_URI_REGEX: Regex = Regex("^data:.*?;base64,(.*)", RegexOption.IGNORE_CASE)
    val DOMAIN_REGEX: Regex = Regex("^https?://([^:/]+)", RegexOption.IGNORE_CASE)
    val TITLE_NUM_PATTERN: Regex = Regex("(第)(.+?)(章)")
    val XML_CONTENT_TYPE_REGEX: Regex = "(application|text)/\\w*\\+?xml.*".toRegex()
    val SEMICOLON_REGEX: Regex = ";".toRegex()
    val EQUALS_REGEX: Regex = "=".toRegex()
    val SPACE_REGEX: Regex = "\\s+".toRegex()
}
