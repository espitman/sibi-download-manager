package com.espitman.sdm.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.storage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class AfterRule(val destination:String="keep",val suggest:Boolean=false) {
    fun applies(row: Download) = row.state == DownloadState.COMPLETED && (destination!="keep" || suggest)
}

internal class AfterDownload private constructor(private val context:Context) {
    private val prefs=context.getSharedPreferences("after-download",0)
    val picker = FolderSelections(context)
    private fun read()=AfterRule(prefs.getString("destination","keep")!!,prefs.getBoolean("suggest",false))
    val rule=MutableStateFlow(read())
    val revision=MutableStateFlow(0)
    private fun key(uri:String)=UUID.nameUUIDFromBytes(uri.toByteArray()).toString()
    private fun trees()=PersistableTreeUriGrants(context.contentResolver).persistedReadWriteTrees().associateBy(::key)
    fun options():Map<String,String> {
        val folders=linkedMapOf("keep" to "Keep in place","app" to "App downloads","finished" to "App downloads / Finished")
        trees().forEach { (id,uri) ->
            val label=SaveLocationLabels.fromTree(uri,null)
            folders[id]=if(label in folders.values) "$label · ${id.take(6)}" else label
        }
        if(rule.value.destination.startsWith("chosen:")) {
            folders[rule.value.destination]=prefs.getString("chosenLabel",null) ?: "Folder unavailable"
        }
        folders.putIfAbsent(rule.value.destination,"Folder unavailable")
        return folders
    }
    fun form()=JSONObject().put("destination",rule.value.destination).put("suggest",rule.value.suggest)
        .put("folders",JSONArray(options().map { JSONObject().put("id",it.key).put("label",it.value) }))
    fun saveSelection(owner:String, folders:FolderSelections, token:String, suggest:Boolean):JSONObject {
        val folder=folders.resolve(owner,token)
        val label=if(folder.file!=null) {
            val root=AppSpecificDownloadsDirectory.from(context)
            listOf("App downloads",folder.file.relativeTo(root).path).filter { it.isNotEmpty() }.joinToString(" / ")
        } else {
            val root=Uri.parse(requireNotNull(folder.tree))
            val doc=DocumentsContract.getDocumentId(requireNotNull(folder.document))
            if(root.authority=="com.android.externalstorage.documents") doc else folder.name
        }
        if(folder.file==AppSpecificDownloadsDirectory.from(context)) return save(AfterRule("app",suggest))
        val id="chosen:"+key(folder.file?.path ?: folder.document.toString())
        return persist(AfterRule(id,suggest),folder,label)
    }

    fun save(next:AfterRule):JSONObject {
        if(next.destination.startsWith("chosen:")) chosen(next.destination)
        else require(next.destination in setOf("keep","app","finished") || next.destination in trees()) { "Choose an available folder" }
        return persist(next,null,null)
    }

    @Synchronized private fun persist(next:AfterRule,folder:FolderSelections.Folder?,label:String?):JSONObject {
        val edit=prefs.edit().putString("destination",next.destination).putBoolean("suggest",next.suggest)
        if(folder!=null) {
            edit.putString("chosenLabel",label).putString("chosenFile",folder.file?.absolutePath)
                .putString("chosenTree",folder.tree).putString("chosenDocument",folder.document?.toString())
        } else if(next.destination.startsWith("chosen:")) {
            require(rule.value.destination==next.destination) { "Choose the folder again" }
        } else {
            for(k in listOf("chosenLabel","chosenFile","chosenTree","chosenDocument")) edit.remove(k)
        }
        check(edit.commit()) { "Cannot save destination" }
        rule.value=next
        return JSONObject().put("ok",true)
    }

    private fun chosen(id:String):FolderSelections.Folder {
        val saved=prefs.all
        require(saved["destination"]==id) { "Choose the folder again" }
        val file=(saved["chosenFile"] as? String)?.let(::File)
        val tree=saved["chosenTree"] as? String
        val document=(saved["chosenDocument"] as? String)?.let(Uri::parse)
        require(file==null || file.canonicalFile==file.absoluteFile) { "Folder unavailable" }
        require(file!=null || (tree!=null && document!=null)) { "Folder unavailable" }
        return picker.validate(FolderSelections.Folder(file,tree,document,saved["chosenLabel"] as String,tree ?: file!!.path))
    }

    fun summary(row:Download):String? = if(row.state==DownloadState.COMPLETED) prefs.getString("result:"+row.id,null) else null
    fun suggest(row:Download)=row.state==DownloadState.COMPLETED && !row.isTorrent && prefs.getBoolean("open:"+row.id,false)

    suspend fun finish(id:String,repository:DownloadRepository)=withContext(Dispatchers.IO) {
        val plan=rule.value
        val row=repository.get(id) ?: return@withContext
        if(!plan.applies(row)) return@withContext
        val message=try {
            if(plan.destination!="keep") FolderMutationGate.mutex.withLock {
                val target=target(plan.destination)
                val same=if(target.folder!=null) row.destinationPath?.let { File(it).parentFile?.canonicalFile }==target.folder.canonicalFile
                    else row.destinationTreeUri==target.tree && (row.destinationParentDocumentUri==target.document.toString() ||
                        (row.destinationParentDocumentUri==null && DocumentsContract.getDocumentId(target.document!!)==DocumentsContract.getTreeDocumentId(Uri.parse(target.tree))))
                if(!same) {
                    if(row.isTorrent) CompletedTorrentFolderMoveCoordinator.move(context,id,target,repository).warning
                    else { CompletedFileMoveCoordinator.move(context,id,target,repository); null }
                } else null
            } else null
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { "Move failed · "+(e.message ?: "Check folder access") }
        prefs.edit().putBoolean("open:"+id,plan.suggest && !row.isTorrent).putString("result:"+id,message).apply()
        revision.value++
    }

    private fun target(id:String):CompletedFileMoveCoordinator.Target {
        if(id.startsWith("chosen:")) {
            val folder=chosen(id)
            return CompletedFileMoveCoordinator.Target(folder.file,folder.tree,folder.document,folder.name)
        }
        if(id=="app" || id=="finished") {
            val root=AppSpecificDownloadsDirectory.from(context)
            val file=if(id=="app") root else File(root,"Finished")
            require(file.canonicalFile==root.canonicalFile || file.canonicalFile.parentFile==root.canonicalFile)
            require(file.isDirectory || file.mkdir()) { "Cannot create destination" }
            return CompletedFileMoveCoordinator.Target(folder=file,label=if(id=="app") root.name else root.name+" / Finished")
        }
        val tree=trees()[id] ?: error("Folder unavailable")
        val uri=Uri.parse(tree)
        return CompletedFileMoveCoordinator.Target(tree=tree,label=SaveLocationLabels.fromTree(tree,null),
            document=DocumentsContract.buildDocumentUriUsingTree(uri,DocumentsContract.getTreeDocumentId(uri)))
    }
    companion object {
        private var instance:AfterDownload?=null
        @Synchronized fun get(context:Context)=instance ?: AfterDownload(context.applicationContext).also { instance=it }
    }
}
