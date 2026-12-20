package com.espitman.sdm.ui

import org.junit.Assert.*
import org.junit.Test

class BrowserSearchSuggestionsTest {
    @Test fun onlyGoogleSearchHistoryIsShownAsQueryText() {
        assertEquals("android studio", googleHistoryQuery("https://www.google.com/search?q=android+studio&sei=1"))
        assertNull(googleHistoryQuery("https://example.com/search?q=test"))
        assertNull(googleHistoryQuery("https://www.google.com/maps?q=test"))
    }

    @Test fun onlyOrdinaryGoogleQueriesLeaveTheDevice() {
        val google = BrowserSearchEngine.Google
        assertEquals("سینما", googleSuggestionQuery(" سینما ", false, google))
        assertNull(googleSuggestionQuery("test", true, google))
        assertNull(googleSuggestionQuery("test", false, BrowserSearchEngine.Bing))
        listOf("localhost", "a", "https://example.com", "example.org", "user@email", "192.168", "abc?token=test").forEach {
            assertNull(googleSuggestionQuery(it, false, google))
        }
    }

    @Test fun parseOnlyMatchingUniqueResults() {
        val response = """["test",["test","Test one","test one","two","three","four","five"]]"""
        assertEquals(listOf("Test one","two","three","four"), parseGoogleSuggestions(response, "test"))
        assertTrue(parseGoogleSuggestions(response, "new").isEmpty())
        assertTrue(parseGoogleSuggestions("invalid", "test").isEmpty())
    }

    @Test fun handleAddressesAndSearchTerms() {
        listOf("example.org:8080/a", "localhost:8080", "127.0.0.1:8000", "example.org").forEach {
            assertEquals("https://$it", normalizeBrowserInput(it))
        }
        listOf("3.14", "hello world", "جستجوی فارسی", "hello.").forEach {
            assertEquals(BrowserSearchEngine.Google.searchUrl(it), normalizeBrowserInput(it))
        }
    }
}
