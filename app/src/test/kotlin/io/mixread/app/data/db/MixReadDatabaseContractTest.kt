package io.mixread.app.data.db

import io.mixread.source.model.BookSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier

/**
 * Guards the MixRead v2 Room schema contract directly against Room's generated schema `1.json`
 * (since `@Database` / `@Entity` have CLASS retention and are invisible to runtime reflection):
 * - Room v1 with strictly 8 core tables
 * - Zero private-book / comic / RSS / AI / WebServer tables or columns
 * - Exact 33-column BookSourceEntity parity with Legado v90-v131
 */
class MixReadDatabaseContractTest {

    private fun loadSchemaDatabase() = run {
        val schemaFile = listOf(
            File("schemas/io.mixread.app.data.db.MixReadDatabase/1.json"),
            File("app/schemas/io.mixread.app.data.db.MixReadDatabase/1.json"),
        ).firstOrNull { it.isFile }
            ?: error("Generated Room schema 1.json not found (cwd=${File(".").absolutePath})")
        Json.parseToJsonElement(schemaFile.readText(Charsets.UTF_8))
            .jsonObject["database"]!!
            .jsonObject
    }

    private fun columnsOf(tableName: String): Set<String> {
        val entities = loadSchemaDatabase()["entities"]!!.jsonArray
        val table = entities.first { it.jsonObject["tableName"]!!.jsonPrimitive.content == tableName }.jsonObject
        return table["fields"]!!.jsonArray
            .map { it.jsonObject["columnName"]!!.jsonPrimitive.content }
            .toSet()
    }

    @Test
    fun databaseDeclaresExactlyEightCoreTablesAtVersion1() {
        val db = loadSchemaDatabase()
        assertEquals(1, db["version"]!!.jsonPrimitive.int)

        val tableNames = db["entities"]!!.jsonArray
            .map { it.jsonObject["tableName"]!!.jsonPrimitive.content }
            .toSet()

        assertEquals(8, tableNames.size)
        assertEquals(
            setOf(
                "books",
                "book_sources",
                "chapters",
                "bookmarks",
                "purify_rules",
                "word_states",
                "reading_receipts",
                "daily_stats",
            ),
            tableNames,
        )
    }

    @Test
    fun bookEntityHasNoPrivateBookLockColumnsAndIncludesReadingProgressAndSample() {
        val columns = columnsOf("books")
        assertTrue("durChapterIndex" in columns)
        assertTrue("durChapterPos" in columns)
        assertTrue("durChapterTitle" in columns)
        assertTrue("isSample" in columns)
        assertFalse("isPrivate" in columns)
    }

    @Test
    fun bookSourceEntityHasExactly33LegadoCompatibleColumns() {
        val schemaColumns = columnsOf("book_sources")
        assertEquals(33, schemaColumns.size)
        assertEquals(BookSource.COLUMN_NAMES_33.toSet(), schemaColumns)

        val instanceFields = BookSourceEntity::class.java.declaredFields
            .filterNot { it.isSynthetic || Modifier.isStatic(it.modifiers) }
            .map { it.name }
            .toSet()
        assertEquals(33, instanceFields.size)
        assertEquals(BookSource.COLUMN_NAMES_33.toSet(), instanceFields)
    }

    @Test
    fun wordStateEntityIncludesFootprintAndMutedFlag() {
        val columns = columnsOf("word_states")
        assertTrue("stage" in columns)
        assertTrue("firstBookTitle" in columns)
        assertTrue("firstChapterTitle" in columns)
        assertTrue("firstSnippet" in columns)
        assertTrue("muted" in columns)
    }
}
