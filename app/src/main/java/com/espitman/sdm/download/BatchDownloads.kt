package com.espitman.sdm.download

import android.content.Context
import com.espitman.sdm.data.*
import com.espitman.sdm.domain.*
import com.espitman.sdm.network.*
import com.espitman.sdm.storage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.concurrent.TimeUnit

internal data class BatchDestination(val allocator: DestinationAllocator? = null,
    val tree: String? = null, val parent: String? = null, val directory: File? = null)

internal suspend fun submitBatch(previews: List<BatchPreview>,
    progress: (Int) -> Unit = {}, submit: suspend (BatchPreview) -> SubmissionResult): BatchReport {
    val remaining = mutableListOf<BatchRow>()
    var added = 0
    var processed = 0
    for (preview in previews) {
        currentCoroutineContext().ensureActive()
        val row = preview.row
        if (!row.selected) { remaining += row; continue }
        val result = if (preview.error.isNotEmpty()) SubmissionResult.Failure(preview.error) else try {
            submit(preview)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { SubmissionResult.Failure(ErrorReportSanitizer.sanitize(e.message ?: "Could not add link")) }
        when (result) {
            is SubmissionResult.Success -> added++
            is SubmissionResult.Failure -> remaining += row.copy(status = result.message)
        }
        progress(++processed)
    }
    return BatchReport(remaining, added)
}

internal class BatchDownloads(private val context: Context) {
    private val repository = AppRepositories.downloads(context)

    suspend fun review(rows: List<BatchRow>, pattern: String, groupName: String, target: BatchDestination,
        inspectStorage: Boolean = true): List<BatchPreview> = withContext(Dispatchers.IO) {
        repository.awaitInitialized()
        val records = repository.downloads.value
        val history = matchDownloadHistory(rows.map { it.url.trim() }, records, false) {
            BrowserRequestContextRegistry.get(it) != null
        }
        val previews = BatchGenerator.preview(rows, pattern, history.filterValues { it.isNotEmpty() }.keys)
        if (!inspectStorage) return@withContext previews
        val store = DownloadGroups.get(context)
        val tree = GroupTree(store.groups.value)
        val group = store.named(groupName)
        val path = group?.let(tree::directories).orEmpty()
        val base = group?.let(tree::resolved)?.folder
        val defaults = AppRepositories.saveLocation(context).current()
        val categories = CategoryFolderStore.get(context).settings.value
        val cache = mutableMapOf<String?, Set<String>>()
        previews.map { preview ->
            if (preview.error.isNotBlank()) return@map preview
            val rule = categories.rules[FileCategory.classify(preview.name, null)]?.takeIf { categories.enabled && path.isEmpty() }
            val uri = if (target.allocator != null) target.tree else base ?: rule?.treeUri ?: defaults.treeUri
            val names = cache.getOrPut(uri) {
                val nested = if (target.allocator != null) emptyList() else path
                validateDirectoryNames(nested)
                val disk = if (uri == null) {
                    val dir = nested.fold(target.directory ?: AppSpecificDownloadsDirectory.from(context)) { file, name -> File(file,name) }
                    dir.list().orEmpty().toSet()
                } else {
                    val parent = target.parent ?: groupDocument(context, uri, nested, create = false)
                    if (nested.isNotEmpty() && parent == null) emptySet()
                    else DocumentsContractTreeAccess(context.contentResolver).childNames(uri, parent)
                }
                disk.mapTo(hashSetOf()) { it.lowercase() }
            }
            if (preview.name.lowercase() in names) preview.copy(error = "Filename already used in destination") else preview
        }
    }

    suspend fun check(rows: List<BatchRow>, progress: (Int) -> Unit = {}) =
        checkBatch(rows, progress) { probe.rangeMetadata(it) }

    suspend fun add(rows: List<BatchRow>, pattern: String, group: String, target: BatchDestination,
        start: Boolean, progress: (Int) -> Unit = {}): BatchReport {
        val previews = review(rows, pattern, group, target)
        val coordinator = AppRepositories.submissionCoordinator(context)
        return submitBatch(previews, progress) {
            coordinator.submit(it.row.url, start, deferUntilResumed = !start, destinationAllocatorOverride = target.allocator,
                groupName = group, requestedName = it.name)
        }
    }

    companion object {
        private val probe by lazy {
            HttpDownloadMetadataRetriever(HttpDownloadMetadataRetriever.defaultOkHttpClient.newBuilder()
                .callTimeout(10, TimeUnit.SECONDS).build(), maxRedirects = 5)
        }
    }
}

private val checkSlots = Semaphore(3)

internal suspend fun checkBatch(rows: List<BatchRow>, progress: (Int) -> Unit = {},
    probe: suspend (String) -> DownloadMetadataResult): List<BatchRow> = coroutineScope {
    require(rows.size <= BatchGenerator.LIMIT)
    val checked = java.util.concurrent.atomic.AtomicInteger()
    val seen = hashSetOf<String>()
    rows.map { row ->
        val url = row.url.trim()
        val eligible = row.selected && url.length <= 8192 && DownloadUrl.validate(url) is DownloadUrlResult.Valid && seen.add(url)
        async {
            if (!eligible) return@async row
            checkSlots.withPermit {
                val result = try {
                    withTimeoutOrNull(12000) { probe(url) }
                } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                progress(checked.incrementAndGet())
                when (result) {
                    is DownloadMetadataResult.Success -> row.copy(original = result.metadata.suggestedFilename, status = "Available")
                    is DownloadMetadataResult.Failure -> row.copy(status = ErrorReportSanitizer.sanitize(result.message))
                    null -> row.copy(status = "Could not verify")
                }
            }
        }
    }.awaitAll()
}
