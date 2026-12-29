package io.mixread.app.data.packs

import io.mixread.core.lexicon.CustomEntryDraft
import io.mixread.core.lexicon.CustomPackDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MixReadCustomPackStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun samplePack(id: String, count: Int = 1, targetLang: String = "ja"): CustomPackDraft {
        val entries = (1..count).map { i ->
            CustomEntryDraft(
                id = "item-$i",
                source = "词条$i",
                target = "word$i",
                level = 2,
                tier = 3,
                reading = "よみ$i",
                ipaUk = if (targetLang == "en") "/wɜːd$i/" else null,
                gloss = "释义$i",
                meaning = "释义$i",
            )
        }
        return CustomPackDraft(
            id = id,
            sourceLanguage = "zh",
            targetLanguage = targetLang,
            displayName = "测试包-$id",
            description = "测试描述",
            entries = entries,
        )
    }

    @Test
    fun atomicSaveToggleListAndDeleteRoundTrip() {
        val dir = tempFolder.newFolder("packs")
        val store = MixReadCustomPackStore(dir)

        val saved = store.savePackAtomic(samplePack("custom-test-1", count = 2))
        assertTrue(saved.isFile)
        assertEquals("custom-test-1.json", saved.name)
        // Ensure no leftover .tmp or .bak files exist after atomic commit.
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") || it.name.endsWith(".bak") })

        val summaries = store.listPackSummaries()
        assertEquals(1, summaries.size)
        assertEquals(2, summaries.single().entryCount)
        assertEquals(2, summaries.single().enabledEntryCount)
        assertEquals("zh-ja", summaries.single().languagePair)

        assertTrue(store.toggleItemEnabled("custom-test-1", "item-1", isRule = false, enabled = false))
        val afterToggle = store.listPackSummaries().single()
        assertEquals(1, afterToggle.enabledEntryCount)

        val readBack = store.readPackDraft("custom-test-1")
        assertNotNull(readBack)
        assertEquals(3, readBack!!.entries.first().tier)

        assertTrue(store.deletePack("custom-test-1"))
        assertNull(store.readPackDraft("custom-test-1"))
        assertTrue(store.listPackSummaries().isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsReservedBuiltInPackId() {
        val store = MixReadCustomPackStore(tempFolder.newFolder("reserved"))
        store.savePackAtomic(samplePack("core-novel"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun enforces30PackCap() {
        val store = MixReadCustomPackStore(tempFolder.newFolder("cap30"))
        for (i in 1..30) {
            store.savePackAtomic(samplePack("custom-p-$i"))
        }
        assertEquals(30, store.listPackSummaries().size)
        store.savePackAtomic(samplePack("custom-p-31"))
    }

    @Test
    fun bundleExportValidateAndRestoreRoundTrip() {
        val srcDir = tempFolder.newFolder("src")
        val dstDir = tempFolder.newFolder("dst")
        val srcStore = MixReadCustomPackStore(srcDir)
        val dstStore = MixReadCustomPackStore(dstDir)

        srcStore.savePackAtomic(samplePack("custom-alpha", count = 2, targetLang = "en"))
        srcStore.savePackAtomic(samplePack("custom-beta", count = 1, targetLang = "ja"))

        val bundleJson = srcStore.exportBundleJson()
        assertNotNull(bundleJson)
        val validated = dstStore.validateBundleJson(bundleJson!!)
        assertEquals(2, validated.packCount)
        assertTrue(dstStore.listPackSummaries().isEmpty())

        dstStore.restoreBundle(validated)
        assertEquals(listOf("custom-alpha", "custom-beta"), dstStore.listPackSummaries().map { it.id })
        assertEquals("/wɜːd1/", dstStore.readPackDraft("custom-alpha")!!.entries.first().ipaUk)
        assertFalse(dstStore.deletePack("core-novel"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCorruptOrReservedBundle() {
        val store = MixReadCustomPackStore(tempFolder.newFolder("bad"))
        store.validateBundleJson("""{"version":1,"packs":{"core-novel":"[]"}}""")
    }
}
