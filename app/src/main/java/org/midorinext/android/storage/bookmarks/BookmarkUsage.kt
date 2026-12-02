package org.midorinext.android.storage.bookmarks

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

@Entity(
    tableName = "bookmark_usage",
    foreignKeys = [ForeignKey(
        entity = BookmarkNode::class,
        parentColumns = ["guid"], childColumns = ["guid"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class BookmarkUsage(
    @PrimaryKey val guid: String,
    val lastModified: Long,
    val lastAccessed: Long = 0
)
