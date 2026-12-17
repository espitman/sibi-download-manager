package com.espitman.sdm.ui

import com.espitman.sdm.domain.Download
import com.espitman.sdm.download.SubmissionResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class BatchDownloadLinksTest {
    @Test fun fiveLinesSubmitOnlyFirstOccurrencesWithExactSignatures() = runBlocking {
        val first = "https://example.com/z?sig=a_b%2B+%3D&x=1&x=2"
        val second = "https://example.com/a"
        val input = "$first\r\n $first \n$second\n[copy](<$first>)\ninvalid"
        val parsed = parseDownloadLinks(input)
        assertEquals(ParsedDownloadLinks(listOf(first, second), listOf("invalid"), 2), parsed)
        val sent = mutableListOf<String>()
        submitDownloadLinks(parsed.urls) {
            sent += it
            SubmissionResult.Failure("offline")
        }
        assertEquals(listOf(first, second), sent)
    }

    @Test fun distinctSignaturesAndQueryOrderAreNeverMerged() {
        val base = "https://example.com/file?"
        val urls = listOf("sig=A&b=2", "sig=a&b=2", "b=2&sig=A", "sig=%41&b=2").map { base + it }
        assertEquals(urls, parseDownloadLinks(urls.joinToString("\n")).urls)
        val draft = urls.first() + "\n" + urls.first()
        assertEquals(1, parseDownloadLinks(initialDownloadUrl("", draft)).duplicates)
    }

    @Test
    fun reportsProgressAndCancellationDoesNotSubmitRemainingLinks() = runBlocking {
        val progress = mutableListOf<Pair<Int, Int>>()
        val attempted = mutableListOf<String>()
        try {
            submitDownloadLinks(listOf("one", "two", "three"), onProgress = { done, total -> progress += done to total }) {
                attempted += it
                if (it == "two") throw kotlinx.coroutines.CancellationException("Closed")
                SubmissionResult.Success(Download(url = "https://example.com/one", fileName = "one", createdAtEpochMillis = 1))
            }
            org.junit.Assert.fail("Cancellation must propagate")
        } catch (_: kotlinx.coroutines.CancellationException) {
            assertEquals(listOf("one", "two"), attempted)
            assertEquals(listOf(1 to 3), progress)
        }
    }
    @Test
    fun eachEpisodeLineKeepsItsOwnSignedQueryString() {
        val first = "https://example.com/Ted.Lasso.S01E01.mkv?md5=a_b-c&u=146599&expires=1790232138"
        val second = "https://example.com/Ted.Lasso.S01E02.mkv?md5=d_e-f&u=146599&expires=1790232138"

        assertEquals(
            ParsedDownloadLinks(listOf(first, second), emptyList()),
            parseDownloadLinks("\n $first \r\n\n$second\n"),
        )
    }

    @Test
    fun copiedMarkdownLinksAreUnescapedWithoutChangingUrls() {
        val result = parseDownloadLinks(
            "[Episode 1](https://example.com/E01.mkv?md5=a\\_b\\&u=1)\n" +
                "[Episode 2](https://example.com/E02.mkv?md5=c_d\\&u=2)",
        )

        assertEquals(
            listOf(
                "https://example.com/E01.mkv?md5=a_b&u=1",
                "https://example.com/E02.mkv?md5=c_d&u=2",
            ),
            result.urls,
        )
        assertEquals(emptyList<String>(), result.invalidLines)
    }

    @Test
    fun invalidLineIsRetainedAndValidDuplicatesAreCounted() {
        val url = "http://example.com/episode.mkv"
        val result = parseDownloadLinks("$url\nnot a URL\n$url")

        assertEquals(listOf(url), result.urls)
        assertEquals(1, result.duplicates)
        assertEquals(listOf(url, url), parseDownloadLinks("$url\n$url", keepDuplicates = true).urls)
        assertEquals(listOf("not a URL"), result.invalidLines)
    }

    @Test
    fun batchContinuesAfterIndividualSubmissionFailure() = runBlocking {
        val urls = listOf("https://example.com/1.mkv", "https://example.com/2.mkv", "https://example.com/3.mkv")
        val attempted = mutableListOf<String>()

        val outcome = submitDownloadLinks(urls) { url ->
            attempted += url
            if (url == urls[1]) SubmissionResult.Failure("Server unavailable")
            else SubmissionResult.Success(
                Download(url = url, fileName = url.substringAfterLast('/'), createdAtEpochMillis = 1L),
            )
        }

        assertEquals(urls, attempted)
        assertEquals(2, outcome.added)
        assertEquals(listOf(urls[1]), outcome.failedUrls)
        assertEquals("Server unavailable", outcome.firstFailure)
    }
}
