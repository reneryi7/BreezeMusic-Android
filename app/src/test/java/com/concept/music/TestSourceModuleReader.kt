package com.concept.music

import java.io.File
import java.nio.charset.Charset

/**
 * 模块化代码拆分静态契约测试聚合读取辅助器：
 * 当架构/UI/安全回归测试按历史主文件路径读取源码时，自动聚合同一业务模块拆分出的同目录/子包文件，
 * 确保在不削弱任何静态安全断言与 UI 契约断言的前提下兼容高内聚多文件工程结构。
 */
private val SPLIT_MODULE_SIBLINGS: Map<String, List<String>> = mapOf(
    "data/kugou/MusicRepository.kt" to listOf(
        "data/kugou/MusicRepoPlaybackResolver.kt",
        "data/kugou/MusicRepoPlaylistApi.kt",
        "data/kugou/playlist/MusicRepoPlaylistSongsFetcher.kt",
        "data/kugou/MusicRepoMetadataEnricher.kt",
        "data/kugou/MusicRepoSearchApi.kt",
        "data/kugou/MusicRepoCatalogApi.kt",
        "data/kugou/MusicRepoDiscoverAndRankApi.kt",
        "data/kugou/MusicRepoDiscoverCurationApi.kt",
        "data/kugou/MusicRepoFmAndRecommendApi.kt",
        "data/kugou/MusicRepoUserAssetsApi.kt",
        "data/kugou/MusicRepoCommentsApi.kt",
        "data/kugou/MusicRepoSongParserAndShare.kt"
    ),
    "data/kugou/MusicRepoPlaylistApi.kt" to listOf(
        "data/kugou/playlist/MusicRepoPlaylistSongsFetcher.kt"
    ),
    "data/kugou/KugouExtendedApis.kt" to listOf(
        "data/kugou/KugouSearchVersionAndLyricApi.kt",
        "data/kugou/KugouPlaylistCloudSyncApi.kt",
        "data/kugou/KugouDailyHistoryApi.kt",
        "data/kugou/KugouResourceCommentsApi.kt",
        "data/kugou/KugouCloudDiskApi.kt",
        "data/kugou/KugouListenRankAndPrefApi.kt",
        "data/kugou/KugouLoginDevicesApi.kt"
    ),
    "util/SecurityGuards.kt" to listOf(
        "util/NetworkSecurityGuards.kt",
        "util/FileAndImageSecurityGuards.kt",
        "util/IpcAndWindowSecurityGuards.kt",
        "util/BoundedLruCache.kt"
    ),
    "data/recommendation/PersonalRecommendationEngine.kt" to listOf(
        "data/recommendation/engine/RecommendationDedupeAndSampling.kt",
        "data/recommendation/engine/RecommendationCandidateAggregator.kt",
        "data/recommendation/engine/RecommendationQuotaAndMmrExt.kt"
    ),
    "service/PlaybackService.kt" to listOf(
        "service/HeadsetMediaButtonController.kt",
        "service/CarLyricForwardingPlayer.kt",
        "service/ServiceSleepTimerController.kt",
        "service/PlaybackServiceCarBrowseDelegate.kt",
        "service/playback/AudioOnlyMediaFactories.kt",
        "service/playback/PlaybackPolicyAndNotificationLayout.kt",
        "service/playback/PlaybackHardwareAndFocusExt.kt",
        "service/playback/PlaybackLiveLyricAndFgsExt.kt"
    ),
    "service/SystemLyricBridge.kt" to listOf(
        "service/DesktopLyricLayoutEngine.kt",
        "service/NativeDesktopLyricView.kt",
        "service/lyric/DesktopLyricCanvasControlsExt.kt"
    ),
    "service/NativeDesktopLyricView.kt" to listOf(
        "service/lyric/DesktopLyricCanvasControlsExt.kt"
    ),
    "service/AudioEffectManager.kt" to listOf(
        "service/AudioEffectPresetsAndModels.kt",
        "service/OfficialEffectAssetStore.kt",
        "service/PartitionedFftConvolver.kt",
        "service/dsp/AudioEffectOfficialCatalogExt.kt",
        "service/dsp/AudioEffectPeqEngine.kt",
        "service/dsp/AudioEffectPersistenceExt.kt"
    ),
    "service/ConceptMasteringAudioProcessor.kt" to listOf(
        "service/BiquadStereoFilter.kt",
        "service/dsp/PcmBlockConverter.kt",
        "service/dsp/MasteringCoefficientUpdater.kt"
    ),
    "service/LocalAudioMetadataParser.kt" to listOf(
        "service/LocalFlacAndOggParser.kt",
        "service/LocalMp3AndWavParser.kt",
        "service/LocalMp4AtomParser.kt"
    ),
    "service/CarSessionManager.kt" to listOf(
        "service/CarSessionModelsAndDetector.kt"
    ),
    "service/MusicDownloadManager.kt" to listOf(
        "service/MusicDownloadModelsAndStorage.kt"
    ),
    "widget/BreezeWidgetRenderer.kt" to listOf(
        "widget/BreezeWidgetArtworkRenderer.kt",
        "widget/BreezeWidgetIconRenderer.kt"
    ),
    "MainActivity.kt" to listOf(
        "ui/navigation/MainAppScaffold.kt",
        "ui/navigation/scaffold/MainScaffoldNavigationHelpers.kt",
        "ui/navigation/scaffold/MainHomeTabsStage.kt",
        "ui/navigation/MainGlobalOverlaysHost.kt"
    ),
    "ui/navigation/MainAppScaffold.kt" to listOf(
        "ui/navigation/scaffold/MainScaffoldNavigationHelpers.kt",
        "ui/navigation/scaffold/MainHomeTabsStage.kt"
    ),
    "ui/viewmodel/MusicPlayerViewModel.kt" to listOf(
        "ui/viewmodel/PlayerUiModels.kt",
        "ui/viewmodel/MusicPlayerQueueAndHistoryExt.kt",
        "ui/viewmodel/player/MusicPlayerPlaybackCoreExt.kt",
        "ui/viewmodel/player/MusicPlayerPersistenceExt.kt",
        "ui/viewmodel/MusicPlayerCommentsAndSettingsExt.kt"
    ),
    "ui/viewmodel/MusicPlayerQueueAndHistoryExt.kt" to listOf(
        "ui/viewmodel/player/MusicPlayerPersistenceExt.kt"
    ),
    "ui/viewmodel/HomeViewModel.kt" to listOf(
        "ui/viewmodel/home/HomePersonalFmFeedbackExt.kt",
        "ui/viewmodel/home/HomeDiscoverCurationExt.kt"
    ),
    "ui/viewmodel/LibraryViewModel.kt" to listOf(
        "ui/viewmodel/LibraryPlaylistCrudExt.kt",
        "ui/viewmodel/LibraryAuthControllerExt.kt",
        "ui/viewmodel/LibraryPlaylistCoverAndOrderExt.kt",
        "ui/viewmodel/LibraryCloudRankAndLocalExt.kt",
        "ui/viewmodel/library/LibrarySyncAndSectionExt.kt"
    ),
    "ui/home/HomeScreen.kt" to listOf(
        "ui/home/DailyRecommendScreen.kt",
        "ui/home/PersonalFmStageCard.kt",
        "ui/home/HomeSectionCards.kt",
        "ui/home/DiscoverPlaylistCurationSection.kt",
        "ui/home/curation/DiscoverCurationStateAndSort.kt",
        "ui/home/curation/DiscoverCurationPickerSheets.kt",
        "ui/home/InspirationPlaylistScreen.kt",
        "ui/home/curation/InspirationScenePanes.kt"
    ),
    "ui/home/DiscoverPlaylistCurationSection.kt" to listOf(
        "ui/home/curation/DiscoverCurationStateAndSort.kt",
        "ui/home/curation/DiscoverCurationPickerSheets.kt"
    ),
    "ui/home/InspirationPlaylistScreen.kt" to listOf(
        "ui/home/curation/InspirationScenePanes.kt"
    ),
    "ui/home/RankAndNewSongScreens.kt" to listOf(
        "ui/home/NewSongExpressScreen.kt",
        "ui/home/RankDetailScreen.kt",
        "ui/home/curation/RankPickerSheets.kt"
    ),
    "ui/comment/CommentsScreen.kt" to listOf(
        "ui/comment/CommentTreeEngine.kt",
        "ui/comment/CommentFloorAndDialogueScreens.kt",
        "ui/comment/CommentCardsAndImagePreview.kt",
        "ui/comment/CommentImageAndComposer.kt",
        "ui/comment/ResourceCommentsScreen.kt"
    ),
    "ui/library/PlaylistDetailScreen.kt" to listOf(
        "ui/library/detail/PlaylistSortAndSelectionHelpers.kt",
        "ui/library/detail/PlaylistDetailDialogsHost.kt",
        "ui/library/PlaylistDetailHeaderAndHero.kt",
        "ui/library/detail/PlaylistSpecialEditorialHero.kt",
        "ui/library/PlaylistDetailSheetsAndDragRow.kt"
    ),
    "ui/library/PlaylistDetailHeaderAndHero.kt" to listOf(
        "ui/library/detail/PlaylistSpecialEditorialHero.kt"
    ),
    "ui/library/LocalMusicTabContent.kt" to listOf(
        "ui/library/LocalMusicComponents.kt"
    ),
    "ui/library/LibraryScreen.kt" to listOf(
        "ui/library/LibraryScreenComponents.kt"
    ),
    "ui/library/CloudDiskScreen.kt" to listOf(
        "ui/library/CloudDiskComponents.kt",
        "ui/library/cloud/CloudDiskSongRowAndDialogs.kt",
        "ui/library/CloudDiskUploadComponents.kt"
    ),
    "ui/library/CloudDiskComponents.kt" to listOf(
        "ui/library/cloud/CloudDiskSongRowAndDialogs.kt"
    ),
    "ui/library/ListenRankScreen.kt" to listOf(
        "ui/library/ListenRankComponents.kt"
    ),
    "ui/library/ArtistDetailScreen.kt" to listOf(
        "ui/library/ArtistDetailComponents.kt"
    ),
    "ui/settings/SettingsScreen.kt" to listOf(
        "ui/settings/sections/SettingsAppearanceAndQualitySection.kt",
        "ui/settings/sections/SettingsPlaybackControlSection.kt",
        "ui/settings/AppUpdateChecker.kt",
        "ui/settings/SettingsSharedComponents.kt",
        "ui/settings/SettingsSearchCatalog.kt"
    ),
    "ui/settings/SettingsChangelogAndAbout.kt" to listOf(
        "ui/settings/ChangelogHistoryData.kt",
        "ui/settings/SettingsFeedbackGuideSection.kt"
    ),
    "ui/settings/SettingsDownloadAndPermissions.kt" to listOf(
        "ui/settings/SettingsStorageAndPermissionsSection.kt"
    ),
    "ui/settings/SettingsWidgetStudioSection.kt" to listOf(
        "ui/settings/WidgetOemPinGuidanceDialog.kt",
        "ui/settings/WidgetLivePreviewCards.kt"
    ),
    "ui/components/NowPlayingAmbientBackgroundEngine.kt" to listOf(
        "ui/components/ambient/AmbientBackgroundModels.kt",
        "ui/components/ambient/AmbientBackgroundSimulation.kt",
        "ui/components/ambient/AmbientAgslRenderers.kt",
        "ui/components/ambient/AmbientShaderPool.kt"
    ),
    "ui/components/ImmersiveFadeCoverStage.kt" to listOf(
        "ui/components/player/ImmersiveBackgroundVeilEngine.kt",
        "ui/components/player/ImmersivePortraitControls.kt"
    ),
    "ui/components/NowPlayingTurntableAndCover.kt" to listOf(
        "ui/components/player/RoundedSquareCoverEngine.kt"
    ),
    "ui/components/NowPlayingSheet.kt" to listOf(
        "ui/components/CoverPaletteExtractor.kt",
        "ui/components/NowPlayingPortraitSections.kt",
        "ui/components/player/NowPlayingSheetHeaderAndHelpers.kt"
    ),
    "ui/components/LyricPosterDialog.kt" to listOf(
        "ui/components/LyricPosterLivePreview.kt",
        "ui/components/LyricPosterCanvasExporter.kt"
    ),
    "ui/components/NowPlayingDialogs.kt" to listOf(
        "ui/components/LyricSettingsSheet.kt",
        "ui/components/PlayerMoreControlSheet.kt"
    ),
    "ui/components/AudioEffectDialog.kt" to listOf(
        "ui/components/SoundEffectTuningScreen.kt",
        "ui/components/AcousticFieldTuningTab.kt",
        "ui/components/ProfessionalEqualizerPage.kt",
        "ui/components/audioeffect/SoundCenterLibraryTabs.kt",
        "ui/components/audioeffect/SoundCenterSharedCards.kt"
    ),
    "ui/components/LandscapePlayerPage.kt" to listOf(
        "ui/components/LandscapePlayerControlDock.kt"
    ),
    "ui/components/NowPlayingDedicatedLyricPage.kt" to listOf(
        "ui/components/DedicatedLyricBottomControls.kt"
    ),
    "ui/components/PlayQueueBottomSheet.kt" to listOf(
        "ui/components/RecentQueuesDeckSection.kt"
    ),
    "ui/components/NowPlayingCanvasControls.kt" to listOf(
        "ui/components/NowPlayingPlumpIcons.kt",
        "ui/components/player/CometTailProgressBarEngine.kt"
    ),
    "ui/components/FloatingLyricOverlay.kt" to listOf(
        "ui/components/FloatingLyricControlsAndIcons.kt"
    ),
    "ui/search/SearchScreen.kt" to listOf(
        "ui/search/SearchComplexAndResultCards.kt"
    ),
    "ui/theme/Theme.kt" to listOf(
        "ui/theme/CoverColorRolesEngine.kt",
        "ui/theme/ConceptInteractiveModifiers.kt"
    ),
    "ui/car/CarCockpitStage.kt" to listOf(
        "ui/car/CarAlternateStages.kt"
    ),
    "ui/car/CarSourceGlassDrawer.kt" to listOf(
        "ui/car/CarDrawerItemComponents.kt"
    )
)

fun File.readModuleSourceText(charset: Charset = Charsets.UTF_8): String {
    val normPath = absolutePath.replace('\\', '/')
    val baseMarker = "/com/concept/music/"
    val markerIdx = normPath.lastIndexOf(baseMarker)
    if (markerIdx < 0 || !normPath.endsWith(".kt")) {
        return readText(charset)
    }
    val pkgRootDir = File(normPath.substring(0, markerIdx + baseMarker.length))
    val relKey = normPath.substring(markerIdx + baseMarker.length)
    val siblings = SPLIT_MODULE_SIBLINGS[relKey] ?: return readText(charset)

    return buildString {
        if (this@readModuleSourceText.exists()) {
            append(this@readModuleSourceText.readText(charset))
        }
        for (sibRel in siblings) {
            val sibFile = File(pkgRootDir, sibRel)
            if (sibFile.exists()) {
                append('\n')
                append(sibFile.readText(charset))
            }
        }
    }
}
