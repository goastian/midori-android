package org.midorinext.android.storage.bookmarks

import android.content.Context
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.midorinext.android.sync.*
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase


@Database(
    entities = [BookmarkNode::class, BookmarkUsage::class, SyncRevision::class, SyncLocalChange::class, SyncRecordIndex::class],
    version = 4
)
abstract class BookmarksDatabase : RoomDatabase() {
    abstract fun bookmarksDao(): BookmarksDao
    internal abstract fun syncJournalDao(): SyncJournalDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) { SyncJournalSchema.create(db, history = false) }
        }
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) { SyncJournalSchema.create(db, history = false) }
        }
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS bookmark_usage (guid TEXT NOT NULL PRIMARY KEY, lastModified INTEGER NOT NULL, lastAccessed INTEGER NOT NULL, FOREIGN KEY(guid) REFERENCES bookmark_node(guid) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("INSERT INTO bookmark_usage SELECT guid, dateAdded, 0 FROM bookmark_node")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_bookmark_node_parentGuid ON bookmark_node(parentGuid)")
            }
        }
        internal val usageCallback = object : Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TRIGGER IF NOT EXISTS bookmark_usage_insert AFTER INSERT ON bookmark_node BEGIN INSERT OR IGNORE INTO bookmark_usage VALUES(NEW.guid, NEW.dateAdded, 0); END")
                db.execSQL("CREATE TRIGGER IF NOT EXISTS bookmark_usage_update AFTER UPDATE ON bookmark_node WHEN OLD.title IS NOT NEW.title OR OLD.url IS NOT NEW.url OR OLD.parentGuid IS NOT NEW.parentGuid OR OLD.position IS NOT NEW.position BEGIN UPDATE bookmark_usage SET lastModified = CAST(strftime('%s','now') AS INTEGER) * 1000 WHERE guid = NEW.guid; END")
            }
        }
        private const val name = "bookmarks_db"
        @Volatile private var instance: BookmarksDatabase? = null

        fun create(context: Context): BookmarksDatabase {
            return instance ?: synchronized(this) {
                Room.databaseBuilder(context, BookmarksDatabase::class.java, name)
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .addCallback(SyncJournalSchema.callback(history = false))
                    .addCallback(usageCallback)
                    .build()
                    .also { instance = it }
            }
        }
    }
}