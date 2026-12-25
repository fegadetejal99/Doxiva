package com.doxiva.core.storage

import android.content.Context
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.common.DefaultDispatcherProvider
import com.doxiva.core.common.DispatcherProvider
import com.doxiva.core.model.StorageProvider
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Local device [StorageAdapter] backed by app-private scoped storage.
 * All writes are atomic via temporary files and all references are sandboxed inside [rootDir].
 */
class LocalStorageAdapter(
    private val rootDir: File,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider(),
    private val minFreeSpaceBytes: Long = DEFAULT_MIN_FREE_SPACE_BYTES
) : StorageAdapter {

    constructor(
        context: Context,
        dispatchers: DispatcherProvider = DefaultDispatcherProvider()
    ) : this(
        rootDir = File(context.filesDir, DEFAULT_ROOT_FOLDER_NAME),
        dispatchers = dispatchers
    )

    override val provider: StorageProvider = StorageProvider.LOCAL

    init {
        if (!rootDir.exists()) {
            rootDir.mkdirs()
        }
    }

    override suspend fun save(
        reference: String,
        input: InputStream,
        overwrite: Boolean
    ): AppResult<StoredObjectInfo> = withContext(dispatchers.io) {
        val target = resolveSafeFile(reference)
            ?: return@withContext AppResult.Error(AppError.Validation("Invalid storage reference: $reference"))

        if (target.exists() && !overwrite) {
            return@withContext AppResult.Error(
                AppError.Validation("File already exists at $reference and overwrite is disabled")
            )
        }

        ensureSufficientSpace()?.let { return@withContext AppResult.Error(it) }

        writeStreamAtomically(target, input).fold(
            onSuccess = {
                AppResult.Success(target.toStoredObjectInfo(normalizeReference(reference)))
            },
            onFailure = { throwable ->
                AppResult.Error(AppError.Storage("Failed to save file at $reference", throwable))
            }
        )
    }

    override suspend fun read(reference: String): AppResult<ByteArray> = withContext(dispatchers.io) {
        val target = resolveSafeFile(reference)
            ?: return@withContext AppResult.Error(AppError.Validation("Invalid storage reference: $reference"))

        if (!target.exists()) {
            return@withContext AppResult.Error(AppError.NotFound("File not found: $reference"))
        }
        if (target.isDirectory) {
            return@withContext AppResult.Error(AppError.Validation("Reference is a directory: $reference"))
        }

        runCatching { target.readBytes() }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(AppError.Storage("Failed to read file: $reference", it)) }
        )
    }

    override suspend fun update(
        reference: String,
        input: InputStream
    ): AppResult<StoredObjectInfo> = withContext(dispatchers.io) {
        val target = resolveSafeFile(reference)
            ?: return@withContext AppResult.Error(AppError.Validation("Invalid storage reference: $reference"))

        if (!target.exists()) {
            return@withContext AppResult.Error(AppError.NotFound("Cannot update missing file: $reference"))
        }
        if (target.isDirectory) {
            return@withContext AppResult.Error(AppError.Validation("Cannot update directory: $reference"))
        }

        ensureSufficientSpace()?.let { return@withContext AppResult.Error(it) }

        writeStreamAtomically(target, input).fold(
            onSuccess = {
                AppResult.Success(target.toStoredObjectInfo(normalizeReference(reference)))
            },
            onFailure = { throwable ->
                AppResult.Error(AppError.Storage("Failed to update file at $reference", throwable))
            }
        )
    }

    override suspend fun delete(reference: String): AppResult<Unit> = withContext(dispatchers.io) {
        val normalized = normalizeReference(reference)
        if (normalized.isEmpty()) {
            return@withContext AppResult.Error(AppError.Validation("Cannot delete storage root"))
        }

        val target = resolveSafeFile(normalized)
            ?: return@withContext AppResult.Error(AppError.Validation("Invalid storage reference: $reference"))

        if (!target.exists()) {
            return@withContext AppResult.Error(AppError.NotFound("File not found: $reference"))
        }

        val deleted = if (target.isDirectory) target.deleteRecursively() else target.delete()
        if (deleted) {
            AppResult.Success(Unit)
        } else {
            AppResult.Error(AppError.Storage("Failed to delete $reference"))
        }
    }

    override suspend fun exists(reference: String): AppResult<Boolean> = withContext(dispatchers.io) {
        val target = resolveSafeFile(reference)
            ?: return@withContext AppResult.Error(AppError.Validation("Invalid storage reference: $reference"))
        AppResult.Success(target.exists())
    }

    override suspend fun list(directoryReference: String): AppResult<List<StoredObjectInfo>> =
        withContext(dispatchers.io) {
            val normalizedDir = normalizeReference(directoryReference)
            val dir = if (normalizedDir.isEmpty()) {
                rootDir
            } else {
                resolveSafeFile(normalizedDir)
                    ?: return@withContext AppResult.Error(
                        AppError.Validation("Invalid directory reference: $directoryReference")
                    )
            }

            if (!dir.exists()) {
                return@withContext AppResult.Error(AppError.NotFound("Directory not found: $directoryReference"))
            }
            if (!dir.isDirectory) {
                return@withContext AppResult.Error(AppError.Validation("Not a directory: $directoryReference"))
            }

            val children = dir.listFiles()
                ?.filter { !it.name.endsWith(TEMP_SUFFIX) && !it.name.contains(TEMP_MARKER) }
                ?.sortedBy { it.name }
                ?.map { child ->
                    val childRef = if (normalizedDir.isEmpty()) child.name else "$normalizedDir/${child.name}"
                    child.toStoredObjectInfo(childRef)
                }
                ?: emptyList()

            AppResult.Success(children)
        }

    override suspend fun createFolder(folderReference: String): AppResult<StoredObjectInfo> =
        withContext(dispatchers.io) {
            val normalized = normalizeReference(folderReference)
            if (normalized.isEmpty()) {
                return@withContext AppResult.Error(AppError.Validation("Folder reference cannot be empty"))
            }
            val dir = resolveSafeFile(normalized)
                ?: return@withContext AppResult.Error(AppError.Validation("Invalid folder reference: $folderReference"))

            if (dir.exists() && !dir.isDirectory) {
                return@withContext AppResult.Error(
                    AppError.Validation("A file already exists at $folderReference")
                )
            }

            if (!dir.exists() && !dir.mkdirs()) {
                return@withContext AppResult.Error(AppError.Storage("Failed to create folder: $folderReference"))
            }

            AppResult.Success(dir.toStoredObjectInfo(normalized))
        }

    override suspend fun move(
        sourceReference: String,
        destinationReference: String,
        overwrite: Boolean
    ): AppResult<StoredObjectInfo> = withContext(dispatchers.io) {
        val source = resolveSafeFile(sourceReference)
            ?: return@withContext AppResult.Error(AppError.Validation("Invalid source reference: $sourceReference"))
        val dest = resolveSafeFile(destinationReference)
            ?: return@withContext AppResult.Error(AppError.Validation("Invalid destination reference: $destinationReference"))

        if (!source.exists()) {
            return@withContext AppResult.Error(AppError.NotFound("Source not found: $sourceReference"))
        }
        if (dest.exists() && !overwrite) {
            return@withContext AppResult.Error(
                AppError.Validation("Destination already exists: $destinationReference")
            )
        }

        runCatching {
            dest.parentFile?.mkdirs()
            val options = if (overwrite) {
                arrayOf(StandardCopyOption.REPLACE_EXISTING)
            } else {
                emptyArray()
            }
            Files.move(source.toPath(), dest.toPath(), *options)
            dest.toStoredObjectInfo(normalizeReference(destinationReference))
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(AppError.Storage("Failed to move $sourceReference to $destinationReference", it)) }
        )
    }

    override suspend fun copy(
        sourceReference: String,
        destinationReference: String,
        overwrite: Boolean
    ): AppResult<StoredObjectInfo> = withContext(dispatchers.io) {
        val source = resolveSafeFile(sourceReference)
            ?: return@withContext AppResult.Error(AppError.Validation("Invalid source reference: $sourceReference"))
        val dest = resolveSafeFile(destinationReference)
            ?: return@withContext AppResult.Error(AppError.Validation("Invalid destination reference: $destinationReference"))

        if (!source.exists()) {
            return@withContext AppResult.Error(AppError.NotFound("Source not found: $sourceReference"))
        }
        if (source.isDirectory) {
            return@withContext AppResult.Error(AppError.Validation("Directory copy is not supported: $sourceReference"))
        }
        if (dest.exists() && !overwrite) {
            return@withContext AppResult.Error(
                AppError.Validation("Destination already exists: $destinationReference")
            )
        }

        ensureSufficientSpace(extraBytes = source.length())?.let { return@withContext AppResult.Error(it) }

        source.inputStream().use { input ->
            writeStreamAtomically(dest, input).fold(
                onSuccess = {
                    AppResult.Success(dest.toStoredObjectInfo(normalizeReference(destinationReference)))
                },
                onFailure = {
                    AppResult.Error(AppError.Storage("Failed to copy $sourceReference to $destinationReference", it))
                }
            )
        }
    }

    override suspend fun getInfo(reference: String): AppResult<StoredObjectInfo> = withContext(dispatchers.io) {
        val target = resolveSafeFile(reference)
            ?: return@withContext AppResult.Error(AppError.Validation("Invalid storage reference: $reference"))

        if (!target.exists()) {
            return@withContext AppResult.Error(AppError.NotFound("File not found: $reference"))
        }

        AppResult.Success(target.toStoredObjectInfo(normalizeReference(reference)))
    }

    override suspend fun getUsage(): AppResult<StorageUsage> = withContext(dispatchers.io) {
        runCatching {
            val used = rootDir.walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length() }
            val available = rootDir.usableSpace
            StorageUsage(usedBytes = used, availableBytes = available)
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(AppError.Storage("Failed to calculate storage usage", it)) }
        )
    }

    /**
     * Returns a collision-free reference by appending `_1`, `_2`, ... if [desiredReference] already exists.
     */
    suspend fun resolveUniqueReference(desiredReference: String): AppResult<String> =
        withContext(dispatchers.io) {
            val normalized = normalizeReference(desiredReference)
            if (normalized.isEmpty()) {
                return@withContext AppResult.Error(AppError.Validation("Reference cannot be empty"))
            }
            val initial = resolveSafeFile(normalized)
                ?: return@withContext AppResult.Error(AppError.Validation("Invalid storage reference: $desiredReference"))
            if (!initial.exists()) {
                return@withContext AppResult.Success(normalized)
            }

            val lastSlash = normalized.lastIndexOf('/')
            val dirPart = if (lastSlash >= 0) normalized.substring(0, lastSlash + 1) else ""
            val fileName = if (lastSlash >= 0) normalized.substring(lastSlash + 1) else normalized
            val dotIndex = fileName.lastIndexOf('.')
            val baseName = if (dotIndex > 0) fileName.substring(0, dotIndex) else fileName
            val extension = if (dotIndex > 0) fileName.substring(dotIndex) else ""

            var counter = 1
            while (counter < 10_000) {
                val candidate = "$dirPart${baseName}_$counter$extension"
                val candidateFile = resolveSafeFile(candidate)
                    ?: return@withContext AppResult.Error(AppError.Validation("Invalid candidate reference"))
                if (!candidateFile.exists()) {
                    return@withContext AppResult.Success(candidate)
                }
                counter++
            }
            AppResult.Error(AppError.Storage("Unable to resolve unique filename for $desiredReference"))
        }

    private fun ensureSufficientSpace(extraBytes: Long = 0L): AppError.Storage? {
        val usable = rootDir.usableSpace
        // Some virtualized test filesystems report 0 usableSpace; only enforce when positive.
        if (usable > 0L && usable < minFreeSpaceBytes + extraBytes) {
            return AppError.Storage(
                "Insufficient local storage space (available: $usable bytes)"
            )
        }
        return null
    }

    private fun writeStreamAtomically(target: File, input: InputStream): Result<Unit> {
        val parent = target.parentFile ?: rootDir
        if (!parent.exists() && !parent.mkdirs()) {
            return Result.failure(IOException("Failed to create parent directory: ${parent.path}"))
        }

        val tempFile = File(parent, "${target.name}$TEMP_MARKER${UUID.randomUUID()}$TEMP_SUFFIX")
        return try {
            FileOutputStream(tempFile).use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val bytesRead = input.read(buffer)
                    if (bytesRead < 0) break
                    output.write(buffer, 0, bytesRead)
                }
                output.fd.sync()
            }
            Files.move(
                tempFile.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    private fun resolveSafeFile(reference: String): File? {
        val normalized = normalizeReference(reference)
        if (normalized.isEmpty()) return null
        val rootCanonical = rootDir.canonicalFile
        val candidate = File(rootCanonical, normalized).canonicalFile
        val rootPrefix = rootCanonical.path.trimEnd(File.separatorChar) + File.separatorChar
        return if (candidate.path.startsWith(rootPrefix)) candidate else null
    }

    private fun normalizeReference(reference: String): String =
        reference.trim().replace('\\', '/').trim('/')

    private fun File.toStoredObjectInfo(reference: String): StoredObjectInfo = StoredObjectInfo(
        reference = reference,
        provider = StorageProvider.LOCAL,
        sizeBytes = if (isFile) length() else 0L,
        modifiedAt = lastModified(),
        isDirectory = isDirectory
    )

    companion object {
        private const val DEFAULT_ROOT_FOLDER_NAME = "doxiva_storage"
        private const val DEFAULT_MIN_FREE_SPACE_BYTES = 1024L * 1024L // 1 MB safety floor
        private const val TEMP_MARKER = ".doxiva_tmp_"
        private const val TEMP_SUFFIX = ".part"
    }
}
