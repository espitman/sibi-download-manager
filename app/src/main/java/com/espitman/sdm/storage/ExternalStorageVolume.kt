package com.espitman.sdm.storage

import java.io.File

/**
 * Maps ExternalStorageProvider tree document IDs to a real [android.os.storage.StorageVolume]
 * filesystem. Document IDs look like `primary:Download/SDM-QA` or `{uuid}:DCIM`.
 */
object ExternalStorageVolume {
    const val AUTHORITY = "com.android.externalstorage.documents"
    const val PRIMARY_ID = "primary"

    internal fun isRemovableTree(treeUri: String) = removableId(treeUri) != null

    internal fun removableId(treeUri: String): String? {
        val uri = runCatching { java.net.URI(treeUri) }.getOrNull() ?: return null
        if (!isExternalStorageAuthority(uri.authority)) return null
        val document = uri.path?.substringAfter("/tree/", "") ?: return null
        if (':' !in document) return null
        return volumeIdFromDocumentId(document)?.takeUnless {
            it.equals(PRIMARY_ID, ignoreCase = true) || it.equals("home", ignoreCase = true)
        }
    }

    fun isExternalStorageAuthority(authority: String?): Boolean =
        authority.equals(AUTHORITY, ignoreCase = true)

    fun volumeIdFromDocumentId(documentId: String?): String? {
        if (documentId.isNullOrBlank()) return null
        val volumeId = documentId.substringBefore(':', missingDelimiterValue = documentId).trim()
        return volumeId.takeIf { it.isNotEmpty() }
    }

    /**
     * Path under the volume root for a tree document id such as
     * `primary:Download/SDM-QA`. A volume-only id (`primary` or `primary:`)
     * maps to the empty relative path.
     */
    fun relativePathFromDocumentId(documentId: String?): String? {
        if (documentId.isNullOrBlank()) return null
        val relative = documentId
            .substringAfter(':', missingDelimiterValue = "")
            .trim()
            .trim('/')
            .replace('\\', '/')
        if (relative.split('/').any { it == ".." }) return null
        return relative
    }

    fun fileOnVolume(volumeRoot: File, documentId: String?): File? {
        val relative = relativePathFromDocumentId(documentId) ?: return null
        return if (relative.isEmpty()) volumeRoot else File(volumeRoot, relative)
    }

    fun matchesVolumeId(volumeId: String, isPrimary: Boolean, uuid: String?): Boolean {
        if (volumeId.equals(PRIMARY_ID, ignoreCase = true)) return isPrimary
        val volumeUuid = uuid?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return volumeId.equals(volumeUuid, ignoreCase = true)
    }

    fun filesystemRoot(
        isPrimary: Boolean,
        uuid: String?,
        directoryFromVolume: File?,
        primaryExternalDirectory: File,
        exists: (File) -> Boolean = File::exists,
        removableCandidates: (String) -> List<File> = defaultRemovableCandidates,
    ): File? {
        directoryFromVolume?.takeIf(exists)?.let { return it }
        if (isPrimary) {
            return primaryExternalDirectory.takeIf(exists)
        }
        val volumeUuid = uuid?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return removableCandidates(volumeUuid).firstOrNull(exists)
    }

    val defaultRemovableCandidates: (String) -> List<File> = { id ->
        listOf(File("/storage/$id"), File("/mnt/media_rw/$id"))
    }
}
