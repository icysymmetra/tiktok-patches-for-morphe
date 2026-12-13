/*
 * Forked from:
 * https://github.com/ReVanced/revanced-patches/blob/377d4e15016296b45d809697f7f69bce74badd3a/extensions/tiktok/src/main/java/app/revanced/extension/tiktok/settings/preference/categories/ExtensionPreferenceCategory.java
 * Mirror, since GitHub blocks the original: https://gitlab.com/ReVanced/revanced-patches/-/blob/main/extensions/tiktok/src/main/java/app/revanced/extension/tiktok/settings/preference/categories/ExtensionPreferenceCategory.java
 */

package app.morphe.extension.tiktok.settings.preference.categories;

import android.content.Context;
import android.preference.PreferenceScreen;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.tiktok.foldable.FoldableSplitView;
import app.morphe.extension.tiktok.misc.EffectDeviceSpoof;
import app.morphe.extension.tiktok.privacy.StoreIdentity;
import app.morphe.extension.tiktok.font.EmojiFont;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.AppIconPreference;
import app.morphe.extension.tiktok.settings.preference.ChoicePreference;
import app.morphe.extension.tiktok.settings.preference.ColorPickPreference;
import app.morphe.extension.tiktok.settings.preference.CustomBadgePreference;
import app.morphe.extension.tiktok.settings.preference.FollowListExportPreference;
import app.morphe.extension.tiktok.settings.preference.ImportedFontPreference;
import app.morphe.extension.tiktok.settings.preference.InputTextPreference;
import app.morphe.extension.tiktok.settings.preference.ProfileShortcutChecklistPreference;
import app.morphe.extension.tiktok.settings.preference.ProfileTabChecklistPreference;
import app.morphe.extension.tiktok.settings.preference.LocalProfileCountsPreference;
import app.morphe.extension.tiktok.settings.preference.SectionHeadingPreference;
import app.morphe.extension.tiktok.settings.preference.SettingsRowChecklistPreference;
import app.morphe.extension.tiktok.settings.preference.SwitchListPreference;
import app.morphe.extension.tiktok.settings.preference.TogglePreference;
import app.morphe.extension.tiktok.theme.AccentColors;
import app.morphe.extension.tiktok.theme.AccentPick;
import app.morphe.extension.tiktok.theme.ReactionPick;

/**
 * The app around the feed: its layout, search, the profile, posting and the system it runs on. The
 * feed's own buttons and gestures are on Feed screen, the player's rows on Playback and Duet
 * and Stitch on Share sheet, beside the rows they belong with.
 */
@SuppressWarnings("deprecation")
public class ExtensionPreferenceCategory extends ConditionalPreferenceCategory {
    public ExtensionPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen);
        setTitle("App");
    }

    /**
     * Whether this page has anything on it. The row into it asks the same question.
     *
     * <p>Every row below belongs to a patch, so with none of them in the bundle this page is its
     * heading and nothing else. The home screen used to ask a copy of this question kept in
     * {@code TikTokPreferenceFragment}, and the copy fell one flag behind: a bundle carrying
     * Settings and Hide the launcher shortcuts and nothing else built the switch here and no row
     * into the page, so the only way to that switch was the settings search. One list, here,
     * next to the rows it is a list of.
     */
    /** The color rows' choices (#591), As patched first and then the presets in AccentColors' order. */
    static final String[] COLOR_LABELS = {"As patched", "TikTok red", "Blue", "Green", "Purple", "Orange", "Teal"};

    /** What the setting saves for each of {@link #COLOR_LABELS}. */
    static String[] colorValues() {
        List<String> values = new ArrayList<>();
        values.add(AccentColors.AS_PATCHED);
        values.addAll(AccentColors.PRESETS.keySet());
        return values.toArray(new String[0]);
    }

    /** Save color's choices: the color rows' with TikTok's own yellow second. */
    static final String[] SAVE_LABELS = {"As patched", "TikTok yellow", "TikTok red", "Blue", "Green", "Purple", "Orange", "Teal"};

    /** What Save color saves for each of {@link #SAVE_LABELS}. */
    static String[] saveValues() {
        List<String> values = new ArrayList<>();
        values.add(AccentColors.AS_PATCHED);
        values.add(ReactionPick.YELLOW);
        values.addAll(AccentColors.PRESETS.keySet());
        return values.toArray(new String[0]);
    }

    public static boolean isAvailable() {
        return SettingsStatus.foldableSplitViewEnabled
                || SettingsStatus.amoledDarkModeEnabled
                || SettingsStatus.accentPickEnabled
                || SettingsStatus.lynxTextPickEnabled
                || SettingsStatus.reactionPickEnabled
                || SettingsStatus.liteDarkModeEnabled
                || SettingsStatus.systemFontEnabled
                || SettingsStatus.smallerTextSizesEnabled
                || SettingsStatus.uiScaleEnabled
                || SettingsStatus.turnOffHapticsEnabled
                || SettingsStatus.screenTransitionsEnabled
                || hasAppIconPicker()
                || SettingsStatus.nonPersonalizedSearchEnabled
                || SettingsStatus.liveSearchEnabled
                || SettingsStatus.hideSearchSuggestionsEnabled
                || SettingsStatus.searchAutoplayEnabled
                || SettingsStatus.keepFavoritesTabEnabled
                || SettingsStatus.promotionalBannersEnabled
                || SettingsStatus.profileShortcutsEnabled
                || SettingsStatus.profileBackgroundEnabled
                || SettingsStatus.creatorPlaylistsEnabled
                || SettingsStatus.followStatusEnabled
                || SettingsStatus.copyIdsEnabled
                || SettingsStatus.hdUploadEnabled
                || SettingsStatus.schedulePostsEnabled
                || SettingsStatus.aiCastEntranceEnabled
                || SettingsStatus.refreshRateEnabled
                || SettingsStatus.cameraBrightnessEnabled
                || SettingsStatus.effectDeviceSpoofEnabled
                || SettingsStatus.gameLiveDeviceEnabled
                || SettingsStatus.launcherShortcutsEnabled
                || SettingsStatus.firstLaunchSetupEnabled
                || SettingsStatus.screenCaptureEnabled
                || SettingsStatus.videoOverlaysEnabled
                || SettingsStatus.storeIdentityEnabled
                || SettingsStatus.passkeySignInEnabled
                || SettingsStatus.appLanguageEnabled
                || SettingsStatus.remoteConfigFreezeEnabled
                || hasPerformance();
    }

    /**
     * The App icon row, when the icon patch put the picker in. Android 6 and 7 launchers draw
     * none of the patch's styles, so the row would only switch between copies of one icon.
     */
    private static boolean hasAppIconPicker() {
        return SettingsStatus.appIconPickerEnabled && android.os.Build.VERSION.SDK_INT >= 26;
    }

    /** The four Performance patches, each with one switch in front of its hooks. */
    private static boolean hasPerformance() {
        return SettingsStatus.skipSplashAdEnabled
                || SettingsStatus.skipUpdateChecksEnabled
                || SettingsStatus.limitBackgroundTrafficEnabled
                || SettingsStatus.animatedImageCacheEnabled;
    }

    /**
     * The Account facts lines a reader can leave off, in the sheet's order. Region covers the
     * account region line too, Gifter points the next level's and total's, and the picture links
     * all three sizes.
     */
    private static List<SwitchListPreference.Item> accountFactsLines(Context context) {
        List<SwitchListPreference.Item> items = new ArrayList<>();
        items.add(new SwitchListPreference.Item(L10n.t(context, "Joined"), Settings.ACCOUNT_FACTS_HIDE_JOINED));
        items.add(new SwitchListPreference.Item(L10n.t(context, "Region"), Settings.ACCOUNT_FACTS_HIDE_REGION));
        items.add(new SwitchListPreference.Item(L10n.t(context, "Language"), Settings.ACCOUNT_FACTS_HIDE_LANGUAGE));
        items.add(new SwitchListPreference.Item(L10n.t(context, "Gifter level"),
                Settings.ACCOUNT_FACTS_HIDE_GIFTER_LEVEL));
        items.add(new SwitchListPreference.Item(L10n.t(context, "Gifter points"),
                Settings.ACCOUNT_FACTS_HIDE_GIFTER_POINTS));
        items.add(new SwitchListPreference.Item(L10n.t(context, "Posts"), Settings.ACCOUNT_FACTS_HIDE_POSTS));
        items.add(new SwitchListPreference.Item(L10n.t(context, "Liked videos"), Settings.ACCOUNT_FACTS_HIDE_LIKED));
        items.add(new SwitchListPreference.Item(L10n.t(context, "Favorites"), Settings.ACCOUNT_FACTS_HIDE_FAVORITES));
        items.add(new SwitchListPreference.Item(L10n.t(context, "Reposts"), Settings.ACCOUNT_FACTS_HIDE_REPOSTS));
        items.add(new SwitchListPreference.Item(L10n.t(context, "Username last changed"),
                Settings.ACCOUNT_FACTS_HIDE_USERNAME_CHANGE));
        items.add(new SwitchListPreference.Item(L10n.t(context, "Display name last changed"),
                Settings.ACCOUNT_FACTS_HIDE_NAME_CHANGE));
        items.add(new SwitchListPreference.Item(L10n.t(context, "Private account"),
                Settings.ACCOUNT_FACTS_HIDE_PRIVATE));
        items.add(new SwitchListPreference.Item(L10n.t(context, "User ID"), Settings.ACCOUNT_FACTS_HIDE_USER_ID));
        items.add(new SwitchListPreference.Item(L10n.t(context, "SecUID"), Settings.ACCOUNT_FACTS_HIDE_SEC_UID));
        items.add(new SwitchListPreference.Item(L10n.t(context, "Profile picture links"),
                Settings.ACCOUNT_FACTS_HIDE_PICTURES));
        items.add(new SwitchListPreference.Item(L10n.t(context, "Profile cover"), Settings.ACCOUNT_FACTS_HIDE_COVER));
        return items;
    }

    @Override
    public boolean getSettingsStatus() {
        return isAvailable();
    }

    @Override
    public void addPreferences(Context context) {
        if (SettingsStatus.foldableSplitViewEnabled) {
            addPreference(new SectionHeadingPreference(context, "Layout"));
            addPreference(new TogglePreference(context, "Comments beside the video",
                    "Use the split layout on wider screens. Restart TikTok to apply this. If the old layout is still there, unfold again.", Settings.FOLDABLE_SPLIT_VIEW));
            addPreference(new app.morphe.extension.tiktok.settings.preference.NumberInputPreference(context,
                    "Split comment minimum width", "Window width needed to enable the layout. Restart TikTok to apply this.",
                    Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP, "%1$s dp", "%1$s dp"));
            // #589: each row only with the hook behind it.
            if (SettingsStatus.splitPanelSideEnabled) {
                addPreference(new ChoicePreference(context, "Comment panel side", Settings.FOLDABLE_SPLIT_VIEW_PANEL_SIDE,
                        new String[]{"TikTok default", "Right", "Left"},
                        new String[]{FoldableSplitView.SIDE_TIKTOK, FoldableSplitView.SIDE_RIGHT, FoldableSplitView.SIDE_LEFT})
                        .withNote("Where the comments sit while they're beside the video."));
            }
            if (SettingsStatus.splitPanelWidthEnabled) {
                // 1 left an 18 px panel and 80 a video too narrow for TikTok's top tabs, so the
                // row saves a share past 0 only inside the range its summary gives.
                addPreference(new app.morphe.extension.tiktok.settings.preference.NumberInputPreference(context,
                        "Comment panel width", L10n.f(context, "How much of the window's width the comments take "
                                + "while they're beside the video. Use 0 for TikTok's width, or %1$d to %2$d percent. "
                                + "Restart TikTok to apply this.",
                                FoldableSplitView.LEAST_PANEL_PERCENT, FoldableSplitView.MOST_PANEL_PERCENT),
                        Settings.FOLDABLE_SPLIT_VIEW_PANEL_WIDTH, "%1$s%%") {
                    @Override protected int clamp(int value) { return FoldableSplitView.panelShare(value); }
                }.zeroMeans("TikTok's width"));
            }
        }
        if (SettingsStatus.amoledDarkModeEnabled || SettingsStatus.accentPickEnabled
                || SettingsStatus.lynxTextPickEnabled || SettingsStatus.reactionPickEnabled
                || SettingsStatus.liteDarkModeEnabled
                || SettingsStatus.systemFontEnabled
                || SettingsStatus.smallerTextSizesEnabled || SettingsStatus.uiScaleEnabled
                || SettingsStatus.turnOffHapticsEnabled || SettingsStatus.screenTransitionsEnabled
                || hasAppIconPicker()) {
            addPreference(new SectionHeadingPreference(context, "Appearance"));
        }
        if (SettingsStatus.liteDarkModeEnabled) {
            // TikTok Lite only (#543): the patch is declared for Lite alone.
            addPreference(new TogglePreference(
                    context,
                    "Dark mode",
                    "Turns on the dark theme TikTok Lite carries but never lets you pick. Restart "
                            + "TikTok Lite to see the change.",
                    Settings.LITE_DARK_MODE
            ));
        }
        if (SettingsStatus.amoledDarkModeEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "AMOLED dark mode",
                    "Fills dark mode with the color picked while patching, pure black unless another "
                            + "was chosen. Turn it off for TikTok's own dark grays. Light mode "
                            + "doesn't change. Restart TikTok to see the change.",
                    Settings.AMOLED_DARK_MODE
            ));
        }
        if (SettingsStatus.accentPickEnabled) {
            // #591: the accent, switched without patching again. Custom lands on the nearest
            // color the build carries, and the editor says which.
            addPreference(new ColorPickPreference(context, "Accent color",
                    "The color of TikTok's buttons and red text, the follow plus and the unread "
                            + "dots. As patched keeps the one picked while patching.",
                    Settings.ACCENT_PICK, COLOR_LABELS, colorValues(), AccentPick::landsOn));
        }
        if (SettingsStatus.lynxTextPickEnabled) {
            // #591: the red words on Lynx pages, which take a typed color exactly.
            addPreference(new ColorPickPreference(context, "Lynx text color",
                    "The red words on TikTok's Lynx pages, like the suggested searches. As patched "
                            + "keeps the color picked while patching.",
                    Settings.LYNX_TEXT_PICK, COLOR_LABELS, colorValues(), null));
        }
        if (SettingsStatus.reactionPickEnabled) {
            // #591: the liked heart and the saved bookmark, recolored as TikTok loads them, so a
            // typed color shows exactly.
            addPreference(new ColorPickPreference(context, "Like color",
                    "The heart on a video you liked and its animation. As patched keeps the color "
                            + "picked while patching.",
                    Settings.LIKE_PICK, COLOR_LABELS, colorValues(), null));
            addPreference(new ColorPickPreference(context, "Save color",
                    "The bookmark on a video you saved to Favorites and its animation. As patched "
                            + "keeps the color picked while patching.",
                    Settings.SAVE_PICK, SAVE_LABELS, saveValues(), null));
        }
        if (SettingsStatus.smallerTextSizesEnabled) {
            // #476: the stops are on TikTok's own page, so this row only says where they are.
            addPreference(new TogglePreference(
                    context,
                    "Smaller text sizes",
                    "Adds three stops below the smallest size on TikTok's own Text size slider, in "
                            + "Settings and privacy > Accessibility. Pick one there, then restart "
                            + "TikTok.",
                    Settings.SMALLER_TEXT_SIZES
            ));
        }
        if (SettingsStatus.uiScaleEnabled) {
            addPreference(new app.morphe.extension.tiktok.settings.preference.NumberInputPreference(context,
                    "UI size",
                    "Makes TikTok's whole interface smaller, text and buttons alike, so more fits "
                            + "on screen. 100 leaves it as it is. Restart TikTok to see the change.",
                    Settings.UI_SCALE_PERCENT, "%1$s%%"));
        }
        if (SettingsStatus.systemFontEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Use system font",
                    "Shows TikTok's text in your phone's font instead of TikTok Sans. Icons and "
                            + "gift animations keep their own fonts. Restart TikTok to see the "
                            + "change.",
                    Settings.SYSTEM_FONT
            ));
            // Its own hook, in androidx EmojiCompat rather than the font engine, but the same
            // patch: picking Use system font brings both switches.
            addPreference(new TogglePreference(
                    context,
                    "Use system emoji",
                    "Shows every emoji in your phone's own emoji font. The newest emoji your "
                            + "phone doesn't have yet may show as a box or in pieces.",
                    Settings.SYSTEM_EMOJI
            ));
            // The same hook again: the font engine's exit asks one question, imported font
            // first, then the system font, then TikTok's own.
            addPreference(new TogglePreference(
                    context,
                    "Use an imported font",
                    "Shows TikTok's text in the font file you import below. While both are on, "
                            + "this one wins over Use system font. If the file is removed or "
                            + "can't be read, the text goes back to what Use system font shows.",
                    Settings.IMPORTED_FONT
            ));
            addPreference(ImportedFontPreference.pickRow(context));
            // Only where the patch put the fonts that come with Hushfeed in TikTok's assets.
            ImportedFontPreference builtIn = ImportedFontPreference.builtInRow(context);
            if (builtIn != null) addPreference(builtIn);
            addPreference(ImportedFontPreference.removeRow(context));
            if (android.os.Build.VERSION.SDK_INT >= EmojiFont.MIN_SDK) {
                addPreference(new TogglePreference(
                        context,
                        "Use an imported emoji font",
                        "Shows emoji in the font file you import below, whichever font the text "
                                + "is in. Restart TikTok to see the change.",
                        Settings.IMPORTED_EMOJI_FONT
                ));
                addPreference(ImportedFontPreference.emojiPickRow(context));
                addPreference(ImportedFontPreference.emojiRemoveRow(context));
            }
        }
        if (SettingsStatus.turnOffHapticsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Turn off haptics",
                    "Stop the short vibrations TikTok plays on its own taps and gestures. Your "
                            + "keyboard and your phone's own haptics stay as they are.",
                    Settings.TURN_OFF_HAPTICS
            ));
        }
        if (SettingsStatus.screenTransitionsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Turn off screen transitions",
                    "Open and close TikTok's screens without their slide. Swipes inside a screen "
                            + "still follow your finger.",
                    Settings.TURN_OFF_SCREEN_TRANSITIONS
            ));
        }
        if (hasAppIconPicker()) {
            // Discussion #114: the home screen icon, switched without patching again.
            addPreference(new AppIconPreference(context));
        }
        boolean hasSearch = SettingsStatus.nonPersonalizedSearchEnabled || SettingsStatus.liveSearchEnabled
                || SettingsStatus.hideSearchSuggestionsEnabled || SettingsStatus.searchAutoplayEnabled;
        if (hasSearch) {
            addPreference(new SectionHeadingPreference(context, "Search"));
        }
        if (SettingsStatus.nonPersonalizedSearchEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Use non-personalized search",
                    "Ask TikTok for search results that aren't personalized to your account. This changes results, not search buttons or suggestions.",
                    Settings.ENABLE_NON_PERSONALIZED_SEARCH
            ));
        }
        if (SettingsStatus.liveSearchEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Show search in LIVE",
                    "Show the search entry inside TikTok's LIVE drawer, where available. This doesn't add a search box to video comments.",
                    Settings.ENABLE_LIVE_SEARCH
            ));
        }
        if (SettingsStatus.hideSearchSuggestionsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide suggestions on the search page",
                    "Hide recommended searches before you type on TikTok's search page. Your search history stays. This doesn't hide suggestions above comments.",
                    Settings.HIDE_SEARCH_SUGGESTIONS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide Popular LIVE on the search page",
                    "Hide the Popular LIVE list of accounts streaming now on TikTok's search page before you type. Your search history stays.",
                    Settings.HIDE_SEARCH_POPULAR_LIVE
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide search rewards",
                    "Hide the points banner under the search box and the coin counter floating over search results, which TikTok shows in some regions. Searching works as before.",
                    Settings.HIDE_SEARCH_REWARDS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Show only the search bar on Discover",
                    "On the Discover tab, which TikTok shows in some regions, hide the trending hashtags, "
                            + "the banners and the tabs under the search box. The search box stays and "
                            + "works as before.",
                    Settings.DISCOVER_SEARCH_BAR_ONLY
            ));
        }
        if (SettingsStatus.searchAutoplayEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Stop search results playing on their own",
                    "Videos in search results show their cover and play when you open them. The feed and the videos you open play as usual.",
                    Settings.STOP_SEARCH_AUTOPLAY
            ));
        }
        if (SettingsStatus.keepFavoritesTabEnabled || SettingsStatus.promotionalBannersEnabled
                || SettingsStatus.profileShortcutsEnabled || SettingsStatus.followStatusEnabled
                || SettingsStatus.copyIdsEnabled || SettingsStatus.profileBackgroundEnabled
                || SettingsStatus.creatorPlaylistsEnabled || SettingsStatus.videoOverlaysEnabled) {
            addPreference(new SectionHeadingPreference(context, "Profile"));
        }
        if (SettingsStatus.keepFavoritesTabEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Keep the Favorites tab",
                    "TikTok sometimes tests a change that empties the Favorites tab on your "
                            + "profile. This keeps the tab and your saved videos.",
                    Settings.KEEP_FAVORITES_TAB
            ));
            addPreference(new TogglePreference(
                    context,
                    "Dark Favorites popup",
                    "When TikTok is in dark mode, the list of collections you get by holding "
                            + "the Favorites button is dark too instead of white.",
                    Settings.DARK_QUICK_FAVORITES
            ));
        }
        if (SettingsStatus.followStatusEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Show follow status",
                    "Under the @username on a profile, say whether it follows you or doesn't follow "
                            + "you back. Follower and following lists mark the accounts you follow "
                            + "that don't follow you back.",
                    Settings.SHOW_FOLLOW_STATUS
            ));
            addPreference(new TogglePreference(context, "Show when an account was made",
                    "Under the @username on someone else's profile, show the month and year the "
                            + "account was made. It's read from the account's ID, so very old "
                            + "accounts show nothing.",
                    Settings.SHOW_JOIN_DATE));
            addPreference(new TogglePreference(context, "Show how many videos a profile has",
                    "Under the @username on a profile, yours included, show how many videos it "
                            + "has, as TikTok counts them.",
                    Settings.SHOW_PROFILE_VIDEO_COUNT));
            addPreference(new TogglePreference(context, "Show what changed since your last visit",
                    "Under the @username on a profile, show how its followers, following, likes "
                            + "and videos changed since you last opened it. The counts are kept on "
                            + "this phone only.",
                    Settings.SHOW_PROFILE_CHANGES));
            addPreference(new TogglePreference(context, "Yellow counts for private lists",
                    "On a profile that keeps its followers or following list private, that count "
                            + "shows in yellow, so you can tell it's private before you tap it. Yours too.",
                    Settings.YELLOW_PRIVATE_LISTS));
            addPreference(new TogglePreference(context, "Local profile counts",
                    "Show chosen counts on your own profile on this phone. Other people see the real counts.",
                    Settings.LOCAL_PROFILE_COUNTS));
            addPreference(new LocalProfileCountsPreference(context));
            // With Hushfeed's share sheet rows patched in, the button lives in the sheet (#599).
            addPreference(new TogglePreference(context, "Local edits on other profiles",
                    SettingsStatus.copyIdsEnabled
                            ? "Adds Edit on this phone to the share sheet on someone else's profile. "
                            + "Set their follower, following and likes counts, and pick a profile "
                            + "picture and a cover for them. The cover shows as a banner at the top of "
                            + "their profile, even if they never set one. It's all kept on this phone, nothing is sent to "
                            + "TikTok, and Use TikTok's in the editor puts a profile back."
                            : "Adds an Edit on this phone button under the @username on someone else's profile. "
                            + "Set their follower, following and likes counts, and pick a profile "
                            + "picture and a cover for them. The cover shows as a banner at the top of "
                            + "their profile, even if they never set one. It's all kept on this phone, nothing is sent to "
                            + "TikTok, and Use TikTok's in the editor puts a profile back.",
                    Settings.LOCAL_OTHER_PROFILES));
            if (SettingsStatus.copyIdsEnabled) {
                addPreference(new TogglePreference(context, "Edit button on profiles",
                        "Also shows Edit on this phone under the @username on someone else's profile. "
                                + "It's in their profile's share sheet either way.",
                        Settings.LOCAL_OTHER_PROFILE_BUTTON));
            }
            addPreference(new TogglePreference(context, "Local verified badge",
                    "Show a verified badge on your own profile on this phone. Other people see your real status.",
                    Settings.LOCAL_PROFILE_VERIFIED_BADGE));
            addPreference(CustomBadgePreference.pickRow(context));
            addPreference(CustomBadgePreference.removeRow(context));
            addPreference(new TogglePreference(context, "Hide your account warning",
                    "Hide the restriction notice on your own profile on this phone. TikTok's restrictions and appeals still apply.",
                    Settings.HIDE_OWN_PROFILE_RESTRICTION_NOTICE));
            addPreference(new FollowListExportPreference(context));
        }
        if (SettingsStatus.copyIdsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Copy bio and IDs",
                    "Long-press a bio to copy it. A profile's share sheet gets buttons that copy its "
                            + "username and user ID, and a video's share sheet one that copies the video ID."
                            + " On a LIVE profile card, long-press the name, username or bio to copy it, "
                            + "or tap the copy mark by the username.",
                    Settings.COPY_IDS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Show the value before copying",
                    "The Copy name, Copy username, Copy user ID and Copy video ID buttons on a share "
                            + "sheet open a small sheet with the value and a Copy button instead of "
                            + "copying right away. Account facts opens at the bottom with a Copy button "
                            + "on every line.",
                    Settings.COPY_SHEETS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Account facts on profiles",
                    "A profile's share sheet gets an Account facts button. It shows what TikTok already "
                            + "sent about the account: when it joined, its region and language, its gifter "
                            + "level and SecUID, how many posts, liked videos, favorites and reposts it has, "
                            + "when its username and display name last changed, whether it's private and "
                            + "whether its liked videos are public. Links to its profile picture and cover "
                            + "come last. Tap a value to copy just that one. Nothing extra is fetched.",
                    Settings.ACCOUNT_FACTS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Account facts in rounded bars",
                    "Each line on the Account facts sheet sits in a rounded bar of its own, its name "
                            + "small over its value, so long values are easier to read. Tap a bar to "
                            + "copy its value.",
                    Settings.ACCOUNT_FACTS_BARS
            ));
            addPreference(new SwitchListPreference(context, "account_facts_hidden_lines",
                    "Hide lines in Account facts",
                    "Pick what to leave off the Account facts sheet. The rest stays on it.",
                    accountFactsLines(context)));
            addPreference(new TogglePreference(
                    context,
                    "Account country on profiles",
                    "A profile's share sheet gets an Account country button. It asks TikTok where "
                            + "that account is based, or where its latest videos were posted from.",
                    Settings.COUNTRY_ON_PROFILES
            ));
            addPreference(new TogglePreference(
                    context,
                    "Tap @names in bios",
                    "An @username in a profile's bio opens that profile when you tap it. "
                            + "A full name typed after an @ opens a search for that name. "
                            + "The rest of the bio still translates on a tap.",
                    Settings.BIO_MENTION_LINKS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Links to other apps in bios",
                    "A username named after IG, Snap, YT, X, Twitch, Threads or FB in a bio turns "
                            + "into a pill in that app's color. Tapping it opens that account's public "
                            + "page in the app or your browser. Nothing is looked up before you tap.",
                    Settings.BIO_SOCIAL_LINKS
            ));
        }
        if (SettingsStatus.promotionalBannersEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide the rewards shortcut",
                    "Hide the purple rewards button beside Add friends on your profile.",
                    Settings.HIDE_PROFILE_REWARDS_SHORTCUT
            ));
        }
        // The video overlay hider's layout pass reaches the Profile tab's top bar too (#158).
        if (SettingsStatus.videoOverlaysEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide profile views",
                    "Hide the profile views button at the top of your profile. Your profile view history setting doesn't change.",
                    Settings.HIDE_PROFILE_VIEWS_BUTTON
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide Add friends",
                    "Hide the Add friends button at the top of your profile. The menu button stays where it is.",
                    Settings.HIDE_PROFILE_ADD_FRIENDS
            ));
        }
        if (SettingsStatus.profileShortcutsEnabled) {
            addPreference(new ProfileShortcutChecklistPreference(context));
            addPreference(new InputTextPreference(
                    context,
                    "Hide profile shortcuts by name",
                    "Comma separated names exactly as the row under a profile's bio shows them, "
                            + "such as TikTok Studio or Your orders. Restart TikTok to apply this.",
                    Settings.HIDDEN_PROFILE_SHORTCUTS
            ));
            if (SettingsStatus.profileTabsEnabled) {
                addPreference(new ProfileTabChecklistPreference(context));
            }
            if (SettingsStatus.profileThoughtsEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide Thoughts on profiles",
                        "Hide the Thoughts bubble TikTok shows above a profile picture, and the "
                                + "prompt to share one on your own profile. Restart TikTok to apply this.",
                        Settings.HIDE_PROFILE_THOUGHTS
                ));
            }
            if (SettingsStatus.addBioEnabled || SettingsStatus.profileTipsEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide tips on your profile",
                        "Hide the Add bio prompt and the tip bubbles TikTok points at things on your own profile. "
                                + "You can still add a bio from Edit profile.",
                        Settings.HIDE_ADD_BIO
                ));
            }
            if (SettingsStatus.thoughtsSwitchEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Turn on Thoughts",
                        "Show Thoughts on profiles and in your inbox, and the prompt to share one, "
                                + "for accounts TikTok hasn't turned them on for. TikTok's servers may "
                                + "still refuse to post one. Restart TikTok to apply this.",
                        Settings.ENABLE_THOUGHTS
                ));
            }
            if (SettingsStatus.profileMenuCellsEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide Balance in the profile menu",
                        "Hide Balance from the menu your profile's top right button opens. Your coins "
                                + "and gifts stay as they are.",
                        Settings.HIDE_PROFILE_MENU_BALANCE
                ));
                addPreference(new TogglePreference(
                        context,
                        "Hide the TikTok Minis icons in the profile menu",
                        "Keep the TikTok Minis entry in the menu your profile's top right button opens, "
                                + "and hide the row of app icons under it so the menu is shorter.",
                        Settings.HIDE_PROFILE_MENU_MINIS_ICONS
                ));
            }
            if (SettingsStatus.coinPurchasePagesEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide coin purchases",
                        "Close TikTok's Get Coins page and its coin package sheets as they open, so no "
                                + "coin packages or prices show. Your coins, gifts and Balance stay as they are.",
                        Settings.HIDE_COIN_PURCHASES
                ));
            }
        }
        if (SettingsStatus.profileBackgroundEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Profile background",
                    "Opens TikTok's own profile background editor in Edit profile, and shows the "
                            + "backgrounds other profiles have set. TikTok's servers may still refuse "
                            + "to save one for an account TikTok hasn't offered it to yet.",
                    Settings.PROFILE_BACKGROUND
            ));
        }
        if (SettingsStatus.creatorPlaylistsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Allow playlists",
                    "Shows TikTok's own playlist option on an account TikTok hasn't offered it to yet, so "
                            + "you can make playlists of your videos from your profile, the post page or a "
                            + "video's menu. TikTok's servers may still refuse to save one.",
                    Settings.CREATOR_PLAYLISTS
            ));
        }
        if (SettingsStatus.hdUploadEnabled || SettingsStatus.schedulePostsEnabled
                || SettingsStatus.aiCastEntranceEnabled) {
            addPreference(new SectionHeadingPreference(context, "Posting"));
        }
        if (SettingsStatus.hdUploadEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Always upload in HD",
                    "Post every video as if you'd turned on TikTok's own HD upload on the post page. "
                            + "A clip TikTok doesn't count as high quality posts as before.",
                    Settings.ALWAYS_UPLOAD_HD
            ));
        }
        if (SettingsStatus.schedulePostsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Schedule posts",
                    "Shows TikTok's own Schedule option on the post page, so you can pick a date and "
                            + "time for a post. TikTok's servers still decide whether a scheduled "
                            + "post goes up.",
                    Settings.SCHEDULE_POSTS
            ));
        }
        if (SettingsStatus.aiCastEntranceEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide the AI Cast button",
                    "Takes TikTok's AI Cast button off the camera's side toolbar. Open the camera "
                            + "again to see the change.",
                    Settings.HIDE_AI_CAST
            ));
        }
        // The whole app, not the feed: screenshots and the status bar used to be on Feed screen and
        // the store check on Privacy, under a heading of its own.
        if (SettingsStatus.screenCaptureEnabled || SettingsStatus.videoOverlaysEnabled
                || SettingsStatus.refreshRateEnabled || SettingsStatus.cameraBrightnessEnabled
                || SettingsStatus.effectDeviceSpoofEnabled || SettingsStatus.gameLiveDeviceEnabled
                || SettingsStatus.launcherShortcutsEnabled || SettingsStatus.firstLaunchSetupEnabled
                || SettingsStatus.storeIdentityEnabled || SettingsStatus.passkeySignInEnabled
                || SettingsStatus.appLanguageEnabled || SettingsStatus.remoteConfigFreezeEnabled) {
            addPreference(new SectionHeadingPreference(context, "System"));
        }
        if (SettingsStatus.screenCaptureEnabled) {
            addPreference(new TogglePreference(context, "Allow screenshots and Circle to Search",
                    "Let screenshots, screen recording and Circle to Search work on TikTok again. Restart TikTok to apply this.", Settings.ALLOW_SCREEN_CAPTURE));
        }
        if (SettingsStatus.videoOverlaysEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide the status bar",
                    "Keep the clock and status icons off the screen while TikTok is open. "
                            + "Swipe down from the top to peek at them.",
                    Settings.HIDE_STATUS_BAR
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide the status bar in LIVE rooms",
                    "Let a LIVE fill the screen up to the top edge. The status bar comes back when "
                            + "you leave the LIVE. Swipe down from the top to peek at it.",
                    Settings.HIDE_STATUS_BAR_IN_LIVE
            ));
            addPreference(new TogglePreference(
                    context,
                    "Show a LIVE under the status bar",
                    "Let a LIVE reach the top edge with the clock and status icons over it, instead "
                            + "of a black strip. Hide the status bar in LIVE rooms takes them away instead.",
                    Settings.LIVE_UNDER_STATUS_BAR
            ));
        }
        if (SettingsStatus.refreshRateEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Keep the screen's refresh rate",
                    "Stops TikTok from slowing your screen to match each video's frame rate. On "
                            + "a 90 or 120 Hz phone, that request makes the whole app, "
                            + "scrolling too, run slower.",
                    Settings.UNCAP_REFRESH_RATE
            ));
        }
        if (SettingsStatus.cameraBrightnessEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Keep the screen's brightness in the camera",
                    "Stops TikTok from turning your screen brighter while you film, edit or post a video. "
                            + "The front flash still turns the screen white, but at your own brightness.",
                    Settings.KEEP_CAMERA_BRIGHTNESS
            ));
        }
        if (SettingsStatus.effectDeviceSpoofEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Report a newer phone to effects",
                    "Effects ask TikTok's server whether your phone can run them, and some get turned down on older phones. "
                            + "This tells the effects server you have a Galaxy S24 Ultra instead, or the phone you type below. "
                            + "Sign-in and everything else still see your real phone. An effect your phone really can't run may "
                            + "still fail or look wrong.",
                    Settings.REPORT_NEWER_PHONE_TO_EFFECTS
            ));
            addPreference(new InputTextPreference(context, "Phone model for effects",
                    "Pick the phone the effects server is told about, or type any model. "
                            + "An effect turned down for one phone may open for another. Empty means the Galaxy S24 Ultra.",
                    Settings.EFFECT_PHONE_MODEL)
                    .withFreeTextKeyboard()
                    .withCheck(EffectDeviceSpoof::modelProblem)
                    .withChoices(EffectDeviceSpoof.listedLabels(), EffectDeviceSpoof.listedModels(),
                            "Type another model"));
        }
        if (SettingsStatus.gameLiveDeviceEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Report a newer phone to game LIVE",
                    "TikTok's server picks the qualities a game LIVE can stream in, and some phones get fewer than they can handle. "
                            + "While you set up a LIVE, this tells the LIVE server you have a Galaxy S25 Ultra. "
                            + "Sign-in and everything else still see your real phone. A quality your phone can't keep up with may stutter.",
                    Settings.REPORT_NEWER_PHONE_TO_GAME_LIVE
            ));
        }
        if (SettingsStatus.launcherShortcutsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide the launcher shortcuts",
                    "Empty the menu that opens when you press and hold TikTok's icon on the home "
                            + "screen. Turning this off asks TikTok to build them again. Tapping "
                            + "the icon still opens the app, and a shortcut you pinned yourself "
                            + "stays where you put it.",
                    Settings.HIDE_LAUNCHER_SHORTCUTS
            ));
        }
        addPreference(new TogglePreference(
                context,
                "Hide the Metra row",
                "Take Metra out of TikTok's Settings and privacy. To open these settings, press "
                        + "and hold For You at the top of the feed, or Home if Long-press Home for "
                        + "Metra settings is on. If neither press can open them, the row stays.",
                Settings.HIDE_SETTINGS_ROW
        ));
        addPreference(new SettingsRowChecklistPreference(context));
        // Every bundle shows notices of its own (a save, a block's Undo, a reminder), so these stay.
        addPreference(new TogglePreference(
                context,
                "Show notices at the top",
                "Put Metra's notices, like a finished save or a block's Undo, just under the status bar instead of above the tab bar. Swipe a notice left or right to close it.",
                Settings.NOTICES_AT_TOP
        ));
        addPreference(new TogglePreference(
                context,
                "Blur behind notices",
                "Blur the video behind Metra's notices so they look like frosted glass. Needs Android 12 and up. Away from a video they keep the plain dark look.",
                Settings.NOTICE_BLUR
        ));
        // Shown from the same start of TikTok's main screen as the settings row, so every bundle has it.
        addPreference(new TogglePreference(
                context,
                "Startup message",
                "Show a message of your own each time TikTok opens.",
                Settings.STARTUP_MESSAGE
        ));
        addPreference(new InputTextPreference(context, "Message title",
                "The heading at the top. Leave it empty for none.", Settings.STARTUP_MESSAGE_TITLE));
        addPreference(new InputTextPreference(context, "Message text",
                "What the message says.", Settings.STARTUP_MESSAGE_TEXT));
        addPreference(new TogglePreference(
                context,
                "Close with Back or a tap outside",
                "Off, only its button closes it.",
                Settings.STARTUP_MESSAGE_DISMISSIBLE
        ));
        // Asked from the same opening of TikTok as the startup message (#377).
        addPreference(new TogglePreference(
                context,
                "Check for Metra updates",
                "Once a day when TikTok opens, ask GitHub if a newer Metra is out and show a "
                        + "card when it is. The request carries your Metra version and nothing else.",
                Settings.CHECK_FOR_UPDATES
        ));
        if (SettingsStatus.firstLaunchSetupEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Skip TikTok's setup screens",
                    "Leave out the interest picker, the language and gender questions, the creators "
                            + "to follow, the swipe up tutorial and TikTok's notification page when TikTok "
                            + "runs its setup. Consent, age and sign-in screens still show.",
                    Settings.SKIP_FIRST_LAUNCH_SETUP
            ));
        }
        if (SettingsStatus.storeIdentityEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Pass TikTok's install checks",
                    "TikTok checks how it was signed and installed. This answers those checks "
                            + "the way the Play Store version would. Try it if follows or likes "
                            + "undo themselves after a refresh. It may not help, since TikTok "
                            + "has other checks.",
                    Settings.STORE_IDENTITY
            ));
            addPreference(new ChoicePreference(context, "Store TikTok thinks it came from",
                    Settings.STORE_IDENTITY_INSTALLER,
                    new String[]{"Play Store", "Galaxy Store", "AppGallery", "Amazon Appstore"},
                    StoreIdentity.installers()));
        }
        if (SettingsStatus.passkeySignInEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Sign in without a passkey",
                    "TikTok treats your phone as one without passkeys, so signing in asks for your "
                            + "password or a code by email or text instead. Password managers won't "
                            + "hand a passkey to a patched app. If TikTok's 2-step check still wants "
                            + "only a passkey, add email or text as a way to verify on tiktok.com or "
                            + "another phone first.",
                    Settings.SKIP_PASSKEY_SIGN_IN
            ));
        }
        if (SettingsStatus.appLanguageEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Keep the language picked in TikTok",
                    "When TikTok starts and decides the phone's language changed, it forgets the "
                            + "language you picked in its settings and follows the phone. With this "
                            + "on, your pick stays. Counts from TikTok's next start.",
                    Settings.KEEP_APP_LANGUAGE
            ));
        }
        if (SettingsStatus.remoteConfigFreezeEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Freeze TikTok's experiments",
                    "TikTok's servers keep sending it new settings, which is how it tests new "
                            + "layouts and features on people. With this on, TikTok keeps the ones "
                            + "it has now and ignores new ones. If something in TikTok stops "
                            + "working, turn this off so it can get fixes.",
                    Settings.FREEZE_REMOTE_CONFIG
            ));
        }
        // Each of these used to change TikTok the moment it was patched in, with no switch. They
        // start off now, so a row here is the only way any of them does anything.
        if (hasPerformance()) {
            addPreference(new SectionHeadingPreference(context, "Performance"));
        }
        if (SettingsStatus.skipSplashAdEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Skip the splash ad",
                    "Stop the full-screen ad TikTok can show while it starts up.",
                    Settings.SKIP_SPLASH_AD
            ));
        }
        if (SettingsStatus.skipUpdateChecksEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Skip update checks",
                    "Stop the two background tasks TikTok uses to check for updates, one of them "
                            + "when your phone starts. Some in-app update prompts may stop. Play "
                            + "Store updates still work.",
                    Settings.SKIP_UPDATE_CHECKS
            ));
        }
        if (SettingsStatus.limitBackgroundTrafficEnabled) {
            // Patched with Skip notification setup, the same switch stops push setup as well.
            addPreference(new TogglePreference(
                    context,
                    "Limit background traffic",
                    SettingsStatus.skipPushSetupEnabled
                            ? "Stop TikTok loading upcoming videos ahead of time and setting up "
                                    + "notifications. You won't get notifications, messages "
                                    + "included, while this is on. Videos may take a moment "
                                    + "longer to start."
                            : "Stop TikTok loading upcoming videos ahead of time. It uses less "
                                    + "data, but videos may take a moment longer to start.",
                    Settings.LIMIT_BACKGROUND_TRAFFIC
            ));
        }
        if (SettingsStatus.animatedImageCacheEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Don't decode animated frames ahead",
                    "Animated stickers and GIFs decode each frame as it's shown instead of a few "
                            + "ahead, so they use a little less memory. Applies to the next ones "
                            + "that load.",
                    Settings.DROP_ANIMATED_IMAGE_CACHE
            ));
        }
    }
}
