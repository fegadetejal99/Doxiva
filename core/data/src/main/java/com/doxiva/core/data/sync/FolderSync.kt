package com.doxiva.core.data.sync

import com.doxiva.core.data.repository.toEntity
import com.doxiva.core.data.storage.DocumentManagementCoordinator
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.room.withTransaction
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.pdf.DocumentExportService
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.scan.PdfPageImporter
import com.doxiva.core.data.storage.DocumentStorageCoordinator
import com.doxiva.core.database.*
import com.doxiva.core.database.entity.DocumentEntity
import com.doxiva.core.model.*
import com.doxiva.core.storage.StorageAdapter
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

private fun <T> AppResult<T>.checked(): T = when (this) {
    is AppResult.Success -> data
    is AppResult.Error -> error("Storage operation failed")
}

internal fun decision(localChanged: Boolean, changed: Boolean, moved: Boolean): String = when {
    localChanged && (changed || moved) -> "Conflict"
    changed -> "Modified"
    moved -> "Moved"
    localChanged -> "Export"
    else -> "Synced"
}

class FolderSync(
    private val context: Context,
    private val db: DoxivaDatabase,
    private val storage: StorageAdapter,
    private val export: DocumentExportService,
    private val importer: PdfPageImporter,
    private val coordinator: DocumentStorageCoordinator,
    private val management: DocumentManagementCoordinator,
    private val documents: DocumentRepository
) {
    private val dao = db.folderSyncDao()
    private val mutex = Mutex()
    private suspend fun <T> locked(block: suspend () -> T) = withContext(Dispatchers.IO) {
        mutex.withLock { block() }
    }

    private fun open(tree: String) = FolderTree(context.contentResolver, tree).apply { scan() }

    // Keep the previous connection active until the destination has been verified.
    suspend fun connect(tree: String) = locked {
        val old = dao.active()
        if (old != null && old.tree != tree) {
            val oldUri = Uri.parse(old.tree)
            val newUri = Uri.parse(tree)
            if (oldUri.authority == newUri.authority) {
                val from = android.provider.DocumentsContract.getTreeDocumentId(oldUri).trimEnd('/')
                val to = android.provider.DocumentsContract.getTreeDocumentId(newUri).trimEnd('/')
                require(!from.startsWith("$to/") && !to.startsWith("$from/")) {
                    "Choose a separate destination outside the connected folder"
                }
            }
        }
        val target = dao.connection(tree) ?: FolderConnection(tree, "Disconnected", "", 0, "", "", "")
        val result = reconcile(target, true)
        if (old != null && old.tree != tree) {
            val activeIds = db.documentDao().getAllActive().map { it.id }.toSet()
            val ready = dao.links(tree).filter { it.status == "Synced" }.map { it.documentId }.toSet()
            check(ready.containsAll(activeIds))
            check(dao.reviews(tree).first().none { it.documentId in activeIds })
        }
        db.withTransaction {
            if (old != null && old.tree != tree) dao.put(old.copy(status = "Disconnected"))
            dao.put(result.copy(previous = old?.tree?.takeIf { it != tree } ?: target.previous))
        }
    }

    suspend fun sync(force: Boolean = false): Boolean = locked {
        val connection = dao.active() ?: return@locked true
        dao.put(connection.copy(status = "Syncing", message = ""))
        try {
            dao.put(reconcile(connection, force))
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: SecurityException) {
            dao.put(connection.copy(status = "Paused", message = "Choose the folder again to restore access."))
            true
        } catch (_: Exception) {
            dao.put(connection.copy(status = "Retry needed", message = "Check available space, folder access and storage availability. Then sync again."))
            false
        }
    }

    private suspend fun paths(): Map<String, String> {
        val folders = db.folderDao().observeAll().first().associateBy { it.id }
        val names = folders.values.groupBy { it.parentId to safeName(it.name).lowercase() }
        return folders.mapValues { (_, folder) ->
            val parts = mutableListOf<String>()
            var current = folder
            while (true) {
                check(parts.size < 60)
                val name = safeName(current.name)
                val collision = names.getValue(current.parentId to name.lowercase()).size > 1
                parts.add(if (collision) "$name-${current.id.take(8)}" else name)
                current = folders[current.parentId] ?: break
            }
            parts.asReversed().joinToString("/")
        }
    }

    private suspend fun version(doc: DocumentEntity, path: String): String {
        val pages = db.documentPageDao().getByDocument(doc.id)
        check(pages.isNotEmpty())
        val parts = mutableListOf(path)
        for (page in pages) {
            val ref = checkNotNull(page.processedImagePath ?: page.originalImagePath)
            val info = storage.getInfo(ref).checked()
            parts += "${page.pageOrder}:$ref:${info.modifiedAt}:${info.sizeBytes}"
        }
        return parts.joinToString("\n").digest()
    }

    private suspend fun reconcile(connection: FolderConnection, force: Boolean): FolderConnection {
        val tree = connection.tree
        val fs = open(tree)
        val paths = paths()
        paths.values.forEach { fs.directory(it) }
        val docs = db.documentDao().getAllActive().associateBy { it.id }
        val links = dao.links(tree).associateBy { it.documentId }.toMutableMap()
        val reviews = dao.reviews(tree).first().associateBy { it.uri }
        val pending = mutableSetOf<String>()
        val available = fs.files.values.filter { !it.path.startsWith(".doxiva/") }.associateBy { it.uri }.toMutableMap()
        val hashes = mutableMapOf<String, String>()
        fun hash(file: TreeFile): String = hashes.getOrPut(file.uri) {
            val saved = reviews[file.uri]
            if (!force && file.stamp.isNotEmpty() && saved?.stamp == file.stamp && saved.checksum.isNotEmpty())
                saved.checksum else fs.input(file).sha()
        }
        suspend fun review(file: TreeFile, type: String, id: String = "", sum: String = hash(file)) {
            val old = reviews[file.uri]
            val ignored = old?.ignored == true && old.checksum == sum && old.documentId == id
            val item = FolderReview(tree, file.uri, file.path, type, sum, file.size, file.stamp, id, ignored)
            if (old != item) dao.put(item)
            pending += file.uri
        }

        val reserved = links.values.map { it.uri }.toMutableSet()
        // Recover verified writes after process death. Never adopt a partial file.
        for (op in dao.operations(tree)) {
            val file = available[op.uri]
            if (file != null && file.path == op.path && op.uri !in reserved) {
                if (op.state == "Retired" && hash(file) == op.checksum) {
                    available.remove(op.uri)
                    continue
                }
                val doc = docs[op.documentId]
                val old = links[op.documentId]
                if (doc != null && op.state.startsWith("Writing:") && hash(file) == op.checksum &&
                    (old == null || old.uri !in available)) {
                    val version = op.state.substringAfter(':')
                    val recovered = FolderLink(tree, doc.id, file.uri, file.path, file.path.substringAfterLast('/'),
                        old?.origin ?: "Doxiva", true, version, op.checksum, file.stamp, System.currentTimeMillis(), "Synced")
                    dao.put(recovered)
                    links[op.documentId] = recovered
                    reserved += op.uri
                    dao.finish(tree, op.uri)
                    continue
                }
                review(file, if (op.state == "Retired") "Modified original" else "Interrupted write")
                available.remove(op.uri)
                continue
            }
            dao.finish(tree, op.uri)
        }

        for ((id, link) in links) {
            if (id !in docs || link.status == "Local only") {
                available.remove(link.uri)
                if (id !in docs && link.status != "Deleted") dao.put(link.copy(status = "Deleted"))
            }
        }
        var copied = 0
        val originalHashes = mutableSetOf<String>()
        val checkImages = available.values.any { file ->
            file.uri !in reserved && file.extension in supported && file.extension != "pdf" &&
                (force || file.stamp.isEmpty() || reviews[file.uri]?.stamp != file.stamp)
        }
        for (doc in docs.values) {
            currentCoroutineContext().ensureActive()
            if (checkImages) db.documentPageDao().getByDocument(doc.id).singleOrNull()?.let { page ->
                for (ref in setOfNotNull(page.originalImagePath, page.processedImagePath)) {
                    originalHashes += storage.read(ref).checked().inputStream().sha()
                }
            }
            val link = links[doc.id]
            if (link?.status == "Local only") continue
            val path = desired(doc, paths)
            val version = version(doc, path)
            val localChanged = version != link?.localVersion
            var file = link?.let { available.remove(it.uri) }
            if (file == null && link != null && link.status != "Restore") {
                val candidates = available.values.filter { it.uri !in reserved && it.extension in supported }
                file = candidates.singleOrNull { it.path == link.path }
                    ?: candidates.singleOrNull { hash(it) == link.checksum }
                if (file == null) {
                    review(TreeFile(link.uri, link.path, 0, 0), "Missing", doc.id, link.checksum)
                    continue
                }
                available.remove(file.uri)
            }
            if (file != null && link != null) {
                val checksum = if (!force && !localChanged && file.stamp.isNotEmpty() &&
                    file.stamp == link.stamp && file.uri == link.uri) link.checksum else hash(file)
                val moved = file.path.substringBeforeLast('/', "") != link.path.substringBeforeLast('/', "")
                val action = decision(localChanged, checksum != link.checksum, moved)
                val current = link.copy(uri = file.uri, path = file.path, stamp = file.stamp,
                    managed = link.managed && file.uri == link.uri, status = action)
                if (action != "Export") {
                    if (action == "Synced") {
                        if (current != link) dao.put(current)
                    } else review(file, action, doc.id, checksum)
                    continue
                }
            }

            val bytes = export.export(ExportRequest(doc.id, doc.title, ExportScope.WHOLE_DOCUMENT)).checked().bytes
            val checksum = bytes.inputStream().sha()
            check(db.documentDao().getById(doc.id) == doc && version(doc, path) == version)
            val temp = fs.create(path, "application/pdf")
            val op = FolderOperation(tree, temp.uri, temp.path, checksum, doc.id, "Writing:$version")
            dao.put(op)
            fs.writeNew(temp, bytes, checksum)
            check(db.documentDao().getById(doc.id) == doc && version(doc, path) == version)
            // Only supersede a verified, unchanged generated copy. Imported originals remain untouched.
            if (file != null && link != null && link.managed && file.uri == link.uri && file.path == link.path) {
                fs.removeVerified(file.uri, link.path, link.checksum)
            }
            val final = if (temp.path != path) fs.rename(temp, path) else temp
            check(fs.input(final).sha() == checksum)
            db.withTransaction {
                dao.put(FolderLink(tree, doc.id, final.uri, final.path, link?.originalName ?: path.substringAfterLast('/'),
                    link?.origin ?: "Doxiva", true, version, checksum, "", System.currentTimeMillis(), "Synced"))
                if (file != null && file.uri in fs.files && link != null) {
                    dao.put(FolderOperation(tree, file.uri, file.path, link.checksum, doc.id, "Retired"))
                }
                dao.finish(tree, op.uri)
            }
            copied++
        }

        val current = dao.links(tree)
        val known = current.mapTo(originalHashes) { it.checksum }
        var unsupported = 0
        for (file in available.values.sortedBy { it.path }) {
            if (file.extension !in supported) { unsupported++; continue }
            val sum = hash(file)
            val saved = reviews[file.uri]
            val duplicate = !known.add(sum) || (!checkImages && saved?.kind == "Possible duplicate" && saved.checksum == sum)
            review(file, if (duplicate) "Possible duplicate" else "New", sum = sum)
        }
        for (uri in reviews.keys - pending) dao.clearReview(tree, uri)

        // Keep names, relationships, dates and categories in private Room storage and ZIP.
        // Never trust external metadata as permission to import, overwrite or delete.
        val items = JSONArray()
        for (link in current.sortedBy { it.documentId }) {
            if (link.documentId in docs && link.status == "Synced") {
                items.put(JSONObject().put("id", link.documentId).put("pathHash", link.path.digest())
                    .put("checksum", link.checksum))
            }
        }
        val manifest = JSONObject().put("version", 1).put("documents", items).toString().toByteArray()
        val sum = manifest.inputStream().sha()
        var uri = connection.manifest
        if (sum != connection.manifestHash || uri !in fs.files || fs.input(fs.files.getValue(uri)).sha() != sum) {
            val temp = fs.create(".doxiva/manifest.json", "application/json")
            fs.writeNew(temp, manifest, sum)
            val previous = fs.files[uri]
            if (previous != null && previous.path.startsWith(".doxiva/manifest") &&
                fs.input(previous).sha() == connection.manifestHash) {
                fs.removeVerified(uri, previous.path, connection.manifestHash)
            }
            uri = fs.rename(temp, ".doxiva/manifest.json").uri
        }
        return connection.copy(status = "Connected", lastSuccess = System.currentTimeMillis(),
            message = "$copied copied · $unsupported unsupported", manifest = uri, manifestHash = sum)
    }

    private fun desired(doc: DocumentEntity, paths: Map<String, String>): String {
        val prefix = doc.folderId?.let { paths.getValue(it) + "/" }.orEmpty()
        return prefix + safeName(doc.title).removeSuffix(".pdf").removeSuffix(".PDF") + ".pdf"
    }

    suspend fun disconnect(tree: String) = locked {
        val active = checkNotNull(dao.active())
        check(tree == active.tree)
        dao.put(active.copy(status = "Disconnected"))
    }

    suspend fun cleanupPreview(tree: String): List<FolderLink> = locked {
        val fs = open(tree)
        val excluded = dao.reviews(tree).first().map { it.uri }.toSet()
        dao.links(tree).filter { link ->
            val file = fs.files[link.uri]
            link.managed && link.uri !in excluded && file?.path == link.path &&
                fs.input(file).sha() == link.checksum
        }
    }

    suspend fun cleanup(tree: String, confirmed: List<FolderLink>) = locked {
        val fs = open(tree)
        val links = dao.links(tree).toSet()
        val excluded = dao.reviews(tree).first().map { it.uri }.toSet()
        check(confirmed.all { it in links && it.managed && it.uri !in excluded })
        val connection = checkNotNull(dao.connection(tree))
        dao.put(connection.copy(status = "Disconnected"))
        for (link in confirmed) {
            fs.removeVerified(link.uri, link.path, link.checksum)
            dao.put(link.copy(status = "Restore", managed = false))
        }
    }

    private suspend fun validate(item: FolderReview) {
        check(dao.active()?.tree == item.tree && item in dao.reviews(item.tree).first())
    }

    suspend fun resolve(item: FolderReview, action: String) = locked {
        validate(item)
        val link = dao.links(item.tree).firstOrNull { it.documentId == item.documentId }
        if (action == "Ignore") {
            dao.put(item.copy(ignored = true))
            return@locked
        }
        checkNotNull(link)
        when (action) {
            "Restore" -> {
                check(item.kind == "Missing")
                dao.put(link.copy(status = "Restore"))
            }
            "Local only" -> dao.put(link.copy(status = "Local only"))
            "Trash" -> {
                check(item.kind == "Missing" && item.uri !in open(item.tree).files)
                management.bulkSoftDeleteDocuments(setOf(item.documentId)).checked()
            }
            else -> error("Unknown choice")
        }
        dao.clearReview(item.tree, item.uri)
    }

    private fun snapshot(item: FolderReview, dir: File): File {
        val fs = open(item.tree)
        val file = fs.files.getValue(item.uri)
        require(file.path == item.path && file.extension in supported)
        val copy = File(dir, "input.${file.extension}")
        fs.input(file).use { input ->
            copy.outputStream().use { output ->
                val buffer = ByteArray(65536)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    require(output.channel.position() <= 128L * 1024 * 1024)
                }
            }
        }
        check(copy.inputStream().sha() == item.checksum)
        if (file.extension == "pdf") {
            android.os.ParcelFileDescriptor.open(copy, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                android.graphics.pdf.PdfRenderer(fd).use { require(it.pageCount in 1..500) }
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(copy.path, bounds)
            require(bounds.outMimeType in listOf("image/jpeg", "image/png") &&
                bounds.outWidth.toLong() * bounds.outHeight in 1..50000000L)
            checkNotNull(BitmapFactory.decodeFile(copy.path, BitmapFactory.Options().apply { inSampleSize = 4 })).recycle()
        }
        return copy
    }

    suspend fun preview(item: FolderReview) = locked {
        validate(item)
        val dir = File(context.cacheDir, "folder-preview-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val file = snapshot(item, dir)
            if (file.extension == "pdf") {
                android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    android.graphics.pdf.PdfRenderer(fd).use { pdf ->
                        pdf.openPage(0).use { page ->
                            val scale = 960f / maxOf(page.width, page.height)
                            android.graphics.Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1),
                                (page.height * scale).toInt().coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888).also {
                                it.eraseColor(android.graphics.Color.WHITE)
                                page.render(it, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                        }
                    }
                }
            } else checkNotNull(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 3 }))
        } finally {
            dir.deleteRecursively()
        }
    }

    suspend fun approve(item: FolderReview, folderId: String?, category: String?, date: Long?, replace: Boolean) = locked {
        validate(item)
        val dir = File(context.cacheDir, "folder-import-${UUID.randomUUID()}").apply { mkdirs() }
        val existing = db.documentDao().getById(item.documentId)
        val id = if (replace) checkNotNull(existing).id else UUID.randomUUID().toString()
        val staged = mutableListOf<DocumentPage>()
        var committed = false
        try {
            val copy = snapshot(item, dir)
            if (replace) {
                val doc = checkNotNull(existing)
                val link = dao.links(item.tree).first { it.documentId == doc.id }
                check(version(doc, desired(doc, paths())) == link.localVersion)
            }
            val move = replace && item.kind == "Moved"
            if (!move) {
                val pages = if (copy.extension == "pdf") importer.importPdfPages(Uri.fromFile(copy), dir).checked()
                    else listOf(copy)
                require(pages.isNotEmpty())
                for ((index, page) in pages.withIndex()) {
                    require(page.length() in 1..40000000L)
                    staged += coordinator.stagePage(id, UUID.randomUUID().toString(), index + 1,
                        page.readBytes(), page.extension).checked()
                }
                if (replace) {
                    check(item.kind == "Modified")
                    // Retain the previous version as a separate document before switching pages.
                    management.copyDocument(id).checked()
                }
            }
            val now = System.currentTimeMillis()
            withContext(NonCancellable) {
                db.withTransaction {
                    check(existing == db.documentDao().getById(item.documentId))
                    if (folderId != null) check(db.folderDao().getById(folderId) != null)
                    val original = if (replace) documents.getById(id).checked() else Document(
                        id = id, title = safeName(copyName(item)), createdAt = now, updatedAt = now,
                        storageReference = "documents/$id")
                    check(!original.isDeleted)
                    documents.save(original.copy(folderId = folderId, category = category ?: original.category,
                        documentDate = date ?: original.documentDate, updatedAt = now,
                        pageCount = if (move) original.pageCount else staged.size,
                        contentHash = if (move) original.contentHash else null)).checked()
                    if (!move) {
                        db.documentPageDao().deleteByDocument(id)
                        db.documentPageDao().upsertAll(staged.map { it.toEntity() })
                    }
                    val doc = checkNotNull(db.documentDao().getById(id))
                    val path = desired(doc, paths())
                    if (!replace && existing != null) {
                        val old = dao.links(item.tree).first { it.documentId == existing.id }
                        dao.put(old.copy(status = "Restore", uri = "", managed = false))
                    }
                    dao.put(FolderLink(item.tree, id, item.uri, item.path, item.path.substringAfterLast('/'),
                        "Approved import", false, version(doc, path), item.checksum, item.stamp, now, "Synced"))
                    dao.clearReview(item.tree, item.uri)
                }
                committed = true
            }
        } finally {
            dir.deleteRecursively()
            if (!committed) withContext(NonCancellable) { staged.forEach { coordinator.cleanupStagedPage(id, it.id) } }
        }
    }

    private fun copyName(item: FolderReview) = item.path.substringAfterLast('/').substringBeforeLast('.')

    companion object {
        private val supported = setOf("pdf", "jpg", "jpeg", "png")
    }
}
