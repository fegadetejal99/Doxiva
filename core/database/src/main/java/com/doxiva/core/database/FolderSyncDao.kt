package com.doxiva.core.database

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "folder_connections", primaryKeys = ["tree"])
data class FolderConnection(
    val tree: String,
    val status: String,
    val message: String,
    val lastSuccess: Long,
    val manifest: String,
    val manifestHash: String,
    val previous: String,
)

@Entity(tableName = "folder_links", primaryKeys = ["tree", "documentId"])
data class FolderLink(
    val tree: String,
    val documentId: String,
    val uri: String,
    val path: String,
    val originalName: String,
    val origin: String,
    val managed: Boolean,
    val localVersion: String,
    val checksum: String,
    val stamp: String,
    val lastSync: Long,
    val status: String,
)

@Entity(tableName = "folder_reviews", primaryKeys = ["tree", "uri"])
data class FolderReview(
    val tree: String,
    val uri: String,
    val path: String,
    val kind: String,
    val checksum: String,
    val size: Long,
    val stamp: String,
    val documentId: String,
    val ignored: Boolean,
)

@Entity(tableName = "folder_operations", primaryKeys = ["tree", "uri"])
data class FolderOperation(
    val tree: String,
    val uri: String,
    val path: String,
    val checksum: String,
    val documentId: String,
    val state: String,
)

@Dao
interface FolderSyncDao {
    @Query("SELECT document_id FROM document_pages WHERE id = :pageId")
    suspend fun pageOwner(pageId: String): String?

    @Query("SELECT * FROM folder_connections WHERE status != 'Disconnected' LIMIT 1")
    fun observe(): Flow<FolderConnection?>

    @Query("SELECT * FROM folder_connections WHERE tree = :tree")
    suspend fun connection(tree: String): FolderConnection?

    @Query("SELECT * FROM folder_connections WHERE status != 'Disconnected' LIMIT 1")
    suspend fun active(): FolderConnection?

    @Query("SELECT * FROM folder_links WHERE tree = :tree")
    suspend fun links(tree: String): List<FolderLink>

    @Query("SELECT COUNT(*) FROM folder_reviews JOIN folder_connections USING(tree) WHERE ignored = 0 AND status != 'Disconnected'")
    fun pendingCount(): Flow<Int>

    @Query("SELECT * FROM folder_reviews WHERE tree = :tree ORDER BY path")
    fun reviews(tree: String): Flow<List<FolderReview>>

    @Query("SELECT * FROM folder_operations WHERE tree = :tree")
    suspend fun operations(tree: String): List<FolderOperation>

    @Query("DELETE FROM folder_reviews WHERE tree = :tree AND uri = :uri")
    suspend fun clearReview(tree: String, uri: String)

    @Query("DELETE FROM folder_operations WHERE tree = :tree AND uri = :uri")
    suspend fun finish(tree: String, uri: String)

    @Upsert suspend fun put(row: FolderConnection)
    @Upsert suspend fun put(row: FolderLink)
    @Upsert suspend fun put(row: FolderReview)
    @Upsert suspend fun put(row: FolderOperation)
}
