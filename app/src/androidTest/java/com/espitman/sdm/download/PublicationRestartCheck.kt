package com.espitman.sdm.download

import android.content.Context
import com.espitman.sdm.data.SqliteDownloadRepository
import com.espitman.sdm.domain.*
import java.io.File

/** Use a private test database so the two halves can also run in separate processes. */
suspend fun checkPublicationRestart(context: Context, key: String, prepare: Boolean) {
    require(key.startsWith("publication-test-") && '/' !in key)
    val db = "$key.db"
    val directory = File(context.cacheDir, key)
    val target = File(directory, "fixture.bin")
    val part = DownloadPartFile.forDestination(target)
    val repository = SqliteDownloadRepository(context, databaseName = db)
    try {
        repository.awaitInitialized()
        if (prepare) {
            check(directory.mkdir())
            part.writeText("test")
            repository.insert(Download(id = key, fileName = target.name, destinationPath = target.path,
                url = "https://example.invalid/restart", createdAtEpochMillis = 1,
                state = DownloadState.DOWNLOADING, totalBytes = null, downloadedBytes = 4))
            repository.savePublication(key, Publication(PublicationPhase.RECEIVED, 4, false, null))
        } else {
            check(repository.get(key)?.publication?.bytes == 4L)
            DownloadInterruptionRecovery.recover(repository, Clock.SystemClock,
                DownloadInterruptionTrigger.PROCESS_RESTART, autoResume = true)
            check(repository.get(key)?.state == DownloadState.QUEUED)
            val engine = DownloadTransferEngine(requestContext = { error("Network path reached") })
            engine.executeTransfer(key, "https://example.invalid/restart", part, repository)
            val completed = requireNotNull(repository.get(key))
            check(completed.state == DownloadState.COMPLETED && completed.publication == null)
            check(target.readText() == "test" && !part.exists())
        }
    } finally {
        repository.close()
        if (!prepare) {
            context.deleteDatabase(db)
            directory.deleteRecursively()
        }
    }
}
