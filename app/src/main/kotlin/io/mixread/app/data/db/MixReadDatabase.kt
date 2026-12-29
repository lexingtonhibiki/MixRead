package io.mixread.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Minimal MixRead v2 database (Room v1, 8 core tables only).
 * Zero private-book, comic, RSS, AI, or WebServer tables.
 */
@Database(
    entities = [
        BookEntity::class,
        BookSourceEntity::class,
        ChapterEntity::class,
        BookmarkEntity::class,
        PurifyRuleEntity::class,
        WordStateEntity::class,
        ReadingReceiptEntity::class,
        DailyStatEntity::class,
    ],
    version = MixReadDatabase.SCHEMA_VERSION,
    exportSchema = true,
)
abstract class MixReadDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun bookSourceDao(): BookSourceDao
    abstract fun chapterDao(): ChapterDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun purifyRuleDao(): PurifyRuleDao
    abstract fun wordStateDao(): WordStateDao
    abstract fun readingReceiptDao(): ReadingReceiptDao
    abstract fun dailyStatDao(): DailyStatDao

    companion object {
        const val DB_NAME = "mixread.db"
        const val SCHEMA_VERSION = 1

        fun build(context: Context): MixReadDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                MixReadDatabase::class.java,
                DB_NAME,
            )
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
