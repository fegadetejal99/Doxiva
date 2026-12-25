package com.doxiva.core.data.drive

import com.doxiva.core.database.dao.RemoteFileMappingDao
import com.doxiva.core.database.entity.RemoteFileMappingEntity
import com.doxiva.core.model.StorageProvider
import com.doxiva.core.storage.RemoteFileMapping
import com.doxiva.core.storage.RemoteMappingStore

class RoomRemoteMappingStore(
    private val dao: RemoteFileMappingDao
) : RemoteMappingStore {

    override suspend fun getByLocalReference(localReference: String): RemoteFileMapping? =
        dao.getByLocalReference(localReference)?.let {
            RemoteFileMapping(
                localReference = it.localReference,
                documentId = it.documentId,
                pageId = it.pageId,
                remoteFileId = it.remoteFileId,
                remoteParentId = it.remoteParentId,
                remoteRevision = it.remoteRevision,
                updatedAt = it.updatedAt
            )
        }

    override suspend fun upsert(mapping: RemoteFileMapping) {
        dao.upsert(
            RemoteFileMappingEntity(
                localReference = mapping.localReference,
                documentId = mapping.documentId,
                pageId = mapping.pageId,
                providerType = StorageProvider.GOOGLE_DRIVE,
                remoteFileId = mapping.remoteFileId,
                remoteParentId = mapping.remoteParentId,
                remoteRevision = mapping.remoteRevision,
                updatedAt = mapping.updatedAt
            )
        )
    }

    override suspend fun deleteByLocalReference(localReference: String) {
        dao.deleteByLocalReference(localReference)
    }
}
