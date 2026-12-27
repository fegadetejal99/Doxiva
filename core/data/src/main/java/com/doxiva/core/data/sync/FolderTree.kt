package com.doxiva.core.data.sync

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract as DC
import android.provider.DocumentsContract.Document as D
import java.io.InputStream
import java.security.MessageDigest

internal fun InputStream.sha(): String = use { stream ->
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val n = stream.read(buffer)
        if (n < 0) break
        hash.update(buffer, 0, n)
    }
    android.util.Base64.encodeToString(hash.digest(), android.util.Base64.NO_WRAP)
}

internal fun String.digest() = byteInputStream().sha()

internal data class TreeFile(val uri: String, val path: String, val size: Long, val modified: Long) {
    val stamp get() = if (modified > 0 && size > 0) "$modified/$size" else ""
    val extension get() = path.substringAfterLast('.', "").lowercase()
}

internal fun safeName(raw: String) = raw.map {
    if (it.isISOControl() || it in "/\\:*?\"<>|" || it in '\u202a'..'\u202e') '_' else it
}.joinToString("").trim(' ', '.').take(65).ifBlank { "Untitled" }

/** Only URIs returned by the current tree query or create call may be modified. */
internal class FolderTree(private val resolver: ContentResolver, tree: String) {
    private val root = Uri.parse(tree)
    private val dirs = mutableMapOf("" to DC.buildDocumentUriUsingTree(root, DC.getTreeDocumentId(root)))
    val files = linkedMapOf<String, TreeFile>()
    private val names = mutableSetOf<String>()
    private val visited = mutableSetOf<String>()

    fun scan() {
        val flags = resolver.persistedUriPermissions.firstOrNull { it.uri == root }
        if (flags == null || !flags.isReadPermission || !flags.isWritePermission) throw SecurityException()
        walk("")
    }

    private fun walk(parent: String) {
        val id = DC.getDocumentId(dirs.getValue(parent))
        check(visited.add(id) && parent.count { it == '/' } < 64)
        val children = mutableListOf<String>()
        val query = DC.buildChildDocumentsUriUsingTree(root, id)
        val columns = arrayOf(D.COLUMN_DOCUMENT_ID, D.COLUMN_DISPLAY_NAME, D.COLUMN_MIME_TYPE,
            D.COLUMN_SIZE, D.COLUMN_LAST_MODIFIED)
        checkNotNull(resolver.query(query, columns, null, null, null)).use { rows ->
            check(!rows.extras.getBoolean(DC.EXTRA_LOADING) && !rows.extras.containsKey(DC.EXTRA_ERROR))
            while (rows.moveToNext()) {
                val uri = DC.buildDocumentUriUsingTree(root, rows.getString(0))
                val name = rows.getString(1) ?: continue
                if (name == "." || name == ".." || '/' in name || '\\' in name || name.any(Char::isISOControl)) continue
                val path = if (parent.isEmpty()) name else "$parent/$name"
                names += path.lowercase()
                if (rows.getString(2) == D.MIME_TYPE_DIR) {
                    check(dirs.put(path, uri) == null)
                    children += path
                } else {
                    files[uri.toString()] = TreeFile(uri.toString(), path, rows.getLong(3), rows.getLong(4))
                }
            }
        }
        children.forEach(::walk)
    }

    fun directory(path: String): Uri = dirs[path] ?: run {
        val parent = directory(path.substringBeforeLast('/', ""))
        check(path.lowercase() !in names)
        val uri = checkNotNull(DC.createDocument(resolver, parent, D.MIME_TYPE_DIR, path.substringAfterLast('/')))
        dirs[path] = uri
        names += path.lowercase()
        uri
    }

    fun input(file: TreeFile) = checkNotNull(resolver.openInputStream(Uri.parse(file.uri)))

    fun create(path: String, mime: String): TreeFile {
        val parent = directory(path.substringBeforeLast('/', ""))
        var candidate = path
        var number = 2
        while (candidate.lowercase() in names) {
            candidate = path.substringBeforeLast('.') + " (${number++})." + path.substringAfterLast('.')
        }
        val uri = checkNotNull(DC.createDocument(resolver, parent, mime, candidate.substringAfterLast('/')))
        check(uri.toString() !in files)
        names += candidate.lowercase()
        return TreeFile(uri.toString(), candidate, 0, 0).also { files[it.uri] = it }
    }

    fun writeNew(file: TreeFile, bytes: ByteArray, checksum: String) {
        checkNotNull(resolver.openOutputStream(Uri.parse(file.uri), "w")).use { it.write(bytes) }
        check(input(file).sha() == checksum)
    }

    fun removeVerified(uri: String, path: String, checksum: String) {
        val file = files.getValue(uri)
        check(file.path == path && input(file).sha() == checksum)
        check(DC.deleteDocument(resolver, Uri.parse(uri)))
        files.remove(uri)
        names.remove(path.lowercase())
    }

    fun rename(file: TreeFile, path: String): TreeFile {
        if (path.lowercase() in names || file.path == path) return file
        val uri = runCatching { DC.renameDocument(resolver, Uri.parse(file.uri), path.substringAfterLast('/')) }
            .getOrNull() ?: return file
        files.remove(file.uri)
        names.remove(file.path.lowercase())
        names += path.lowercase()
        return file.copy(uri = uri.toString(), path = path).also { files[it.uri] = it }
    }
}
