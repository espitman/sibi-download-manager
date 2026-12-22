package com.espitman.sdm.storage

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

internal fun availabilityMessage(connected:Boolean, accessible:Boolean, presence:CompletedDestinationPresence, folder:Boolean=false):String? = when {
    !connected -> "Storage disconnected"
    !accessible || presence==CompletedDestinationPresence.AccessUnavailable -> "Storage unavailable"
    presence==CompletedDestinationPresence.Missing -> if(folder) "Folder missing" else "File deleted"
    else -> null
}

/** Read-only checks. A failed provider call is never proof of deletion. */
internal object LibraryAvailability {
    val messages=MutableStateFlow<Map<String,String>>(emptyMap())
    private var lastCheck=0L
    private var lastFiles=emptyList<Download>()
    suspend fun refresh(context:Context,records:List<Download>)=withContext(Dispatchers.IO) {
        val completed=records.filter { it.state==DownloadState.COMPLETED }
        synchronized(this@LibraryAvailability) {
            val now=android.os.SystemClock.elapsedRealtime()
            if(completed==lastFiles && now-lastCheck<8000) return@synchronized
            val docs=DocumentsContractContentDocuments(context)
            val problems=mutableMapOf<String,String>()
            for(row in completed) {
                val status=try { inspect(context,docs,row) } catch (_:Exception) { "Storage unavailable" }
                if(status!=null) problems[row.id]=status
            }
            lastFiles=completed
            lastCheck=now
            messages.value=problems
        }
    }

    private fun inspect(context:Context,docs:DocumentsContractContentDocuments,row:Download):String? {
        val path=row.destinationPath ?: return "Storage unavailable"
        val presence=CompletedDestinationAccess.classifyDownload(row,docs)
        if(presence==CompletedDestinationPresence.Readable) return null
        val tree=row.destinationTreeUri
        if(DownloadDestinationRef.isContentUri(path)) {
            if(tree==null) return "Storage unavailable"
            val uri=Uri.parse(tree)
            val root=DocumentsContract.getTreeDocumentId(uri)
            if(uri.authority=="com.android.externalstorage.documents") {
                val volume=root.substringBefore(':')
                val mounted=context.getSystemService(StorageManager::class.java).storageVolumes.any {
                    (if(volume.equals("primary",true)) it.isPrimary else volume.equals(it.uuid,true)) &&
                        it.state in setOf(Environment.MEDIA_MOUNTED,Environment.MEDIA_MOUNTED_READ_ONLY)
                }
                if(!mounted) return "Storage disconnected"
            }
            val parent=row.destinationParentDocumentUri ?: DocumentsContract.buildDocumentUriUsingTree(uri,root).toString()
            if(docs.directoryPresence(parent,tree)!=CompletedDestinationPresence.Readable) return "Storage unavailable"
            if(presence!=CompletedDestinationPresence.Missing) return "Storage unavailable"
            val list=DocumentsContract.buildChildDocumentsUriUsingTree(uri,DocumentsContract.getDocumentId(Uri.parse(parent)))
            context.contentResolver.query(list,arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),null,null,null).use { cursor ->
                if(cursor==null || cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING) ||
                    cursor.extras.containsKey(DocumentsContract.EXTRA_ERROR)) return "Storage unavailable"
                val id=DocumentsContract.getDocumentId(Uri.parse(path))
                while(cursor.moveToNext()) if(cursor.getString(0)==id) return "Storage unavailable"
            }
            return availabilityMessage(true,docs.directoryPresence(parent,tree)==CompletedDestinationPresence.Readable,presence,row.isTorrent)
        }
        val file=CompletedFileDestination.localFile(path) ?: return "Storage unavailable"
        val parent=file.parentFile ?: return "Storage unavailable"
        val external=file.absolutePath.startsWith("/storage/")
        val connected=!external || Environment.getExternalStorageState(parent) in setOf(Environment.MEDIA_MOUNTED,Environment.MEDIA_MOUNTED_READ_ONLY)
        return availabilityMessage(connected,parent.isDirectory && parent.canRead() && parent.canExecute(),presence,row.isTorrent)
    }
}
