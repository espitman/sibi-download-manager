package com.espitman.sdm.storage

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.PublicationPhase
import com.espitman.sdm.domain.PublicationPhase.*

internal data class UsbVolume(val uuid: String?, val primary: Boolean, val state: String)

internal class UsbDestination(
    private val volumes: () -> List<UsbVolume>,
    private val granted: (String) -> Boolean,
    private val available: (String) -> Long?,
    private val inspect: (String, String?) -> UserTreeState,
) {
    // Match the exact SAF volume before querying a provider or probing write access.
    fun issue(record: Download): PublicationPhase? {
        val tree = record.destinationTreeUri ?: return null
        val id = ExternalStorageVolume.removableId(tree) ?: return null
        val step = record.publication ?: return null
        val volume = volumes().singleOrNull { ExternalStorageVolume.matchesVolumeId(id, it.primary, it.uuid) }
        when (volume?.state) {
            Environment.MEDIA_MOUNTED_READ_ONLY -> return USB_READ_ONLY
            Environment.MEDIA_MOUNTED -> Unit
            else -> return WAITING_USB
        }
        if (!granted(tree)) return USB_ACCESS
        // An existing document is verified, not copied again. Its space is already allocated.
        if (step.document == null && (available(tree) ?: Long.MAX_VALUE) < step.bytes) return USB_SPACE
        return when (inspect(tree, record.destinationParentDocumentUri)) {
            UserTreeState.Writable -> null
            UserTreeState.PermissionRevoked -> USB_ACCESS
            UserTreeState.NotWritable -> USB_READ_ONLY
            UserTreeState.Missing -> USB_FOLDER
            UserTreeState.ProviderUnavailable -> WAITING_USB
        }
    }

    companion object {
        fun android(context: Context): UsbDestination {
            val app = context.applicationContext
            val manager = app.getSystemService(StorageManager::class.java)
            val trees = DocumentsContractTreeAccess(app.contentResolver)
            return UsbDestination(
                { manager?.storageVolumes.orEmpty().map { UsbVolume(it.uuid, it.isPrimary, it.state) } },
                PersistableTreeUriGrants(app.contentResolver)::hasReadWrite,
                { AndroidStorageCapacityProbe(app).queryTree(it).availableBytes },
                { tree, parent -> trees.inspectDirectory(tree, parent).state },
            )
        }
    }
}
