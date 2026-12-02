package org.midorinext.android.storage.bookmarks

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import mozilla.components.concept.storage.BookmarkNodeType
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.midorinext.android.preferences.app.BookmarkSortOrder

@RunWith(AndroidJUnit4::class)
class BookmarkSortingDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun sortingUsesWholeFolderAndRetainsManualOrderAndUsage() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BookmarksDatabase::class.java)
            .addCallback(BookmarksDatabase.usageCallback).build()
        try {
            val dao = db.bookmarksDao()
            dao.insert(BookmarkNode("z", BookmarkNodeType.ITEM, "root", 0, "Zulu", "https://z.invalid", 10))
            dao.insert(BookmarkNode("a", BookmarkNodeType.ITEM, "root", 1, "Alpha", "https://a.invalid", 30))
            dao.insert(BookmarkNode("m", BookmarkNodeType.ITEM, "root", null, "Middle", "https://m.invalid", 20))
            suspend fun order(sort: BookmarkSortOrder) = dao.getChildrenPage("root", 0, 10, sort.name).map { it.guid }
            assertEquals(listOf("a", "m", "z"), order(BookmarkSortOrder.BOOKMARK_SORT_ALPHABETICAL))
            assertEquals(listOf("a", "m", "z"), order(BookmarkSortOrder.BOOKMARK_SORT_NEWEST))
            assertEquals(listOf("z", "m", "a"), order(BookmarkSortOrder.BOOKMARK_SORT_OLDEST))
            assertEquals(listOf("z", "a", "m"), order(BookmarkSortOrder.BOOKMARK_SORT_CUSTOM))
            dao.recordAccess("m", 100)
            assertEquals("m", order(BookmarkSortOrder.BOOKMARK_SORT_ACCESSED).first())
            dao.update(dao.get("z")!!.copy(title = "Updated"))
            assertEquals("z", order(BookmarkSortOrder.BOOKMARK_SORT_MODIFIED).first())
            val repository = BookmarksRepository(db, context)
            repository.reorderBookmark("m", -1)
            assertEquals(listOf("z", "m", "a"), order(BookmarkSortOrder.BOOKMARK_SORT_CUSTOM))
            assertEquals(listOf("m"), dao.getChildrenPage("root", 1, 1, BookmarkSortOrder.BOOKMARK_SORT_CUSTOM.name).map { it.guid })
            dao.deleteByGuid("m")
            db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM bookmark_usage WHERE guid='m'").use {
                assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0))
            }
        } finally { db.close() }
    }

    @Test fun existingBookmarksSurviveVersionThreeMigration() = runBlocking {
        check(context.packageName.endsWith(".debug"))
        val name = "bookmark_sort_migration_test"
        context.deleteDatabase(name)
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            db.execSQL("CREATE TABLE bookmark_node (guid TEXT NOT NULL PRIMARY KEY, type TEXT NOT NULL, parentGuid TEXT, position INTEGER, title TEXT, url TEXT, dateAdded INTEGER NOT NULL)")
            db.execSQL("INSERT INTO bookmark_node VALUES('preserved','ITEM','root',7,'Preserved','https://preserved.invalid',123)")
            db.version = 1
        }
        val migrated = Room.databaseBuilder(context, BookmarksDatabase::class.java, name)
            .addMigrations(BookmarksDatabase.MIGRATION_1_2, BookmarksDatabase.MIGRATION_2_3, BookmarksDatabase.MIGRATION_3_4)
            .addCallback(BookmarksDatabase.usageCallback).build()
        try {
            val dao = migrated.bookmarksDao()
            assertEquals("Preserved", dao.get("preserved")!!.title)
            assertEquals(7, dao.get("preserved")!!.position)
            migrated.openHelper.readableDatabase.query("SELECT lastModified, lastAccessed FROM bookmark_usage").use {
                assertTrue(it.moveToFirst()); assertEquals(123, it.getLong(0)); assertEquals(0, it.getLong(1))
            }
            dao.recordAccess("preserved", 999)
            dao.syncUpsert(dao.get("preserved")!!.copy(title = "Synced"))
            migrated.openHelper.readableDatabase.query("SELECT lastAccessed FROM bookmark_usage").use {
                assertTrue(it.moveToFirst()); assertEquals(999, it.getLong(0))
            }
        } finally { migrated.close(); context.deleteDatabase(name) }
    }
}
