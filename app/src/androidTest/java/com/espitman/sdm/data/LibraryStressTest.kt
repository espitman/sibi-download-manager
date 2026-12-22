package com.espitman.sdm.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.espitman.sdm.domain.*
import com.espitman.sdm.ui.*
import com.espitman.sdm.web.LanHttpServer
import java.net.InetAddress
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class LibraryStressTest {
    @Test fun tenThousandRecords() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assumeTrue(context.packageName == "com.espitman.sdm.stress")
        val name = "stress-${UUID.randomUUID()}.db"
        val repo = SqliteDownloadRepository(context, databaseName = name)
        try {
            runBlocking {
                repo.awaitInitialized()
                fun heap() = Runtime.getRuntime().run { (totalMemory() - freeMemory()) / 1024 }
                suspend fun measure(label: String, action: suspend () -> Unit) {
                    val before = heap()
                    val start = System.nanoTime()
                    action()
                    android.util.Log.i("SDMStress", "$label us=${(System.nanoTime()-start)/1000} heapKiB=$before->${heap()}")
                }
                measure("seed") {
                    assertEquals(10000, repo.insertUniqueBatch(List(10000) {
                        Download(id = "test-$it", url = "https://example.invalid/$it", fileName = "file-$it.bin",
                            createdAtEpochMillis = 100L + it, sortOrder = it.toLong())
                    }).size)
                }
                val rows = repo.downloads.value
                val cards = rows.map { mapDownloadToCard(it, 20000L) }
                val selected = rows.take(5000).mapTo(hashSetOf()) { it.id }
                val overview = DownloadOverview(context, repo)
                val server = LanHttpServer(InetAddress.getByName("127.0.0.1"), 0) {
                    val json = runBlocking { overview.snapshot() }
                    check(json.getJSONArray("downloads").length() == 10000)
                    LanHttpServer.Response(body = json.toString().toByteArray())
                }
                server.use {
                    server.start()
                    repeat(3) { round ->
                        measure("search") {
                            assertEquals(11, downloadTabs(rows, cards, "file-987").ids.getValue(DownloadCategory.All).size)
                        }
                        measure("selection") {
                            val result = downloadSelectionPresentation(rows, selected, AutomaticRetrySettings(), 20000L, emptySet())
                            assertEquals(5000, result.ids.size)
                        }
                        measure("queue") {
                            val first = repo.downloads.value.first().id
                            val last = repo.downloads.value.last().id
                            assertTrue(repo.reorderQueued(last, first, false, 30000L + round))
                            assertEquals(last, repo.downloads.value.first().id)
                        }
                        measure("panel") {
                            val connection = URL("http://127.0.0.1:${server.port}/api/state").openConnection()
                            connection.readTimeout = 90000
                            connection.getInputStream().use { input ->
                                val buffer = ByteArray(65536)
                                var count = 0L
                                while (true) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    count += n
                                }
                                assertTrue(count > 10000)
                            }
                        }
                    }
                }
            }
        } finally {
            repo.close()
            context.deleteDatabase(name)
        }
    }
}
