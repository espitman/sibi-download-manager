package com.espitman.sdm.storage

import java.net.URI
import java.net.URLDecoder

object SaveLocationLabels {
    const val DEFAULT = "App / Downloads"
    const val SELECTED_FOLDER_FALLBACK = "Selected folder"

    fun defaultFolderLabel(treeUri: String, label: String?): String {
        val uri = runCatching { URI(treeUri) }.getOrNull()
        if (uri?.authority == ExternalStorageVolume.AUTHORITY && uri.path?.startsWith("/tree/primary:") == true) {
            val path = uri.path.substringAfter("/tree/primary:").trim('/')
            if ('/' in path) return "/$path"
        }
        return fromTree(treeUri, label)
    }

    fun fromTree(treeUri: String, queriedDisplayName: String?): String {
        val queried = queriedDisplayName?.trim()?.takeIf { it.isNotEmpty() && it != "/" }
        if (queried != null) return queried
        val valid = StorageAccessPolicy.validateTreeUri(treeUri) as? TreeUriValidation.Valid
            ?: return SELECTED_FOLDER_FALLBACK
        val rawPath = try {
            URI(valid.uriString).rawPath
        } catch (_: Exception) {
            return SELECTED_FOLDER_FALLBACK
        } ?: return SELECTED_FOLDER_FALLBACK
        val treeId = rawPath.split('/').filter { it.isNotEmpty() }.getOrNull(1)
            ?: return SELECTED_FOLDER_FALLBACK
        val decoded = try {
            URLDecoder.decode(treeId, Charsets.UTF_8.name())
        } catch (_: Exception) {
            treeId
        }
        val relative = decoded.substringAfter(':', missingDelimiterValue = decoded)
            .trim('/')
            .replace('\\', '/')
        return if (relative.isBlank()) SELECTED_FOLDER_FALLBACK else "/$relative"
    }
}
