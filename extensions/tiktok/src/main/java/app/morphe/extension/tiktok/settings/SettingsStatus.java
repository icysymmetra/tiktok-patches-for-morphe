/*
 * Forked from:
 * https://github.com/ReVanced/revanced-patches/blob/377d4e15016296b45d809697f7f69bce74badd3a/extensions/tiktok/src/main/java/app/revanced/extension/tiktok/settings/SettingsStatus.java
 * Mirror, since GitHub blocks the original: https://gitlab.com/ReVanced/revanced-patches/-/blob/main/extensions/tiktok/src/main/java/app/revanced/extension/tiktok/settings/SettingsStatus.java
 */

package app.morphe.extension.tiktok.settings;

import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.download.SavedStickerSaves;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

public class SettingsStatus {
    public static boolean regionSpoofEnabled;
    public static void enableRegionSpoof() { regionSpoofEnabled = true; }
    public static boolean networkProxyEnabled;
    public static void enableNetworkProxy() { networkProxyEnabled = true; }
    public static boolean foldableSplitViewEnabled;
    public static void enableFoldableSplitView() { foldableSplitViewEnabled = true; }
    public static boolean splitPanelSideEnabled;
    public static void enableSplitPanelSide() { splitPanelSideEnabled = true; }
    public static boolean splitPanelWidthEnabled;
    public static void enableSplitPanelWidth() { splitPanelWidthEnabled = true; }
    public static boolean subtitleToolsEnabled;
    public static void enableSubtitleTools() { subtitleToolsEnabled = true; }
    public static boolean captionsAvailableEnabled;
    public static void enableCaptionsAvailable() { captionsAvailableEnabled = true; }
    public static boolean promoSkipEnabled;
    public static void enablePromoSkip() { promoSkipEnabled = true; }
    public static boolean screenCaptureEnabled;
    public static void enableScreenCapture() { screenCaptureEnabled = true; }
    // Volatile because FeatureGateLearnMode reads it before taking its monitor, on TikTok's own
    // gate threads, to decide whether the monitor is needed at all.
    public static volatile boolean featureGateRecorderEnabled;
    public static void enableFeatureGateRecorder() { featureGateRecorderEnabled = true; }
    public static boolean automaticClearDisplayEnabled;
    public static void enableAutomaticClearDisplay() { automaticClearDisplayEnabled = true; }
    public static boolean playbackQualityEnabled;
    public static boolean playbackSpeedEnabled;
    public static void enablePlaybackSpeed() { playbackSpeedEnabled = true; }
    public static boolean autoAdvanceEnabled;
    public static boolean forceShowAutoScrollEnabled;
    public static void enableForceShowAutoScroll() { forceShowAutoScrollEnabled = true; }
    public static void enableAutoAdvance() { autoAdvanceEnabled = true; }
    public static void enablePlaybackQuality() { playbackQualityEnabled = true; }
    public static boolean sdrPlaybackEnabled;
    public static void enableSdrPlayback() { sdrPlaybackEnabled = true; }
    public static boolean h264PlaybackEnabled;
    public static void enableH264Playback() { h264PlaybackEnabled = true; }
    public static boolean advancedDownloadsEnabled;
    public static void enableAdvancedDownloads() { advancedDownloadsEnabled = true; }
    public static boolean doubleTapEnabled;
    public static void enableDoubleTap() { doubleTapEnabled = true; }
    public static boolean swipeLeftEnabled;
    public static void enableSwipeLeft() { swipeLeftEnabled = true; }
    public static boolean longPressEnabled;
    public static void enableLongPress() { longPressEnabled = true; }
    public static boolean confirmInteractionsEnabled;
    public static void enableConfirmInteractions() { confirmInteractionsEnabled = true; }
    public static boolean feedFilterEnabled = false;
    /** The LIVE feed's page handler was found, so its rows have something to act on. */
    public static boolean liveFeedFilterEnabled = false;
    public static boolean feedNavigationEnabled = false;
    public static boolean commentTranslationEnabled = false;
    public static boolean dmTranslationPreviewEnabled = false;
    public static boolean receivedDmTranslationPreviewEnabled = false;
    public static boolean hideCommentQuickReactionsEnabled = false;
    public static boolean copyCommentsWithoutUsernameEnabled = false;
    public static boolean downloadEnabled = false;
    public static boolean customOfflineVideosEnabled = false;
    public static boolean simSpoofEnabled = false;
    public static boolean captchaPopupSuppressionEnabled = false;
    public static boolean promotionalBannersEnabled = false;
    public static boolean profileShortcutsEnabled = false;
    public static boolean popupLabelsEnabled = false;
    /** Block popups found the wind-down triggers' checks on this build and hooked them. */
    public static boolean windDownScreensEnabled = false;
    /** Feed tab navigation found the bottom tab icons' names on this build and hooked them. */
    public static boolean bottomTabLabelsEnabled = false;
    /** Feed tab navigation found the App AB class's typed object getter, which the bar's layout comes through. */
    public static boolean discoverTabEnabled = false;
    /** Playback speed found the on-screen player's progress report, so a strip can drag the speed. */
    public static boolean liveSpeedEnabled = false;
    public static boolean longPressSpeedLockEnabled = false;
    public static boolean disableLongPressQuickShareEnabled = false;
    public static boolean disableLongPressRepostEnabled = false;
    public static boolean nonPersonalizedSearchEnabled = false;
    public static boolean hideSearchSuggestionsEnabled = false;
    public static boolean searchAutoplayEnabled = false;
    public static boolean hdUploadEnabled = false;
    /** Feed filter found the camera's AI Cast gate, so Hide the AI Cast button has a hook. */
    public static boolean aiCastEntranceEnabled = false;
    public static boolean liveSearchEnabled = false;
    public static boolean seekbarThumbnailEnabled = false;
    public static boolean stopVideoLoopingEnabled = false;
    public static boolean fullScreenHoldEnabled = false;
    public static boolean fullScreenNextVideosEnabled = false;
    public static boolean storyControlsEnabled = false;
    public static boolean liveControlsEnabled = false;
    public static boolean keepPulledSoundsEnabled = false;
    public static boolean originalAudioEnabled = false;
    public static boolean pictureInPictureEnabled = false;
    public static boolean resumeVideoAfterScrollEnabled = false;
    public static boolean externalBrowserEnabled = false;
    public static boolean alwaysShowPublishDateEnabled = false;
    public static boolean systemFontEnabled = false;
    public static boolean smallerTextSizesEnabled = false;
    public static boolean uiScaleEnabled = false;
    public static boolean turnOffHapticsEnabled = false;
    public static boolean amoledDarkModeEnabled = false;
    public static boolean accentPickEnabled = false;
    public static boolean lynxTextPickEnabled = false;
    public static boolean reactionPickEnabled = false;
    public static boolean liteDarkModeEnabled = false;
    public static boolean screenTransitionsEnabled = false;
    public static boolean appIconPickerEnabled = false;
    public static boolean diagnosticsEnabled = false;
    public static boolean blockAuthorEnabled = false;
    public static boolean soundPageBlockEnabled = false;
    public static boolean hideSoundPageButtonsEnabled = false;
    public static boolean authorRegionEnabled = false;
    public static boolean sensitiveWarningsEnabled = false;
    /** Skip content warnings found Aweme's risk model getter, so the unverified notices switch works. */
    public static boolean unverifiedNoticesEnabled = false;
    /** Skip content warnings found the Know the facts banner gate and share prompt, so the Check your sources switch works. */
    public static boolean checkYourSourcesEnabled = false;
    public static boolean notInterestedEnabled = false;

    public static void enableNotInterested() {
        notInterestedEnabled = true;
    }
    public static boolean feedMuteEnabled = false;

    public static void enableFeedMute() {
        feedMuteEnabled = true;
    }
    public static boolean backgroundPlayEnabled = false;

    public static void enableBackgroundPlay() {
        backgroundPlayEnabled = true;
    }
    /** TikTok Lite's own background play (#611): one switch, no replay or menu row. */
    public static boolean liteBackgroundPlayEnabled = false;

    public static void enableLiteBackgroundPlay() {
        liteBackgroundPlayEnabled = true;
    }
    public static boolean inboxFilterEnabled = false;
    public static boolean inboxFilterTabsEnabled = false;
    public static boolean messageSearchRebuildEnabled = false;
    public static boolean pinMoreChatsEnabled = false;
    public static boolean messageTimesEnabled = false;
    public static boolean keepChatPlaceEnabled = false;
    public static boolean activityLogEnabled = false;
    public static boolean videoFitEnabled = false;
    public static boolean refreshRateEnabled = false;
    public static boolean cameraBrightnessEnabled = false;
    public static boolean effectDeviceSpoofEnabled = false;
    public static boolean gameLiveDeviceEnabled = false;
    public static boolean launcherShortcutsEnabled = false;
    public static boolean firstLaunchSetupEnabled = false;
    public static boolean duetStitchEnabled = false;
    public static boolean notificationControlsEnabled = false;
    public static boolean keepUnsentEnabled = false;
    public static boolean suggestedVideoPushBlockEnabled = false;
    public static boolean autoStreakEnabled = false;
    public static boolean hideReadReceiptsEnabled = false;
    public static boolean hideSuggestedAccountsEnabled = false;
    public static boolean hideInboxStoriesEnabled = false;
    public static boolean chatDeclutterEnabled = false;
    public static boolean expandActivityListEnabled = false;
    public static boolean bundleActivityLikesEnabled = false;
    public static boolean splitActivityListEnabled = false;
    public static boolean commentToolsEnabled = false;
    public static boolean hideCommentEggsEnabled = false;
    public static boolean commentSortControlsEnabled = false;
    public static boolean commentsFullHeightEnabled = false;
    public static boolean videoOverlaysEnabled = false;
    public static boolean feedTextSizeEnabled = false;
    public static boolean shareSheetEnabled = false;
    public static boolean seenVideoFilterEnabled = false;
    public static boolean ghostModeEnabled = false;
    public static boolean disableTelemetryEnabled = false;
    public static boolean hideFeedFollowButtonEnabled = false;
    public static boolean hideFeedSaveButtonEnabled = false;
    public static boolean exactCountsEnabled = false;
    public static boolean engagementRateEnabled = false;
    public static boolean avatarRingsEnabled = false;
    public static boolean storyOverLiveEnabled = false;
    public static boolean lengthLimitsEnabled = false;
    public static boolean keepFavoritesTabEnabled = false;
    public static boolean followStatusEnabled = false;
    public static boolean copyIdsEnabled = false;
    public static boolean hideFeedLiveButtonEnabled = false;
    /** The side menu half of Hide feed LIVE button, which a build other than the declared one
     *  can leave out while the LIVE half still applies. */
    public static boolean hideFeedSidebarButtonEnabled = false;
    public static boolean hideFeedSearchButtonEnabled = false;
    public static boolean showSeekbarEnabled = false;
    /** Show the progress bar's extras, which a build other than the declared one can leave out
     *  while the bar itself still applies: the time and the bigger handle, the story seek bar and
     *  the sound preview seek bar. */
    public static boolean seekbarExtrasEnabled = false;
    public static boolean storySeekbarEnabled = false;
    public static boolean soundSeekbarEnabled = false;
    public static boolean sanitizeShareUrlsEnabled = false;
    public static boolean contactListBlockerEnabled = false;
    public static boolean searchHistoryEnabled = false;
    public static boolean watchHistoryEnabled = false;
    public static boolean installedAppsBlockerEnabled = false;
    public static boolean locationGovernorEnabled = false;
    public static boolean devicePrivacyGuardEnabled = false;
    public static boolean resourceGovernorEnabled = false;
    public static boolean browserPrivacyGuardEnabled = false;
    public static boolean cameraMicIndicatorEnabled = false;
    public static boolean storeIdentityEnabled = false;
    public static boolean appLockEnabled = false;

    public static void enableContactListBlocker() {
        contactListBlockerEnabled = true;
    }

    public static void enableSearchHistory() {
        searchHistoryEnabled = true;
    }

    public static void enableWatchHistory() {
        watchHistoryEnabled = true;
    }

    public static void enableInstalledAppsBlocker() {
        installedAppsBlockerEnabled = true;
    }

    public static void enableLocationGovernor() {
        locationGovernorEnabled = true;
    }

    public static void enableDevicePrivacyGuard() {
        devicePrivacyGuardEnabled = true;
    }

    public static void enableResourceGovernor() {
        resourceGovernorEnabled = true;
    }

    public static void enableBrowserPrivacyGuard() {
        browserPrivacyGuardEnabled = true;
    }

    public static void enableCameraMicIndicator() {
        cameraMicIndicatorEnabled = true;
    }

    public static void enableStoreIdentity() {
        storeIdentityEnabled = true;
    }

    public static void enableAppLock() {
        appLockEnabled = true;
    }

    public static void enableFeedFilter() {
        feedFilterEnabled = true;
    }

    /**
     * Feed filter hooked TikTok past the feed's items: search results and tabs, the Friends and
     * Following feeds, the offline videos list, the filtered count, and what's drawn around a
     * video (the search strip, the playlist bar, the event badge). TikTok Lite's Feed filter
     * (#48) only filters the feed's items, so its pages leave those rows out.
     */
    public static boolean fullFeedFilterEnabled = false;

    public static void enableFullFeedFilter() {
        fullFeedFilterEnabled = true;
    }

    public static void enableLiveFeedFilter() {
        liveFeedFilterEnabled = true;
    }

    public static void enableFeedNavigation() {
        feedNavigationEnabled = true;
    }

    /** Feed tab navigation found TikTok's press-twice-to-quit check and hooked it (#489). */
    public static boolean exitWithOneBackEnabled = false;

    public static void enableExitWithOneBack() {
        exitWithOneBackEnabled = true;
    }

    public static void enableCommentTranslation() {
        commentTranslationEnabled = true;
    }

    public static void enableDmTranslationPreview() {
        dmTranslationPreviewEnabled = true;
    }

    public static void enableReceivedDmTranslationPreview() {
        receivedDmTranslationPreviewEnabled = true;
    }

    /** Translate comments found the seven places TikTok reads its Don't translate list and hooked them. */
    public static boolean doNotAutoTranslateEnabled = false;

    public static void enableDoNotAutoTranslate() {
        doNotAutoTranslateEnabled = true;
    }

    /** Translate comments hooked the translation service's answer to which language to translate into. */
    public static boolean translateIntoEnabled = false;

    public static void enableTranslateInto() {
        translateIntoEnabled = true;
    }

    /** Translate comments hooked the gates and toggle behind TikTok's translate button in the comment header. */
    public static boolean commentTranslateButtonEnabled = false;

    public static void enableCommentTranslateButton() {
        commentTranslateButtonEnabled = true;
    }

    /** Translate comments hooked the two gates that hide the translation rows on TikTok's Language page. */
    public static boolean languagePageTranslationsEnabled = false;

    public static void enableLanguagePageTranslations() {
        languagePageTranslationsEnabled = true;
    }

    /** Translate comments hooked the read that takes translation off videos for some accounts. */
    public static boolean feedTranslationsEnabled = false;

    public static void enableFeedTranslations() {
        feedTranslationsEnabled = true;
    }

    /** Translate comments hooked the read of TikTok's Always translate that every video decision asks. */
    public static boolean videoAutoTranslateEnabled = false;

    public static void enableVideoAutoTranslate() {
        videoAutoTranslateEnabled = true;
    }

    public static void enableHideCommentQuickReactions() {
        hideCommentQuickReactionsEnabled = true;
    }

    public static void enableCopyCommentsWithoutUsername() {
        copyCommentsWithoutUsernameEnabled = true;
    }

    public static void enableDownload() {
        downloadEnabled = true;
    }

    /** Downloads put in the saved stickers read and the hook on a sticker added to Saved (#597). */
    public static boolean savedStickerSavesEnabled = false;

    public static void enableSavedStickerSaves() {
        savedStickerSavesEnabled = true;
        HookStatus.bound(SavedStickerSaves.HOOK_FAMILY, "add to Saved hooked");
    }

    /** Downloads found the Share to sheet TikTok opens after its own saves and hooked it. */
    public static boolean postDownloadShareSheetEnabled = false;

    public static void enablePostDownloadShareSheet() {
        postDownloadShareSheetEnabled = true;
    }

    public static void enableCustomOfflineVideos() {
        customOfflineVideosEnabled = true;
    }

    /** Custom offline videos limit found the offline lifetime on this build and hooked it. */
    public static boolean keepOfflineVideosEnabled = false;

    public static void enableKeepOfflineVideos() {
        keepOfflineVideosEnabled = true;
    }

    /** Custom offline videos limit found TikTok's watched-video clean-up on this build and hooked it. */
    public static boolean offlineWatchedDeleteEnabled = false;

    public static void enableOfflineWatchedDelete() {
        offlineWatchedDeleteEnabled = true;
    }

    /** Custom offline videos limit found the offline gear trims on this build and hooked them (#563). */
    public static boolean offlineBestQualityEnabled = false;

    public static void enableOfflineBestQuality() {
        offlineBestQualityEnabled = true;
    }

    public static void enableSimSpoof() {
        simSpoofEnabled = true;
    }

    public static void enableCaptchaPopupSuppression() {
        captchaPopupSuppressionEnabled = true;
        // Injected where the settings load, so this is where the gate says it is in the build.
        app.morphe.extension.tiktok.featurecontrols.CaptchaGate.installed();
    }

    public static void enablePromotionalBanners() {
        promotionalBannersEnabled = true;
    }

    public static void enableProfileShortcuts() {
        profileShortcutsEnabled = true;
    }

    public static void enablePopupLabels() {
        popupLabelsEnabled = true;
    }

    public static void enableWindDownScreens() {
        windDownScreensEnabled = true;
    }

    public static void enableBottomTabLabels() {
        bottomTabLabelsEnabled = true;
    }

    /** Feed tab navigation found the Inbox badge's count show and the bubble's slots on this build (#558). */
    public static boolean badgeKindsEnabled = false;

    public static void enableBadgeKinds() {
        badgeKindsEnabled = true;
    }

    public static boolean bottomTabIconsEnabled = false;

    public static void enableBottomTabIcons() {
        bottomTabIconsEnabled = true;
    }

    public static boolean bottomBarHeightEnabled = false;

    public static void enableBottomBarHeight() {
        bottomBarHeightEnabled = true;
    }

    public static void enableDiscoverTab() {
        discoverTabEnabled = true;
    }

    public static void enableLiveSpeed() {
        liveSpeedEnabled = true;
    }

    /** The hold gesture's touch listener and apply call were found, so sliding can change its speed. */
    public static boolean holdSpeedSlideEnabled = false;

    public static void enableHoldSpeedSlide() {
        holdSpeedSlideEnabled = true;
    }

    /** The pull-down lock prompt's show and fill go through the extension, so it can be see-through (#587). */
    public static boolean seeThroughLockPromptEnabled = false;

    public static void enableSeeThroughLockPrompt() {
        seeThroughLockPromptEnabled = true;
    }

    /** TikTok's pull-down lock state takes the sideways slide too, so the slide can run up and down. */
    public static boolean holdSpeedAxisEnabled = false;

    public static void enableHoldSpeedAxis() {
        holdSpeedAxisEnabled = true;
    }

    /** TikTok's speed messages show through the extension, so they can be left out. */
    public static boolean hideSpeedToastsEnabled = false;

    public static void enableHideSpeedToasts() {
        hideSpeedToastsEnabled = true;
    }

    public static void enableLongPressSpeedLock() {
        longPressSpeedLockEnabled = true;
    }

    public static void enableDisableLongPressQuickShare() {
        disableLongPressQuickShareEnabled = true;
    }

    public static void enableDisableLongPressRepost() {
        disableLongPressRepostEnabled = true;
    }

    public static void enableNonPersonalizedSearch() {
        nonPersonalizedSearchEnabled = true;
    }

    public static void enableHideSearchSuggestions() {
        hideSearchSuggestionsEnabled = true;
    }

    public static void enableSearchAutoplay() {
        searchAutoplayEnabled = true;
    }

    public static void enableHdUpload() {
        hdUploadEnabled = true;
    }

    public static void enableAiCastEntrance() {
        aiCastEntranceEnabled = true;
    }

    public static void enableLiveSearch() {
        liveSearchEnabled = true;
    }

    public static void enableSeekbarThumbnail() {
        seekbarThumbnailEnabled = true;
    }

    public static void enableShowSeekbar() {
        showSeekbarEnabled = true;
    }

    public static void enableSeekbarExtras() {
        seekbarExtrasEnabled = true;
    }

    public static void enableStorySeekbar() {
        storySeekbarEnabled = true;
    }

    public static void enableSoundSeekbar() {
        soundSeekbarEnabled = true;
    }

    public static void enableSanitizeShareUrls() {
        sanitizeShareUrlsEnabled = true;
    }

    public static void enableStoryControls() {
        storyControlsEnabled = true;
    }

    public static void enableLiveControls() {
        liveControlsEnabled = true;
    }

    public static void enableKeepPulledSounds() {
        keepPulledSoundsEnabled = true;
    }

    public static void enableOriginalAudio() {
        originalAudioEnabled = true;
    }

    public static void enablePictureInPicture() {
        pictureInPictureEnabled = true;
    }

    public static void enableFullScreenHold() {
        fullScreenHoldEnabled = true;
    }

    public static void enableFullScreenNextVideos() {
        fullScreenNextVideosEnabled = true;
    }

    public static void enableStopVideoLooping() {
        stopVideoLoopingEnabled = true;
    }

    public static void enableResumeVideoAfterScroll() {
        resumeVideoAfterScrollEnabled = true;
    }

    public static void enableExternalBrowser() {
        externalBrowserEnabled = true;
    }

    public static void enableSystemFont() {
        systemFontEnabled = true;
    }

    public static void enableSmallerTextSizes() {
        smallerTextSizesEnabled = true;
    }

    public static void enableUiScale() {
        uiScaleEnabled = true;
    }

    public static void enableTurnOffHaptics() {
        turnOffHapticsEnabled = true;
    }

    public static void enableAmoledDarkMode() {
        amoledDarkModeEnabled = true;
    }

    public static void enableAccentPick() {
        accentPickEnabled = true;
    }

    public static void enableLynxTextPick() {
        lynxTextPickEnabled = true;
    }

    public static void enableReactionPick() {
        reactionPickEnabled = true;
    }

    public static void enableLiteDarkMode() {
        liteDarkModeEnabled = true;
    }

    public static void enableScreenTransitions() {
        screenTransitionsEnabled = true;
    }

    public static void enableAppIconPicker() {
        appIconPickerEnabled = true;
    }

    public static void enableAlwaysShowPublishDate() {
        alwaysShowPublishDateEnabled = true;
    }

    /** Always show publish date hooked TikTok's profile grids. TikTok Lite's are its own (#502). */
    public static boolean publishDateGridsEnabled = false;

    public static void enablePublishDateGrids() {
        publishDateGridsEnabled = true;
    }

    /**
     * Always show publish date hooked TikTok Lite's own profile grid cell (#588): its dates,
     * lengths and hidden counts, without TikTok's corners, gaps and sorting.
     */
    public static boolean liteGridDatesEnabled = false;

    public static void enableLiteGridDates() {
        liteGridDatesEnabled = true;
    }

    /**
     * Downloads hooked TikTok Lite's readers of a video's download permissions (#588). Lite saves
     * with its own downloader, so of the Downloads page only Remove watermark reaches it.
     */
    public static boolean liteDownloadsEnabled = false;

    public static void enableLiteDownloads() {
        liteDownloadsEnabled = true;
    }

    /**
     * Always show publish date hooked TikTok's chat date headers and search result cards, the
     * places Use this date format everywhere reaches (#536). TikTok Lite has neither.
     */
    public static boolean publishDateEverywhereEnabled = false;

    public static void enablePublishDateEverywhere() {
        publishDateEverywhereEnabled = true;
    }

    public static void enableDiagnostics() {
        diagnosticsEnabled = true;
    }

    public static void enableSensitiveWarnings() {
        sensitiveWarningsEnabled = true;
    }

    public static void enableUnverifiedNotices() {
        unverifiedNoticesEnabled = true;
    }

    public static void enableCheckYourSources() {
        checkYourSourcesEnabled = true;
    }

    public static void enableAuthorRegion() {
        authorRegionEnabled = true;
    }

    /**
     * Show author region decorates TikTok's own row and caption. TikTok Lite (#502) only adds the
     * country after the date, so the caption line and handle options stay off its page.
     */
    public static boolean authorRegionFullRowEnabled = false;

    public static void enableAuthorRegionFullRow() {
        authorRegionFullRowEnabled = true;
    }

    public static void enableBlockAuthor() {
        blockAuthorEnabled = true;
    }

    public static void enableSoundPageBlock() {
        soundPageBlockEnabled = true;
    }

    public static void enableHideSoundPageButtons() {
        hideSoundPageButtonsEnabled = true;
    }

    public static void enableHideSuggestedAccounts() {
        hideSuggestedAccountsEnabled = true;
    }

    public static void enableHideInboxStories() {
        hideInboxStoriesEnabled = true;
    }

    public static void enableChatDeclutter() {
        chatDeclutterEnabled = true;
    }

    public static void enableExpandActivityList() {
        expandActivityListEnabled = true;
    }

    public static void enableBundleActivityLikes() {
        bundleActivityLikesEnabled = true;
    }

    public static void enableSplitActivityList() {
        splitActivityListEnabled = true;
    }

    public static void enableDuetStitch() {
        duetStitchEnabled = true;
    }

    public static void enableRefreshRate() {
        refreshRateEnabled = true;
    }

    public static void enableCameraBrightness() {
        cameraBrightnessEnabled = true;
    }

    public static void enableEffectDeviceSpoof() {
        effectDeviceSpoofEnabled = true;
    }

    public static void enableGameLiveDevice() {
        gameLiveDeviceEnabled = true;
    }

    public static void enableLauncherShortcuts() {
        launcherShortcutsEnabled = true;
    }

    public static void enableFirstLaunchSetup() {
        firstLaunchSetupEnabled = true;
    }

    public static void enableVideoFit() {
        videoFitEnabled = true;
    }

    public static void enableNotificationControls() {
        notificationControlsEnabled = true;
    }

    public static void enableKeepUnsent() {
        keepUnsentEnabled = true;
    }

    public static void enableSuggestedVideoPushBlock() {
        suggestedVideoPushBlockEnabled = true;
    }

    public static void enableAutoStreak() {
        autoStreakEnabled = true;
    }

    public static void enableHideReadReceipts() {
        hideReadReceiptsEnabled = true;
    }

    public static void enableInboxFilter() {
        inboxFilterEnabled = true;
    }

    public static void enableInboxFilterTabs() {
        inboxFilterTabsEnabled = true;
    }

    public static void enableMessageSearchRebuild() {
        messageSearchRebuildEnabled = true;
    }

    /** The cap on pinned chats in the Inbox was found and hooked (#385). */
    public static void enablePinMoreChats() {
        pinMoreChatsEnabled = true;
    }

    /** Both chat message row slots were found and hooked, for Show message times. */
    public static void enableMessageTimes() {
        messageTimesEnabled = true;
    }

    /** The chat list's move to its newest message was found and hooked (#503). */
    public static void enableKeepChatPlace() {
        keepChatPlaceEnabled = true;
    }

    /** TikTok's reads of a response of activity statuses were found and hooked (#594). */
    public static void enableActivityLog() {
        activityLogEnabled = true;
    }

    public static void enableCommentTools() {
        commentToolsEnabled = true;
    }

    public static void enableHideCommentEggs() {
        hideCommentEggsEnabled = true;
    }

    public static void enableCommentSortControls() {
        commentSortControlsEnabled = true;
    }

    public static void enableCommentsFullHeight() {
        commentsFullHeightEnabled = true;
    }

    public static void enableSeenVideoFilter() {
        seenVideoFilterEnabled = true;
    }

    public static void enableGhostMode() {
        ghostModeEnabled = true;
    }

    /** Ghost mode held LIVE room enters (#420). TikTok Lite has no LIVE room to hold them in. */
    public static boolean ghostModeLiveViewsEnabled = false;

    public static void enableGhostModeLiveViews() {
        ghostModeLiveViewsEnabled = true;
    }

    /** Ghost mode answers likes on the phone. TikTok Lite has no network lancet to answer them in. */
    public static boolean ghostModeLocalLikesEnabled = false;

    public static void enableGhostModeLocalLikes() {
        ghostModeLocalLikesEnabled = true;
    }

    /** Ghost mode opens shared links privately (#613). TikTok Lite takes its links elsewhere. */
    public static boolean ghostModePrivateLinksEnabled = false;

    public static void enableGhostModePrivateLinks() {
        ghostModePrivateLinksEnabled = true;
    }

    public static void enableDisableTelemetry() {
        disableTelemetryEnabled = true;
    }

    public static void enableHideFeedFollowButton() {
        hideFeedFollowButtonEnabled = true;
    }

    public static void enableHideFeedSaveButton() {
        hideFeedSaveButtonEnabled = true;
    }

    public static void enableExactCounts() {
        exactCountsEnabled = true;
    }

    public static void enableEngagementRate() {
        engagementRateEnabled = true;
    }

    public static void enableAvatarRings() {
        avatarRingsEnabled = true;
    }

    /**
     * The profile picture's tap was hooked, so the Story first switch has something to change.
     * A build where the tap wasn't found keeps the rings rows without it.
     */
    public static void enableStoryOverLive() {
        storyOverLiveEnabled = true;
    }

    public static void enableLengthLimits() {
        lengthLimitsEnabled = true;
    }

    public static void enableKeepFavoritesTab() {
        keepFavoritesTabEnabled = true;
        app.morphe.extension.tiktok.favorites.FavoritesTab.installed();
    }

    public static void enableFollowStatus() {
        followStatusEnabled = true;
    }

    public static void enableCopyIds() {
        copyIdsEnabled = true;
    }

    public static void enableHideFeedLiveButton() {
        hideFeedLiveButtonEnabled = true;
    }

    public static void enableHideFeedSidebarButton() {
        hideFeedSidebarButtonEnabled = true;
    }

    /** The right swipe that opens the side menu was found and hooked; a build that moved it leaves it out. */
    public static boolean feedSidebarSwipeEnabled = false;

    /** The profile grid adapter was found and hooked to sort its loaded videos (#180). */
    public static boolean gridSortEnabled = false;

    public static void enableGridSort() {
        gridSortEnabled = true;
    }

    /** The grid adapter hands over its tab number, so the Liked tab can have its own order (#180). */
    public static boolean likedGridSortEnabled = false;

    public static void enableLikedGridSort() {
        likedGridSortEnabled = true;
    }

    /** The Liked list request and the grid fragment's refresh were found, so a Liked grid can jump to a date (#350). */
    public static boolean likedJumpEnabled = false;

    public static void enableLikedJump() {
        likedJumpEnabled = true;
    }

    /** The Favorites list request and the grid fragment's refresh were found, so a Favorites grid can jump to a date (#508). */
    public static boolean favoritesJumpEnabled = false;

    public static void enableFavoritesJump() {
        favoritesJumpEnabled = true;
    }

    /** The detail page grid adapter hands over its label, so a sound's page can be sorted (#180). */
    public static boolean soundGridSortEnabled = false;

    public static void enableSoundGridSort() {
        soundGridSortEnabled = true;
    }

    /** A Favorites collection folder's adapter and its cell click were hooked, so a folder can be sorted (#180). */
    public static boolean collectionGridSortEnabled = false;

    public static void enableCollectionGridSort() {
        collectionGridSortEnabled = true;
    }

    public static void enableFeedSidebarSwipe() {
        feedSidebarSwipeEnabled = true;
    }

    public static void enableHideFeedSearchButton() {
        hideFeedSearchButtonEnabled = true;
    }

    public static void enableShareSheet() {
        shareSheetEnabled = true;
    }

    public static void enableVideoOverlays() {
        videoOverlaysEnabled = true;
    }

    public static void enableFeedTextSize() {
        feedTextSizeEnabled = true;
    }

    /** Hide video overlays found the Footnotes banner's gate on this build and hooked it. */
    public static boolean footnotesEnabled = false;

    public static void enableFootnotes() {
        footnotesEnabled = true;
    }

    /** Hide video overlays found the people you may know tag's gate and hooked it (#462). */
    public static boolean mayKnowTagEnabled = false;

    public static void enableMayKnowTag() {
        mayKnowTagEnabled = true;
    }

    /** Hide video overlays found both play button classes' pause icon fade and hooked them (#489). */
    public static boolean pauseIconEnabled = false;

    public static void enablePauseIcon() {
        pauseIconEnabled = true;
    }

    /** Hide video overlays found the Following tab's LIVE and stories row toggle and hooked it (#262). */
    public static boolean followingSkylightEnabled = false;

    public static void enableFollowingSkylight() {
        followingSkylightEnabled = true;
    }

    /** Hide video overlays found the story rows' All button and Create circle and hooked them (#308, #309). */
    public static boolean storyRowButtonsEnabled = false;

    public static void enableStoryRowButtons() {
        storyRowButtonsEnabled = true;
    }

    /** Hide video overlays found the trigger for the repost chip and hooked it (#319). */
    public static boolean repostChipEnabled = false;

    public static void enableRepostChip() {
        repostChipEnabled = true;
    }

    /** Hide video overlays found the quick comment bar's triggers and hooked them (#576). */
    public static boolean quickCommentBarEnabled = false;

    public static void enableQuickCommentBar() {
        quickCommentBarEnabled = true;
    }

    /** Hide video overlays found the music disc's two animation settings on this build and hooked them (#68). */
    public static boolean musicDiscSpinEnabled = false;

    public static void enableMusicDiscSpin() {
        musicDiscSpinEnabled = true;
        app.morphe.extension.tiktok.feed.MusicDiscSpin.installed();
    }

    /** Hide inbox items found the group chat banner's update on this build and hooked it. */
    public static boolean groupChatBannerEnabled = false;

    public static void enableGroupChatBanner() {
        groupChatBannerEnabled = true;
    }

    /** Hide inbox items found the stories tray's On this day cell on this build and hooked its bind. */
    public static boolean inboxOnThisDayEnabled = false;

    public static void enableInboxOnThisDay() {
        inboxOnThisDayEnabled = true;
    }

    /** Hide inbox items found the stories tray's two LIVE cells on this build and hooked their binds. */
    public static boolean inboxSuggestedLivesEnabled = false;

    public static void enableInboxSuggestedLives() {
        inboxSuggestedLivesEnabled = true;
    }

    /** Hide inbox items found the stories tray's story cell on this build and hooked its bind. */
    public static boolean inboxSuggestedStoriesEnabled = false;

    public static void enableInboxSuggestedStories() {
        inboxSuggestedStoriesEnabled = true;
    }

    /** Hide inbox items found the stories tray's Widget cell on this build and hooked its bind. */
    public static boolean inboxWidgetGuideEnabled = false;

    public static void enableInboxWidgetGuide() {
        inboxWidgetGuideEnabled = true;
    }

    /** Hide inbox items found the stories tray's Thoughts cell on this build and hooked its bind. */
    public static boolean inboxThoughtsEnabled = false;

    public static void enableInboxThoughts() {
        inboxThoughtsEnabled = true;
    }

    /** Hide inbox items hooked the trays' story and LIVE cells, so Stories tray shows and Story circle size work. */
    public static boolean storyTrayLayoutEnabled = false;

    public static void enableStoryTrayLayout() {
        storyTrayLayoutEnabled = true;
    }

    /** Hide inbox items found the story ring's colors and their resolver on this build and hooked both. */
    public static boolean storyRingColorEnabled = false;

    public static void enableStoryRingColor() {
        storyRingColorEnabled = true;
    }

    /** Hide profile shortcuts found the profile picture's Thoughts bubble on this build and hooked it. */
    public static boolean profileThoughtsEnabled = false;

    public static void enableProfileThoughts() {
        profileThoughtsEnabled = true;
    }

    /** Hide profile shortcuts found where your profile's header shows its Add bio prompt, and hooked it. */
    public static boolean addBioEnabled = false;

    public static void enableAddBio() {
        addBioEnabled = true;
    }

    /** Hide profile shortcuts hooked TikTok's tip bubbles, so Hide tips on your profile covers them too (#546). */
    public static boolean profileTipsEnabled = false;

    public static void enableProfileTips() {
        profileTipsEnabled = true;
    }

    /** Hide profile shortcuts found TikTok's two Thoughts gates on this build and put the switch in front. */
    public static boolean thoughtsSwitchEnabled = false;

    public static void enableThoughtsSwitch() {
        thoughtsSwitchEnabled = true;
    }

    /** Hide profile shortcuts found the question your profile's menu asks about each cell, and hooked it. */
    public static boolean profileMenuCellsEnabled = false;

    public static void enableProfileMenuCells() {
        profileMenuCellsEnabled = true;
    }

    /** Hide profile shortcuts hooked the Get Coins web page and the pay SDK's recharge page (#565). */
    public static boolean coinPurchasePagesEnabled = false;

    public static void enableCoinPurchasePages() {
        coinPurchasePagesEnabled = true;
    }

    /** Hide profile shortcuts found the profile pager's tab list and TikTok's tab names, and hooked them. */
    public static boolean profileTabsEnabled = false;

    public static void enableProfileTabs() {
        profileTabsEnabled = true;
    }

    /** Skip the splash ad put its switch in front of the splash tasks and gates. */
    public static boolean skipSplashAdEnabled = false;

    public static void enableSkipSplashAd() {
        skipSplashAdEnabled = true;
    }

    /** Skip update checks put its switch in front of the two update check tasks. */
    public static boolean skipUpdateChecksEnabled = false;

    public static void enableSkipUpdateChecks() {
        skipUpdateChecksEnabled = true;
    }

    /** Limit background traffic put its switch in front of the buffer preload gate. */
    public static boolean limitBackgroundTrafficEnabled = false;

    public static void enableLimitBackgroundTraffic() {
        limitBackgroundTrafficEnabled = true;
    }

    /**
     * Limit background traffic was patched with Skip notification setup, so its switch stops
     * push setup too, and the row says so. Only ever set alongside the flag above.
     */
    public static boolean skipPushSetupEnabled = false;

    public static void enableSkipPushSetup() {
        skipPushSetupEnabled = true;
    }

    /** Drop the animated image cache put its switch in front of Fresco's cache choice. */
    public static boolean animatedImageCacheEnabled = false;

    public static void enableAnimatedImageCache() {
        animatedImageCacheEnabled = true;
    }

    /** Stop on-device AI profiling put its switch in front of the Pitaya start-up. */
    public static boolean aiProfilingEnabled = false;

    public static void enableAiProfiling() {
        aiProfilingEnabled = true;
    }

    /** Enable voice comments put its switch in front of TikTok's voice comment gate. */
    public static boolean voiceCommentsEnabled = false;

    public static void enableVoiceComments() {
        voiceCommentsEnabled = true;
    }

    /** Skip passkey sign-in put its switch in front of TikTok's passkey support check. */
    public static boolean passkeySignInEnabled = false;

    public static void enablePasskeySignIn() {
        passkeySignInEnabled = true;
    }

    /** Keep the app language put its switch in front of TikTok's language reset. */
    public static boolean appLanguageEnabled = false;

    public static void enableAppLanguage() {
        appLanguageEnabled = true;
    }

    /** Freeze TikTok's experiments put its switch in front of TikTok's three server settings stores. */
    public static boolean remoteConfigFreezeEnabled = false;

    public static void enableRemoteConfigFreeze() {
        remoteConfigFreezeEnabled = true;
    }

    /** Profile background put its switch in front of TikTok's profile background gate. */
    public static boolean profileBackgroundEnabled = false;

    public static void enableProfileBackground() {
        profileBackgroundEnabled = true;
    }

    /** Enable creator playlists put its switch in front of TikTok's playlist permission read. */
    public static boolean creatorPlaylistsEnabled = false;

    public static void enableCreatorPlaylists() {
        creatorPlaylistsEnabled = true;
    }

    /** Schedule posts put its switch in front of the post page's non-shop schedule check. */
    public static boolean schedulePostsEnabled = false;

    public static void enableSchedulePosts() {
        schedulePostsEnabled = true;
    }

    /** Show commenter handle and region hooked the comment cell's name, reply label and time. */
    public static boolean commenterDetailsEnabled = false;

    public static void enableCommenterDetails() {
        commenterDetailsEnabled = true;
    }

    // Patches with no settings row register too, so Build details can list every patch that
    // changed TikTok's code. Each one registers last in its execute, after everything it checks.
    public static boolean settingsEnabled = false;
    public static void enableSettings() { settingsEnabled = true; }
    public static boolean noScreenCaptureDetectionEnabled = false;
    public static void enableNoScreenCaptureDetection() { noScreenCaptureDetectionEnabled = true; }
    public static boolean noLoginRequirementEnabled = false;
    public static void enableNoLoginRequirement() { noLoginRequirementEnabled = true; }
    public static boolean googleLoginFixEnabled = false;
    public static void enableGoogleLoginFix() { googleLoginFixEnabled = true; }
    public static boolean spotifyLoginFixEnabled = false;
    public static void enableSpotifyLoginFix() { spotifyLoginFixEnabled = true; }
    public static boolean runBesideStoreAppEnabled = false;
    public static void enableRunBesideStoreApp() { runBesideStoreAppEnabled = true; }
    public static boolean tabletRotationEnabled = false;
    public static void enableTabletRotation() { tabletRotationEnabled = true; }
    public static boolean oppoPushFixEnabled = false;
    public static void enableOppoPushFix() { oppoPushFixEnabled = true; }
    public static boolean commentPublishDiagnosticsEnabled = false;
    public static void enableCommentPublishDiagnostics() { commentPublishDiagnosticsEnabled = true; }
    public static boolean commentSendFixEnabled = false;
    public static void enableCommentSendFix() { commentSendFixEnabled = true; }
    public static boolean savedStickersEnabled = false;
    public static void enableSavedStickers() { savedStickersEnabled = true; }
    public static boolean stickerCreatorEnabled = false;
    public static void enableStickerCreator() { stickerCreatorEnabled = true; }
    public static boolean stickerRecentsEnabled = false;
    public static void enableStickerRecents() { stickerRecentsEnabled = true; }
    public static boolean followDiagnosticsEnabled = false;
    public static void enableFollowDiagnostics() { followDiagnosticsEnabled = true; }
    public static boolean repostDiagnosticsEnabled = false;
    public static void enableRepostDiagnostics() { repostDiagnosticsEnabled = true; }
    public static boolean riskControlCaptchaEnabled = false;
    public static void enableRiskControlCaptcha() { riskControlCaptchaEnabled = true; }
    public static boolean networkRequestReportEnabled = false;
    public static void enableNetworkRequestReport() { networkRequestReportEnabled = true; }
    public static boolean featureGateLabEnabled = false;
    public static void enableFeatureGateLab() { featureGateLabEnabled = true; }

    public static boolean accountCleanupEnabled = false;
    public static void enableAccountCleanup() { accountCleanupEnabled = true; }

    /** Account cleanup's grid and Reposts tap hooks went in, so Tap a video to remove it can work (#401). */
    public static boolean quickRemoveEnabled = false;
    public static void enableQuickRemove() { quickRemoveEnabled = true; }

    private static final String SWITCH_SUFFIX = "Enabled";

    /**
     * The patches that registered here, each named by its switch without the "Enabled" ending.
     * Only the patcher's registrations set these, so the list is what this APK was patched with.
     */
    static List<String> registered() {
        List<String> names = new ArrayList<>();
        for (Field field : SettingsStatus.class.getDeclaredFields()) {
            String name = field.getName();
            int modifiers = field.getModifiers();
            if (field.getType() != boolean.class || !Modifier.isStatic(modifiers)
                    || !Modifier.isPublic(modifiers) || !name.endsWith(SWITCH_SUFFIX)) continue;
            try {
                if (field.getBoolean(null)) names.add(name.substring(0, name.length() - SWITCH_SUFFIX.length()));
            } catch (IllegalAccessException unreachable) {
                // Public fields of this class always read.
                throw new IllegalStateException(unreachable);
            }
        }
        return names;
    }

    static {
        // The patcher fills load() with selected registrations. Runtime hooks can run before settings opens.
        // Keep this after field initializers so their default values cannot overwrite those registrations.
        load();
    }

    public static void load() {
    }
}
