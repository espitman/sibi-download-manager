package com.espitman.sdm.download

import android.app.Instrumentation
import android.net.Uri
import android.os.Bundle
import com.espitman.sdm.data.SqliteDownloadRepository
import com.espitman.sdm.domain.*
import com.espitman.sdm.storage.*
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Only installed on a disposable emulator. The source, database and volume live in private storage. */
class UsbSimulation : Instrumentation() {
    private lateinit var args: Bundle
    override fun onCreate(arguments: Bundle) {
        args = arguments
        start()
    }
    override fun onStart() {
        val result = runCatching { runBlocking { simulate() } }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply {
            putString("simulation", result.getOrElse { it.stackTraceToString() })
        })
    }

    private suspend fun simulate(): String {
        val ctx = targetContext
        val id = requireNotNull(args.getString("id"))
        require(id.matches(Regex("usb[0-9a-f]+")))
        val mode = args.getString("mode")
        val recovering = mode == "recover"
        val dir = File(ctx.filesDir, id)
        if (!recovering) check(dir.mkdir())
        val part = DownloadPartFile.forDestination(File(dir, "source.bin"))
        var remote = File(dir, "copy.bin")
        val tree = "content://com.android.externalstorage.documents/tree/1234-ABCD%3ASeries"
        val source = "http://127.0.0.1:18515/$id"
        val repo = SqliteDownloadRepository(ctx, databaseName = "$id.db")
        val marker = File(dir, "checkpoint")
        var uuid = "1234-ABCD"
        var mount = "mounted"
        var access = true
        var space = Long.MAX_VALUE
        val probe = UsbDestination({ listOf(UsbVolume(uuid, false, mount)) }, { access }, { space },
            { _, _ -> UserTreeState.Writable })
        val real = DocumentsContractTreeAccess(ctx.contentResolver) { true }
        val volume = object : UserTreeAccess by real {
            override fun inspectDirectory(treeUri: String, parentDocumentUri: String?) =
                UserTreeInspection(UserTreeState.Writable, "Series")
            override fun supportsStaging(tree: String) = false
            override fun createFileInDirectory(treeUri: String, parentDocumentUri: String?, mimeType: String,
                displayName: String): CreatedTreeDocument {
                if (remote.exists()) {
                    check(mode == "start" && remote.length() == 0L)
                    remote = File(dir, "retry.bin")
                }
                check(remote.createNewFile())
                return CreatedTreeDocument(Uri.fromFile(remote).toString(), displayName)
            }
            override fun writeWithProgress(documentUri: String, source: File, report: (Int) -> Unit) {
                if (marker.exists()) {
                    check(mode == "start")
                    return real.writeWithProgress(documentUri, source, report)
                }
                val count = when (mode) {
                    "start" -> 0
                    "end" -> source.length().toInt()
                    else -> (source.length() / 2).toInt()
                }
                check(!recovering)
                remote.outputStream().use { out ->
                    out.write(source.readBytes(), 0, count)
                    out.fd.sync()
                    report(count * 100 / source.length().toInt())
                    marker.writeText("$count ${hash(source)}")
                    if (mode == "process" || mode == "boot") Thread.sleep(120_000)
                    mount = "unmounted"
                    throw IOException("Simulated unplug")
                }
            }
        }
        val publisher = SafDownloadDestinationPublisher(volume, SaveLocationCoordinator(
            SaveLocationStore.get(ctx), PersistableTreeUriGrants(ctx.contentResolver), volume), { dir })
        val engine = DownloadTransferEngine(destinationPublisher = publisher, usbIssue = probe::issue)
        repo.use {
            repo.awaitInitialized()
            if (!recovering) {
                repo.insert(Download(id = id, fileName = "source.bin", url = source,
                    destinationPath = File(dir, "source.bin").path, destinationTreeUri = tree,
                    createdAtEpochMillis = 1, state = DownloadState.QUEUED))
                engine.executeTransfer(id, source, part, repo)
                val paused = requireNotNull(repo.get(id))
                check(paused.state == DownloadState.PAUSED && paused.publication?.phase == PublicationPhase.WAITING_USB)
                mount = "mounted"
                uuid = "9999-ABCD"
                check(paused.recheckUsb(probe.issue(paused), true, 2) == paused)
                uuid = "1234-ABCD"
                access = false
                check(probe.issue(paused) == PublicationPhase.USB_ACCESS)
                access = true
                mount = "mounted_ro"
                check(probe.issue(paused) == PublicationPhase.USB_READ_ONLY)
                mount = "mounted"
                space = 0
                check(probe.issue(paused.copy(publication = Publication(PublicationPhase.RECEIVED,
                    part.length(), false, null))) == PublicationPhase.USB_SPACE)
                space = Long.MAX_VALUE
                check(probe.issue(paused) == null)
                repo.replaceUsbWait(paused, paused.recheckUsb(null, true, System.currentTimeMillis()))
            } else {
                val trigger = if (args.getString("trigger") == "boot") DownloadInterruptionTrigger.DEVICE_BOOT
                    else DownloadInterruptionTrigger.PROCESS_RESTART
                check(repo.get(id)?.publication?.phase == PublicationPhase.COPYING)
                DownloadInterruptionRecovery.recover(repo, Clock.SystemClock, trigger, autoResume = true)
            }
            val (length, expected) = marker.readText().split(" ")
            check(remote.length() == length.toLong() && hash(part) == expected)
            check(repo.get(id)?.state == DownloadState.QUEUED)
            engine.executeTransfer(id, source, part, repo)
            val done = requireNotNull(repo.get(id))
            check(done.state == DownloadState.COMPLETED && done.publication == null && !part.exists()) { "state=${done.state} error=${done.error}" }
            val actual = hash(remote)
            check(actual == expected)
            return "PASS offset=$length source=$expected destination=$actual"
        }
    }

    private fun hash(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
        .joinToString("") { "%02x".format(it) }
}
