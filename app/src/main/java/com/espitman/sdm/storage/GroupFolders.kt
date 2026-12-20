package com.espitman.sdm.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract as DC
import android.provider.DocumentsContract.Document as Doc
import com.espitman.sdm.data.AppRepositories
import java.io.File

internal fun validateDirectoryNames(path: List<String>) {
    require(path.all { it.isNotBlank() && it != "." && it != ".." && '/' !in it && '\\' !in it &&
        it.none(Char::isISOControl) && !it.startsWith(".sdm-") }) { "Choose valid folder names for this group path" }
}

internal fun privateGroupFolder(base: File, path: List<String>): File {
    validateDirectoryNames(path)
    return path.fold(base.canonicalFile) { parent, name ->
        val child = File(parent, name)
        require(child.canonicalFile.parentFile == parent && (child.isDirectory || child.mkdir() || child.isDirectory)) {
            "Cannot create folder $name"
        }
        child.canonicalFile
    }
}

@Synchronized
internal fun groupDocument(context: Context, tree: String, path: List<String>, create: Boolean = true): String? {
    if (path.isEmpty()) return null
    validateDirectoryNames(path)
    val resolver = context.contentResolver
    require(PersistableTreeUriGrants(resolver).hasReadWrite(tree)) { "Grant write access to this folder" }
    val root = Uri.parse(tree)
    var parent = DC.buildDocumentUriUsingTree(root, DC.getTreeDocumentId(root))
    for (name in path) {
        val listing = DC.buildChildDocumentsUriUsingTree(root, DC.getDocumentId(parent))
        fun find(): Uri? {
            val columns = arrayOf(Doc.COLUMN_DISPLAY_NAME, Doc.COLUMN_DOCUMENT_ID, Doc.COLUMN_MIME_TYPE)
            requireNotNull(resolver.query(listing, columns, null, null, null)) { "Folder unavailable" }.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(0) != name) continue
                    require(cursor.getString(2) == Doc.MIME_TYPE_DIR) { "A file named $name already exists" }
                    return DC.buildDocumentUriUsingTree(root, cursor.getString(1))
                }
            }
            return null
        }
        parent = find() ?: run {
            if (!create) return null
            val made = DC.createDocument(resolver, parent, Doc.MIME_TYPE_DIR, name)
            requireNotNull(find()?.takeIf { made != null && DC.getDocumentId(it) == DC.getDocumentId(made) }) {
                "Unable to create folder $name"
            }
        }
    }
    return parent.toString()
}

internal fun groupAllocator(context: Context, folder: String?, label: String, path: List<String>): DestinationAllocator {
    val location = if (folder == null) AppRepositories.saveLocation(context).current() else PersistedSaveLocation(folder, label)
    val tree = location.treeUri ?: return AppPrivateDestinationAllocator({
        privateGroupFolder(AppSpecificDownloadsDirectory.from(context), path)
    })
    if (path.isEmpty()) return explicitFolderAllocator(context, tree, location.displayLabel)
    val parent = groupDocument(context, tree, path)
    return DestinationAllocator { name ->
        val info = DocumentsContractTreeAccess(context.contentResolver).inspectDirectory(tree, parent)
        require(info.state == UserTreeState.Writable) { "Group folder unavailable" }
        val staging = SaveLocationDestinationAllocator.stagingDirectory(AppSpecificDownloadsDirectory.from(context))
        AppPrivateDestinationAllocator.reserveInDirectory(staging, name, info.childDisplayNames + staging.list().orEmpty(),
            tree, (listOf(location.displayLabel) + path).joinToString(" / "), parent)
    }
}
