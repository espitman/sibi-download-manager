package com.espitman.sdm.storage

import android.content.ContentResolver
import android.provider.DocumentsContract
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.SecureRandom

class DocumentsContractTreeAccess(
    private val contentResolver: ContentResolver,
    private val verifyCopies: () -> Boolean = { false },
) : UserTreeAccess {
    override fun inspect(treeUri: String): UserTreeInspection = inspectDirectory(treeUri, null)

    override fun inspectDirectory(treeUri: String, parentDocumentUri: String?): UserTreeInspection {
        val valid = StorageAccessPolicy.validateTreeUri(treeUri) as? TreeUriValidation.Valid
            ?: return UserTreeInspection(UserTreeState.Missing)
        val tree = android.net.Uri.parse(valid.uriString)
        val documentUri = try {
            directoryUri(tree, parentDocumentUri)
        } catch (_: RuntimeException) {
            return UserTreeInspection(UserTreeState.Missing)
        }
        val displayName = try {
            queryDisplayName(documentUri)
        } catch (denied: SecurityException) {
            return UserTreeInspection(UserTreeState.PermissionRevoked)
        } catch (_: FileNotFoundException) {
            return UserTreeInspection(UserTreeState.Missing)
        } catch (_: IllegalArgumentException) {
            return UserTreeInspection(UserTreeState.Missing)
        } catch (_: UnsupportedOperationException) {
            return UserTreeInspection(UserTreeState.ProviderUnavailable)
        } catch (_: IllegalStateException) {
            return UserTreeInspection(UserTreeState.ProviderUnavailable)
        } catch (_: Exception) {
            return UserTreeInspection(UserTreeState.ProviderUnavailable)
        }

        val children = try {
            queryChildNames(documentUri)
        } catch (_: SecurityException) {
            return UserTreeInspection(UserTreeState.PermissionRevoked, displayName)
        } catch (_: Exception) {
            emptySet()
        }

        return if (canCreateAndDeleteProbe(documentUri)) {
            UserTreeInspection(UserTreeState.Writable, displayName, children)
        } else {
            UserTreeInspection(UserTreeState.NotWritable, displayName, children)
        }
    }

    override fun createFile(treeUri: String, mimeType: String, displayName: String): CreatedTreeDocument =
        createFileInDirectory(treeUri, null, mimeType, displayName)

    override fun createFileInDirectory(treeUri: String, parentDocumentUri: String?, mimeType: String, displayName: String): CreatedTreeDocument {
        val valid = StorageAccessPolicy.validateTreeUri(treeUri) as? TreeUriValidation.Valid
            ?: throw IOException("Folder access requires a content tree URI")
        val tree = android.net.Uri.parse(valid.uriString)
        val parent = directoryUri(tree, parentDocumentUri)
        val created = try {
            DocumentsContract.createDocument(
                contentResolver,
                parent,
                mimeType.ifBlank { "application/octet-stream" },
                displayName,
            )
        } catch (denied: SecurityException) {
            throw IOException("Folder access was revoked", denied)
        } catch (error: RuntimeException) {
            throw IOException("Could not create $displayName in the selected folder", error)
        } ?: throw IOException("Could not create $displayName in the selected folder")
        return CreatedTreeDocument(created.toString(), displayName)
    }

    override fun writeFrom(documentUri: String, source: File) = writeWithProgress(documentUri, source) {}

    override fun writeWithProgress(documentUri: String, source: File, report: (Int) -> Unit) {
        val uri = android.net.Uri.parse(documentUri)
        try {
            contentResolver.openOutputStream(uri, "w")?.use { output ->
                source.inputStream().use { input -> copyReportingProgress(input, output, source.length(), report) }
            } ?: throw IOException("Could not write to the selected folder")
        } catch (denied: SecurityException) {
            throw IOException("Folder access was revoked", denied)
        } catch (error: FileNotFoundException) {
            throw IOException("Selected folder was deleted", error)
        }
    }

    override fun supportsStaging(tree: String) =
        ExternalStorageVolume.isExternalStorageAuthority(android.net.Uri.parse(tree).authority)

    override fun publishStaged(uri: String, name: String): CreatedTreeDocument {
        val renamed = DocumentsContract.renameDocument(contentResolver, android.net.Uri.parse(uri), name)
            ?: throw IOException("Could not publish verified file")
        return CreatedTreeDocument(renamed.toString(), queryDisplayName(renamed) ?: name)
    }

    override fun resumeCopy(uri: String, source: File, report: (Int) -> Unit) =
        resumeDocument(contentResolver, uri, source, report)

    override fun verifyDocument(documentUri: String, source: File, interrupted: Boolean): Boolean {
        val uri = android.net.Uri.parse(documentUri)
        val compareHash = verifyCopies()
        val length = contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        if (length != null && length >= 0) {
            if (source.length() != length) return false
            if (!interrupted && !compareHash) return true
        }
        // A crash before close may leave a preallocated file of the right size.
        return contentResolver.openInputStream(uri)?.use { remote ->
            source.inputStream().use { local ->
                if (compareHash) matchingSha256(local, remote) else identicalStreams(local, remote)
            }
        } ?: false
    }

    override fun deleteDocument(documentUri: String): Boolean {
        return try {
            DocumentsContract.deleteDocument(contentResolver, android.net.Uri.parse(documentUri))
        } catch (_: Exception) {
            false
        }
    }

    internal fun childNames(tree: String, parent: String?): Set<String> =
        queryChildNames(directoryUri(android.net.Uri.parse(tree), parent))

    private fun directoryUri(tree: android.net.Uri, parentDocumentUri: String?): android.net.Uri {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        if (parentDocumentUri == null) return DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val parent = android.net.Uri.parse(parentDocumentUri)
        require(parent.scheme == "content" && parent.authority == tree.authority &&
            DocumentsContract.getTreeDocumentId(parent) == rootId) { "Directory does not belong to the granted tree" }
        // Rebuild the URI with the original tree: the provider enforces subtree access.
        return DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
    }

    private fun queryDisplayName(documentUri: android.net.Uri): String? {
        contentResolver.query(
            documentUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null,
        ).use { cursor ->
            if (cursor == null) throw IllegalStateException("Tree document query returned null")
            if (!cursor.moveToFirst()) throw FileNotFoundException(documentUri.toString())
            return cursor.getString(0)
        }
    }

    private fun queryChildNames(tree: android.net.Uri): Set<String> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            tree,
            DocumentsContract.getDocumentId(tree),
        )
        contentResolver.query(
            childrenUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null,
        ).use { cursor ->
            if (cursor == null) return emptySet()
            val names = LinkedHashSet<String>()
            val index = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            if (index < 0) return emptySet()
            while (cursor.moveToNext()) {
                cursor.getString(index)?.takeIf { it.isNotBlank() }?.let(names::add)
            }
            return names
        }
    }

    private fun canCreateAndDeleteProbe(parent: android.net.Uri): Boolean {
        val probeName = ".sdm-write-probe-${PROBE_RANDOM.nextInt(Int.MAX_VALUE)}"
        val created = try {
            DocumentsContract.createDocument(
                contentResolver,
                parent,
                "application/octet-stream",
                probeName,
            )
        } catch (_: SecurityException) {
            return false
        } catch (_: Exception) {
            return false
        } ?: return false
        try {
            DocumentsContract.deleteDocument(contentResolver, created)
        } catch (_: Exception) {
            // Probe leftover is harmless; create succeeding is enough to treat as writable.
        }
        return true
    }

    companion object {
        private val PROBE_RANDOM = SecureRandom()
    }
}

internal fun identicalStreams(source: java.io.InputStream, destination: java.io.InputStream): Boolean {
    val input = java.io.DataInputStream(destination)
    val left = ByteArray(128 * 1024)
    val right = ByteArray(left.size)
    while (true) {
        val n = source.read(left)
        if (n < 0) return input.read() == -1
        try {
            input.readFully(right, 0, n)
        } catch (_: java.io.EOFException) {
            return false
        }
        for (i in 0 until n) if (left[i] != right[i]) return false
    }
}

internal fun matchingSha256(local: java.io.InputStream, remote: java.io.InputStream): Boolean {
    val buffer = ByteArray(256 * 1024)
    fun fingerprint(input: java.io.InputStream): Pair<Long, ByteArray> {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        var count = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return count to digest.digest()
            digest.update(buffer, 0, n)
            count += n
        }
    }
    val expected = fingerprint(local)
    val actual = fingerprint(remote)
    return expected.first == actual.first && expected.second.contentEquals(actual.second)
}
