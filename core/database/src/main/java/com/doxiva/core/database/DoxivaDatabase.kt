package com.doxiva.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.doxiva.core.database.dao.DocumentDao
import com.doxiva.core.database.dao.DocumentGroupDao
import com.doxiva.core.database.dao.DocumentMetadataDao
import com.doxiva.core.database.dao.DocumentPageDao
import com.doxiva.core.database.dao.DocumentReminderDao
import com.doxiva.core.database.dao.FolderDao
import com.doxiva.core.database.dao.RemoteFileMappingDao
import com.doxiva.core.database.dao.SearchIndexDao
import com.doxiva.core.database.dao.StorageProviderDao
import com.doxiva.core.database.dao.SyncLogDao
import com.doxiva.core.database.dao.SyncStatusDao
import com.doxiva.core.database.entity.DocumentEntity
import com.doxiva.core.database.entity.DocumentGroupEntity
import com.doxiva.core.database.entity.DocumentGroupMappingEntity
import com.doxiva.core.database.entity.DocumentMetadataEntity
import com.doxiva.core.database.entity.DocumentPageEntity
import com.doxiva.core.database.entity.DocumentReminderEntity
import com.doxiva.core.database.entity.DocumentSearchIndexEntity
import com.doxiva.core.database.entity.DocumentStructuredMetadataEntity
import com.doxiva.core.database.entity.FolderEntity
import com.doxiva.core.database.entity.RemoteFileMappingEntity
import com.doxiva.core.database.entity.StorageProviderEntity
import com.doxiva.core.database.entity.SyncLogEntity
import com.doxiva.core.database.entity.SyncStatusRecordEntity

@Database(
    entities = [
        DocumentEntity::class,
        DocumentPageEntity::class,
        FolderEntity::class,
        DocumentStructuredMetadataEntity::class,
        DocumentMetadataEntity::class,
        DocumentGroupEntity::class,
        DocumentGroupMappingEntity::class,
        StorageProviderEntity::class,
        SyncStatusRecordEntity::class,
        RemoteFileMappingEntity::class,
        SyncLogEntity::class,
        DocumentSearchIndexEntity::class,
        FolderConnection::class,
        FolderLink::class,
        FolderReview::class,
        FolderOperation::class,
        DocumentReminderEntity::class
    ],
    version = 8,
    exportSchema = true
)
@TypeConverters(DoxivaConverters::class)
abstract class DoxivaDatabase : RoomDatabase() {
    abstract fun folderSyncDao(): FolderSyncDao
    abstract fun documentDao(): DocumentDao
    abstract fun documentPageDao(): DocumentPageDao
    abstract fun folderDao(): FolderDao
    abstract fun documentMetadataDao(): DocumentMetadataDao
    abstract fun documentGroupDao(): DocumentGroupDao
    abstract fun storageProviderDao(): StorageProviderDao
    abstract fun syncStatusDao(): SyncStatusDao
    abstract fun syncLogDao(): SyncLogDao
    abstract fun searchIndexDao(): SearchIndexDao
    abstract fun remoteFileMappingDao(): RemoteFileMappingDao
    abstract fun documentReminderDao(): DocumentReminderDao

    companion object {
        const val DATABASE_NAME = "doxiva.db"

        const val CREATE_SEARCH_FTS_SQL = """
            CREATE VIRTUAL TABLE IF NOT EXISTS `document_search_index` USING FTS4(
                `document_id` TEXT NOT NULL,
                `title` TEXT NOT NULL,
                `filename` TEXT NOT NULL,
                `ocr_text` TEXT NOT NULL,
                `metadata_text` TEXT NOT NULL,
                `category` TEXT NOT NULL,
                `document_type` TEXT NOT NULL,
                `tags` TEXT NOT NULL,
                `reference_numbers` TEXT NOT NULL,
                `issuer_recipient` TEXT NOT NULL,
                `folder_name` TEXT NOT NULL,
                `group_names` TEXT NOT NULL
            )
        """

        fun create(context: Context): DoxivaDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                DoxivaDatabase::class.java,
                DATABASE_NAME
            )
                .addMigrations(*DatabaseMigrations.ALL)
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        db.execSQL(
                            """
                            INSERT OR IGNORE INTO storage_providers
                            (id, provider_type, display_name, is_enabled, is_default, created_at)
                            VALUES ('local_default', 'LOCAL', 'Local Device Storage', 1, 1, ${System.currentTimeMillis()})
                            """.trimIndent()
                        )
                    }
                })
                .build()
    }
}

/**
 * Registry of explicit, backward-compatible Room database migrations.
 */
object DatabaseMigrations {
    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE documents ADD COLUMN is_favorite INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE documents ADD COLUMN is_archived INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE documents ADD COLUMN is_deleted INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE documents ADD COLUMN deleted_at INTEGER")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_documents_is_deleted ON documents(is_deleted)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_documents_is_favorite ON documents(is_favorite)")

            db.execSQL("ALTER TABLE document_pages ADD COLUMN width_px INTEGER")
            db.execSQL("ALTER TABLE document_pages ADD COLUMN height_px INTEGER")
            db.execSQL("ALTER TABLE document_pages ADD COLUMN rotation_degrees INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE document_pages ADD COLUMN processing_settings_json TEXT")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS document_structured_metadata (
                    document_id TEXT NOT NULL PRIMARY KEY,
                    title TEXT,
                    category TEXT,
                    document_date INTEGER,
                    issuer TEXT,
                    recipient TEXT,
                    reference_number TEXT,
                    expiry_date INTEGER,
                    tags TEXT NOT NULL,
                    ocr_text TEXT,
                    updated_at INTEGER NOT NULL,
                    FOREIGN KEY(document_id) REFERENCES documents(id) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_document_structured_metadata_expiry_date ON document_structured_metadata(expiry_date)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_document_structured_metadata_issuer ON document_structured_metadata(issuer)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_document_structured_metadata_document_date ON document_structured_metadata(document_date)")

            db.execSQL("ALTER TABLE sync_status_records ADD COLUMN remote_file_id TEXT")
            db.execSQL("ALTER TABLE sync_status_records ADD COLUMN remote_revision TEXT")
            db.execSQL("ALTER TABLE sync_status_records ADD COLUMN checksum TEXT")
        }
    }

    val MIGRATION_2_3: Migration = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE document_structured_metadata ADD COLUMN account_or_policy_number TEXT")
            db.execSQL("ALTER TABLE document_structured_metadata ADD COLUMN confidence_score REAL")
            db.execSQL("ALTER TABLE document_structured_metadata ADD COLUMN metadata_source TEXT NOT NULL DEFAULT 'AUTO_GENERATED'")
            db.execSQL("ALTER TABLE document_structured_metadata ADD COLUMN is_user_verified INTEGER NOT NULL DEFAULT 0")
        }
    }

    val MIGRATION_3_4: Migration = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(DoxivaDatabase.CREATE_SEARCH_FTS_SQL)
        }
    }

    val MIGRATION_4_5: Migration = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS remote_file_mappings (
                    local_reference TEXT NOT NULL PRIMARY KEY,
                    document_id TEXT,
                    page_id TEXT,
                    provider_type TEXT NOT NULL,
                    remote_file_id TEXT NOT NULL,
                    remote_parent_id TEXT,
                    remote_revision TEXT,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_remote_file_mappings_document_id ON remote_file_mappings(document_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_remote_file_mappings_remote_file_id ON remote_file_mappings(remote_file_id)")
        }
    }

    val MIGRATION_5_6: Migration = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS sync_logs (
                    id TEXT NOT NULL PRIMARY KEY,
                    timestamp INTEGER NOT NULL,
                    document_id TEXT,
                    action TEXT NOT NULL,
                    status TEXT NOT NULL,
                    message TEXT NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_sync_logs_timestamp ON sync_logs(timestamp)")
        }
    }

    val MIGRATION_6_7: Migration = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE documents ADD COLUMN content_hash TEXT")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_documents_content_hash ON documents(content_hash)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS document_reminders (
                    id TEXT NOT NULL PRIMARY KEY,
                    document_id TEXT NOT NULL,
                    title TEXT NOT NULL,
                    trigger_at INTEGER NOT NULL,
                    created_at INTEGER NOT NULL,
                    FOREIGN KEY(document_id) REFERENCES documents(id) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_document_reminders_document_id ON document_reminders(document_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_document_reminders_trigger_at ON document_reminders(trigger_at)")
        }
    }

    val MIGRATION_7_8 = object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE folder_connections (tree TEXT NOT NULL, status TEXT NOT NULL, message TEXT NOT NULL, lastSuccess INTEGER NOT NULL, manifest TEXT NOT NULL, manifestHash TEXT NOT NULL, previous TEXT NOT NULL, PRIMARY KEY(tree))")
            db.execSQL("CREATE TABLE folder_links (tree TEXT NOT NULL, documentId TEXT NOT NULL, uri TEXT NOT NULL, path TEXT NOT NULL, originalName TEXT NOT NULL, origin TEXT NOT NULL, managed INTEGER NOT NULL, localVersion TEXT NOT NULL, checksum TEXT NOT NULL, stamp TEXT NOT NULL, lastSync INTEGER NOT NULL, status TEXT NOT NULL, PRIMARY KEY(tree, documentId))")
            db.execSQL("CREATE TABLE folder_reviews (tree TEXT NOT NULL, uri TEXT NOT NULL, path TEXT NOT NULL, kind TEXT NOT NULL, checksum TEXT NOT NULL, size INTEGER NOT NULL, stamp TEXT NOT NULL, documentId TEXT NOT NULL, ignored INTEGER NOT NULL, PRIMARY KEY(tree, uri))")
            db.execSQL("CREATE TABLE folder_operations (tree TEXT NOT NULL, uri TEXT NOT NULL, path TEXT NOT NULL, checksum TEXT NOT NULL, documentId TEXT NOT NULL, state TEXT NOT NULL, PRIMARY KEY(tree, uri))")
        }
    }

    val ALL: Array<Migration> = arrayOf(
        MIGRATION_1_2,
        MIGRATION_2_3,
        MIGRATION_3_4,
        MIGRATION_4_5,
        MIGRATION_5_6,
        MIGRATION_6_7,
        MIGRATION_7_8
    )
}
