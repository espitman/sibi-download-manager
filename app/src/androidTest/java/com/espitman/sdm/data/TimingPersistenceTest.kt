package com.espitman.sdm.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadState
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TimingPersistenceTest {
    @Test fun timingSurvivesReopeningAndIsRemovedWithTheRecord() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "timing-${UUID.randomUUID()}.db"
        val file = Download(url = "https://example.invalid/private?token=secret", fileName = "secret",
            destinationPath = "/private/secret", createdAtEpochMillis = System.currentTimeMillis())
        try {
            runBlocking {
                SqliteDownloadRepository(context, databaseName = name).use { repo ->
                    repo.insert(file)
                    repo.transition(file.id, DownloadState.CONNECTING, System.currentTimeMillis())
                    repo.transition(file.id, DownloadState.FAILED, System.currentTimeMillis(), "private")
                    repo.retryFailed(file.id, true, System.currentTimeMillis())
                }
                SqliteDownloadRepository(context, databaseName = name).use { repo ->
                    val report = requireNotNull(repo.diagnostics(file.id))
                    assertTrue(report.contains("Automatic retries: 1"))
                    assertFalse(report.contains("private") || report.contains("secret"))
                    assertTrue(repo.delete(file.id))
                    repo.insert(file)
                    assertTrue(requireNotNull(repo.diagnostics(file.id)).contains("Automatic retries: 0"))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
