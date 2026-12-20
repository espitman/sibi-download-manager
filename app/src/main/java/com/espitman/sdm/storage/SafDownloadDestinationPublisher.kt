package com.espitman.sdm.storage

import com.espitman.sdm.domain.Download
import com.espitman.sdm.network.DownloadFilenameResolver
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class PublishedDownloadDestination(
    val destinationPath: String,
    val destinationTreeUri: String?,
    val destinationDisplayLabel: String?,
    val fileName: String,
)

fun interface DownloadDestinationPublisher {
    fun afterLocalFinalize(download: Download, localFile: File): PublishedDownloadDestination

    object KeepLocal : DownloadDestinationPublisher {
        override fun afterLocalFinalize(
            download: Download,
            localFile: File,
        ) = PublishedDownloadDestination(
            destinationPath = download.destinationPath ?: localFile.absolutePath,
            destinationTreeUri = download.destinationTreeUri,
            destinationDisplayLabel = download.destinationDisplayLabel,
            fileName = download.fileName,
        )
    }
}

class SafDownloadDestinationPublisher(
    private val trees: UserTreeAccess,
    private val coordinator: SaveLocationCoordinator,
    private val appSpecificDirectory: () -> File,
) : DownloadDestinationPublisher {
    override fun afterLocalFinalize(
        download: Download,
        localFile: File,
    ): PublishedDownloadDestination {
        val treeUri = download.destinationTreeUri
        if (treeUri.isNullOrBlank()) {
            return DownloadDestinationPublisher.KeepLocal.afterLocalFinalize(download, localFile)
        }
        val inspection = trees.inspectDirectory(treeUri, download.destinationParentDocumentUri)
        if (inspection.state != UserTreeState.Writable) {
            if (download.destinationParentDocumentUri != null) throw IOException("Selected destination folder is unavailable. Restore access on your phone")
            return fallbackToAppPrivate(localFile, treeUri)
        }
        return try {
            val uniqueName = uniqueTreeName(download.fileName, inspection.childDisplayNames)
            val created = trees.createFileInDirectory(
                treeUri = treeUri,
                parentDocumentUri = download.destinationParentDocumentUri,
                mimeType = download.mimeType ?: "application/octet-stream",
                displayName = uniqueName,
            )
            try {
                CopyProgress.track(download.id) { report ->
                    trees.writeWithProgress(created.documentUri, localFile, report)
                }
            } catch (error: IOException) {
                trees.deleteDocument(created.documentUri)
                throw error
            }
            if (!localFile.delete() && localFile.exists()) {
                localFile.deleteOnExit()
            }
            PublishedDownloadDestination(
                destinationPath = created.documentUri,
                destinationTreeUri = treeUri,
                destinationDisplayLabel = download.destinationDisplayLabel
                    ?: SaveLocationLabels.fromTree(treeUri, inspection.displayName),
                fileName = uniqueName,
            )
        } catch (error: IOException) {
            if (download.destinationParentDocumentUri != null) throw error
            fallbackToAppPrivate(localFile, treeUri)
        }
    }

    private fun fallbackToAppPrivate(
        localFile: File,
        failedTreeUri: String,
    ): PublishedDownloadDestination {
        if (ExternalStorageVolume.isRemovableTree(failedTreeUri)) throw IOException("Waiting for USB")
        val current = coordinator.current().treeUri
        if (current.isNullOrBlank() || current == failedTreeUri) {
            coordinator.validatePersisted()
        }
        val promoted = promoteToAppSpecific(localFile)
        return PublishedDownloadDestination(
            destinationPath = promoted.absolutePath,
            destinationTreeUri = null,
            destinationDisplayLabel = null,
            fileName = promoted.name,
        )
    }

    private fun promoteToAppSpecific(localFile: File): File {
        val appDir = appSpecificDirectory()
        if (!appDir.exists()) appDir.mkdirs()
        val parent = localFile.parentFile
        if (parent != null && parent.canonicalFile == appDir.canonicalFile) {
            return localFile
        }
        val occupied = appDir.list()?.toSet().orEmpty()
        val uniqueName = uniqueOccupiedName(localFile.name, occupied)
        val target = File(appDir, uniqueName)
        if (target.exists()) {
            throw IOException("Destination already exists: ${target.path}")
        }
        try {
            Files.move(localFile.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(localFile.toPath(), target.toPath())
        }
        return target
    }

    internal fun removableDestinationUnavailable(download: Download): Boolean {
        val tree = download.destinationTreeUri ?: return false
        if (!ExternalStorageVolume.isRemovableTree(tree)) return false
        return try {
            when (trees.inspectDirectory(tree, download.destinationParentDocumentUri).state) {
                UserTreeState.Missing, UserTreeState.ProviderUnavailable -> true
                else -> false
            }
        } catch (_: IOException) {
            true
        }
    }

    internal fun reserveDocument(download: Download): CreatedTreeDocument {
        val tree = requireNotNull(download.destinationTreeUri)
        val inspection = trees.inspectDirectory(tree, download.destinationParentDocumentUri)
        if (inspection.state != UserTreeState.Writable) throw IOException("Selected destination is unavailable")
        val stage = trees.supportsStaging(tree)
        val name = if (stage) "sdm-${java.util.UUID.randomUUID()}.part"
            else uniqueTreeName(download.fileName, inspection.childDisplayNames)
        return trees.createFileInDirectory(tree, download.destinationParentDocumentUri,
            if (stage) "application/octet-stream" else download.mimeType ?: "application/octet-stream", name)
    }

    internal fun isStaged(record: Download, name: String) =
        trees.supportsStaging(requireNotNull(record.destinationTreeUri)) &&
            name.matches(Regex("sdm-[a-f0-9-]{36}[.]part"))

    internal fun publishStaged(record: Download, uri: String): CreatedTreeDocument {
        val tree = requireNotNull(record.destinationTreeUri)
        val directory = trees.inspectDirectory(tree, record.destinationParentDocumentUri)
        if (directory.state != UserTreeState.Writable) throw IOException("Destination unavailable")
        return trees.publishStaged(uri, uniqueTreeName(record.fileName, directory.childDisplayNames))
    }

    internal fun copyDocument(id: String, uri: String, local: File) =
        CopyProgress.track(id) { report -> trees.writeWithProgress(uri, local, report) }

    internal fun resumeCopy(id: String, uri: String, local: File): Boolean {
        var resumed = false
        CopyProgress.track(id) { report -> resumed = trees.resumeCopy(uri, local, report) }
        return resumed
    }

    internal fun verifyDocument(uri: String, local: File, interrupted: Boolean) =
        trees.verifyDocument(uri, local, interrupted)

    private fun uniqueTreeName(fileName: String, occupied: Set<String>): String {
        if (fileName !in occupied) return fileName
        return uniqueOccupiedName(fileName, occupied)
    }

    private fun uniqueOccupiedName(fileName: String, occupied: Set<String>): String {
        val names = occupied.toMutableSet()
        return DownloadFilenameResolver.resolveReservation(fileName) { candidate ->
            if (candidate in names) {
                false
            } else {
                names.add(candidate)
                true
            }
        }
    }
}
