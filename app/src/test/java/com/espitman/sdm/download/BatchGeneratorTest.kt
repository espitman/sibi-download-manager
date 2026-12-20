package com.espitman.sdm.download

import com.espitman.sdm.data.DownloadGroups
import com.espitman.sdm.domain.*
import com.espitman.sdm.network.*
import com.espitman.sdm.storage.AppPrivateDestinationAllocator
import kotlinx.coroutines.*
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class BatchGeneratorTest {
    private val source = "https://cdn2.example.org/2026/Show.S01E01.1080p.mkv?token=A123%2B9&expires=172123"
    private val generator = BatchGenerator
    private val episode = generator.inspect(source).preferred
    private val rows = generator.generate(source, episode,"1","24","1","")

    @Test fun generatePreservesEverythingExceptSelectedNumber() {
        assertEquals(24, rows.size)
        assertEquals(source, rows.first().url)
        assertEquals(source.replace("E01","E24"), rows.last().url)
        val info = generator.inspect(source)
        assertTrue(info.warning.isNotEmpty())
        assertEquals(4,info.parts.size)
        val season = info.parts.single { it.label.startsWith("Season") }
        val row = generator.generate(source, season.offset,"2","2","1","").single()
        assertEquals(source.replace("S01","S02"),row.url)
        val query = "https://example.com/get?id=004&signature=12345"
        assertEquals("https://example.com/get?id=009&signature=12345",
            generator.generate(query,generator.inspect(query).preferred,"9","9","1","").single().url)
    }

    @Test fun reverseStepExclusionsAndLimits() {
        assertEquals(listOf("11","07","01"),generator.generate(source,episode,"11","1","2","9, 3-5")
            .map { it.url.substringAfter("S01E").take(2) })
        assertEquals(100,generator.generate(source,episode,"1","100","1","").size)
        for ((last, step) in listOf("101" to "1","999999999" to "1","5" to "0","4" to "-1")) {
            assertThrows(IllegalArgumentException::class.java) { generator.generate(source,episode,"1",last,step,"") }
        }
        assertThrows(IllegalArgumentException::class.java) { generator.generate(source,episode,"1","5","1","1-5") }
        assertThrows(IllegalArgumentException::class.java) { generator.inspect("https://cdn2.example.com/file?token=123") }
    }

    @Test fun templateCollisionsInvalidCharactersAndTraversal() {
        val formatted = generator.preview(rows, "{index} - S{season}E{episode} - {name}{ext}")
        assertEquals("02 - S01E02 - Show.S01E02.1080p.mkv",formatted[1].name)
        assertTrue(formatted.all { it.error.isBlank() })
        assertEquals(23,generator.preview(rows,"show.mkv").count { it.error.isNotBlank() })
        assertTrue(generator.preview(rows,"{index}.mkv",occupied=setOf("01.MKV")).first().error.isNotEmpty())
        for (invalid in listOf("../x","..\\x","/tmp/x","x:*","CON.txt","{bad}","", "a".repeat(256))) {
            assertTrue(invalid,generator.preview(rows.take(1),invalid).single().error.isNotBlank())
        }
        val entries = listOf(rows[0].copy(selected=false),rows[0].copy(index=2),rows[0].copy(index=3))
        assertEquals(listOf("","","Duplicate link"),generator.preview(entries,"{index}.mp4").map { it.error })
        assertEquals("Already added",generator.preview(rows,"{index}",setOf(source)).first().error)
    }

    @Test fun twentyTwoSavedAndOnlyFailuresRetriedInSameGroupAndFolder() = runBlocking {
        val dir = Files.createTempDirectory("batch-test").toFile()
        val server = MockWebServer()
        var fail = true
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") return MockResponse().setResponseCode(405)
                if (fail && request.path in setOf("/S01E02.mp4","/S01E09.mp4")) return MockResponse().setResponseCode(404)
                return MockResponse().setResponseCode(206).setHeader("Content-Range","bytes 0-0/1234").setBody("x")
            }
        }
        server.start()
        try {
            val url = server.url("/S01E01.mp4").toString()
            val draft = generator.generate(url,generator.inspect(url).preferred,"1","24","1","")
            val repo = DownloadSubmissionCoordinatorTest.FakeDownloadRepository()
            val groups = DownloadGroups("[]") {}
            val group = "series › berlin › s01"
            val coordinator = DownloadSubmissionCoordinator(HttpDownloadMetadataRetriever(),repo,{ error("Wrong destination") },
                DownloadQueueScheduler(repo,{1},{ error("Should remain paused") }),groups=groups)
            suspend fun add(list: List<BatchRow>) = submitBatch(generator.preview(list,"Show-{index}{ext}")) {
                coordinator.submit(it.row.url,false,deferUntilResumed=true,groupName=group,requestedName=it.name,
                    destinationAllocatorOverride=AppPrivateDestinationAllocator({dir}))
            }
            val first = add(draft)
            assertEquals(22,first.added)
            assertEquals(listOf(2,9),first.remaining.map { it.index })
            assertEquals(22,groups.named(group)!!.members.size)
            fail=false
            assertEquals(2,add(first.remaining).added)
            assertEquals(26,server.requestCount)
            repeat(26) {
                val request = server.takeRequest()
                assertEquals("GET",request.method)
                assertEquals("bytes=0-0",request.getHeader("Range"))
            }
            assertEquals(24,repo.downloads.value.map { it.fileName }.distinct().size)
            assertEquals(24,groups.named(group)!!.members.size)
            assertTrue(repo.downloads.value.all { it.destinationPath!!.startsWith(dir.path) &&
                it.state==DownloadState.PAUSED && it.totalBytes==1234L })
            assertTrue(repo.downloads.value.any { it.fileName=="Show-02.mp4" })
        } finally { server.shutdown();dir.deleteRecursively() }
    }

    @Test fun checksPreserveOrderLimitConcurrencyAndSkipDuplicates() = runBlocking {
        var active = 0
        var peak = 0
        var calls = 0
        val list = rows.take(9) + rows[0].copy(index=10) + rows[12].copy(selected=false)
        val result = checkBatch(list) { url ->
            calls++
            peak = maxOf(peak, ++active)
            delay(10)
            active--
            DownloadMetadataResult.Success(DownloadMetadata(url))
        }
        assertEquals(9, calls)
        assertEquals(3, peak)
        assertEquals(list.map { it.url },result.map { it.url })
        assertEquals(9,result.count { it.status=="Available" })
    }

    @Test fun cancellingProbeInterruptsNetwork() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.start()
        try {
            val task = launch(Dispatchers.IO) { HttpDownloadMetadataRetriever().rangeMetadata(server.url("/x").toString()) }
            assertNotNull(server.takeRequest(3,TimeUnit.SECONDS))
            withTimeout(2000) { task.cancelAndJoin() }
            assertTrue(task.isCancelled)
        } finally { server.shutdown() }
    }
}
