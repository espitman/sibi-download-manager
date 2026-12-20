package com.espitman.sdm.download

import com.espitman.sdm.data.PublicationStore
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.Publication
import com.espitman.sdm.domain.PublicationPhase
import com.espitman.sdm.storage.DownloadDestinationPublisher
import com.espitman.sdm.storage.SafDownloadDestinationPublisher
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes

internal class UsbBlocked(val reason: PublicationPhase) : IOException("USB destination unavailable")

internal fun Publication.source(destination: File): File =
    if (restart) DownloadPartFile.restartForDestination(destination) else DownloadPartFile.forDestination(destination)

private fun identity(file: File): String? = runCatching {
    Files.readAttributes(file.toPath(), BasicFileAttributes::class.java).fileKey()?.toString()
}.getOrNull()

private fun Publication.matches(file: File) = file.isFile && file.length() == bytes &&
    (fileKey == null || identity(file) == fileKey)

/** No HTTP client or browser credentials are involved after the received checkpoint. */
internal suspend fun publishReceivedFile(
    record: Download,
    store: PublicationStore,
    received: File,
    publisher: DownloadDestinationPublisher,
    clock: Clock,
    usbIssue: (Download) -> PublicationPhase? = { null },
) {
    val destination = File(requireNotNull(record.destinationPath))
    val restart = DownloadPartFile.restartForDestination(destination)
    val part = DownloadPartFile.forDestination(destination)
    suspend fun persist(value: Publication): Publication {
        store.savePublication(record.id, value)
        return value
    }
    var step = record.publication ?: run {
        require(received == part || received == restart)
        check(received.isFile && received.length() == record.downloadedBytes) { "Received file length changed" }
        persist(Publication(PublicationPhase.RECEIVED, received.length(), received == restart, identity(received)))
    }
    val local = step.source(destination)
    if (record.destinationTreeUri == null) {
        if (local.exists()) {
            if (!step.matches(local)) throw IOException("Received file changed")
            Files.move(local.toPath(), destination.toPath())
        } else if (step.fileKey == null || !step.matches(destination)) {
            throw IOException("Received file is missing or changed")
        }
        step = persist(step.copy(phase = PublicationPhase.VERIFYING))
        if (!step.matches(destination)) throw IOException("Saved file changed")
    } else {
        CopyLanes.run(requireNotNull(record.destinationTreeUri)) {
            val saf = publisher as? SafDownloadDestinationPublisher ?: error("No document publisher")
            if (!step.matches(local)) throw IOException("Received file is missing or changed")
            usbIssue(record.copy(publication = step))?.let { throw UsbBlocked(it) }
            val previous = step.document
            val alreadySaved = previous != null && try {
                saf.verifyDocument(previous, local, true)
            } catch (_: java.io.FileNotFoundException) { false }
            if (!alreadySaved) {
                if (previous != null) step = persist(step.copy(phase = PublicationPhase.COPYING))
                if (previous == null || !saf.resumeCopy(record.id, previous, local)) {
                    // A non-seekable or mismatching document is never truncated or deleted.
                    step = persist(step.copy(phase = PublicationPhase.WAITING, document = null, displayName = null))
                    val created = saf.reserveDocument(record)
                    step = persist(step.copy(phase = PublicationPhase.COPYING,
                        document = created.documentUri, displayName = created.displayName))
                    saf.copyDocument(record.id, created.documentUri, local)
                }
            }
            step = persist(step.copy(phase = PublicationPhase.VERIFYING))
            if (!alreadySaved && !saf.verifyDocument(requireNotNull(step.document), local, false))
                throw IOException("Saved file could not be verified")
            if (saf.isStaged(record, requireNotNull(step.displayName))) {
                val published = saf.publishStaged(record, requireNotNull(step.document))
                step = persist(step.copy(document = published.documentUri, displayName = published.displayName))
                if (!saf.verifyDocument(published.documentUri, local, false))
                    throw IOException("Published file could not be verified")
            }
        }
    }
    // Destination, state and checkpoint are changed in one database transaction.
    store.completePublication(record.id, step, clock.currentTimeMillis())
    if (step.document != null) local.delete()
    if (step.restart) part.delete()
}
