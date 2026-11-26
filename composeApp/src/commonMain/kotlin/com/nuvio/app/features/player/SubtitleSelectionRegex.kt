package com.nuvio.app.features.player

/**
 * Compiles the user's subtitle selection regex. A blank or invalid pattern is ignored so playback
 * keeps the normal language-based selection instead of failing.
 */
internal fun compileSubtitleSelectionRegex(
    enabled: Boolean,
    pattern: String,
): Regex? {
    if (!enabled) return null
    val trimmed = pattern.trim()
    if (trimmed.isEmpty()) return null
    return runCatching { Regex(trimmed, RegexOption.IGNORE_CASE) }.getOrNull()
}

internal fun PlayerSettingsUiState.subtitleSelectionRegexOrNull(): Regex? =
    compileSubtitleSelectionRegex(
        enabled = subtitleSelectionRegexEnabled,
        pattern = subtitleSelectionRegex,
    )

internal fun subtitleSelectionSearchText(subtitle: AddonSubtitle): String =
    listOfNotNull(
        subtitle.title,
        subtitle.label,
        subtitle.display,
        subtitle.addonName,
        subtitle.url,
        subtitle.id,
    ).joinToString(" ")

internal fun matchesSubtitleSelectionRegex(
    subtitle: AddonSubtitle,
    regex: Regex,
): Boolean = regex.containsMatchIn(subtitleSelectionSearchText(subtitle))

internal fun subtitleSelectionSearchText(track: SubtitleTrack): String =
    listOfNotNull(track.label, track.id).joinToString(" ")

internal fun matchesSubtitleSelectionRegex(
    track: SubtitleTrack,
    regex: Regex,
): Boolean = regex.containsMatchIn(subtitleSelectionSearchText(track))

internal fun SubtitleTrack.preferredSubtitleTargetPosition(targets: List<String>): Int =
    targets.indexOfFirst { target -> subtitleTrackMatchesLanguage(this, target) }

internal fun AddonSubtitle.preferredSubtitleTargetPosition(targets: List<String>): Int =
    targets.indexOfFirst { target -> addonSubtitleMatchesLanguage(this, target) }

/**
 * First addon subtitle in preferred-language target order, used when no subtitle matches the
 * regex. Addon fallbacks are preferred over built-in tracks within the same language.
 */
internal fun findFirstPreferredAddonSubtitle(
    subtitles: List<AddonSubtitle>,
    targets: List<String>,
    excludeForced: Boolean = false,
): AddonSubtitle? {
    for (target in targets) {
        val match = subtitles.firstOrNull { subtitle ->
            (!excludeForced || !addonSubtitleIsForced(subtitle)) &&
                addonSubtitleMatchesLanguage(subtitle, target)
        }
        if (match != null) return match
    }
    return null
}

/**
 * Finds the first addon subtitle whose language matches [targets] and whose metadata matches
 * [regex]. Language priority is preserved: the first target with any candidates wins, so a
 * secondary-language match never replaces a primary-language fallback.
 */
internal fun findRegexMatchingAddonSubtitle(
    subtitles: List<AddonSubtitle>,
    targets: List<String>,
    regex: Regex,
    excludeForced: Boolean = false,
): AddonSubtitle? {
    for (target in targets) {
        val languageMatches = subtitles.filter { subtitle ->
            (!excludeForced || !addonSubtitleIsForced(subtitle)) &&
                addonSubtitleMatchesLanguage(subtitle, target)
        }
        if (languageMatches.isEmpty()) continue
        return languageMatches.firstOrNull { matchesSubtitleSelectionRegex(it, regex) }
    }
    return null
}
