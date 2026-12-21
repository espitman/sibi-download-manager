package com.espitman.sdm.storage

import kotlinx.coroutines.sync.withLock
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Changes defaults for future submissions without revoking grants used by existing downloads. */
internal class StorageSettingsCommands(private val context: Context, private val folders: FolderSelections,
    private val saveStore: SaveLocationStore = SaveLocationStore.get(context),
    private val categoryStore: CategoryFolderStore = CategoryFolderStore.get(context)) {
    fun snapshot(): JSONObject {
        val categories = categoryStore.settings.value
        return JSONObject().put("label", saveStore.read().displayLabel)
            .put("renamePending", FolderRenameCoordinator.isPending(context))
            .put("name", runCatching { FolderRenameCoordinator(context).currentName() }.getOrDefault(""))
            .put("enabled", categories.enabled).put("categories", JSONArray(FileCategory.entries.map { category ->
                JSONObject().put("id", category.name).put("name", category.label)
                    .put("label", categories.rules[category]?.label ?: "Default download folder")
                    .put("custom", categories.rules.containsKey(category))
                    .put("unavailable", category in categoryStore.unavailable.value)
            }))
    }

    suspend fun rename(body: JSONObject): JSONObject {
        require(body.optBoolean("confirmed")) { "Confirm the folder rename first" }
        val coordinator = FolderRenameCoordinator(context)
        val complete = coordinator.rename(body.getString("name"))
        return snapshot().put("complete", complete).put("message", if (complete) coordinator.completionMessage
            else "Open SDM Settings on your phone and choose Rename save folder to confirm access. Downloads stay paused until access is restored.")
    }

    private fun persistFolder(category: FileCategory?, uri: String, label: String) {
        if (category == null) saveStore.persistUserTree(uri, label)
        else categoryStore.save(category, CategoryFolderRule(uri, label))
    }

    // The request owner must still be authorized at the instant the grant is committed.
    fun applyPickedFolder(category: FileCategory?, uri: String, flags: Int, authorize: (() -> Unit) -> Unit) {
        val grants = PersistableTreeUriGrants(context.contentResolver)
        val hadGrant = grants.hasReadWrite(uri)
        var committed = false
        try {
            requireAvailable()
            require(StorageAccessPolicy.validateTreeUri(uri) is TreeUriValidation.Valid) { "Choose a supported download folder" }
            check(grants.takeReadWrite(uri, flags) is PersistableGrantResult.Success) { "Could not keep access to this folder" }
            val inspection = DocumentsContractTreeAccess(context.contentResolver).inspect(uri)
            check(inspection.state == UserTreeState.Writable) { "Folder is not writable" }
            val label = inspection.displayName ?: SaveLocationLabels.SELECTED_FOLDER_FALLBACK
            authorize {
                persistFolder(category, uri, label)
                committed = true
            }
        } finally {
            if (!committed && !hadGrant) grants.releaseReadWrite(uri)
        }
    }

    fun requireAvailable() {
        check(!FolderRenameCoordinator.isPending(context)) { "Finish the pending folder rename first" }
    }

    suspend fun save(owner: String, body: JSONObject) = FolderMutationGate.mutex.withLock {
        update(owner, body)
    }

    fun update(owner: String, body: JSONObject): JSONObject {
        check(!FolderRenameCoordinator.isPending(context)) { "Wait for folder changes to finish" }
        when (body.getString("action")) {
            "enabled" -> categoryStore.setEnabled(body.getBoolean("enabled"))
            "clear" -> categoryStore.save(FileCategory.valueOf(body.getString("category")), null)
            "default", "category" -> {
                val category = if (body.getString("action") == "category") FileCategory.valueOf(body.getString("category")) else null
                val folder = folders.resolve(owner, body.getString("folder"))
                if (folder.file != null) {
                    require(folder.file.canonicalFile == AppSpecificDownloadsDirectory.from(context).canonicalFile) {
                        "Choose App Downloads. Custom subfolders can be selected for individual downloads"
                    }
                    if (category == null) saveStore.persistAppSpecific() else categoryStore.save(category, null)
                } else {
                    val (tree, _) = folders.grantedRoot(folder)
                    require(DocumentsContractTreeAccess(context.contentResolver).inspect(tree).state == UserTreeState.Writable) {
                        "Folder is not writable. Check access on your phone"
                    }
                    persistFolder(category, tree, folder.name)
                }
            }
            else -> throw IllegalArgumentException("Unknown storage setting")
        }
        return snapshot()
    }
}
