package com.doxiva.app

import androidx.room.withTransaction
import android.content.Context
import com.doxiva.core.common.AndroidAppLogger
import com.doxiva.core.common.AppLogger
import com.doxiva.core.common.DefaultDispatcherProvider
import com.doxiva.core.common.DispatcherProvider
import com.doxiva.core.data.drive.GoogleAuthManager
import com.doxiva.core.data.drive.PlayServicesGoogleAuthManager
import com.doxiva.core.data.drive.RoomRemoteMappingStore
import com.doxiva.core.data.ocr.MlKitOcrService
import com.doxiva.core.data.pdf.DocumentExportService
import com.doxiva.core.data.pdf.PdfBoxPdfService
import com.doxiva.core.data.scan.AndroidPdfPageImporter
import com.doxiva.core.data.scan.PdfPageImporter
import com.doxiva.core.data.processing.AndroidDocumentImageProcessor
import com.doxiva.core.data.processing.DocumentImageProcessor
import com.doxiva.core.data.reminder.DocumentReminderService
import com.doxiva.core.data.service.OcrService
import com.doxiva.core.data.service.PdfService
import com.doxiva.core.data.repository.DataStoreUserPreferencesRepository
import com.doxiva.core.data.repository.DocumentGroupRepository
import com.doxiva.core.data.repository.DocumentMetadataRepository
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.repository.FolderRepository
import com.doxiva.core.data.repository.LocalDocumentGroupRepository
import com.doxiva.core.data.repository.LocalDocumentMetadataRepository
import com.doxiva.core.data.repository.LocalDocumentPageRepository
import com.doxiva.core.data.repository.LocalDocumentRepository
import com.doxiva.core.data.repository.LocalFolderRepository
import com.doxiva.core.data.repository.LocalSyncStatusRepository
import com.doxiva.core.data.repository.SyncStatusRepository
import com.doxiva.core.data.repository.UserPreferencesRepository
import com.doxiva.core.data.scan.AndroidImageSourceReader
import com.doxiva.core.data.scan.ImageSourceReader
import com.doxiva.core.data.scan.ScanSessionManager
import com.doxiva.core.data.search.LocalSearchRepository
import com.doxiva.core.data.search.SearchRepository
import com.doxiva.core.data.security.PinLockManager
import com.doxiva.core.data.service.SyncService
import com.doxiva.core.data.storage.DocumentManagementCoordinator
import com.doxiva.core.data.storage.DocumentStorageCoordinator
import com.doxiva.core.data.sync.BackupRestoreService
import com.doxiva.core.data.sync.ManualSyncEngine
import com.doxiva.core.database.DoxivaDatabase
import com.doxiva.core.storage.AndroidThumbnailGenerator
import com.doxiva.core.storage.GoogleDriveStorageAdapter
import com.doxiva.core.storage.LocalStorageAdapter
import com.doxiva.core.storage.RemoteMappingStore
import com.doxiva.core.storage.StorageAdapter
import com.doxiva.core.storage.ThumbnailGenerator

/**
 * Manual dependency container for Doxiva.
 * Keeps module wiring explicit, testable, and free of reflection overhead.
 */
class AppContainer(context: Context) {
    val logger: AppLogger = AndroidAppLogger(debugEnabled = BuildConfig.DEBUG)
    val dispatchers: DispatcherProvider = DefaultDispatcherProvider()

    val database: DoxivaDatabase by lazy {
        DoxivaDatabase.create(context)
    }

    val storageAdapter: StorageAdapter by lazy {
        LocalStorageAdapter(context = context, dispatchers = dispatchers)
    }

    val googleAuthManager: GoogleAuthManager by lazy {
        PlayServicesGoogleAuthManager(context = context)
    }

    val remoteMappingStore: RemoteMappingStore by lazy {
        RoomRemoteMappingStore(database.remoteFileMappingDao())
    }

    val googleDriveStorageAdapter: StorageAdapter by lazy {
        GoogleDriveStorageAdapter(
            tokenProvider = googleAuthManager,
            mappingStore = remoteMappingStore,
            dispatchers = dispatchers
        )
    }

    val thumbnailGenerator: ThumbnailGenerator by lazy {
        AndroidThumbnailGenerator()
    }

    val searchRepository: SearchRepository by lazy {
        LocalSearchRepository(
            searchIndexDao = database.searchIndexDao(),
            documentDao = database.documentDao(),
            metadataDao = database.documentMetadataDao(),
            folderDao = database.folderDao(),
            groupDao = database.documentGroupDao(),
            dispatchers = dispatchers
        )
    }

    val documentRepository: DocumentRepository by lazy {
        LocalDocumentRepository(database.documentDao(), searchRepository)
    }

    val documentPageRepository: DocumentPageRepository by lazy {
        LocalDocumentPageRepository(database.documentPageDao())
    }

    val folderRepository: FolderRepository by lazy {
        LocalFolderRepository(database.folderDao())
    }

    val documentMetadataRepository: DocumentMetadataRepository by lazy {
        LocalDocumentMetadataRepository(database.documentMetadataDao(), searchRepository)
    }

    val documentGroupRepository: DocumentGroupRepository by lazy {
        LocalDocumentGroupRepository(database.documentGroupDao())
    }

    val syncStatusRepository: SyncStatusRepository by lazy {
        LocalSyncStatusRepository(database.syncStatusDao())
    }

    val documentStorageCoordinator: DocumentStorageCoordinator by lazy {
        DocumentStorageCoordinator(
            storageAdapter = storageAdapter,
            documentRepository = documentRepository,
            pageRepository = documentPageRepository,
            thumbnailGenerator = thumbnailGenerator,
            logger = logger
        )
    }

    val documentManagementCoordinator: DocumentManagementCoordinator by lazy {
        DocumentManagementCoordinator(
            storageAdapter = storageAdapter,
            documentRepository = documentRepository,
            pageRepository = documentPageRepository,
            documentDao = database.documentDao(),
            folderDao = database.folderDao(),
            storageCoordinator = documentStorageCoordinator,
            transaction = { block -> database.withTransaction { block() } }
        )
    }

    val imageSourceReader: ImageSourceReader by lazy {
        AndroidImageSourceReader(context = context, dispatchers = dispatchers)
    }

    val documentImageProcessor: DocumentImageProcessor by lazy {
        AndroidDocumentImageProcessor(dispatchers = dispatchers)
    }

    val pdfService: PdfService by lazy {
        PdfBoxPdfService(context = context, dispatchers = dispatchers)
    }

    val pdfPageImporter: PdfPageImporter by lazy {
        AndroidPdfPageImporter(context = context, dispatchers = dispatchers)
    }

    val documentExportService: DocumentExportService by lazy {
        DocumentExportService(
            pageRepository = documentPageRepository,
            storageAdapter = storageAdapter,
            pdfService = pdfService,
            dispatchers = dispatchers
        )
    }

    val ocrService: OcrService by lazy {
        MlKitOcrService(
            context = context,
            storageAdapter = storageAdapter,
            documentRepository = documentRepository,
            pageRepository = documentPageRepository,
            metadataRepository = documentMetadataRepository,
            dispatchers = dispatchers
        )
    }

    fun createScanSessionManager(): ScanSessionManager = ScanSessionManager(
        imageReader = imageSourceReader,
        documentRepository = documentRepository,
        storageCoordinator = documentStorageCoordinator,
        imageProcessor = documentImageProcessor
    )

    val userPreferencesRepository: UserPreferencesRepository by lazy {
        DataStoreUserPreferencesRepository(context)
    }

    val pinLockManager: PinLockManager by lazy {
        PinLockManager(context = context)
    }

    val reminderService: DocumentReminderService by lazy {
        DocumentReminderService(
            context = context,
            reminderDao = database.documentReminderDao()
        )
    }

    val syncService: SyncService by lazy {
        ManualSyncEngine(
            database = database,
            localStorage = storageAdapter,
            remoteStorage = googleDriveStorageAdapter,
            documentDao = database.documentDao(),
            documentRepository = documentRepository,
            pageRepository = documentPageRepository,
            syncStatusDao = database.syncStatusDao(),
            syncLogDao = database.syncLogDao(),
            managementCoordinator = documentManagementCoordinator,
            dispatchers = dispatchers
        )
    }

    val folderSync by lazy {
        com.doxiva.core.data.sync.FolderSync(context.applicationContext, database, storageAdapter,
            documentExportService, pdfPageImporter, documentStorageCoordinator, documentManagementCoordinator, documentRepository)
    }

    val backupRestoreService: BackupRestoreService by lazy {
        BackupRestoreService(
            database = database, scratch = context.cacheDir,
            localStorage = storageAdapter,
            documentDao = database.documentDao(),
            folderDao = database.folderDao(),
            groupDao = database.documentGroupDao(),
            documentRepository = documentRepository,
            pageRepository = documentPageRepository,
            folderRepository = folderRepository,
            groupRepository = documentGroupRepository,
            metadataRepository = documentMetadataRepository,
            dispatchers = dispatchers
        )
    }
}
