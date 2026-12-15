package me.rerere.search

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class LegacySearchOptionsTest {
    @Test
    fun storedRikkaHubSearchOptionsDecodeWithoutReappearingInNewServiceList() {
        val stored = """{
            "type":"rikkahub",
            "id":"00000000-0000-0000-0000-000000000001",
            "apiKey":"legacy-key",
            "depth":"deep"
        }""".trimIndent()

        val options = Json.decodeFromString<SearchServiceOptions>(stored)

        assertTrue(options is SearchServiceOptions.LegacySearchOptions)
        assertEquals("legacy-key", (options as SearchServiceOptions.LegacySearchOptions).apiKey)
        assertEquals("deep", options.depth)
        assertFalse(SearchServiceOptions.TYPES.containsKey(SearchServiceOptions.LegacySearchOptions::class))
        assertTrue(options.id != Uuid.NIL)
    }
}
