package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SubtitleSelectionRegexTest {
    @Test
    fun blankPatternDisablesRegex() {
        assertNull(compileSubtitleSelectionRegex(enabled = true, pattern = "  "))
        assertNull(compileSubtitleSelectionRegex(enabled = false, pattern = "dub"))
    }

    @Test
    fun invalidPatternIsIgnored() {
        assertNull(compileSubtitleSelectionRegex(enabled = true, pattern = "["))
    }

    @Test
    fun matchingIsCaseInsensitive() {
        val regex = assertNotNull(compileSubtitleSelectionRegex(enabled = true, pattern = "dub"))
        assertTrue(matchesSubtitleSelectionRegex(addon(display = "English DUB"), regex))
        assertTrue(matchesSubtitleSelectionRegex(addon(display = "English Dub"), regex))
        assertFalse(matchesSubtitleSelectionRegex(addon(display = "English"), regex))
    }

    @Test
    fun matchesAgainstAllAddonMetadata() {
        val regex = assertNotNull(compileSubtitleSelectionRegex(enabled = true, pattern = "needle"))
        assertTrue(matchesSubtitleSelectionRegex(addon(title = "needle"), regex))
        assertTrue(matchesSubtitleSelectionRegex(addon(label = "needle"), regex))
        assertTrue(matchesSubtitleSelectionRegex(addon(display = "needle"), regex))
        assertTrue(matchesSubtitleSelectionRegex(addon(addonName = "needle"), regex))
        assertTrue(matchesSubtitleSelectionRegex(addon(url = "https://example.com/needle.srt"), regex))
        assertTrue(matchesSubtitleSelectionRegex(addon(id = "needle"), regex))
    }

    @Test
    fun selectsTheFirstMatchingAddonWithinThePreferredLanguage() {
        val regex = assertNotNull(compileSubtitleSelectionRegex(enabled = true, pattern = "dub"))
        val subtitles = listOf(
            addon(id = "en-plain", display = "WS_11_en"),
            addon(id = "en-dub", display = "WS_11_en_dub"),
            addon(id = "en-sdh", display = "WS_11_en_sdh"),
        )

        val selected = findRegexMatchingAddonSubtitle(
            subtitles = subtitles,
            targets = listOf("en"),
            regex = regex,
        )

        assertEquals("en-dub", selected?.id)
    }

    @Test
    fun regexDoesNotSelectAnotherLanguage() {
        val regex = assertNotNull(compileSubtitleSelectionRegex(enabled = true, pattern = "dub"))
        val subtitles = listOf(
            addon(id = "ja-dub", language = "ja", display = "Japanese DUB"),
            addon(id = "en-plain", language = "en", display = "English"),
        )

        val selected = findRegexMatchingAddonSubtitle(
            subtitles = subtitles,
            targets = listOf("en"),
            regex = regex,
        )

        assertNull(selected)
    }

    @Test
    fun secondaryLanguageIsOnlyConsideredWhenPrimaryHasNoCandidates() {
        val regex = assertNotNull(compileSubtitleSelectionRegex(enabled = true, pattern = "dub"))
        val subtitles = listOf(
            addon(id = "en-plain", language = "en", display = "English"),
            addon(id = "fr-dub", language = "fr", display = "French DUB"),
        )

        assertNull(
            findRegexMatchingAddonSubtitle(
                subtitles = subtitles,
                targets = listOf("en", "fr"),
                regex = regex,
            ),
        )
        assertEquals(
            "fr-dub",
            findRegexMatchingAddonSubtitle(
                subtitles = subtitles,
                targets = listOf("de", "fr"),
                regex = regex,
            )?.id,
        )
    }

    @Test
    fun internalTrackRegexPrefersTheMatchingLabelAndFallsBackWhenNoMatchExists() {
        val regex = assertNotNull(compileSubtitleSelectionRegex(enabled = true, pattern = "dub"))
        val tracks = listOf(
            SubtitleTrack(index = 0, id = "0", label = "English", language = "en"),
            SubtitleTrack(index = 1, id = "1", label = "English Dub", language = "en"),
        )

        assertEquals(
            1,
            findPreferredSubtitleTrackIndex(
                tracks = tracks,
                targets = listOf("en"),
                mode = SubtitleAutoSelectionMode.NORMAL_ONLY,
                regex = regex,
            ),
        )

        val fallbackRegex = assertNotNull(compileSubtitleSelectionRegex(enabled = true, pattern = "sdh"))
        assertEquals(
            0,
            findPreferredSubtitleTrackIndex(
                tracks = tracks,
                targets = listOf("en"),
                mode = SubtitleAutoSelectionMode.NORMAL_ONLY,
                regex = fallbackRegex,
            ),
        )
    }

    @Test
    fun fallbackPrefersTheFirstPreferredLanguageAddon() {
        val subtitles = listOf(
            addon(id = "fr", language = "fr", display = "French"),
            addon(id = "en-first", language = "en", display = "English"),
            addon(id = "en-second", language = "en", display = "English SDH"),
        )

        assertEquals(
            "en-first",
            findFirstPreferredAddonSubtitle(
                subtitles = subtitles,
                targets = listOf("en", "fr"),
            )?.id,
        )
        assertEquals(
            "fr",
            findFirstPreferredAddonSubtitle(
                subtitles = subtitles,
                targets = listOf("de", "fr"),
            )?.id,
        )
        assertNull(
            findFirstPreferredAddonSubtitle(
                subtitles = subtitles,
                targets = listOf("de"),
            ),
        )
    }

    @Test
    fun preferredTargetPositionReportsLanguageOrder() {
        val subtitles = listOf(
            addon(id = "fr", language = "fr", display = "French"),
            addon(id = "en", language = "en", display = "English"),
        )
        val tracks = listOf(
            SubtitleTrack(index = 0, id = "0", label = "French", language = "fr"),
            SubtitleTrack(index = 1, id = "1", label = "English", language = "en"),
        )

        assertEquals(1, subtitles[0].preferredSubtitleTargetPosition(listOf("en", "fr")))
        assertEquals(0, subtitles[1].preferredSubtitleTargetPosition(listOf("en", "fr")))
        assertEquals(1, tracks[0].preferredSubtitleTargetPosition(listOf("en", "fr")))
        assertEquals(0, tracks[1].preferredSubtitleTargetPosition(listOf("en", "fr")))
        assertEquals(-1, subtitles[1].preferredSubtitleTargetPosition(listOf("de")))
        assertEquals(-1, tracks[1].preferredSubtitleTargetPosition(listOf("de")))
    }

    private fun addon(
        id: String = "sub",
        language: String = "en",
        display: String = "English",
        title: String? = null,
        label: String? = null,
        addonName: String? = null,
        url: String = "https://example.com/$id.srt",
    ) = AddonSubtitle(
        id = id,
        url = url,
        language = language,
        display = display,
        addonName = addonName,
        label = label,
        title = title,
    )
}
