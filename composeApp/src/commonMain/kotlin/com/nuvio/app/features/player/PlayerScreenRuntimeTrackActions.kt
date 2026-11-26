package com.nuvio.app.features.player

internal val PlayerScreenRuntime.subtitleStyle: SubtitleStyleState
    get() = playerSettingsUiState.subtitleStyle

private val PlayerScreenRuntime.subtitlePreferenceItemId: String
    get() = "${playbackSession.videoId}|${activeSeasonNumber ?: -1}|${activeEpisodeNumber ?: -1}"

internal val PlayerScreenRuntime.isAssSubtitleStyleActive: Boolean
    get() {
        if (playerController?.rendersAssNatively != true) return false
        if (useCustomSubtitles) return selectedAddonSubtitle?.formatBadge == SubtitleFormatBadge.ASS
        return subtitleTracks.firstOrNull { it.index == selectedSubtitleIndex }?.formatBadge == SubtitleFormatBadge.ASS
    }

internal val PlayerScreenRuntime.activeSubtitleStyle: SubtitleStyleState
    get() = if (isAssSubtitleStyleActive) playerSettingsUiState.assSubtitleStyle else subtitleStyle

internal val PlayerScreenRuntime.activeAddonSubtitleType: String
    get() = contentType ?: parentMetaType

internal val PlayerScreenRuntime.addonSubtitleFetchKey: String?
    get() = buildAddonSubtitleFetchKey(
        addons = addonsUiState.addons,
        type = activeAddonSubtitleType,
        videoId = activeVideoId,
    )

internal val PlayerScreenRuntime.visibleAddonSubtitles: List<AddonSubtitle>
    get() {
        val filtered = filterAddonSubtitlesForSettings(
            subtitles = addonSubtitles,
            settings = playerSettingsUiState,
        )
        val selectedId = selectedAddonSubtitleId ?: return filtered
        if (filtered.any { it.matchesSelection(selectedId) }) return filtered
        val selectedSub = addonSubtitles.findSelectedAddon(selectedId) ?: return filtered
        return listOf(selectedSub) + filtered
    }

internal val PlayerScreenRuntime.selectedAddonSubtitle: AddonSubtitle?
    get() {
        val selectedId = selectedAddonSubtitleId ?: return null
        return addonSubtitles.findSelectedAddon(selectedId)
            ?: visibleAddonSubtitles.findSelectedAddon(selectedId)
    }

internal fun PlayerScreenRuntime.updateTrackPreference(
    update: (PersistedPlayerTrackPreference) -> PersistedPlayerTrackPreference,
) {
    if (parentMetaId.isBlank()) return
    val current = PlayerTrackPreferenceStorage.load(parentMetaId) ?: PersistedPlayerTrackPreference()
    PlayerTrackPreferenceStorage.save(parentMetaId, update(current))
}

internal fun PlayerScreenRuntime.persistAudioPreference(track: AudioTrack?) {
    isUserExplicitAudioSelection = true
    preferredAudioSelectionApplied = true
    updateTrackPreference { current ->
        current.copy(
            audioLanguage = track?.language,
            audioName = track?.label,
            audioTrackId = track?.id,
        )
    }
}

internal fun PlayerScreenRuntime.persistInternalSubtitlePreference(track: SubtitleTrack?) {
    updateTrackPreference { current ->
        current.copy(
            subtitleType = if (track == null) {
                PersistedSubtitleSelectionType.DISABLED
            } else {
                PersistedSubtitleSelectionType.INTERNAL
            },
            subtitleLanguage = track?.language,
            subtitleName = track?.label,
            subtitleTrackId = track?.id,
            subtitleIsForced = track?.isForced,
            addonSubtitleId = null,
            addonSubtitleUrl = null,
            addonSubtitleItemId = null,
            addonSubtitleAddonName = null,
        )
    }
}

internal fun PlayerScreenRuntime.persistAddonSubtitlePreference(subtitle: AddonSubtitle) {
    updateTrackPreference { current ->
        current.copy(
            subtitleType = PersistedSubtitleSelectionType.ADDON,
            subtitleLanguage = subtitle.language,
            subtitleName = subtitle.display,
            subtitleTrackId = null,
            addonSubtitleId = subtitle.id,
            addonSubtitleUrl = subtitle.url,
            addonSubtitleItemId = subtitlePreferenceItemId,
            addonSubtitleAddonName = subtitle.addonName,
            subtitleIsForced = null,
        )
    }
}

internal fun PlayerScreenRuntime.restorePersistedTrackPreferenceIfNeeded(): Boolean {
    if (trackPreferenceRestoreApplied) return true
    // A pending carry-over describes the selection playing right now; it wins over the stored
    // preference (same ordering as NuvioTV).
    if (pendingEngineSwitchTrackPreference?.sourceIdentity == activePlaybackIdentity) return true
    val preference = PlayerTrackPreferenceStorage.load(parentMetaId)
    if (preference == null) {
        trackPreferenceRestoreApplied = true
        return true
    }

    restorePersistedAudioPreference(preference)

    when (preference.subtitleType) {
        PersistedSubtitleSelectionType.DISABLED -> {
            playerController?.selectSubtitleTrack(-1)
            selectedSubtitleIndex = -1
            selectedAddonSubtitleId = null
            useCustomSubtitles = false
            preferredSubtitleSelectionApplied = true
            isUserExplicitSubtitleSelection = true
        }
        PersistedSubtitleSelectionType.INTERNAL -> {
            if (subtitleTracks.isNotEmpty()) {
                val restoredSubtitleIndex = findPersistedSubtitleTrackIndex(subtitleTracks, preference)
                if (restoredSubtitleIndex >= 0) {
                    if (useCustomSubtitles) {
                        playerController?.clearExternalSubtitleAndSelect(restoredSubtitleIndex)
                    } else {
                        playerController?.selectSubtitleTrack(restoredSubtitleIndex)
                    }
                    selectedSubtitleIndex = restoredSubtitleIndex
                    selectedAddonSubtitleId = null
                    useCustomSubtitles = false
                    preferredSubtitleSelectionApplied = true
                    isUserExplicitSubtitleSelection = true
                }
            }
        }
        PersistedSubtitleSelectionType.ADDON -> {
            if (!isUserExplicitSubtitleSelection) {
                val storedItemId = preference.addonSubtitleItemId?.trim()
                val belongsToCurrentItem = storedItemId.isNullOrBlank() || storedItemId == subtitlePreferenceItemId
                val persistedUrl = persistedAddonSubtitleUrlForItem(
                    preference = preference,
                    itemId = subtitlePreferenceItemId,
                )
                if (belongsToCurrentItem && persistedUrl != null) {
                    selectedAddonSubtitleId = preference.addonSubtitleId ?: persistedUrl
                    selectedSubtitleIndex = -1
                    useCustomSubtitles = true
                    if (!maybeAutoSyncRestoredSubtitleAtStart(persistedUrl)) {
                        playerController?.setSubtitleUri(persistedUrl)
                    }
                    preferredSubtitleSelectionApplied = true
                    isUserExplicitSubtitleSelection = true
                } else if (belongsToCurrentItem) {
                    val fetchKey = addonSubtitleFetchKey.takeUnless {
                        activeSourceUrl.startsWith("file:") && externalSubtitles.isNotEmpty()
                    }
                    if (fetchKey != null && autoFetchedAddonSubtitlesForKey != fetchKey) return false

                    val subtitle = findPersistedAddonSubtitle(addonSubtitles, preference)
                    val canRestoreWhileLoading = subtitle != null && (
                        subtitle.url == preference.addonSubtitleUrl ||
                            preference.addonSubtitleAddonName.isNullOrBlank() ||
                            subtitle.addonName.equals(preference.addonSubtitleAddonName, ignoreCase = true)
                        )
                    if (isLoadingAddonSubtitles && !canRestoreWhileLoading) return false
                    if (subtitle != null) {
                        selectedAddonSubtitleId = subtitle.selectionKey
                        selectedSubtitleIndex = -1
                        useCustomSubtitles = true
                        playerController?.setSubtitleUri(subtitle.url)
                        preferredSubtitleSelectionApplied = true
                        isUserExplicitSubtitleSelection = true
                    } else {
                        selectedAddonSubtitleId = null
                        selectedSubtitleIndex = -1
                        useCustomSubtitles = false
                    }
                } else {
                    selectedAddonSubtitleId = null
                    selectedSubtitleIndex = -1
                    useCustomSubtitles = false
                }
            }
        }
    }

    trackPreferenceRestoreApplied = audioTracks.isNotEmpty() ||
        (preference.audioTrackId.isNullOrBlank() && preference.audioLanguage.isNullOrBlank() &&
            preference.audioName.isNullOrBlank())
    return true
}

internal fun PlayerScreenRuntime.refreshTracks() {
    val ctrl = playerController ?: return
    val previousAudioIndex = selectedAudioIndex
    audioTracks = ctrl.getAudioTracks()
    subtitleTracks = ctrl.getSubtitleTracks()
    val selectedAudio = audioTracks.firstOrNull { it.isSelected }
    if (selectedAudio != null) selectedAudioIndex = selectedAudio.index
    val selectedSub = subtitleTracks.firstOrNull { it.isSelected }
    if (selectedSub != null && !useCustomSubtitles) selectedSubtitleIndex = selectedSub.index
    if (!playbackSnapshot.isLoading) {
        hasScannedTextTracksOnce = true
    }

    if (selectedAudioIndex != previousAudioIndex && !isUserExplicitSubtitleSelection) {
        preferredSubtitleSelectionApplied = false
    }

    val subtitlePreferenceReady = restorePersistedTrackPreferenceIfNeeded()

    val preferredAudioTargets = preferredAudioLanguageTargets

    applyPreferredAudioTrack(preferredAudioTargets)

    if (subtitlePreferenceReady && (preferredAudioSelectionApplied || audioTracks.isEmpty())) {
        tryAutoSelectPreferredSubtitleFromAvailableTracks(preferredAudioTargets)
    }

    // The engine may have just switched: restore the selection captured before the switch.
    applyPendingEngineSwitchTrackPreference()
}

private fun PlayerScreenRuntime.tryAutoSelectPreferredSubtitleFromAvailableTracks(
    preferredAudioTargets: List<String>,
) {
    if (isUserExplicitSubtitleSelection) return

    val preferredSubtitleLanguage = normalizeLanguageCode(
        playerSettingsUiState.preferredSubtitleLanguage,
    )
    val preferredSubtitleTargets = if (
        preferredSubtitleLanguage == SubtitleLanguageOption.NONE ||
        preferredSubtitleLanguage == SubtitleLanguageOption.FORCED
    ) {
        emptyList()
    } else {
        resolvePreferredSubtitleLanguageTargets(
            preferredSubtitleLanguage = playerSettingsUiState.preferredSubtitleLanguage,
            secondaryPreferredSubtitleLanguage = playerSettingsUiState.secondaryPreferredSubtitleLanguage,
            deviceLanguages = DeviceLanguagePreferences.preferredLanguageCodes(),
        )
    }
    val primaryTarget = preferredSubtitleTargets.firstOrNull()

    val selectedAudioTrack = audioTracks.firstOrNull { track -> track.index == selectedAudioIndex }
        ?: audioTracks.firstOrNull { it.isSelected }
    val selectionPlan = resolveSubtitleAutoSelectionPlan(
        selectedAudioTrack = selectedAudioTrack,
        preferredAudioTargets = preferredAudioTargets,
        preferredSubtitleTargets = preferredSubtitleTargets,
        useForcedSubtitles = subtitleStyle.useForcedSubtitles,
    )
    if (selectionPlan == null) {
        if (preferredSubtitleSelectionApplied) return
        disableAutomaticSubtitleSelection()
        return
    }
    if (selectionPlan.targets.isEmpty()) {
        if (preferredSubtitleSelectionApplied) return
        disableAutomaticSubtitleSelection()
        preferredSubtitleSelectionApplied = true
        return
    }

    val subtitleRegex = playerSettingsUiState.subtitleSelectionRegexOrNull()
    // While add-ons are still loading a regex match may arrive later, so keep the automatic
    // selection "unfinished" and let the addon effects re-run this function.
    val addonSubtitleFetchSuppressed =
        (activeSourceUrl.startsWith("file:") && externalSubtitles.isNotEmpty()) || isNetworkOffline()
    val addonSubtitlesDiscoveryPending = !addonSubtitleFetchSuppressed &&
        addonSubtitleFetchKey != null &&
        (autoFetchedAddonSubtitlesForKey == null || isLoadingAddonSubtitles)
    val deferSubtitleSelectionCompletion = subtitleRegex != null &&
        selectionPlan.mode == SubtitleAutoSelectionMode.NORMAL_ONLY &&
        addonSubtitlesDiscoveryPending
    if (subtitleRegex != null && selectionPlan.mode == SubtitleAutoSelectionMode.NORMAL_ONLY) {
        val currentAddon = selectedAddonSubtitle
        val currentInternalTrack = subtitleTracks.firstOrNull { it.index == selectedSubtitleIndex }
            ?: subtitleTracks.firstOrNull { it.isSelected }
        val currentAddonMatchesRegex = currentAddon != null &&
            selectionPlan.targets.any { addonSubtitleMatchesLanguage(currentAddon, it) } &&
            matchesSubtitleSelectionRegex(currentAddon, subtitleRegex)

        if (!currentAddonMatchesRegex) {
            val regexAddonMatch = findRegexMatchingAddonSubtitle(
                subtitles = addonSubtitles,
                targets = selectionPlan.targets,
                regex = subtitleRegex,
                excludeForced = subtitleStyle.useForcedSubtitles,
            )
            if (regexAddonMatch != null) {
                selectedAddonSubtitleId = regexAddonMatch.selectionKey
                selectedSubtitleIndex = -1
                useCustomSubtitles = true
                if (!maybeAutoSyncPreferredSubtitleAtStart(regexAddonMatch)) {
                    playerController?.setSubtitleUri(regexAddonMatch.url)
                }
                preferredSubtitleSelectionApplied = !deferSubtitleSelectionCompletion
                return
            }
        }

        // Keep an existing regex match (addon or built-in) instead of switching on every
        // addon update. Addon matches are still preferred over built-in tracks above.
        val currentInternalMatchesRegex = currentInternalTrack != null &&
            selectionPlan.targets.any { subtitleTrackMatchesLanguage(currentInternalTrack, it) } &&
            matchesSubtitleSelectionRegex(currentInternalTrack, subtitleRegex)
        if (currentAddonMatchesRegex || currentInternalMatchesRegex) {
            preferredSubtitleSelectionApplied = !deferSubtitleSelectionCompletion
            return
        }
    }

    if (preferredSubtitleSelectionApplied) {
        val currentSelectedLang = when {
            selectedAddonSubtitle != null -> selectedAddonSubtitle?.language
            selectedSubtitleIndex >= 0 -> subtitleTracks.firstOrNull { it.index == selectedSubtitleIndex }?.language
            else -> null
        }
        val isPrimarySatisfied = primaryTarget != null && currentSelectedLang != null &&
            SubtitleLanguageMatching.matchesLanguageCode(currentSelectedLang, primaryTarget)
        val hasBetterAddonMatch = !isPrimarySatisfied && primaryTarget != null &&
            addonSubtitles.any { SubtitleLanguageMatching.matchesLanguageCode(it.language, primaryTarget) }
        if (!hasBetterAddonMatch) return
    }

    val internalIndex = findPreferredSubtitleTrackIndex(
        tracks = subtitleTracks,
        targets = selectionPlan.targets,
        mode = selectionPlan.mode,
        selectedAudioTrack = selectedAudioTrack,
        regex = subtitleRegex,
    )

    if (subtitleRegex != null && selectionPlan.mode == SubtitleAutoSelectionMode.NORMAL_ONLY) {
        val addonFallback = findFirstPreferredAddonSubtitle(
            subtitles = addonSubtitles,
            targets = selectionPlan.targets,
            excludeForced = subtitleStyle.useForcedSubtitles,
        )
        if (addonFallback != null) {
            val addonTargetPosition = addonFallback.preferredSubtitleTargetPosition(selectionPlan.targets)
            val internalTargetPosition = internalIndex.takeIf { it >= 0 }
                ?.let { subtitleTracks[it].preferredSubtitleTargetPosition(selectionPlan.targets) }
                ?: Int.MAX_VALUE
            val internalMatchesRegex = internalIndex >= 0 &&
                matchesSubtitleSelectionRegex(subtitleTracks[internalIndex], subtitleRegex)
            val addonFallbackWins = addonTargetPosition < internalTargetPosition ||
                (addonTargetPosition == internalTargetPosition && !internalMatchesRegex)
            if (addonFallbackWins) {
                // Wait for primary-language add-ons instead of settling on a secondary one.
                if (addonTargetPosition > 0 && addonSubtitlesDiscoveryPending) return
                val alreadySelected = useCustomSubtitles &&
                    selectedAddonSubtitle?.selectionKey == addonFallback.selectionKey
                if (!alreadySelected) {
                    selectedAddonSubtitleId = addonFallback.selectionKey
                    selectedSubtitleIndex = -1
                    useCustomSubtitles = true
                    if (!maybeAutoSyncPreferredSubtitleAtStart(addonFallback)) {
                        playerController?.setSubtitleUri(addonFallback.url)
                    }
                }
                preferredSubtitleSelectionApplied = !deferSubtitleSelectionCompletion
                return
            }
        }
    }

    if (internalIndex >= 0 && hasScannedTextTracksOnce) {
        val matchedTrack = subtitleTracks[internalIndex]
        val trackVariant = SubtitleLanguageMatching.detectTrackLanguageVariant(
            language = matchedTrack.language,
            name = matchedTrack.label,
            trackId = matchedTrack.id,
        )
        val matchedTargetPosition = selectionPlan.targets.indexOfFirst { target ->
            val normalizedTarget = SubtitleLanguageMatching.normalizeLanguageCode(target)
            trackVariant == normalizedTarget ||
                SubtitleLanguageMatching.matchesLanguageCode(trackVariant, target)
        }
        if (matchedTargetPosition > 0 && addonSubtitlesDiscoveryPending) {
            return
        }
        if (matchedTargetPosition > 0 && !isLoadingAddonSubtitles) {
            val primaryAddonMatch = addonSubtitles.firstOrNull { subtitle ->
                SubtitleLanguageMatching.matchesLanguageCode(subtitle.language, selectionPlan.targets.first())
            }
            if (primaryAddonMatch != null) {
                preferredSubtitleSelectionApplied = !deferSubtitleSelectionCompletion
                selectedAddonSubtitleId = primaryAddonMatch.selectionKey
                selectedSubtitleIndex = -1
                useCustomSubtitles = true
                if (!maybeAutoSyncPreferredSubtitleAtStart(primaryAddonMatch)) { // AutoSync hook
                    playerController?.setSubtitleUri(primaryAddonMatch.url)
                }
                return
            }
        }
        preferredSubtitleSelectionApplied = !deferSubtitleSelectionCompletion
        if (selectedSubtitleIndex != internalIndex || selectedAddonSubtitleId != null) {
            if (useCustomSubtitles) {
                playerController?.clearExternalSubtitleAndSelect(internalIndex)
            } else {
                playerController?.selectSubtitleTrack(internalIndex)
            }
            selectedSubtitleIndex = internalIndex
            selectedAddonSubtitleId = null
            useCustomSubtitles = false
        }
        return
    }

    if (selectionPlan.mode == SubtitleAutoSelectionMode.FORCED_ONLY) {
        val requiredForcedTarget = selectionPlan.targets.firstOrNull() ?: return
        if (!hasScannedTextTracksOnce) return
        if (isLoadingAddonSubtitles) {
            val currentTrack = subtitleTracks.firstOrNull { it.index == selectedSubtitleIndex }
            // The player may auto-select another language's forced track; keep only the wanted one.
            val keepCurrentTrack = currentTrack != null && currentTrack.isForced &&
                subtitleTrackMatchesLanguage(currentTrack, requiredForcedTarget)
            if (currentTrack != null && !keepCurrentTrack) {
                disableAutomaticSubtitleSelection()
            }
            return
        }
        val forcedAddonMatch = if (selectedAudioTrack != null) {
            addonSubtitles.firstOrNull { subtitle ->
                addonSubtitleIsForced(subtitle) &&
                    addonSubtitleMatchesLanguage(subtitle, requiredForcedTarget) &&
                    addonSubtitleMatchesSelectedAudioLanguage(subtitle, selectedAudioTrack)
            }
        } else {
            null
        }
        preferredSubtitleSelectionApplied = true
        if (forcedAddonMatch != null) {
            selectedAddonSubtitleId = forcedAddonMatch.selectionKey
            selectedSubtitleIndex = -1
            useCustomSubtitles = true
            playerController?.setSubtitleUri(forcedAddonMatch.url)
        } else {
            disableAutomaticSubtitleSelection()
        }
        return
    }

    val selectedAddon = selectedAddonSubtitle
    val selectedAddonMatchesTarget = selectedAddon != null &&
        (!subtitleStyle.useForcedSubtitles || !addonSubtitleIsForced(selectedAddon)) &&
        selectionPlan.targets.any { target ->
            SubtitleLanguageMatching.matchesLanguageCode(selectedAddon.language, target)
        }
    if (selectedAddonMatchesTarget && selectedAddon != null) {
        val selectedMatchesPrimary = SubtitleLanguageMatching.matchesLanguageCode(
            selectedAddon.language,
            selectionPlan.targets.first(),
        )
        if (selectedMatchesPrimary) {
            preferredSubtitleSelectionApplied = !deferSubtitleSelectionCompletion
            maybeAutoSyncPreferredSubtitleAtStart(selectedAddon) // AutoSync hook
            return
        }
    }

    if (!hasScannedTextTracksOnce) return
    if (playbackSnapshot.isLoading) return

    val addonMatch = selectionPlan.targets.firstNotNullOfOrNull { target ->
        addonSubtitles.firstOrNull { subtitle ->
            (!subtitleStyle.useForcedSubtitles || !addonSubtitleIsForced(subtitle)) &&
                SubtitleLanguageMatching.matchesLanguageCode(subtitle.language, target)
        }
    }
    if (addonMatch != null) {
        preferredSubtitleSelectionApplied = !deferSubtitleSelectionCompletion
        val alreadySelected = useCustomSubtitles &&
            selectedAddonSubtitle?.selectionKey == addonMatch.selectionKey
        if (!alreadySelected) {
            selectedAddonSubtitleId = addonMatch.selectionKey
            selectedSubtitleIndex = -1
            useCustomSubtitles = true
            if (!maybeAutoSyncPreferredSubtitleAtStart(addonMatch)) { // AutoSync hook
                playerController?.setSubtitleUri(addonMatch.url)
            }
        }
    } else if (!preferredSubtitleSelectionApplied) {
        disableAutomaticSubtitleSelection()
        // Slower add-ons may still return a match, so only finish once loading is done.
        preferredSubtitleSelectionApplied = !deferSubtitleSelectionCompletion && !isLoadingAddonSubtitles
    }
}

private fun PlayerScreenRuntime.disableAutomaticSubtitleSelection() {
    if (selectedSubtitleIndex != -1 || subtitleTracks.any { it.isSelected }) {
        playerController?.selectSubtitleTrack(-1)
    }
    selectedSubtitleIndex = -1
    selectedAddonSubtitleId = null
    useCustomSubtitles = false
}
