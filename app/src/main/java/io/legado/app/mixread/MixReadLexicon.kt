package io.legado.app.mixread

import io.legado.app.domain.mixread.MixReadVocabulary
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/** Packaged data extensions contribute to the same catalog used for reading and review. */
internal object MixReadLexicon {
    private val bundled by lazy { load("wordpacks") }
    private val extensions = mapOf(
        MixReadVocabulary.NOVEL_DAILY to lazy { load(MixReadVocabulary.NOVEL_DAILY.id) },
        MixReadVocabulary.EXAM_PRACTICE to lazy { load(MixReadVocabulary.EXAM_PRACTICE.id) },
    )

    val baseEntries by lazy { CuratedWords.entries + bundled.contexts.keys }
    val entries by lazy { baseEntries + extensions.values.flatMap { it.value.contexts.keys } }
    val byId by lazy { entries.associateBy(Word::id) }
    private val baseVersion by lazy { "${CuratedWords.PACK_VERSION}:${bundled.digest}" }

    fun entriesFor(vocabulary: MixReadVocabulary): List<Word> =
        (baseEntries + extensions[vocabulary]?.value?.contexts?.keys.orEmpty())
            .filter { it.domain == vocabulary.domain }

    fun includes(vocabulary: MixReadVocabulary, word: Word): Boolean {
        val pack = word.id.substringBefore(':', missingDelimiterValue = "")
        val extension = MixReadVocabulary.find(pack)?.takeIf(extensions::containsKey)
        return word.domain == vocabulary.domain && (extension == null || extension == vocabulary)
    }

    fun contextFor(word: Word): NarrativeContext? =
        CuratedWords.narrativeContexts[word] ?: run {
            val pack = MixReadVocabulary.find(word.id.substringBefore(':', missingDelimiterValue = ""))
            (pack?.let(extensions::get)?.value ?: bundled).contexts[word]
        }

    fun version(vocabulary: MixReadVocabulary): String =
        extensions[vocabulary]?.value?.digest?.let { "$baseVersion:$it" } ?: baseVersion

    private fun load(name: String): DecodedWordPacks =
        checkNotNull(javaClass.getResourceAsStream("/mixread/$name.json"))
            .use { decode(it.readBytes()) }

    private const val MAX_BYTES = 1_048_576
    private val idPattern = Regex("[a-z0-9][a-z0-9-]{0,47}")

    internal fun decode(bytes: ByteArray): DecodedWordPacks {
        require(bytes.size in 1..MAX_BYTES) { "Word packs must fit in 1 MiB" }
        val packs = Json.decodeFromString<List<WordPack>>(bytes.decodeToString(throwOnInvalidSequence = true))
        require(packs.map { it.id }.distinct().size == packs.size) { "Duplicate word pack ID" }
        val contexts = buildMap {
            for (pack in packs) {
                require(pack.schemaVersion == 1 && pack.version > 0 && idPattern.matches(pack.id))
                require(pack.sourceLanguage == "zh" && pack.targetLanguage == "en")
                require(pack.domain == "general" || pack.domain == "technical")
                require(pack.entries.isNotEmpty() && pack.entries.map { it.id }.distinct().size == pack.entries.size)
                for (entry in pack.entries) {
                    require(idPattern.matches(entry.id) && entry.level in 1..4)
                    require(listOf(entry.source, entry.target, entry.meaning, entry.partOfSpeech).all {
                        it.length in 1..80 && it == it.trim() && it.none(Char::isISOControl)
                    })
                    require(entry.phonetic.length <= 80 && entry.phonetic.none(Char::isISOControl))
                    val context = when (entry.context) {
                        "completed-action" -> {
                            require(pack.domain == "general" && entry.level >= 3 && entry.partOfSpeech == "短语")
                            require(entry.before.isEmpty() && entry.after.isEmpty())
                            NarrativeContext.PastAction
                        }
                        "anchored" -> {
                            require(listOf(entry.before, entry.after).all { anchors ->
                                anchors.size in 1..16 && anchors.all {
                                    it.isNotBlank() && it.length <= 20 && it.none(Char::isISOControl)
                                }
                            })
                            NarrativeContext.Anchored(entry.before, entry.after)
                        }
                        else -> error("Unknown word context ${entry.context}")
                    }
                    put(
                        Word(
                            "${pack.id}:${entry.id}", entry.source, entry.target, entry.partOfSpeech,
                            entry.meaning, entry.phonetic, entry.level, pack.domain,
                        ),
                        context,
                    )
                }
            }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        return DecodedWordPacks(contexts, digest)
    }
}

internal data class DecodedWordPacks(val contexts: Map<Word, NarrativeContext>, val digest: String)

@Serializable
private data class WordPack(
    val schemaVersion: Int,
    val id: String,
    val version: Int,
    val sourceLanguage: String,
    val targetLanguage: String,
    val domain: String,
    val entries: List<PackEntry>,
)

@Serializable
private data class PackEntry(
    val id: String,
    val source: String,
    val target: String,
    val level: Int,
    val partOfSpeech: String,
    val meaning: String,
    val context: String,
    val phonetic: String = "",
    val before: List<String> = emptyList(),
    val after: List<String> = emptyList(),
)
