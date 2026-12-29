/*
 * Forked from:
 * https://github.com/ReVanced/revanced-patches/blob/377d4e15016296b45d809697f7f69bce74badd3a/extensions/tiktok/src/main/java/app/revanced/extension/tiktok/settings/preference/TikTokPreferenceFragment.java
 * Mirror, since GitHub blocks the original: https://gitlab.com/ReVanced/revanced-patches/-/blob/main/extensions/tiktok/src/main/java/app/revanced/extension/tiktok/settings/preference/TikTokPreferenceFragment.java
 */

package app.morphe.extension.tiktok.settings.preference;

import app.morphe.extension.tiktok.playback.FeedMute;
import app.morphe.extension.tiktok.settings.L10n;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.provider.DocumentsContract;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.view.Window;
import android.widget.ListView;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfeedPause;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.tiktok.blockauthor.BlockAuthorOverlay;
import app.morphe.extension.tiktok.captions.CaptionTools;
import app.morphe.extension.tiktok.comment.CommentSearch;
import app.morphe.extension.tiktok.featuregatelab.FeatureGateLabFragment;
import app.morphe.extension.tiktok.featuregatelab.FeatureGateLabRuntime;
import app.morphe.extension.tiktok.settings.ProblemReport;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SystemBarInsets;
import app.morphe.extension.tiktok.share.ShareUrlSanitizer;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.feed.ProfileGridCount;
import app.morphe.extension.tiktok.settings.preference.categories.CommentsPreferenceCategory;
import app.morphe.extension.tiktok.settings.preference.categories.DebugPreferenceCategory;
import app.morphe.extension.tiktok.settings.preference.categories.DownloadsPreferenceCategory;
import app.morphe.extension.tiktok.settings.preference.categories.ExtensionPreferenceCategory;
import app.morphe.extension.tiktok.settings.preference.categories.FeedFilterPreferenceCategory;
import app.morphe.extension.tiktok.settings.preference.categories.FeedNavigationPreferenceCategory;
import app.morphe.extension.tiktok.settings.preference.categories.InboxPreferenceCategory;
import app.morphe.extension.tiktok.settings.preference.categories.InterfacePreferenceCategory;
import app.morphe.extension.tiktok.settings.preference.categories.PlaybackPreferenceCategory;
import app.morphe.extension.tiktok.settings.preference.categories.PrivacyPreferenceCategory;
import app.morphe.extension.tiktok.settings.preference.categories.ScreenTimePreferenceCategory;
import app.morphe.extension.tiktok.settings.preference.categories.SharePreferenceCategory;
import app.morphe.extension.tiktok.settings.preference.categories.SimSpoofPreferenceCategory;
import app.morphe.extension.tiktok.wellbeing.SessionBudget;
import app.morphe.extension.tiktok.wellbeing.SessionLockOverlay;

@SuppressWarnings("deprecation")
public class TikTokPreferenceFragment extends AbstractPreferenceFragment {
    private static final String FEATURE_GATE_LAB_KEY = "action_feature_gate_lab";
    private static final String PAUSE_SUMMARY = "Pause Metra's switches after TikTok restarts. Your settings stay saved. Changes made when you patched, like the app's name or icon, stay.";
    /** A switch from a patch left unticked in the Manager is on no page and in no index, and
     *  nothing else on the screen says so (#29 looked for Fill without its patch). */
    private static final String NO_MATCHES_SUMMARY = "Try a different word or clear the search. "
            + "Switches from patches you didn't tick in Morphe Manager aren't listed.";
    private static final int REQUEST_DOWNLOAD_PATH_FOLDER = 8841;
    private static final int HIGHLIGHT_OWNER = 0x7f7f4005;
    private static final String ARG_SECTION = "morphe_settings_section";
    private static final String ARG_HUB = "morphe_settings_hub";
    private static final String ARG_SEARCH = "morphe_settings_search";
    private static final String ARG_TARGET_KEY = "morphe_settings_target_key";
    /** A checklist row's one box: the setting key of the member search landed on. */
    private static final String ARG_TARGET_MEMBER = "morphe_settings_target_member";
    /**
     * The row a restart was pressed with at the top of the screen. The page comes back scrolled
     * to it, quietly: unlike a search result's target it isn't flashed and changes nothing else.
     */
    private static final String ARG_RETURN_ROW = "morphe_settings_return_row";
    /** Between the page and the row in a return marker: "home#hushfeed_paused". */
    private static final char ROW_MARK = '#';
    /** The page names a restart's return marker carries ({@link #pageKey}). */
    public static final String PAGE_HOME = "home";
    /** The Feature Gate Lab, which the settings screen opens over home after a restart from it. */
    public static final String PAGE_LAB = "lab";
    static final String REPORT_PROBLEM_KEY = "action_report_problem";
    static final String SUPPORT_KEY = "action_support_hushfeed";
    static final String SUPPORT_URL = "https://ko-fi.com/P5P5YOUU7";
    static final String PAGE_SEARCH = "search";
    private static final String PAGE_HUB = "hub:";
    private static final String PAGE_SECTION = "section:";
    // Volatile: a file read or write's worker looks it up to report in the page open now.
    private static volatile TikTokPreferenceFragment activeFragment;
    /** Rows on this page whose sentence was swapped for "Restart pending.", to swap back. */
    private final java.util.Set<Preference> pendingSummaries =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    /** Summaries a parent's reason was appended to, so it can be taken off again. */
    private final java.util.Map<Preference, String> reasonSummaries = new java.util.IdentityHashMap<>();
    /**
     * Which folder setting the picker was opened for, by key rather than by the preference
     * itself. The picker is a separate activity, so this one is routinely destroyed behind it
     * and the object that was waiting no longer belongs to the screen that comes back.
     */
    private static String pendingDownloadPathKey;
    private static final String PENDING_DOWNLOAD_PATH_STATE = "morphe_pending_download_path";
    private static final String SEARCH_QUERY_STATE = "morphe_search_query";
    private static final String SEARCH_POSITION_STATE = "morphe_search_position";
    private static final String SEARCH_OFFSET_STATE = "morphe_search_offset";
    private static final String SEARCH_POSITION_QUERY_STATE = "morphe_search_position_query";
    private int searchPosition = -1, searchOffset;
    private String searchPositionQuery;
    private SettingsListAdapter styledAdapter;
    /**
     * Set once this page has scrolled to where it was opened for. Back to a page another one
     * opened over brings this same instance back with a new view and no saved state, which
     * looks like an arrival; the page keeps where the reader left it instead.
     */
    private boolean arrived;
    private PreferenceScreen searchScreen;
    private List<SearchResult> searchIndex;
    /** Set when a search result opens its page, where its setting may change. */
    private boolean searchIndexStale;
    private final List<Preference> searchRows = new ArrayList<>();
    /** The search the rows below the box show, trimmed. */
    private String shownSearch = "";
    private SettingsSearchInputPreference searchInput;
    private SettingsHeaderPreference masterHeader;
    /** The icon, name and version over the rows. The bar above the list names the page once it's gone. */
    private SettingsHeader pageHeader;
    /** The bar pinned above the list: the main header, once the page it heads is fully built. */
    private SettingsHeaderPreference barHeader;
    private android.widget.FrameLayout barSlot;
    private SettingsSearchEntryPreference searchEntry;
    private SettingsViewTogglePreference viewToggle;
    private final java.util.Map<Section, SettingsMenuPreference> sectionMenus =
            new java.util.EnumMap<>(Section.class);
    private SettingsMenuPreference aboutMenu;
    /** Sections whose rows are built: each the first time it opens, Pause and the looks with the main page. */
    private final java.util.Set<Section> builtSections = java.util.EnumSet.noneOf(Section.class);
    /** The category whose page shows in place of the main page, or null on the main page. */
    private Section openPage;
    private static final String FEED_ROUTE = "feed_topic_";
    private static final String PRIVACY_ROUTE = "privacy_topic_";

    private static String topicRoute(Section section) {
        return section == Section.PRIVACY ? PRIVACY_ROUTE : FEED_ROUTE;
    }

    private static boolean hasTopics(Section section) {
        return section == Section.FEED_FILTER || section == Section.PRIVACY;
    }
    private final java.util.Map<Preference, String> topicOwners = new java.util.IdentityHashMap<>();
    private final java.util.Map<String, SettingsMenuPreference> topicLinks = new java.util.LinkedHashMap<>();
    private String currentTopic;
    private SectionHeadingPreference topicHeading;
    private RiskNoticePreference riskNotice;
    /** Reset to defaults, at the end of the open page. */
    private Preference resetRow;
    /** Rows of the main page's last part that each start a card of their own. */
    private Preference reportRow, exportRow, suspendedMenu, supportRow;
    static final String RESET_PAGE_KEY = "action_reset_page";
    static final String EXPORT_KEY = "action_export_settings";
    static final String IMPORT_KEY = "action_import_settings";
    static final String SUSPENDED_KEY = "hushfeed_suspended";
    /** TikTok's own help page for banned accounts, from its help center's list of articles. */
    static final String SUSPENDED_HELP_URL =
            "https://support.tiktok.com/en/safety-hc/account-and-user-safety/content-violations-and-bans";
    private static final String EXPANDED_STATE = "morphe_expanded_settings";
    private static final String SEARCH_ACTIVE_STATE = "morphe_inline_search_active";
    private static final String ARG_EXPANDED = "morphe_initial_expanded_settings";
    private ArrayList<String> restoredExpanded;
    private ArrayList<String> searchExpanded;
    private boolean restoringState, restoredSearch;

    @Override public void onCreate(Bundle state) {
        restoringState = state != null;
        if (state != null) {
            restoredExpanded = state.getStringArrayList(EXPANDED_STATE);
            restoredSearch = state.getBoolean(SEARCH_ACTIVE_STATE);
        }
        super.onCreate(state);
    }

    /**
     * Each section carries one sentence, used both as the subtitle on the home row and as the
     * caption at the top of its own page. There used to be two, and they disagreed: the
     * Downloads row promised quality and subtitles while its page said path and watermark.
     */
    private enum Section {
        FEED_FILTER("Feed filter", "Choose what reaches your feed", SettingsMenuPreference.Icon.FILTER),
        FEED_NAVIGATION("Feed tabs", "Arrange your feed and bottom tabs", SettingsMenuPreference.Icon.TABS),
        INTERFACE("Feed screen", "Captions, gestures and on-screen controls", SettingsMenuPreference.Icon.LAYOUT),
        PLAYBACK("Playback", "Quality, speed and auto-advance", SettingsMenuPreference.Icon.PLAYBACK),
        SCREEN_TIME("Screen time", "Daily budgets, reminders and the hold", SettingsMenuPreference.Icon.SCREEN_TIME),
        COMMENTS("Comments", "Filters, translation and copy options", SettingsMenuPreference.Icon.COMMENTS),
        DOWNLOADS("Downloads", "Quality, files, subtitles and hand-off", SettingsMenuPreference.Icon.DOWNLOADS),
        SHARE("Share sheet", "People, shortcuts and sending controls", SettingsMenuPreference.Icon.SHARE),
        INBOX("Inbox", "Choose which rows and controls appear", SettingsMenuPreference.Icon.INBOX),
        PRIVACY("Privacy", "Tracking, device access and links", SettingsMenuPreference.Icon.PRIVACY),
        REGION("Region", "Country and network preferences", SettingsMenuPreference.Icon.REGION),
        BEHAVIOR("App", "Layout, search, profile and system", SettingsMenuPreference.Icon.BEHAVIOR),
        LOOK("Colors and language", "Theme, animated text and language", SettingsMenuPreference.Icon.PALETTE),
        DIAGNOSTICS("Pause and diagnostics", "Pause Metra, logging, hook status and reports", SettingsMenuPreference.Icon.DIAGNOSTICS),
        BACKUP("Backup and restore", "Save, restore, reset and undo your settings", SettingsMenuPreference.Icon.BACKUP);

        final String title;
        final String description;
        final SettingsMenuPreference.Icon icon;

        Section(String title, String description, SettingsMenuPreference.Icon icon) {
            this.title = title;
            this.description = description;
            this.icon = icon;
        }

        /** Whether the bundle carries the patches behind this page. */
        boolean isAvailable() {
            switch (this) {
                case FEED_FILTER: return FeedFilterPreferenceCategory.isAvailable();
                case FEED_NAVIGATION: return FeedNavigationPreferenceCategory.isAvailable();
                case INTERFACE: return InterfacePreferenceCategory.isAvailable();
                case PLAYBACK: return PlaybackPreferenceCategory.isAvailable();
                case SCREEN_TIME: return ScreenTimePreferenceCategory.isAvailable();
                case COMMENTS: return CommentsPreferenceCategory.isAvailable();
                case DOWNLOADS: return DownloadsPreferenceCategory.isAvailable();
                case SHARE: return SharePreferenceCategory.isAvailable();
                case INBOX: return InboxPreferenceCategory.isAvailable();
                case PRIVACY: return PrivacyPreferenceCategory.isAvailable();
                case REGION: return SimSpoofPreferenceCategory.isAvailable();
                case BEHAVIOR: return ExtensionPreferenceCategory.isAvailable();
                // Pause Hushfeed lives here, so the page is there whatever the bundle carries.
                case DIAGNOSTICS:
                case LOOK:
                case BACKUP:
                default: return true;
            }
        }

        /** Its tile's colour, from the palette every Hush package shares (HushGram's CategoryTiles). */
        int tile() {
            switch (this) {
                case PRIVACY: case FEED_NAVIGATION: case BEHAVIOR: return CategoryTiles.INDIGO;
                case SCREEN_TIME: return CategoryTiles.PURPLE;
                case INBOX: case DOWNLOADS: case DIAGNOSTICS: case BACKUP: return CategoryTiles.GREEN;
                case FEED_FILTER: case COMMENTS: case LOOK: return CategoryTiles.CYAN;
                case REGION: case SHARE: return CategoryTiles.TEAL;
                case INTERFACE: return CategoryTiles.PINK;
                case PLAYBACK: return CategoryTiles.ORANGE;
                default: return CategoryTiles.INDIGO;
            }
        }
    }

    /**
     * The main page's groups, by what the categories are for, each a name over one card. Privacy
     * comes first, with Ghost mode on its page; the Feature Gate Lab and About close the App group.
     */
    private enum Group {
        PRIVACY("Privacy", Section.PRIVACY, Section.REGION),
        CONTENT("Content", Section.FEED_FILTER, Section.FEED_NAVIGATION, Section.COMMENTS,
                Section.INBOX, Section.SHARE),
        MEDIA("Media and storage", Section.PLAYBACK, Section.DOWNLOADS),
        LOOK("Look", Section.INTERFACE, Section.LOOK),
        APP("App", Section.BEHAVIOR, Section.SCREEN_TIME, Section.DIAGNOSTICS, Section.BACKUP);

        final String title;
        final Section[] sections;

        Group(String title, Section... sections) {
            this.title = title;
            this.sections = sections;
        }
    }

    /**
     * The one page that isn't a section. Every section is a row on the home page (Matt,
     * 2026-10-12: at most one level below it), so the four groups that used to sit between them
     * are gone, and a restart marker naming one of those opens the home page.
     */
    private enum Hub {
        ABOUT("About Metra", "Version, changes and licenses");

        final String title;
        final String description;

        Hub(String title, String description) {
            this.title = title;
            this.description = description;
        }
    }

    private static final class SearchResult implements app.morphe.extension.tiktok.settings.SearchMatch.Row {
        final Section section;
        final String key;
        final String title;
        final String summary;
        final String category;
        /** The setting key of one box in a checklist row, or null for a row of its own. */
        final String member;
        /** Folded once when the index is built: it never changes, and a query is typed a letter
         *  at a time over about 170 of these. */
        final String normalized;
        /** The title alone, folded the same way, so a hit there ranks above a description hit. */
        final String normalizedTitle;
        /** A plain switch, which the results flip where it stands instead of opening its page. */
        boolean flipsInPlace;
        /** The row's text without its choice labels, folded, to tell a hit on one of those apart. */
        private final String normalizedShown;

        SearchResult(Section section, String key, String title, String summary, String category) {
            this(section, key, title, summary, category, "");
        }

        /** {@code keywords} are searched but never shown: words a reader types for the row that
         *  its title and description don't use. */
        SearchResult(Section section, String key, String title, String summary, String category,
                String keywords) {
            this(section, key, title, summary, category, keywords, "");
        }

        /** {@code choices} are a choice row's options, of which its summary names only the chosen one. */
        SearchResult(Section section, String key, String title, String summary, String category,
                String keywords, String choices) {
            this(section, key, null, title, summary, category,
                    title + " " + summary + " " + category + " " + keywords, choices);
        }

        private SearchResult(Section section, String key, String member, String title,
                String summary, String category, String searched, String choices) {
            this.section = section;
            this.key = key;
            this.member = member;
            this.title = title;
            this.summary = summary;
            this.category = category;
            this.normalizedShown = normalizeSearchText(searched);
            this.normalized = choices.isEmpty() ? normalizedShown : normalizeSearchText(searched + " " + choices);
            this.normalizedTitle = normalizeSearchText(title);
        }

        /** Found by an option other than the chosen one, which only the row's dialog shows. */
        boolean foundByChoiceOnly(String query) {
            String folded = normalizeSearchText(query == null ? "" : query);
            return !folded.isEmpty() && normalized.contains(folded) && !normalizedShown.contains(folded);
        }

        /**
         * One box in a checklist row. Its second line names the row it sits in, but the row's
         * title is not searched: "hide buttons" would otherwise list all seven boxes under the
         * row that already answers it.
         */
        static SearchResult member(Section section, String key, String member, String label,
                String rowTitle, String category) {
            return new SearchResult(section, key, member, label, rowTitle, category,
                    label + " " + category, "");
        }

        String displaySummary() {
            if (summary.isEmpty()) {
                return category;
            }
            return category + " · " + summary;
        }

        @Override public String searchedText() {
            return normalized;
        }

        @Override public String titleText() {
            return normalizedTitle;
        }
    }

    public static void openSeenVideoHistoryPicker() {
        if (activeFragment != null && activeFragment.isAdded()) {
            ImportSeenVideoHistoryPreference.pickFile(activeFragment);
        } else {
            SettingsActionBanner.showNotice(Utils.getContext(), L10n.t(
                    "Reopen Metra settings, then choose the file"));
        }
    }

    /** Import a font file, whose picker answers the page that asked. */
    public static void openImportedFontPicker(boolean emoji) {
        if (activeFragment != null && activeFragment.isAdded()) {
            ImportedFontPreference.pickFile(activeFragment, emoji);
        } else {
            SettingsActionBanner.showNotice(Utils.getContext(), L10n.t(
                    "Reopen Metra settings, then choose the file"));
        }
    }

    /** Pick a badge picture (#549), whose picker answers the page that asked. */
    public static void openBadgePicturePicker() {
        if (activeFragment != null && activeFragment.isAdded()) {
            CustomBadgePreference.pickFile(activeFragment);
        } else {
            SettingsActionBanner.showNotice(Utils.getContext(), L10n.t(
                    "Reopen Metra settings, then choose the file"));
        }
    }

    /** Save your likes from a TikTok data export, whose picker answers the page that asked. */
    public static void openLikesExportPicker() {
        if (activeFragment != null && activeFragment.isAdded()) {
            LikesExportPreference.pickFile(activeFragment);
        } else {
            SettingsActionBanner.showNotice(Utils.getContext(), L10n.t(
                    "Reopen Metra settings, then choose the file"));
        }
    }

    /**
     * Owes a restart for a file the next start reads rather than a setting, the way turning
     * Hushfeed back on owes one for its marker file, and says so on the page open now.
     */
    static void noteFileRestartPending(String key) {
        AbstractPreferenceFragment.restartPending.add(key);
        TikTokPreferenceFragment open = active();
        if (open != null) open.refreshRestartPending();
    }

    /** Takes back a restart {@link #noteFileRestartPending} owed, once what needed it is undone. */
    static void noteFileRestartSettled(String key) {
        AbstractPreferenceFragment.restartPending.remove(key);
        TikTokPreferenceFragment open = active();
        if (open != null) open.refreshRestartPending();
    }

    /** Save or Restore seen history, whose picker answers the page that asked. */
    public static void openSeenHistoryFilePicker(int request) {
        if (activeFragment != null && activeFragment.isAdded()) {
            SeenHistoryFilePreference.pickFile(activeFragment, request);
        } else {
            SettingsActionBanner.showNotice(Utils.getContext(), L10n.t(
                    "Reopen Metra settings, then choose the file"));
        }
    }

    public static void openDownloadPathFolderPicker(DownloadPathPreference preference) {
        if (activeFragment == null) {
            app.morphe.extension.shared.Utils.showToastLong(L10n.t(
                    "No folder picker here. Type the folder in the row."));
            return;
        }

        pendingDownloadPathKey = preference.getKey();
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            activeFragment.startActivityForResult(intent, REQUEST_DOWNLOAD_PATH_FOLDER);
        } catch (ActivityNotFoundException exception) {
            pendingDownloadPathKey = null;
            app.morphe.extension.shared.Utils.showToastLong(L10n.t(
                    "No folder picker here. Type the folder in the row."));
        }
    }

    @Override
    protected void syncPreferenceWithStoredValue(@NonNull Preference pref,
                                                @NonNull Setting<?> setting,
                                                @NonNull SharedPreferences preferences) {
        if (pref instanceof NumberInputPreference) {
            NumberInputPreference numberPref = (NumberInputPreference) pref;
            numberPref.setValueWithoutPersisting(preferences.getString(setting.key, setting.defaultValue.toString()));
        } else if (pref instanceof CreatorListPreference) {
            CreatorListPreference creatorPref = (CreatorListPreference) pref;
            creatorPref.setValue(preferences.getString(setting.key, setting.defaultValue.toString()));
        } else if (pref instanceof RangeValuePreference) {
            RangeValuePreference rangePref = (RangeValuePreference) pref;
            rangePref.setValue(preferences.getString(setting.key, setting.defaultValue.toString()));
        } else if (pref instanceof DownloadPathPreference) {
            DownloadPathPreference pathPref = (DownloadPathPreference) pref;
            pathPref.setValue(preferences.getString(setting.key, setting.defaultValue.toString()));
        } else if (pref instanceof TabSelectionPreference) {
            TabSelectionPreference tabsPref = (TabSelectionPreference) pref;
            tabsPref.setValue(preferences.getString(setting.key, setting.defaultValue.toString()));
        } else {
            super.syncPreferenceWithStoredValue(pref, setting, preferences);
        }
    }

    @Override
    protected void syncSettingWithPreference(
            @NonNull Preference pref,
            @NonNull Setting setting,
            boolean applySettingToPreference
    ) {
        if (pref instanceof NumberInputPreference) {
            NumberInputPreference numberInputPreference = (NumberInputPreference) pref;
            if (applySettingToPreference) {
                numberInputPreference.setValueWithoutPersisting(setting.savedValue().toString());
            } else {
                Setting.privateSetValueFromString(setting, numberInputPreference.getValue());
            }
        } else if (pref instanceof CreatorListPreference) {
            CreatorListPreference creatorListPreference = (CreatorListPreference) pref;
            if (applySettingToPreference) {
                creatorListPreference.setValue(setting.savedValue().toString());
            } else {
                Setting.privateSetValueFromString(setting, creatorListPreference.getValue());
            }
        } else if (pref instanceof RangeValuePreference) {
            RangeValuePreference rangeValuePref = (RangeValuePreference) pref;
            if (applySettingToPreference) {
                rangeValuePref.setValue(setting.savedValue().toString());
            } else {
                Setting.privateSetValueFromString(setting, rangeValuePref.getValue());
            }
        } else if (pref instanceof DownloadPathPreference) {
            DownloadPathPreference downloadPathPref = (DownloadPathPreference) pref;
            if (applySettingToPreference) {
                downloadPathPref.setValue(setting.savedValue().toString());
            } else {
                Setting.privateSetValueFromString(setting, downloadPathPref.getValue());
            }
        } else if (pref instanceof TabSelectionPreference) {
            TabSelectionPreference tabSelectionPref = (TabSelectionPreference) pref;
            if (applySettingToPreference) {
                tabSelectionPref.setValue(setting.savedValue().toString());
            } else {
                Setting.privateSetValueFromString(setting, tabSelectionPref.getValue());
            }
        } else {
            super.syncSettingWithPreference(pref, setting, applySettingToPreference);
        }
        if (!applySettingToPreference
                && (setting == Settings.BLOCK_AUTHOR_BUTTON
                || setting == Settings.LOCAL_HIDE_BUTTON
                || setting == Settings.BLOCK_SOUND_BUTTON
                || setting == Settings.NOT_INTERESTED_BUTTON
                || setting == Settings.FEED_MUTE_BUTTON
                || setting == Settings.DOWNLOAD_BUTTON
                || setting == Settings.VIDEO_BUTTON_SIZE
                || setting == Settings.VIDEO_BUTTONS_OVER_RAIL)) {
            BlockAuthorOverlay.refresh();
        }
        if (!applySettingToPreference && setting == Settings.FEED_MUTED) {
            FeedMute.refresh();
            BlockAuthorOverlay.refresh();
        }
        if (!applySettingToPreference && (setting == Settings.COMMENT_SEARCH || setting == Settings.COMMENT_EXPORT
                || setting == Settings.COMMENT_SEARCH_FOLDED)) {
            CommentSearch.onSettingChanged();
        }
        if (!applySettingToPreference && (setting == Settings.KEEP_CAPTIONS_CLEAR_DISPLAY
                || setting == Settings.CAPTION_CLEAR_DISPLAY_SPOT || setting == Settings.CAPTION_CLEAR_DISPLAY_OFFSET)) {
            CaptionTools.onSettingChanged();
        }
        if (!applySettingToPreference && setting == Settings.COMMENT_BATCH_TRANSLATION) {
            app.morphe.extension.tiktok.translation.CommentTranslateButton.onAutoTranslateChanged();
        }
        if (!applySettingToPreference && (setting == Settings.SHOW_COMMENTER_HANDLE
                || setting == Settings.SHOW_COMMENTER_REGION || setting == Settings.COLOR_COMMENTER_NAMES
                || setting == Settings.REGION_AS_FLAG || setting == Settings.REGION_FLAG_WITH_CODE
                || setting == Settings.REGION_CODE_LETTERS || setting == Settings.REGION_CODE_KEEP_TWO
                || setting == BaseSettings.PAUSED
                || setting == Settings.PUBLISH_DATE_EVERYWHERE || setting == Settings.PUBLISH_DATE_DAY_FIRST
                || setting == Settings.PUBLISH_DATE_MONTH_NAME || setting == Settings.PUBLISH_DATE_INSTEAD_OF_AGE)) {
            app.morphe.extension.tiktok.comment.CommenterDetails.onSettingChanged();
        }
        if (!applySettingToPreference && (setting == Settings.FEED_DESCRIPTION_TEXT_SIZE
                || setting == Settings.FEED_AUTHOR_TEXT_SIZE || setting == Settings.FEED_TEXT_COLOR
                || setting == Settings.FEED_TEXT_BACKDROP || setting == BaseSettings.PAUSED)) {
            app.morphe.extension.tiktok.feed.FeedTextSize.onSettingChanged();
        }
        if (!applySettingToPreference && (setting == Settings.GRID_SEARCH || setting == BaseSettings.PAUSED)) {
            app.morphe.extension.tiktok.feed.GridSearch.onSettingChanged();
        }
        if (!applySettingToPreference && setting == BaseSettings.PAUSED) {
            refreshStatusCard();
        }
    }

    @Override
    protected boolean prefIsSetToDefault(Preference pref, Setting<?> setting) {
        String defaultValue = setting.defaultValue.toString();
        if (pref instanceof NumberInputPreference) {
            return defaultValue.equals(((NumberInputPreference) pref).getValue());
        }
        if (pref instanceof CreatorListPreference) {
            return defaultValue.equals(((CreatorListPreference) pref).getValue());
        }
        if (pref instanceof RangeValuePreference) {
            return defaultValue.equals(((RangeValuePreference) pref).getValue());
        }
        if (pref instanceof DownloadPathPreference) {
            return defaultValue.equals(((DownloadPathPreference) pref).getValue());
        }
        if (pref instanceof TabSelectionPreference) {
            return defaultValue.equals(((TabSelectionPreference) pref).getValue());
        }
        return super.prefIsSetToDefault(pref, setting);
    }

    @Override
    protected boolean preferenceShowsSettingValue(@NonNull Preference pref,
                                                  @NonNull Setting<?> setting) {
        String expected = setting.savedValue() instanceof Enum<?>
                ? ((Enum<?>) setting.savedValue()).name() : String.valueOf(setting.savedValue());
        if (pref instanceof NumberInputPreference) {
            return expected.equals(((NumberInputPreference) pref).getValue());
        }
        if (pref instanceof CreatorListPreference) {
            return expected.equals(((CreatorListPreference) pref).getValue());
        }
        if (pref instanceof RangeValuePreference) {
            return expected.equals(((RangeValuePreference) pref).getValue());
        }
        if (pref instanceof DownloadPathPreference) {
            return expected.equals(((DownloadPathPreference) pref).getValue());
        }
        if (pref instanceof TabSelectionPreference) {
            return expected.equals(((TabSelectionPreference) pref).getValue());
        }
        return super.preferenceShowsSettingValue(pref, setting);
    }

    @Override protected CharSequence initializationErrorTitle(Context context) {
        return L10n.t(context, "Settings couldn't open");
    }

    @Override protected CharSequence initializationErrorSummary(Context context) {
        return L10n.t(context, "Try again, or go back to TikTok.");
    }

    @Override protected CharSequence initializationBackLabel(Context context) {
        return L10n.t(context, "Back");
    }

    @Override protected CharSequence initializationRetryLabel(Context context) {
        return L10n.t(context, "Retry");
    }

    /**
     * Draws Retry as the way forward and Back as the way out.
     *
     * <p>Both were plain rows in the same weight and colour, so the page that opens when settings
     * will not load offered two identical looking choices and no sense of which one to take.
     */
    @Override protected ErrorActionStyler errorActionStyler() {
        // SettingsListAdapter styles the rows again after this, so it applies the same helper.
        return SettingsUi::styleErrorAction;
    }

    @Override protected CharSequence preferenceChangeRecoveredMessage(Context context) {
        return L10n.t(context, "The setting couldn't finish updating. Its saved value is shown.");
    }

    @Override protected CharSequence preferenceChangeRecoveryFailedMessage(Context context) {
        return L10n.t(context,
                "Settings couldn't refresh completely. Reopen settings and try again.");
    }

    @Override
    protected void initialize() {
        final var context = getActivity();
        activeFragment = this;
        // Set again at the end. A page that fails to build shows its error rows with no bar.
        barHeader = null;

        // Nothing sets one. The framework only raises that dialog for a setting carrying a
        // userDialogMessage, and no setting in this bundle has one, so this was a translated
        // string for a screen nobody could reach. The safety net Reset and Undo do want is its
        // own item on the roadmap.
        confirmDialogTitle = null;

        // The two sentences the shared library says on this bundle's behalf. It cannot reach a
        // translation table itself, so they are handed to it once, from here, where the
        // settings screen is being built and a context is at hand.
        savedMessage = L10n.t(context, "Saved. Restart TikTok to apply this.");
        AbstractPreferenceFragment.setRestartFeedbackPresenter((feedbackContext, ignored) ->
                SettingsActionBanner.showPendingChange(feedbackContext));
        app.morphe.extension.shared.settings.preference.LogBufferManager.clearedMessage =
                L10n.t(context, "Diagnostic data cleared. Tap again to put it back.");
        app.morphe.extension.shared.settings.preference.LogBufferManager.nothingToClearMessage =
                L10n.t(context, "There is no diagnostic data to clear");
        app.morphe.extension.shared.settings.preference.LogBufferManager.restoredMessage =
                L10n.t(context, "Diagnostic data put back");
        app.morphe.extension.shared.settings.preference.LogBufferManager.nothingToRestoreMessage =
                L10n.t(context, "There is no diagnostic data to put back");
        app.morphe.extension.shared.settings.preference.LogBufferManager.restoreFailedMessage =
                L10n.t(context, "Couldn't put back the diagnostic data. Try again.");
        // The rest of what the shared export path says, on a German phone in German. Every one
        // of these reached the reader in English, branded for the library rather than the
        // bundle, and two of them carried an exception's text.
        app.morphe.extension.shared.settings.preference.LogBufferManager.nothingToExportMessage =
                L10n.t(context, "No matching diagnostics found");
        app.morphe.extension.shared.settings.preference.LogBufferManager.copiedMessage =
                L10n.t(context, "Diagnostic report copied to the clipboard");
        app.morphe.extension.shared.settings.preference.LogBufferManager.exportFailedMessage =
                L10n.t(context, "The diagnostic report couldn't be saved. Try again.");
        app.morphe.extension.shared.settings.preference.LogBufferManager.noContextMessage =
                L10n.t(context, "The diagnostic report couldn't be saved yet. Try again in a moment.");
        app.morphe.extension.shared.settings.preference.LogBufferManager.alreadySavingMessage =
                L10n.t(context, "A diagnostic report is already being saved");
        app.morphe.extension.shared.settings.preference.LogBufferManager.savedToMessage =
                L10n.t(context, "Full report saved to %1$s");
        app.morphe.extension.shared.settings.preference.LogBufferManager.couldNotStartMessage =
                L10n.t(context, "Couldn't start the report export. Try again.");
        // Four whole sentences rather than five fragments, so each one is a row a translator
        // can move the numbers around inside. The context is asked for when a line is written
        // rather than captured here: this writer is a static and outlives the screen.
        app.morphe.extension.shared.diagnostics.HookStatus.setLineWriter(
                (family, found, missing, truncated, firstMiss) -> {
                    Context lineContext = app.morphe.extension.shared.Utils.getContext();
                    if (firstMiss == null) {
                        return truncated
                                ? L10n.f(lineContext, "%1$s: %2$d found, %3$d missing, and more it "
                                        + "stopped counting", family, found, missing)
                                : L10n.f(lineContext, "%1$s: %2$d found, %3$d missing",
                                        family, found, missing);
                    }
                    return truncated
                            ? L10n.f(lineContext, "%1$s: %2$d found, %3$d missing, and more it "
                                    + "stopped counting. First missing: %4$s",
                                    family, found, missing, firstMiss)
                            : L10n.f(lineContext, "%1$s: %2$d found, %3$d missing. First missing: "
                                    + "%4$s", family, found, missing, firstMiss);
                });

        SettingsUi.syncDarkMode(context);

        PreferenceScreen preferenceScreen = getPreferenceManager().createPreferenceScreen(context);
        setPreferenceScreen(preferenceScreen);

        topicHeading = null;
        topicOwners.clear();
        topicLinks.clear();
        currentTopic = null;
        sectionMenus.clear();
        builtSections.clear();
        openPage = null;
        resetRow = null;
        aboutMenu = null;
        searchScreen = null;
        searchInput = null;
        searchRows.clear();
        pendingSummaries.clear();
        reasonSummaries.clear();
        createMasterMenu(context, preferenceScreen);
        Bundle arguments = getArguments();
        ArrayList<String> expanded = restoringState ? restoredExpanded
                : arguments == null ? null : arguments.getStringArrayList(ARG_EXPANDED);
        restoreExpanded(expanded);
        if (!restoringState) {
            openPage(getRequestedSection());
            if (getRequestedHub() == Hub.ABOUT) expandAbout();
            String row = getTargetKey();
            if (row == null && arguments != null) row = arguments.getString(ARG_RETURN_ROW);
            if (row != null) {
                expandOwner(row);
                revealTopicTarget(row);
            }
        }
        if (restoringState ? restoredSearch
                : arguments != null && arguments.getBoolean(ARG_SEARCH, false)) {
            createSearchMenu(context, preferenceScreen);
        }
        refreshRestartPending();
        barHeader = masterHeader;
        pinBar();
    }

    @Override
    protected void onRestartPendingChanged() {
        refreshRestartPending();
    }

    /**
     * A choice row keeps its own summary, the chosen label with the restart note under it when
     * its setting needs one. The shared sync writes the bare label over that, which is how the
     * Proxy type and Store installer rows lost the note. A value the row has no label for still
     * takes the shared path, which shows the raw value.
     */
    @Override
    protected void updateListPreferenceSummary(android.preference.ListPreference list,
                                               Setting<?> setting) {
        if (list instanceof ChoicePreference
                && list.findIndexOfValue(setting.savedValue().toString()) >= 0) {
            ((ChoicePreference) list).showValue();
            return;
        }
        super.updateListPreferenceSummary(list, setting);
    }

    /**
     * Pins the restart row while a restart is owed and takes it away when nothing is, and lets
     * the rows that owe it say "Restart pending" in place of the sentence every restart-gated
     * row carries, so the reader can see which of their changes are still waiting.
     */
    /**
     * A row its parent has greyed says which switch would turn it on.
     *
     * <p>Four rows grey out when their parent is off and said nothing about it, so the row read
     * as broken and a screen reader announced only "dimmed". The parent's own title is read off
     * its row rather than kept in a second list, because both rows are always on the same page
     * and a title kept twice is a title that drifts.
     */
    @Override
    protected void updateUIToSettingValues() {
        super.updateUIToSettingValues();
        updateSwitchListAvailability(getPreferenceScreen());
    }

    @Override
    protected void updateUIAvailability() {
        super.updateUIAvailability();
        updateSwitchListAvailability(getPreferenceScreen());
    }

    private void updateSwitchListAvailability(PreferenceGroup group) {
        if (group == null) return;
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference pref = group.getPreference(i);
            if (pref instanceof PreferenceGroup) {
                updateSwitchListAvailability((PreferenceGroup) pref);
            } else if (pref instanceof SwitchListPreference) {
                Setting<?> follows = ((SwitchListPreference) pref).availabilitySetting();
                if (follows != null) updatePreferenceAvailability(pref, follows);
            }
        }
    }

    @Override
    protected void updatePreferenceAvailability(Preference pref, Setting<?> setting) {
        super.updatePreferenceAvailability(pref, setting);
        Context context = getActivity();
        if (context == null || pref.getKey() == null) return;
        String appended = reasonSummaries.remove(pref);
        if (appended != null) {
            CharSequence current = pref.getSummary();
            if (current != null && current.toString().endsWith(appended)) {
                pref.setSummary(current.toString().substring(0, current.length() - appended.length()));
            }
        }
        if (setting.isAvailable()) return;
        String note = waitingNote(context, setting, key -> {
            Preference row = findPreference(key);
            return row == null ? null : row.getTitle();
        });
        if (note == null) return;
        CharSequence summary = pref.getSummary();
        String body = summary == null ? "" : summary.toString();
        // A number row's summary is lines ("0 to 1,000 videos", "Current: Off"), and a space ran
        // the note into the last of them; it gets a line of its own there, and follows the
        // sentence on a prose row. A choice row's summary is its value, "1.5x" or "Video", which
        // read as "Video Turn on ... first." run on, so it gets its own line there too.
        boolean ownLine = body.contains("\n") || pref instanceof android.preference.ListPreference;
        String reason = body.isEmpty() ? note : (ownLine ? "\n" : " ") + note;
        if (body.endsWith(reason)) return;
        pref.setSummary(body + reason);
        reasonSummaries.put(pref, reason);
    }

    /**
     * What a row its parent holds back says: the switch to turn on first, or off, or the field to
     * fill, named by the title {@code titleOf} gives that parent's key. Null when no parent has a
     * title to name.
     */
    private static String waitingNote(Context context, Setting<?> setting, TitleOf titleOf) {
        String parentTitle = null;
        Setting<?> named = null;
        boolean turnOff = false;
        for (Setting<?> parent : setting.getParentSettings()) {
            CharSequence title = titleOf.of(parent.key);
            if (title == null || title.length() == 0) continue;
            // A switch that's on can only hold the row back by being on (Setting.parentNot, as
            // Double tap waits on Double tap by corner), so it's named with "Turn off". "Turn on"
            // sent the reader to a switch already on (#555). A switch that's off goes first.
            boolean on = parent instanceof app.morphe.extension.shared.settings.BooleanSetting
                    && Boolean.TRUE.equals(parent.savedValue());
            if (parentTitle == null || turnOff && !on) {
                parentTitle = title.toString();
                named = parent;
                turnOff = on;
            }
            if (!on) break;
        }
        if (parentTitle == null) return null;
        // The YTDLnis rows wait on a text field holding one app's package, not on a switch, so
        // "Turn on" sent the reader looking for a toggle that isn't there.
        return named == Settings.EXTERNAL_DOWNLOADER_PACKAGE
                ? L10n.f(context, "Put %1$s in %2$s first.", Settings.YTDLNIS_PACKAGE_NAME, parentTitle)
                : turnOff ? L10n.f(context, "Turn off %1$s first.", parentTitle)
                : L10n.f(context, "Turn on %1$s first.", parentTitle);
    }

    /** A setting key's row title, from the page shown or from the search index. */
    private interface TitleOf {
        CharSequence of(String key);
    }

    /** The title of {@code key}'s own row in the search index, or null when no page shows it. */
    private CharSequence indexedTitle(String key) {
        if (searchIndex == null || key == null) return null;
        for (SearchResult result : searchIndex) {
            if (result.member == null && key.equals(result.key)) return result.title;
        }
        return null;
    }

    /**
     * A result whose setting waits on another one (#413). Its page greys the row and says which
     * switch to turn on, and the result read as a row ready to use and said nothing of it. It's
     * greyed here the same way, yet stays a row to tap, since its page is where that switch is.
     */
    private static final class WaitingResultPreference extends Preference {
        WaitingResultPreference(Context context) {
            super(context);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            greyInside(view);
        }

        private static void greyInside(View view) {
            if (!(view instanceof android.view.ViewGroup)) return;
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                child.setEnabled(false);
                greyInside(child);
            }
        }
    }

    private void refreshRestartPending() {
        PreferenceScreen screen = getPreferenceScreen();
        Context context = getActivity();
        if (screen == null || context == null) return;
        java.util.List<String> owedKeys = restartPendingKeys();
        updateRestartAction();
        if (owedKeys.isEmpty()) SettingsActionBanner.dismissPendingChange();

        String generic = L10n.t(context, TogglePreference.RESTART_SENTENCE);
        String pending = L10n.t(context, "Restart pending") + ".";
        for (Preference row : allRows(screen)) {
            if (!owedKeys.contains(row.getKey())) continue;
            CharSequence summary = row == null ? null : row.getSummary();
            if (summary == null || !summary.toString().contains(generic)) continue;
            row.setSummary(summary.toString().replace(generic, pending));
            pendingSummaries.add(row);
        }
        // A switch flipped back owes nothing, so its row says what it said before.
        for (Preference row : new java.util.ArrayList<>(pendingSummaries)) {
            if (owedKeys.contains(row.getKey())) continue;
            pendingSummaries.remove(row);
            CharSequence summary = row == null ? null : row.getSummary();
            if (summary == null || !summary.toString().contains(pending)) continue;
            row.setSummary(summary.toString().replace(pending, generic));
        }
    }

    private static List<Preference> allRows(PreferenceGroup group) {
        List<Preference> rows = new ArrayList<>();
        for (int index = 0; index < group.getPreferenceCount(); index++) {
            Preference row = group.getPreference(index);
            rows.add(row);
            if (row instanceof PreferenceGroup) rows.addAll(allRows((PreferenceGroup) row));
        }
        return rows;
    }

    private void removeSearchRows() {
        for (Preference row : searchRows) {
            searchScreen.removePreference(row);
            reasonSummaries.remove(row);
            pendingSummaries.remove(row);
        }
        searchRows.clear();
    }

    private void updateSearchLongClicks() {
        View view = getView();
        ListView list = view == null ? null : view.findViewById(android.R.id.list);
        if (list != null) list.setLongClickable(searchScreen != null);
    }

    private static java.util.List<String> restartPendingKeys() {
        synchronized (AbstractPreferenceFragment.restartPending) {
            return new java.util.ArrayList<>(AbstractPreferenceFragment.restartPending);
        }
    }

    /** The list under a bar that stays put: back, the page's name and the compact status. */
    @Override
    public View onCreateView(android.view.LayoutInflater inflater, android.view.ViewGroup container,
                             Bundle savedInstanceState) {
        View rows = super.onCreateView(inflater, container, savedInstanceState);
        android.widget.LinearLayout page = new android.widget.LinearLayout(inflater.getContext());
        page.setOrientation(android.widget.LinearLayout.VERTICAL);
        barSlot = new android.widget.FrameLayout(inflater.getContext());
        page.addView(barSlot, new android.widget.LinearLayout.LayoutParams(-1, -2));
        page.addView(rows, new android.widget.LinearLayout.LayoutParams(-1, 0, 1f));
        pinBar();
        return page;
    }

    /** Puts the main header's bar in its slot, again if the page was built anew under it. */
    private void pinBar() {
        if (barSlot == null) return;
        barSlot.removeAllViews();
        if (barHeader == null) return;
        View bar = barHeader.getView(null, barSlot);
        barSlot.addView(bar, new android.widget.FrameLayout.LayoutParams(-1, -2));
        android.widget.LinearLayout toolbar = bar.findViewWithTag("hushfeed_toolbar");
        Context context = toolbar.getContext();
        int side = SettingsUi.dp(context, 4);
        toolbar.setPaddingRelative(side, 0, side, 0);
        android.widget.ImageView search = new android.widget.ImageView(context);
        search.setTag("metra_toolbar_search");
        search.setContentDescription(L10n.t(context, "Search settings"));
        search.setImageDrawable(SettingsMenuPreference.lineIconDrawable(context, SettingsMenuPreference.Icon.SEARCH));
        search.setImageTintList(android.content.res.ColorStateList.valueOf(SettingsUi.textPrimary()));
        int inset = SettingsUi.dp(context, 13);
        search.setPadding(inset, inset, inset, inset);
        SettingsUi.markAsButton(search);
        search.setFocusable(true);
        search.setOnClickListener(v -> openSearch());
        search.setBackground(SettingsUi.pressAndFocusOver(context, SettingsUi.RADIUS_CONTROL,
                SettingsUi.focusRing(context, SettingsUi.RADIUS_CONTROL)));
        int target = SettingsUi.dp(context, 48);
        toolbar.addView(search, new android.widget.LinearLayout.LayoutParams(target, target));
        // The action shares Search's space on detail pages. As an overlay it never
        // remeasures the title or pushes a changed switch down the screen.
        View restart = RestartPendingPreference.button(context,
                v -> RestartPendingPreference.restart(v.getContext()));
        barSlot.addView(restart, new android.widget.FrameLayout.LayoutParams(target, target,
                android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL));
        showTitle();
    }

    private void updateRestartAction() {
        if (barSlot == null) return;
        View restart = barSlot.findViewWithTag(RestartPendingPreference.ROW_TAG);
        if (restart == null) return;
        boolean owed = !AbstractPreferenceFragment.restartPending.isEmpty();
        restart.setVisibility(owed ? View.VISIBLE : View.INVISIBLE);
        if (!owed) return;
        RestartPendingPreference.refresh(restart);
        boolean besideSearch = searchScreen == null && openPage == null;
        android.widget.FrameLayout.LayoutParams params =
                (android.widget.FrameLayout.LayoutParams) restart.getLayoutParams();
        int end = SettingsUi.dp(restart.getContext(), besideSearch ? 52 : 4);
        if (params.getMarginEnd() != end) {
            params.setMarginEnd(end);
            restart.setLayoutParams(params);
        }
    }

    /** The pinned title follows the active search, topic or category. */
    private void showTitle() {
        if (barHeader == null) return;
        boolean searching = searchScreen != null;
        View search = barSlot == null ? null : barSlot.findViewWithTag("metra_toolbar_search");
        if (search != null) search.setVisibility(searching || openPage != null ? View.INVISIBLE : View.VISIBLE);
        SettingsMenuPreference topic = topicLinks.get(currentTopic);
        CharSequence title = null;
        if (searching) title = L10n.t(getActivity(), "Search settings");
        else if (topic != null) title = topic.getTitle();
        else if (openPage != null) title = sectionMenus.get(openPage).getTitle();
        barHeader.showTitle(title, headerNameShown());
        updateRestartAction();
    }

    /**
     * Whether some of the header's name is on screen. A search scrolls its field to the top and the
     * header away, and so can a reader, and then the bar names the page.
     */
    private boolean headerNameShown() {
        View view = getView();
        ListView list = view == null ? null : view.findViewById(android.R.id.list);
        if (list == null || pageHeader == null) return false;
        View name = list.findViewWithTag(SettingsHeader.NAME);
        return name != null && name.isShown() && name.getLocalVisibleRect(new android.graphics.Rect());
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        ListView list = view.findViewById(android.R.id.list);
        if (list != null) {
            // A layout calls this too, so the bar learns when the header comes and goes as well as scrolls.
            list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
                @Override public void onScrollStateChanged(android.widget.AbsListView view, int state) {
                }

                @Override public void onScroll(android.widget.AbsListView view, int first, int count, int total) {
                    showTitle();
                }
            });
            SettingsUi.styleScrollableList(list);
            // The row draws its own feedback, including keyboard selection.
            list.setSelector(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            // Keep the inline editor focused when the list rebuilds its search results.
            list.setItemsCanFocus(true);
            list.setBackgroundColor(SettingsUi.background());
            list.setCacheColorHint(SettingsUi.background());
            list.setDivider(null);
            list.setDividerHeight(0);
            int side = 0;
            list.setPadding(SettingsUi.dp(getActivity(), side), 0,
                    SettingsUi.dp(getActivity(), side), SettingsUi.dp(getActivity(), 24));
            // The rows run on under the gesture bar, and the last one scrolls clear of it.
            SystemBarInsets.padUnderBottomBar(list, SettingsUi.dp(getActivity(), 24));
            list.setVerticalScrollBarEnabled(false);
        }

        Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        Window window = activity.getWindow();
        // setStatusBarColor and setNavigationBarColor were here. Both do nothing from target 35,
        // which TikTok is well past, so the bars are painted by the root view's own background
        // reaching behind them instead. The icon flags below still work.
        view.setBackgroundColor(SettingsUi.background());

        View decor = window.getDecorView();
        int visibility = decor.getSystemUiVisibility();
        if (SettingsUi.isDarkMode()) {
            visibility &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                visibility &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        } else {
            visibility |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                visibility |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        }
        decor.setSystemUiVisibility(visibility);
    }

    @SuppressWarnings("deprecation")
    @Override public android.animation.Animator onCreateAnimator(
            int transit, boolean enter, int nextAnim) {
        if ((transit == 0 && nextAnim == 0) || getActivity() == null) {
            return super.onCreateAnimator(transit, enter, nextAnim);
        }
        float dp24 = SettingsUi.dp(getActivity(), 24);
        boolean isRtl = getResources().getConfiguration().getLayoutDirection()
                == View.LAYOUT_DIRECTION_RTL;
        float endEdge = isRtl ? -dp24 : dp24;
        boolean opening = transit == android.app.FragmentTransaction.TRANSIT_FRAGMENT_OPEN;
        float fromX, toX;
        float fromAlpha, toAlpha;
        if (opening && enter) {
            fromX = endEdge; toX = 0f; fromAlpha = 0f; toAlpha = 1f;
        } else if (opening) {
            fromX = 0f; toX = -endEdge * 0.3f; fromAlpha = 1f; toAlpha = 0f;
        } else if (enter) {
            fromX = -endEdge * 0.3f; toX = 0f; fromAlpha = 0f; toAlpha = 1f;
        } else {
            fromX = 0f; toX = endEdge; fromAlpha = 1f; toAlpha = 0f;
        }
        ObjectAnimator slide = ObjectAnimator.ofFloat(null, "translationX", fromX, toX);
        ObjectAnimator fade = ObjectAnimator.ofFloat(null, "alpha", fromAlpha, toAlpha);
        AnimatorSet set = new AnimatorSet();
        set.playTogether(slide, fade);
        set.setDuration(220);
        set.setInterpolator(new android.view.animation.DecelerateInterpolator());
        return set;
    }

    @Override public void onSaveInstanceState(Bundle outState) {
        outState.putStringArrayList(EXPANDED_STATE,
                searchExpanded == null ? expandedGroups() : new ArrayList<>(searchExpanded));
        outState.putBoolean(SEARCH_ACTIVE_STATE, searchScreen != null);
        super.onSaveInstanceState(outState);
        rememberSearchPosition();
        outState.putInt(SEARCH_POSITION_STATE, searchPosition);
        outState.putInt(SEARCH_OFFSET_STATE, searchOffset);
        outState.putString(SEARCH_POSITION_QUERY_STATE, searchPositionQuery);
        ImportSeenVideoHistoryPreference.savePickerState(outState);
        SeenHistoryFilePreference.savePickerState(outState);
        outState.putString(PENDING_DOWNLOAD_PATH_STATE, pendingDownloadPathKey);
        if (searchInput != null) {
            String query = searchInput.getQuery();
            if (!query.isEmpty()) outState.putString(SEARCH_QUERY_STATE, query);
        }
    }

    @Override public void onActivityCreated(Bundle state) {
        super.onActivityCreated(state);
        ImportSeenVideoHistoryPreference.restorePickerState(state);
        SeenHistoryFilePreference.restorePickerState(state);
        if (pendingDownloadPathKey == null && state != null) {
            pendingDownloadPathKey = state.getString(PENDING_DOWNLOAD_PATH_STATE);
        }
        if (state != null && searchInput != null) {
            searchPosition = state.getInt(SEARCH_POSITION_STATE, -1);
            searchOffset = state.getInt(SEARCH_OFFSET_STATE);
            searchPositionQuery = state.getString(SEARCH_POSITION_QUERY_STATE);
            String savedQuery = state.getString(SEARCH_QUERY_STATE);
            if (savedQuery != null && !savedQuery.isEmpty()) {
                searchInput.setQuery(savedQuery);
                updateSearchResults(savedQuery);
            }
        }
        // Before the rows bind, so the first frame already has its dots.
        if (getActivity() != null) NewSettingDots.start(getActivity(), this::newSettingRows);
        ListView list = getView().findViewById(android.R.id.list);
        if (list != null && list.getAdapter() != null) {
            styledAdapter = new SettingsListAdapter(list.getAdapter(), searchRows);
            styledAdapter.dependencies = reasonSummaries;
            styledAdapter.setCardBreaks(this::startsCard);
            styledAdapter.setShown(this::shownOnPage);
            list.setAdapter(styledAdapter);
            // The platform reads a tap's row from its own list, which an open page filters, so
            // each tap goes on with the row's place in that list.
            list.setOnItemClickListener((parent, row, position, id) -> {
                PreferenceScreen screen = getPreferenceScreen();
                SettingsListAdapter adapter = styledAdapter;
                if (screen == null || adapter == null) return;
                int headers = ((ListView) parent).getHeaderViewsCount();
                parent.setPressed(false);
                if (row != null) {
                    row.setPressed(false);
                    row.jumpDrawablesToCurrentState();
                }
                screen.onItemClick(parent, row, adapter.rootPosition(position - headers) + headers, id);
            });
            {
                list.setOnItemLongClickListener((parent, row, position, id) -> {
                    if (row == null || row.getParent() != parent
                            || parent.getPositionForView(row) != position) return false;
                    Object item = parent.getItemAtPosition(position);
                    return item instanceof SearchTogglePreference
                            && ((SearchTogglePreference) item).openLocation();
                });
                list.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                    @Override public void onInitializeAccessibilityNodeInfo(View host,
                            android.view.accessibility.AccessibilityNodeInfo info) {
                        super.onInitializeAccessibilityNodeInfo(host, info);
                        info.setLongClickable(false);
                        info.removeAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK);
                    }
                });
                updateSearchLongClicks();
                restoreSearchPosition(list);
            }
            String targetKey = getTargetKey();
            String returnRow = getArguments() == null ? null : getArguments().getString(ARG_RETURN_ROW);
            boolean returning = arrived;
            arrived = true;
            if (!returning && targetKey == null && returnRow != null && state == null) {
                // Only on arrival: a recreated page keeps the scroll the list saved for it.
                scrollToPreference(list, returnRow, false);
                list.post(() -> scrollToPreference(list, returnRow, false));
            }
            if (!returning && targetKey != null && state == null) {
                scrollToPreference(list, targetKey, false);
                list.post(() -> {
                    if (!isAdded() || getView() == null) return;
                    if (findPreference(targetKey) == null) {
                        SettingsActionBanner.showNotice(getActivity(), L10n.t(getActivity(),
                                "This setting isn't available. Search for another setting."));
                    } else scrollToPreference(list, targetKey);
                });
                // Only on arrival. A recreated page brings back the dialog it had open, with the
                // boxes as they were, and one closed before the recreation stays closed.
                String member = getArguments().getString(ARG_TARGET_MEMBER);
                Preference row = findPreference(targetKey);
                if (state == null && member != null && row instanceof SwitchListPreference) {
                    list.post(() -> {
                        if (isAdded()) ((SwitchListPreference) row).showChoicesAt(member);
                    });
                }
            }
        }
    }

    @Override public void onDestroyView() {
        // The search page raises the keyboard for its field, and popping the page left it up
        // over whatever page came next until Back was pressed once more. The system Back closes
        // it because the field still has focus; taking it down with the view covers the header's
        // Back and a tapped result alike, since both replace this view.
        rememberSearchPosition();
        hideKeyboard();
        if (styledAdapter != null) {
            styledAdapter.dispose();
            styledAdapter = null;
        }
        super.onDestroyView();
    }

    private void rememberSearchPosition() {
        View view = getView();
        ListView list = view == null ? null : view.findViewById(android.R.id.list);
        if (searchInput == null || list == null || list.getChildCount() == 0) return;
        searchPosition = list.getFirstVisiblePosition();
        searchOffset = list.getChildAt(0).getTop() - list.getPaddingTop();
        searchPositionQuery = searchInput.getQuery();
    }

    private void restoreSearchPosition(ListView list) {
        int position = searchPosition, offset = searchOffset;
        String query = searchPositionQuery;
        if (position < 0 || query == null) return;
        searchPosition = -1;
        list.post(() -> {
            if (getView() != null && getView().findViewById(android.R.id.list) == list
                    && searchInput != null && query.equals(searchInput.getQuery()) && list.getCount() > 0)
                list.setSelectionFromTop(Math.min(position, list.getCount() - 1), offset);
        });
    }

    private Section getRequestedSection() {
        Bundle arguments = getArguments();
        if (arguments == null) {
            return null;
        }
        String name = arguments.getString(ARG_SECTION);
        if (name == null) {
            return null;
        }
        try {
            return Section.valueOf(name);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private boolean isSearchRequested() {
        return searchScreen != null;
    }

    private Hub getRequestedHub() {
        Bundle arguments = getArguments();
        String name = arguments == null ? null : arguments.getString(ARG_HUB);
        if (name == null) return null;
        try {
            return Hub.valueOf(name);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /** Sections stay on this screen; home() accepts old section-page markers too. */
    String pageKey() {
        return isSearchRequested() ? PAGE_SEARCH : PAGE_HOME;
    }

    String returnMarker() {
        ArrayList<String> expanded = searchExpanded == null ? expandedGroups() : searchExpanded;
        String page = pageKey();
        if (!expanded.isEmpty()) page += ":" + android.text.TextUtils.join(",", expanded);
        String row = rowInView();
        return row == null ? page : page + ROW_MARK + row;
    }

    /** The first row whole on screen, or null while the page is at its top. */
    private String rowInView() {
        View view = getView();
        ListView list = view == null ? null : view.findViewById(android.R.id.list);
        if (list == null || list.getAdapter() == null || list.getFirstVisiblePosition() == 0) return null;
        int first = list.getFirstVisiblePosition();
        for (int index = 0; index < list.getChildCount(); index++) {
            Object item = list.getAdapter().getItem(first + index);
            if (list.getChildAt(index).getTop() < 0 || !(item instanceof Preference)) continue;
            String key = ((Preference) item).getKey();
            if (key != null && !key.isEmpty() && key.indexOf(ROW_MARK) < 0) return key;
        }
        return null;
    }

    /** Restores current inline markers and older section-page links on the main screen. */
    public static TikTokPreferenceFragment home(String marker) {
        TikTokPreferenceFragment home = new TikTokPreferenceFragment();
        Bundle arguments = new Bundle();
        if (marker != null) {
            int mark = marker.indexOf(ROW_MARK);
            String page = mark < 0 ? marker : marker.substring(0, mark);
            if (mark >= 0 && mark < marker.length() - 1)
                arguments.putString(ARG_RETURN_ROW, marker.substring(mark + 1));
            if (page.equals(PAGE_SEARCH) || page.startsWith(PAGE_SEARCH + ":"))
                arguments.putBoolean(ARG_SEARCH, true);
            if (page.startsWith(PAGE_SECTION)) {
                arguments.putString(ARG_SECTION, page.substring(PAGE_SECTION.length()));
            } else if (page.equals(PAGE_HUB + Hub.ABOUT.name())) {
                arguments.putString(ARG_HUB, Hub.ABOUT.name());
            } else if (page.startsWith(PAGE_HOME + ":") || page.startsWith(PAGE_SEARCH + ":")) {
                arguments.putStringArrayList(ARG_EXPANDED,
                        new ArrayList<>(java.util.Arrays.asList(
                                page.substring(page.indexOf(':') + 1).split(","))));
            }
        }
        if (!arguments.isEmpty()) home.setArguments(arguments);
        return home;
    }

    /** Legacy callers resolve a page marker to a configured main screen. */
    public static TikTokPreferenceFragment forPage(String page) {
        if (page == null || page.equals(PAGE_HOME) || page.startsWith(PAGE_HOME + "#")) return null;
        String name = page.split("#", 2)[0];
        if (name.equals(PAGE_SEARCH) || name.startsWith(PAGE_SEARCH + ":")
                || name.startsWith(PAGE_HOME + ":") || name.equals(PAGE_HUB + Hub.ABOUT.name()))
            return home(page);
        if (name.startsWith(PAGE_SECTION)) {
            try {
                Section.valueOf(name.substring(PAGE_SECTION.length()));
                return home(page);
            } catch (IllegalArgumentException gone) {
                return null;
            }
        }
        return null;
    }

    private String getTargetKey() {
        Bundle arguments = getArguments();
        if (arguments == null) {
            return null;
        }
        String key = arguments.getString(ARG_TARGET_KEY);
        return key == null || key.isEmpty() ? null : key;
    }

    private void createSearchMenu(Context context, PreferenceScreen screen) {
        if (searchScreen != null) return;
        // The results show over every category, and ending the search goes back to the page it
        // started on, as HushGram's does.
        Section from = openPage;
        String previousTopic = currentTopic;
        closePage();
        // The list view's pages are fixed open, so they fold first like every other page does.
        if (settingsAsList()) showAsList(false);
        searchExpanded = expandedGroups();
        if (from != null && !searchExpanded.contains(from.name())) searchExpanded.add(from.name());
        if (previousTopic != null) searchExpanded.add(topicRoute(from) + previousTopic);
        for (SettingsMenuPreference menu : sectionMenus.values()) menu.setExpanded(false);
        if (aboutMenu != null) aboutMenu.setExpanded(false);
        searchScreen = screen;
        screen.removePreference(searchEntry);
        // The results come right under the field, and the view a tap gives means nothing there.
        if (viewToggle != null) screen.removePreference(viewToggle);
        searchInput = new SettingsSearchInputPreference(context, this::updateSearchResults);
        searchInput.setKey("action_search_settings");
        searchInput.setOrder(-900);
        screen.addPreference(searchInput);
        searchIndex = buildSearchIndex(context, FeatureGateLabRuntime.isInstalled());
        updateSearchResults("");
        updateSearchLongClicks();
    }

    private void updateSearchResults(String query) {
        if (searchScreen == null) {
            return;
        }
        removeSearchRows();

        // Folding happens before the empty check: a query of nothing but accent marks is not
        // empty as typed but folds away to nothing, and every setting contains "".
        String typed = query == null ? "" : query.trim();
        shownSearch = typed;
        showTitle();
        String normalizedQuery = normalizeSearchText(typed);
        if (normalizedQuery.isEmpty()) {
            if (typed.isEmpty()) {
                if (searchInput != null) searchInput.hideResultCount();
                if (!addRecentSearches()) {
                    addSearchState("Start typing", "Search by name, description or category.");
                }
            } else {
                // "???" folds to nothing as well. Start typing, under a box with text in it,
                // read as if the search had ignored it.
                if (searchInput != null) searchInput.showResultCount(0);
                addSearchState("No matching settings", NO_MATCHES_SUMMARY);
            }
            return;
        }

        // Whole-word hits first, title hits ahead of description hits: SearchMatch has the why.
        List<SearchResult> matches = app.morphe.extension.tiktok.settings.SearchMatch.rank(searchIndex, typed);
        if (searchInput != null) searchInput.showResultCount(matches.size());
        if (matches.isEmpty()) {
            addSearchState("No matching settings", NO_MATCHES_SUMMARY);
            return;
        }

        int order = -700;
        java.util.Set<String> flipped = new java.util.HashSet<>();
        for (SearchResult result : matches) {
            // A plain switch is flipped right here, the way it is on its page, and the page's
            // change handling does the rest: the restart row, availability, the saved value.
            // One row per setting, so two pages binding the same switch can't disagree.
            Setting<?> setting = result.flipsInPlace ? Setting.getSettingFromPath(result.key) : null;
            if (setting instanceof app.morphe.extension.shared.settings.BooleanSetting
                    && setting.isAvailable() && flipped.add(setting.key)) {
                SearchTogglePreference toggle = new SearchTogglePreference(getActivity(), result.title,
                        result.displaySummary(), (app.morphe.extension.shared.settings.BooleanSetting) setting, typed, () -> {
                            searchIndexStale = true;
                            openSection(result.section, result.key, null);
                        });
                toggle.setOrder(order++);
                mark(toggle, resultIcon(result));
                searchRows.add(toggle);
                searchScreen.addPreference(toggle);
                continue;
            }
            // A row its parent holds back reads as its page shows it: greyed, with the switch to
            // turn on first (#413).
            Setting<?> own = result.member == null ? Setting.getSettingFromPath(result.key) : null;
            String note = own == null || own.isAvailable() ? null
                    : waitingNote(getActivity(), own, this::indexedTitle);
            Preference row = note == null ? new Preference(getActivity())
                    : new WaitingResultPreference(getActivity());
            row.setTitle(result.title);
            String summary = result.displaySummary();
            if (note != null && !summary.endsWith(note)) {
                boolean ownLine = summary.contains("\n")
                        || !(own instanceof app.morphe.extension.shared.settings.BooleanSetting);
                summary = summary.isEmpty() ? note : summary + (ownLine ? "\n" : " ") + note;
            }
            row.setSummary(summary);
            row.setOrder(order++);
            mark(row, resultIcon(result));
            row.setOnPreferenceClickListener(preference -> {
                app.morphe.extension.tiktok.settings.SettingsSearchHistory.add(typed);
                // A result's page can change what the rows show, so they read again on the way back.
                // A dialog or a link can't, and a plain pause (the screen going off) leaves them be.
                searchIndexStale = !LicensesPreference.KEY.equals(result.key)
                        && !MorpheTikTokAboutPreference.KEY.equals(result.key);
                if (FEATURE_GATE_LAB_KEY.equals(result.key)) {
                    FeatureGateLabFragment.open(getActivity());
                } else if (LicensesPreference.KEY.equals(result.key)) {
                    LicensesPreference.show(getActivity());
                } else if (MorpheTikTokAboutPreference.KEY.equals(result.key)) {
                    Utils.openLink(MorpheTikTokAboutPreference.SOURCE_URL);
                } else if (BuildDetailsPreference.KEY.equals(result.key)
                        || ReleaseNotes.KEY.equals(result.key)) {
                    openHub(Hub.ABOUT, result.key);
                } else if (result.foundByChoiceOnly(typed)) {
                    openChoices(result.section, result.key);
                } else {
                    openSection(result.section, result.key, result.member);
                }
                return true;
            });
            searchRows.add(row);
            searchScreen.addPreference(row);
        }
    }

    /**
     * Recent searches under the empty box, with a row that forgets them all (#232, after
     * OmerKurdi79's version). False when there are none, for Start typing to show instead.
     */
    private boolean addRecentSearches() {
        List<String> recent = app.morphe.extension.tiktok.settings.SettingsSearchHistory.recent();
        if (recent.isEmpty()) return false;
        Context context = getActivity();
        int order = -700;
        Preference heading = new SectionHeadingPreference(context, "Recent searches");
        heading.setOrder(order++);
        searchRows.add(heading);
        searchScreen.addPreference(heading);
        for (String item : recent) {
            RecentSearchPreference row = new RecentSearchPreference(context, item,
                    picked -> {
                        // A bound box searches through its own text watcher; one not yet bound doesn't.
                        if (searchInput != null) searchInput.setQuery(picked);
                        if (!picked.equals(shownSearch)) updateSearchResults(picked);
                    },
                    forgotten -> {
                        app.morphe.extension.tiktok.settings.SettingsSearchHistory.remove(forgotten);
                        updateSearchResults("");
                    });
            row.setOrder(order++);
            mark(row, SettingsIcons.SEARCH);
            searchRows.add(row);
            searchScreen.addPreference(row);
        }
        Preference clear = new ClearSearchHistoryRow(context);
        clear.setTitle(L10n.t(context, "Clear search history"));
        clear.setOrder(order);
        mark(clear, SettingsIcons.DELETE);
        clear.setOnPreferenceClickListener(preference -> {
            app.morphe.extension.tiktok.settings.SettingsSearchHistory.clear();
            updateSearchResults("");
            return true;
        });
        searchRows.add(clear);
        searchScreen.addPreference(clear);
        return true;
    }

    /** Forgets the recent searches where it stands, so it goes without the chevron. */
    private static final class ClearSearchHistoryRow extends Preference
            implements app.morphe.extension.shared.settings.preference.ImmediateAction {
        ClearSearchHistoryRow(Context context) {
            super(context);
        }

        @Override public boolean actsOnTap() {
            return true;
        }
    }

    private void addSearchState(String title, String summary) {
        Preference state = new Preference(getActivity());
        state.setTitle(L10n.t(getActivity(), title));
        state.setSummary(L10n.t(getActivity(), summary));
        state.setSelectable(false);
        state.setOrder(-700);
        mark(state, SettingsIcons.SEARCH);
        searchRows.add(state);
        searchScreen.addPreference(state);
    }

    /** A result's icon: one its key's words call for, or its section's. */
    private static String resultIcon(SearchResult result) {
        return SettingsIcons.forKey(result.key, result.section == null
                ? SettingsIcons.SETTINGS : SettingsIcons.forMenu(result.section.icon));
    }

    /** Gives [row] the [icon] it leads with, which the list paints in the heading colour. */
    private static Preference mark(Preference row, String icon) {
        row.setIcon(SettingsIcons.icon(row.getContext(), icon, ScreenColors.current().heading));
        return row;
    }

    /**
     * Gives every row under [group] without an icon of its own one picked by the words of its
     * key, or [fallback], its section's. Headings and categories only hold rows.
     */
    private static void markRows(PreferenceGroup group, String fallback) {
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference row = group.getPreference(i);
            boolean holder = row instanceof SectionHeadingPreference || row instanceof PreferenceCategory;
            if (!holder && row.getIcon() == null) mark(row, SettingsIcons.forKey(row.getKey(), fallback));
            if (row instanceof PreferenceGroup) markRows((PreferenceGroup) row, fallback);
        }
    }

    /** Set by tests, which see Utils' empty release version and so never a pending What's new. */
    private static volatile String releaseVersionForTests;

    public static void setReleaseVersionForTests(String version) {
        releaseVersionForTests = version;
    }

    private static String releaseVersion() {
        String forTests = releaseVersionForTests;
        return forTests != null ? forTests : Utils.getPatchesReleaseVersion();
    }

    private List<SearchResult> buildSearchIndex(Context context, boolean featureGateLabInstalled) {
        List<SearchResult> results = new ArrayList<>();
        PreferenceScreen scratch = getPreferenceManager().createPreferenceScreen(context);
        for (Section section : Section.values()) {
            // Back up, Restore, Reset and Undo are added straight to their page rather than
            // through a category, so walking categories alone never saw them: searching
            // "backup" or "restore" answered "No matching settings" for four rows one page away.
            if (section == Section.BACKUP) {
                PreferenceScreen backupRows = getPreferenceManager().createPreferenceScreen(context);
                SettingsBackupPreference.addTo(this, backupRows);
                indexRows(results, backupRows, section, L10n.t(context, section.title));
                continue;
            }
            if (section == Section.LOOK) {
                PreferenceScreen lookRows = getPreferenceManager().createPreferenceScreen(context);
                addLookRows(context, lookRows);
                indexRows(results, lookRows, section, L10n.t(context, section.title));
                continue;
            }
            PreferenceCategory category = createCategory(context, scratch, section);
            if (category == null) {
                continue;
            }
            String categoryTitle = String.valueOf(category.getTitle());
            indexRows(results, category, section, categoryTitle);
            scratch.removePreference(category);
        }
        // The rows below sit on the home page and the About Hushfeed page, outside the section
        // categories walked above, so each is indexed by hand. Their category line names where
        // a reader finds them, the home heading or the page; it said "Settings" for all of
        // them, which is no page.
        String homeTitle = "Metra";
        String about = L10n.t(context, Hub.ABOUT.title);
        // Without an explicit entry, the Lab's title and summary returned zero results on a
        // patched phone even though the row was visible.
        if (featureGateLabInstalled) {
            results.add(new SearchResult(
                    null,
                    FEATURE_GATE_LAB_KEY,
                    L10n.t(context, "Feature Gate Lab"),
                    L10n.t(context, "Advanced. Find and force the hidden switches TikTok uses "
                            + "to test features."),
                    homeTitle,
                    "override gates"
            ));
        }
        // Pause Hushfeed is what a reader asking whether a problem is Hushfeed's searches for.
        results.add(new SearchResult(
                Section.DIAGNOSTICS,
                BaseSettings.PAUSED.key,
                L10n.t(context, "Pause Metra"),
                L10n.t(context, PAUSE_SUMMARY),
                L10n.t(context, Section.DIAGNOSTICS.title)
        ));
        // Its summary carries the bundle version, which is what a reporter searches for.
        results.add(new SearchResult(
                null,
                MorpheTikTokAboutPreference.KEY,
                "Metra",
                MorpheTikTokAboutPreference.currentSummary(context).toString(),
                about
        ));
        // Searching "build" or "patches" found nothing, and the empty state then blamed patches
        // left unticked in Morphe Manager, while the row that lists them sat on About Hushfeed.
        results.add(new SearchResult(
                null,
                BuildDetailsPreference.KEY,
                L10n.t(context, "Build details"),
                L10n.t(context, BuildDetailsPreference.SUMMARY),
                about,
                "version"
        ));
        // What's new is on About Hushfeed only until its notes are read, and so is its result.
        String releaseVersion = releaseVersion();
        if (ReleaseNotes.pending(context, releaseVersion)) {
            results.add(new SearchResult(
                    null,
                    ReleaseNotes.KEY,
                    L10n.t(context, "What's new"),
                    L10n.f(context, "Changes in Metra %1$s", ReleaseNotes.rowVersion(context, releaseVersion)),
                    about,
                    "release notes changelog"
            ));
        }
        // Somebody looking for "licence" or "notice" is looking for exactly one thing.
        results.add(new SearchResult(
                null,
                LicensesPreference.KEY,
                LicensesPreference.title(context),
                LicensesPreference.summary(context),
                about
        ));
        return results;
    }

    private void indexRows(List<SearchResult> results, PreferenceGroup group, Section section,
            String categoryTitle) {
        for (int index = 0; index < group.getPreferenceCount(); index++) {
            Preference preference = group.getPreference(index);
            if (!preference.hasKey() || !preference.isSelectable()) {
                continue;
            }
            // A row greyed until its parent switch is on is still found: its page shows it with
            // the switch to turn on first, where leaving it out sent the reader to an empty
            // result that blamed patches not ticked in Morphe Manager.
            CharSequence title = preference.getTitle();
            if (title == null || title.length() == 0) {
                continue;
            }
            CharSequence summary = preference.getSummary();
            // A choice row's summary names only the chosen option, so "save the frame" found
            // nothing while Double tap was set to anything else.
            StringBuilder choices = new StringBuilder();
            if (preference instanceof android.preference.ListPreference
                    && ((android.preference.ListPreference) preference).getEntries() != null) {
                for (CharSequence choice : ((android.preference.ListPreference) preference).getEntries())
                    choices.append(choice).append(' ');
            }
            SearchResult result = new SearchResult(
                    section,
                    preference.getKey(),
                    title.toString(),
                    summary == null ? "" : summary.toString(),
                    categoryTitle,
                    searchKeywords(preference.getContext(), preference.getKey()),
                    choices.toString().trim()
            );
            result.flipsInPlace = flipsInPlace(preference);
            results.add(result);
            // The row's summary names only the boxes that are ticked, so "counts" found nothing
            // while Counts under the buttons sat unticked inside it. Every box is a result of
            // its own, in the row's place, and opening one opens the row's dialog on that box.
            if (preference instanceof SwitchListPreference) {
                for (SwitchListPreference.Item item : ((SwitchListPreference) preference).items()) {
                    results.add(SearchResult.member(section, preference.getKey(), item.setting.key,
                            item.label, title.toString(), categoryTitle));
                }
            }
        }
    }

    /**
     * Whether a found row can be flipped in the results. Only a plain switch: one with a handler
     * of its own (a locked day's refusal, Ghost mode's status line, a background job to stop) or
     * a parent switch it waits on still opens its page, where that logic lives.
     */
    static boolean flipsInPlace(Preference preference) {
        return preference.getClass() == TogglePreference.class
                && preference.getOnPreferenceChangeListener() == null
                && preference.getDependency() == null
                && Setting.getSettingFromPath(preference.getKey())
                        instanceof app.morphe.extension.shared.settings.BooleanSetting;
    }

    /** Bug report templates ask for "debug logs", and "debug" found nothing: Log diagnostics never
     *  says the word. English stays searchable beside the translation, since that's the word
     *  the templates and guides use. */
    static final String LOG_DIAGNOSTICS_KEYWORDS = "debug debugging logs logging";

    /**
     * The words people use for a feature that its row never says, by setting key: "autoplay"
     * found nothing, and "picture in picture" missed Keep watching in a small window. Title hits
     * still rank first, so an alias can't push an exact title down. A setting moved to another
     * page gets its old page's name here, so the name people remember still finds it. Each
     * alias needs a row in every l10n table.
     */
    static final java.util.Map<String, String> SEARCH_ALIASES = java.util.Map.of(
            BaseSettings.DEBUG.key, LOG_DIAGNOSTICS_KEYWORDS,
            Settings.STOP_SEARCH_AUTOPLAY.key, "autoplay auto play",
            Settings.PICTURE_IN_PICTURE.key, "picture in picture PiP",
            Settings.HIDE_SEARCH_SUGGESTIONS.key, "search suggestions",
            Settings.HIDE_INBOX_TAKO.key, "AI chat",
            Settings.DOWNLOAD_ORIGINAL_PHOTOS.key, "save photos",
            // The save button's switch sits with the other buttons on videos, on Feed screen, and
            // people who call it the download button looked for it there in vain (#299).
            Settings.DOWNLOAD_BUTTON.key, "download button",
            Settings.STARTUP_MESSAGE.key, "dialog popup greeting");

    private static String searchKeywords(Context context, String key) {
        String aliases = SEARCH_ALIASES.get(key);
        if (aliases == null) return "";
        return aliases + " " + L10n.t(context, aliases);
    }

    private static String normalizeSearchText(String value) {
        return app.morphe.extension.tiktok.settings.SearchText.normalize(value);
    }

    private static PreferenceCategory createCategory(
            Context context,
            PreferenceScreen screen,
            Section section
    ) {
        switch (section) {
            case FEED_FILTER:
                return new FeedFilterPreferenceCategory(context, screen);
            case FEED_NAVIGATION:
                return new FeedNavigationPreferenceCategory(context, screen);
            case INTERFACE:
                return new InterfacePreferenceCategory(context, screen);
            case COMMENTS:
                return new CommentsPreferenceCategory(context, screen);
            case DOWNLOADS:
                return new DownloadsPreferenceCategory(context, screen);
            case PLAYBACK:
                return new PlaybackPreferenceCategory(context, screen);
            case SCREEN_TIME:
                return new ScreenTimePreferenceCategory(context, screen);
            case BACKUP:
                // Its four actions are added by expandSection.
                return null;
            case INBOX:
                return new InboxPreferenceCategory(context, screen);
            case SHARE:
                return new SharePreferenceCategory(context, screen);
            case REGION:
                return new SimSpoofPreferenceCategory(context, screen);
            case PRIVACY:
                return new PrivacyPreferenceCategory(context, screen);
            case DIAGNOSTICS:
                return new DebugPreferenceCategory(context, screen);
            case BEHAVIOR:
            default:
                return new ExtensionPreferenceCategory(context, screen);
        }
    }

    private static void scrollToPreference(ListView list, String key) {
        scrollToPreference(list, key, true);
    }

    /** A search result's row is flashed; a restart's return row comes back as it was left. */
    private static void scrollToPreference(ListView list, String key, boolean highlight) {
        if (list == null) return;
        scrollToPreference(list, key, highlight ? SettingsUi.dp(list.getContext(), 24) : 0, highlight);
    }

    /** Puts [key]'s row [top] pixels under the list's top edge. */
    private static void scrollToPreference(ListView list, String key, int top, boolean highlight) {
        if (list == null || list.getAdapter() == null) {
            return;
        }
        for (int position = 0; position < list.getAdapter().getCount(); position++) {
            Object item = list.getAdapter().getItem(position);
            if (item instanceof Preference && key.equals(((Preference) item).getKey())) {
                // Selection skips nonselectable rows outside touch mode, including search
                // and headings. Scrolling still reveals those rows for accessibility callers.
                list.setSelectionFromTop(position, top);
                if (!list.isInTouchMode() && !list.getAdapter().isEnabled(position)) {
                    int target = position;
                    list.post(() -> list.smoothScrollToPositionFromTop(target, top, 0));
                }
                if (highlight) highlightRow(list, position);
                return;
            }
        }
    }

    static void highlightRow(ListView list, int position) {
        if (list.getAdapter() == null || position < 0 || position >= list.getCount()) return;
        Object expected = list.getItemAtPosition(position), token = new Object();
        list.setTag(HIGHLIGHT_OWNER, token);
        long deadline = android.os.SystemClock.uptimeMillis() + 1000;
        android.view.ViewTreeObserver observer = list.getViewTreeObserver();
        observer.addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                android.view.ViewTreeObserver current = list.getViewTreeObserver();
                boolean ownsTarget = list.getTag(HIGHLIGHT_OWNER) == token
                        && list.isAttachedToWindow() && list.getAdapter() != null
                        && position < list.getCount() && list.getItemAtPosition(position) == expected;
                int index = position - list.getFirstVisiblePosition();
                // A nonselectable destination can still be scrolling into view on this frame.
                if (ownsTarget && (index < 0 || index >= list.getChildCount())
                        && android.os.SystemClock.uptimeMillis() < deadline) return true;
                if (current.isAlive()) current.removeOnPreDrawListener(this);
                if (list.getTag(HIGHLIGHT_OWNER) != token) return true;
                list.setTag(HIGHLIGHT_OWNER, null);
                if (!ownsTarget) return true;
                if (index < 0 || index >= list.getChildCount()) return true;
                View row = list.getChildAt(index);
                if (row == null) return true;
                clearRowHighlight(row);
                float scale = android.provider.Settings.Global.getFloat(
                        list.getContext().getContentResolver(),
                        android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
                if (scale > 0f) {
                    RowHighlight owned = new RowHighlight(row, expected);
                    row.setTag(HIGHLIGHT_OWNER, owned);
                    owned.flash.setBounds(0, 0, row.getWidth(), row.getHeight());
                    row.getOverlay().add(owned.flash);
                    row.postDelayed(() -> {
                        if (row.getTag(HIGHLIGHT_OWNER) != owned) return;
                        android.animation.ObjectAnimator fade = android.animation.ObjectAnimator
                                .ofInt(owned.flash, "alpha", 0x26, 0);
                        fade.setDuration(600);
                        fade.addListener(new android.animation.AnimatorListenerAdapter() {
                            @Override public void onAnimationEnd(android.animation.Animator a) {
                                owned.clear();
                            }
                        });
                        fade.start();
                    }, 100);
                }
                row.performAccessibilityAction(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
                return true;
            }
        });
        list.invalidate();
    }

    static void clearRowHighlight(View row) {
        if (row != null && row.getTag(HIGHLIGHT_OWNER) instanceof RowHighlight)
            ((RowHighlight) row.getTag(HIGHLIGHT_OWNER)).clear();
    }

    static void clearRecycledHighlight(View row, Object preference) {
        if (row != null && row.getTag(HIGHLIGHT_OWNER) instanceof RowHighlight
                && ((RowHighlight) row.getTag(HIGHLIGHT_OWNER)).preference != preference)
            clearRowHighlight(row);
    }

    private static final class RowHighlight {
        final View row;
        final Object preference;
        final android.graphics.drawable.ColorDrawable flash =
                new android.graphics.drawable.ColorDrawable(SettingsUi.accent());
        RowHighlight(View row, Object preference) {
            this.row = row;
            this.preference = preference;
            flash.setAlpha(0x26);
        }
        void clear() {
            if (row.getTag(HIGHLIGHT_OWNER) != this) return;
            row.setTag(HIGHLIGHT_OWNER, null);
            row.getOverlay().remove(flash);
        }
    }

    /**
     * The main page, in the order every Hush package's settings share (HushGram's SettingsDialog):
     * the header, the risk notice until Got it, Search, each group's name over one card of its
     * categories, then Report a problem, the view switch, Export and Import, If your account gets
     * suspended and Support. A category's row opens its page in place of all this.
     */
    private void createMasterMenu(Context context, PreferenceScreen screen) {
        // The bar isn't a row: onCreateView pins it above the list, so it stays as the rows scroll.
        masterHeader = SettingsHeaderPreference.master(context, this::navigateBack);
        pageHeader = new SettingsHeader(context);
        pageHeader.setOrder(-1000);
        screen.addPreference(pageHeader);
        riskNotice = null;
        if (!Settings.RISK_NOTICE_DISMISSED.savedValue()) {
            riskNotice = new RiskNoticePreference(context, this::dismissRiskNotice);
            screen.addPreference(riskNotice);
        }
        searchEntry = new SettingsSearchEntryPreference(context, preference -> {
            openSearch();
            return true;
        });
        searchEntry.setKey("action_search_settings");
        searchEntry.setOrder(-900);
        screen.addPreference(searchEntry);
        viewToggle = new SettingsViewTogglePreference(context, preference -> {
            toggleListView();
            return true;
        });
        screen.addPreference(viewToggle);

        // Search results occupy the space between the field (-900) and the groups (10000 on).
        int order = 10000;
        for (Group group : Group.values()) {
            List<Section> sections = new ArrayList<>();
            for (Section section : group.sections) if (section.isAvailable()) sections.add(section);
            boolean app = group == Group.APP;
            if (sections.isEmpty() && !app) continue;
            Preference label = SectionHeadingPreference.group(context, group.title);
            label.setOrder(order++);
            screen.addPreference(label);
            for (Section section : sections) addMenu(screen, section).setOrder(order++);
            if (app && FeatureGateLabRuntime.isInstalled()) addFeatureGateLab(screen).setOrder(order++);
            if (app) addAbout(screen).setOrder(order++);
        }
        // Detailed state and recovery, with Turn Hushfeed back on while paused.
        SettingsStatusPreference status = new SettingsStatusPreference(context,
                () -> openSection(Section.DIAGNOSTICS));
        status.setTurnBackOnAction(this::turnHushfeedBackOn);
        status.setOrder(30_050);
        screen.addPreference(status);
        reportRow = addReportProblem(screen);
        reportRow.setOrder(30_025);
        // The view switch takes 30 010 here, or its place under the search in the list view.
        addExportImport(screen);
        suspendedMenu = addSuspended(screen);
        suspendedMenu.setOrder(30_030);
        supportRow = addSupport(screen);
        supportRow.setOrder(30_040);
        // Pause and the looks are on their pages, built now so the rows are always there to find.
        SettingsMenuPreference diagnostics = sectionMenus.get(Section.DIAGNOSTICS);
        if (diagnostics != null) {
            Preference pause = pauseRow(context);
            pause.setOrder(-1);
            diagnostics.addPreference(pause);
        }
        SettingsMenuPreference look = sectionMenus.get(Section.LOOK);
        if (look != null) {
            addLookRows(context, look);
            builtSections.add(Section.LOOK);
        }
        if (settingsAsList()) showAsList(true);
    }

    /** The rows of Colors and language: the settings' theme, animated text and Hushfeed's language. */
    private void addLookRows(Context context, PreferenceGroup group) {
        group.addPreference(themeRow(context));
        group.addPreference(animatedTextRow(context));
        addAnimatedTikTokTextRows(group, context);
        group.addPreference(languageRow(context));
    }

    /** Got it on the risk notice: the card goes, and stays gone. */
    private void dismissRiskNotice() {
        Settings.RISK_NOTICE_DISMISSED.save(true);
        PreferenceScreen screen = getPreferenceScreen();
        if (screen != null && riskNotice != null) screen.removePreference(riskNotice);
        riskNotice = null;
    }

    /** Keep file actions together and group help links on the same surface. */
    private boolean startsCard(Object item) {
        return item != null && (item == viewToggle || item == reportRow || item == resetRow
                || item instanceof DeviceIdentityPreference && DeviceIdentityPreference.KEY.equals(((Preference) item).getKey()));
    }

    /** Show the section below the pinned title. List mode expands in place. */
    private void openPage(Section section) {
        if (section == null) return;
        SettingsMenuPreference menu = sectionMenus.get(section);
        if (menu == null) return;
        if (settingsAsList()) {
            expandSection(section);
            return;
        }
        if (openPage == section) return;
        if (openPage != null) leavePage();
        expandSection(section);
        openPage = section;
        if (hasTopics(section)) addTopicLinks(menu);
        menu.setHero(true);
        menu.setSelectable(false);
        addResetRow(menu, section);
        if (styledAdapter != null) styledAdapter.setShown(this::shownOnPage);
        showTitle();
        View view = getView();
        ListView list = view == null ? null : view.findViewById(android.R.id.list);
        if (list != null) list.setSelection(0);
    }

    // Keep the actual preference objects attached so search, validation, reset, backup
    // and dependency updates all use the original rows. Only the list projection changes.
    private void addTopicLinks(SettingsMenuPreference menu) {
        SectionHeadingPreference heading = null;
        int count = menu.getPreferenceCount();
        for (int i = 0; i < count; i++) {
            Preference row = menu.getPreference(i);
            if (row instanceof SectionHeadingPreference) {
                heading = (SectionHeadingPreference) row;
                continue;
            }
            if (heading == null || heading.topicId() == null) continue;
            String key = row.getKey();
            if (Settings.HIDE_SHOP.key.equals(key) || Settings.HIDE_LIVE.key.equals(key)
                    || Settings.HIDE_AI_GENERATED.key.equals(key)) continue;
            String id = heading.topicId();
            topicOwners.put(row, id);
            if (topicLinks.containsKey(id)) continue;
            SettingsMenuPreference link = new SettingsMenuPreference(getActivity(),
                    heading.getTitle().toString(), "", openPage == Section.PRIVACY ? Section.PRIVACY.icon : feedIcon(id),
                    clicked -> { showTopic(id); return true; });
            link.setPersistent(false);
            link.setKey(topicRoute(openPage) + id);
            link.setCompact(true);
            link.setOpensPage(true);
            link.setOrder(count + 1 + topicLinks.size());
            topicLinks.put(id, link);
        }
        // Add only destinations that have at least one installed control.
        if (openPage == Section.FEED_FILTER && !topicLinks.isEmpty()) {
            topicHeading = SectionHeadingPreference.group(getActivity(), "More filters");
            topicHeading.setOrder(count);
            menu.addPreference(topicHeading);
        }
        for (Preference link : topicLinks.values()) menu.addPreference(link);
    }

    private static SettingsMenuPreference.Icon feedIcon(String id) {
        switch (id) {
            case "posts": return SettingsMenuPreference.Icon.SEARCH;
            case "exceptions": return SettingsMenuPreference.Icon.PLAYBACK;
            case "length": return SettingsMenuPreference.Icon.SCREEN_TIME;
            case "engagement": return SettingsMenuPreference.Icon.COMMENTS;
            case "creators": return SettingsMenuPreference.Icon.PRIVACY;
            case "words": return SettingsMenuPreference.Icon.REGION;
            case "live": return SettingsMenuPreference.Icon.LAYOUT;
            case "seen": return SettingsMenuPreference.Icon.LIST;
            case "offline": return SettingsMenuPreference.Icon.DOWNLOADS;
            default: return SettingsMenuPreference.Icon.FILTER;
        }
    }

    private void showTopic(String id) {
        if (!hasTopics(openPage) || (id != null && !topicLinks.containsKey(id))) return;
        currentTopic = id;
        if (styledAdapter != null) styledAdapter.setShown(this::shownOnPage);
        showTitle();
        View view = getView();
        ListView list = view == null ? null : view.findViewById(android.R.id.list);
        if (list != null) list.setSelection(0);
    }

    private void revealTopicTarget(String key) {
        if (!hasTopics(openPage)) return;
        Preference target = key == null ? null : findPreference(key);
        showTopic(topicOwners.get(target));
    }

    private boolean closeTopic() {
        if (currentTopic == null) return false;
        Section parent = openPage;
        String key = topicRoute(parent) + currentTopic;
        showTopic(null);
        View view = getView();
        ListView list = view == null ? null : view.findViewById(android.R.id.list);
        if (list != null) list.post(() -> {
            if (openPage == parent && currentTopic == null)
                scrollToPreference(list, key, false);
        });
        return true;
    }

    /** Back on an open page: the main page again. False when none is open. */
    private boolean closePage() {
        if (openPage == null) return false;
        Section was = openPage;
        leavePage();
        if (styledAdapter != null) styledAdapter.setShown(this::shownOnPage);
        showTitle();
        // The main page comes back at the category the reader came from.
        SettingsMenuPreference menu = sectionMenus.get(was);
        View view = getView();
        ListView list = view == null ? null : view.findViewById(android.R.id.list);
        if (list != null && menu != null) list.post(() -> scrollToPreference(list, menu.getKey(), false));
        return true;
    }

    private void leavePage() {
        SettingsMenuPreference menu = sectionMenus.get(openPage);
        if (menu != null) {
            if (topicHeading != null) menu.removePreference(topicHeading);
            for (Preference link : topicLinks.values()) menu.removePreference(link);
        }
        topicHeading = null;
        topicOwners.clear();
        topicLinks.clear();
        currentTopic = null;
        openPage = null;
        if (menu != null) {
            if (resetRow != null) menu.removePreference(resetRow);
            menu.setHero(false);
            menu.setSelectable(true);
            menu.setExpanded(false);
        }
        resetRow = null;
    }

    /** Search lives in the toolbar. The field itself stays in the list while editing. */
    private boolean shownOnPage(Object item) {
        if (searchScreen != null) return item == searchInput || searchRows.contains(item);
        if (item == searchEntry) return false;
        Section page = openPage;
        if (page == null) return true;
        SettingsMenuPreference menu = sectionMenus.get(page);
        if (item == menu) return false;
        if (hasTopics(page)) {
            if (currentTopic != null) return currentTopic.equals(topicOwners.get(item));
            if (item instanceof SectionHeadingPreference
                    && ((SectionHeadingPreference) item).topicId() != null) return false;
            if (topicOwners.containsKey(item)) return false;
        }
        SettingsListAdapter adapter = styledAdapter;
        return adapter != null && adapter.menuOf(item) == menu;
    }

    /** Reset to defaults at the end of a page that has switches and choices of its own. */
    private void addResetRow(SettingsMenuPreference menu, Section section) {
        if (section == Section.DIAGNOSTICS || section == Section.BACKUP) return;
        Context context = getActivity();
        Preference reset = new Preference(context);
        reset.setKey(RESET_PAGE_KEY);
        reset.setPersistent(false);
        reset.setTitle(L10n.t(context, "Reset to defaults"));
        mark(reset, SettingsIcons.UPDATES);
        reset.setOrder(Integer.MAX_VALUE - 1);
        reset.setOnPreferenceClickListener(preference -> {
            resetPage(section);
            return true;
        });
        resetRow = reset;
        menu.addPreference(reset);
    }

    /**
     * Puts this page's switches and choices back to their defaults straight away, with Undo on the
     * bar that says so. Files, typed text, backups, Pause and diagnostics stay as they are, and so
     * does a screen time budget while today's is locked.
     */
    private void resetPage(Section section) {
        SettingsMenuPreference menu = sectionMenus.get(section);
        Activity activity = getActivity();
        if (menu == null || activity == null) return;
        boolean budgetHeld = section == Section.SCREEN_TIME && (SessionBudget.lockedToday()
                || Settings.SESSION_BUDGET_WAIT_TO_LOOSEN.savedValue());
        if (budgetHeld) {
            SettingsActionBanner.showNotice(activity, L10n.f(activity,
                    "Today's budget is locked. This can be changed again at %1$s.",
                    SessionLockOverlay.resetTimeLabel()));
            return;
        }
        java.util.Map<Setting<?>, Object> before = new java.util.LinkedHashMap<>();
        for (Preference row : allRows(menu)) {
            boolean choice = row instanceof android.preference.TwoStatePreference
                    || row instanceof ChoicePreference || row instanceof android.preference.ListPreference;
            String key = row.getKey();
            if (!choice || key == null || key.equals(BaseSettings.PAUSED.key)
                    || key.equals(BaseSettings.SAFE_MODE.key)) continue;
            Setting<?> setting = Setting.getSettingFromPath(key);
            if (setting == null || java.util.Objects.equals(setting.savedValue(), setting.defaultValue)) continue;
            before.put(setting, setting.savedValue());
        }
        if (before.isEmpty()) {
            SettingsActionBanner.showNotice(activity, L10n.t(activity, "This page is already at its defaults"));
            return;
        }
        for (Setting<?> setting : before.keySet()) setting.resetToDefault();
        onSettingsBatchChanged(before);
        SettingsActionBanner.showUndo(activity, L10n.t(activity, "Page reset to defaults"), () -> {
            java.util.Map<Setting<?>, Object> undone = new java.util.LinkedHashMap<>();
            for (java.util.Map.Entry<Setting<?>, Object> entry : before.entrySet()) {
                undone.put(entry.getKey(), entry.getKey().savedValue());
                put(entry.getKey(), entry.getValue());
            }
            onSettingsBatchChanged(undone);
        });
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void put(Setting setting, Object value) {
        setting.save(value);
    }

    /** Whether the home page shows every page's rows in one list. Pause doesn't change it. */
    private static boolean settingsAsList() {
        return Settings.SETTINGS_AS_LIST.savedValue();
    }

    /**
     * Every page open in place and fixed open, its row a heading over its rows, or every page
     * folded back under its row. About stays a fold either way: it's links and notes, not settings.
     */
    private void showAsList(boolean list) {
        if (list) closePage();
        for (java.util.Map.Entry<Section, SettingsMenuPreference> entry : sectionMenus.entrySet()) {
            SettingsMenuPreference menu = entry.getValue();
            if (list) {
                expandSection(entry.getKey());
                menu.setExpandable(false);
            } else {
                // Each page opens on its own again, with nothing left open under its row.
                menu.setExpandable(true);
                menu.setExpanded(false);
            }
            menu.setSelectable(!list);
        }
    }

    /** The row under the search: switches the view, saves it, and says what the next tap gives. */
    private void toggleListView() {
        boolean list = !settingsAsList();
        Settings.SETTINGS_AS_LIST.save(list);
        closeSearch();
        showAsList(list);
        if (list) {
            updateUIToSettingValues();
            refreshRestartPending();
        }
        if (viewToggle != null) viewToggle.refresh();
    }

    /** Report a problem, after the groups: a GitHub bug report with the facts filled in. */
    private Preference addReportProblem(PreferenceScreen screen) {
        SettingsMenuPreference row = new SettingsMenuPreference(getActivity(), "Report a problem",
                "Opens a GitHub report with your versions and settings filled in. Add what happened.",
                SettingsMenuPreference.Icon.REPORT, preference -> {
                    reportProblem();
                    return true;
                });
        row.setKey(REPORT_PROBLEM_KEY);
        row.setCompact(true);
        row.setTileColor(CategoryTiles.ORANGE);
        screen.addPreference(row);
        return row;
    }

    /** Export settings and Import settings: the backup page's file actions, a tap from the main page. */
    private void addExportImport(PreferenceScreen screen) {
        Context context = getActivity();
        SettingsMenuPreference export = new SettingsMenuPreference(context, "Export settings",
                "", SettingsMenuPreference.Icon.BACKUP, preference -> {
                    if (!SettingsBackupPreference.start(this, true)) openSection(Section.BACKUP);
                    return true;
                });
        export.setKey(EXPORT_KEY);
        export.setCompact(true);
        export.setTileColor(CategoryTiles.GREEN);
        export.setOrder(30_020);
        screen.addPreference(export);
        exportRow = export;
        SettingsMenuPreference restore = new SettingsMenuPreference(context, "Import settings",
                "", SettingsMenuPreference.Icon.DOWNLOADS, preference -> {
                    if (!SettingsBackupPreference.start(this, false)) openSection(Section.BACKUP);
                    return true;
                });
        restore.setKey(IMPORT_KEY);
        restore.setCompact(true);
        restore.setTileColor(CategoryTiles.GREEN);
        restore.setOrder(30_021);
        screen.addPreference(restore);
    }

    /**
     * If your account gets suspended: a red card of its own that opens where it stands, with
     * TikTok's appeal steps and a link to TikTok's help page for banned accounts.
     */
    private Preference addSuspended(PreferenceScreen screen) {
        Context context = getActivity();
        SettingsMenuPreference row = new SettingsMenuPreference(context, "If your account gets suspended",
                "", SettingsMenuPreference.Icon.BLOCKED, null);
        row.setOnPreferenceClickListener(preference -> {
            row.setExpanded(!row.isExpanded());
            return true;
        });
        row.setKey(SUSPENDED_KEY);
        row.setCompact(true);
        row.setExpandable(true);
        row.setTileColor(CategoryTiles.RED);
        screen.addPreference(row);
        Preference steps = new Preference(context);
        steps.setKey("hushfeed_suspended_steps");
        steps.setPersistent(false);
        steps.setSelectable(false);
        steps.setTitle(L10n.t(context, "What to do"));
        steps.setSummary(L10n.t(context, "Open the ban notice in TikTok and tap Appeal. If it's gone, go to Settings and privacy, then Report a problem, and ask for a review. Pause Metra while you wait."));
        // An icon like every row in a category, so the two line up (HushGram's first step wears PHONE).
        mark(steps, SettingsIcons.PHONE);
        steps.setOrder(0);
        row.addPreference(steps);
        Preference help = new Preference(context);
        help.setKey("hushfeed_suspended_help");
        help.setPersistent(false);
        help.setTitle(L10n.t(context, "TikTok's help page for banned accounts"));
        help.setSummary("support.tiktok.com");
        mark(help, SettingsIcons.LINKS);
        help.setOrder(1);
        help.setOnPreferenceClickListener(preference -> {
            openWebPage(getActivity(), SUSPENDED_HELP_URL);
            return true;
        });
        row.addPreference(help);
        return row;
    }

    /** The last row of the home page: the Ko-fi page, under its title alone. */
    private Preference addSupport(PreferenceScreen screen) {
        SettingsMenuPreference row = new SettingsMenuPreference(getActivity(), "Support",
                "", SettingsMenuPreference.Icon.SUPPORT, preference -> {
                    openWebPage(getActivity(), SUPPORT_URL);
                    return true;
                });
        row.setKey(SUPPORT_KEY);
        row.setCompact(true);
        row.setTileColor(CategoryTiles.PINK);
        screen.addPreference(row);
        return row;
    }

    private void reportProblem() {
        Activity activity = getActivity();
        if (activity == null) return;
        ProblemReport.Facts facts = ProblemReport.collect(activity, switchesOnInEnglish(activity));
        openInBrowser(activity, ProblemReport.url(facts));
    }

    /** A web page in the reader's browser, in a task of its own so it never opens inside TikTok's. */
    static Intent webPageIntent(String url) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static void openWebPage(Context context, String url) {
        if (context == null) return;
        try {
            context.startActivity(webPageIntent(url));
        } catch (ActivityNotFoundException | SecurityException missing) {
            // No browser, or none switched on. Uncaught, Android's exception would close TikTok.
            SettingsActionBanner.showNotice(context, L10n.t(context, "No app on this phone opens web links"));
        }
    }

    /**
     * What Android itself asks to find a browser: a web link with no address on it, which only
     * an app that opens every link answers. An app that claims one site's links doesn't.
     */
    static Intent anyWebPageIntent() {
        return new Intent(Intent.ACTION_VIEW, Uri.fromParts("https", "", null))
                .addCategory(Intent.CATEGORY_BROWSABLE);
    }

    /**
     * A web page in a browser even when an app claims its address. GitHub's app takes a new-issue
     * link into its own composer, which keeps the title and drops every field the bug form is
     * filled through (S25, 2026-10-13), so the report names the browser it goes to: the default
     * one, or the first that answers when none is the default. With no browser found the link is
     * left to open the way any other does.
     */
    static Intent browserPageIntent(Context context, String url) {
        Intent page = webPageIntent(url);
        String browser = browserPackage(context);
        if (browser != null) page.setPackage(browser);
        return page;
    }

    static String browserPackage(Context context) {
        try {
            PackageManager packages = context.getPackageManager();
            Intent anyPage = anyWebPageIntent();
            String chosen = browserNamed(packages.resolveActivity(anyPage, PackageManager.MATCH_DEFAULT_ONLY));
            if (chosen != null) return chosen;
            for (ResolveInfo candidate : packages.queryIntentActivities(anyPage, PackageManager.MATCH_DEFAULT_ONLY)) {
                String name = browserNamed(candidate);
                if (name != null) return name;
            }
        } catch (RuntimeException unreadable) {
            // The plain link still opens somewhere.
        }
        return null;
    }

    /** The package that answered, unless it's Android's own chooser standing in for several. */
    private static String browserNamed(ResolveInfo answer) {
        if (answer == null || answer.activityInfo == null) return null;
        String name = answer.activityInfo.packageName;
        return name == null || "android".equals(name) ? null : name;
    }

    static void openInBrowser(Context context, String url) {
        if (context == null) return;
        try {
            context.startActivity(browserPageIntent(context, url));
        } catch (ActivityNotFoundException | SecurityException refused) {
            // The browser that answered a moment ago is gone or switched off.
            openWebPage(context, url);
        }
    }

    /**
     * The title of every switch that's on, page by page, for a problem report. Read in English,
     * which is what the tracker is written in, whatever language the phone shows.
     */
    private List<String> switchesOnInEnglish(Context context) {
        Context english = context;
        try {
            android.content.res.Configuration configuration =
                    new android.content.res.Configuration(context.getResources().getConfiguration());
            configuration.setLocale(java.util.Locale.ENGLISH);
            english = context.createConfigurationContext(configuration);
        } catch (RuntimeException unavailable) {
            // The phone's own language then: a report in German still says which switches are on.
        }
        List<String> titles = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        PreferenceScreen scratch = getPreferenceManager().createPreferenceScreen(context);
        for (Section section : Section.values()) {
            try {
                PreferenceCategory category = createCategory(english, scratch, section);
                if (category == null) continue;
                collectSwitchesOn(category, titles, seen);
                scratch.removePreference(category);
            } catch (RuntimeException unreadable) {
                app.morphe.extension.shared.Logger.printException(
                        () -> "Couldn't read the switches on " + section + " for the report", unreadable);
            }
        }
        return titles;
    }

    private static void collectSwitchesOn(PreferenceGroup group, List<String> titles,
            java.util.Set<String> seen) {
        for (int index = 0; index < group.getPreferenceCount(); index++) {
            Preference preference = group.getPreference(index);
            if (preference instanceof PreferenceGroup) {
                collectSwitchesOn((PreferenceGroup) preference, titles, seen);
                continue;
            }
            if (preference instanceof SwitchListPreference) {
                for (SwitchListPreference.Item item : ((SwitchListPreference) preference).items()) {
                    if (item.setting.savedValue() && seen.add(item.setting.key)) {
                        titles.add(preference.getTitle() + ": " + item.label);
                    }
                }
                continue;
            }
            if (!(preference instanceof android.preference.SwitchPreference) || !preference.hasKey()) continue;
            Setting<?> setting = Setting.getSettingFromPath(preference.getKey());
            if (setting instanceof app.morphe.extension.shared.settings.BooleanSetting
                    && Boolean.TRUE.equals(setting.savedValue()) && seen.add(setting.key)) {
                titles.add(String.valueOf(preference.getTitle()));
            }
        }
    }

    private Preference addAbout(PreferenceScreen screen) {
        SettingsMenuPreference row = new SettingsMenuPreference(getActivity(), Hub.ABOUT.title,
                "", SettingsMenuPreference.Icon.ABOUT, preference -> {
                    boolean wasExpanded = aboutMenu.isExpanded();
                    closeSearch();
                    if (wasExpanded) aboutMenu.setExpanded(false);
                    else expandAbout();
                    return true;
                });
        row.setKey("hub_" + Hub.ABOUT.name().toLowerCase(java.util.Locale.ROOT));
        row.setCompact(true);
        row.setExpandable(true);
        row.setTileColor(CategoryTiles.INDIGO);
        aboutMenu = row;
        screen.addPreference(row);
        return row;
    }

    private void createAboutMenu(Context context, PreferenceGroup screen) {
        screen.addPreference(new BuildDetailsPreference(context));
        addReleaseNotes(context, screen);
        screen.addPreference(new MorpheTikTokAboutPreference(context));
        screen.addPreference(new LicensesPreference(context));
        screen.addPreference(RiskNoticePreference.againRow(context));
    }

    private Preference addFeatureGateLab(PreferenceScreen screen) {
        SettingsMenuPreference lab = new SettingsMenuPreference(getActivity(), "Feature Gate Lab",
                "Advanced. Find and force the hidden switches TikTok uses to test features.",
                SettingsMenuPreference.Icon.LAB, preference -> {
                    FeatureGateLabFragment.open(getActivity());
                    return true;
                });
        lab.setKey(FEATURE_GATE_LAB_KEY);
        lab.setCompact(true);
        lab.setTileColor(CategoryTiles.TEAL);
        screen.addPreference(lab);
        return lab;
    }

    private void addReleaseNotes(Context context, PreferenceGroup screen) {
        String releaseVersion = releaseVersion();
        if (!ReleaseNotes.pending(context, releaseVersion)) return;
        SettingsMenuPreference notes = new SettingsMenuPreference(context, "What's new",
                L10n.f(context, "Changes in Metra %1$s", ReleaseNotes.rowVersion(context, releaseVersion)),
                SettingsMenuPreference.Icon.NEWS, preference -> {
                    ReleaseNotes.show(context, releaseVersion, () -> screen.removePreference(preference));
                    return true;
                });
        notes.setKey(ReleaseNotes.KEY);
        // A row in About's card like the others there, not the old tile.
        notes.setCompact(true);
        screen.addPreference(notes);
    }

    /**
     * Pause Hushfeed. It takes the screen-time budget off with everything else, so a locked
     * day refuses it the same way it refuses every budget setting, and so does Wait a day to
     * loosen the budget, the way it refuses Start today over: paused from the next start, the
     * budget would be gone without waiting for anything.
     */
    private TogglePreference pauseRow(Context context) {
        TogglePreference pause = new TogglePreference(context, "Pause Metra", PAUSE_SUMMARY,
                BaseSettings.PAUSED);
        mark(pause, SettingsIcons.PAUSE);
        pause.setOnPreferenceChangeListener((preference, value) -> {
            if (!Boolean.TRUE.equals(value)) return true;
            if (SessionBudget.lockedToday()) {
                SettingsActionBanner.showNotice(context, L10n.f(context,
                        "Today's budget is locked. This can be changed again at %1$s.",
                        SessionLockOverlay.resetTimeLabel()));
                return false;
            }
            if (Settings.SESSION_BUDGET_WAIT_TO_LOOSEN.savedValue()) {
                SettingsActionBanner.showNotice(context, L10n.t(context,
                        "Wait a day to loosen the budget is on, so Metra stays on"));
                return false;
            }
            return true;
        });
        return pause;
    }

    /**
     * Settings theme (#434): these pages and Hushfeed's own pop-ups in TikTok's mode, or always
     * dark or light. Every surface reads the palette as it paints, so the page is built again to
     * repaint, and a recreated page comes back on the same rows.
     */
    private ChoicePreference themeRow(Context context) {
        ChoicePreference theme = new ChoicePreference(context, "Settings theme", Settings.SETTINGS_THEME,
                new String[]{"Match TikTok", "Always dark", "Always light"},
                new String[]{"tiktok", "dark", "light"})
                .withNote("Colors these settings and Metra's own pop-ups.");
        mark(theme, SettingsIcons.MOON);
        theme.setOnPreferenceChangeListener((preference, value) -> {
            Settings.SETTINGS_THEME.save(String.valueOf(value));
            Activity activity = getActivity();
            if (activity != null) activity.getWindow().getDecorView().post(activity::recreate);
            return true;
        });
        return theme;
    }

    /**
     * Animated text (#549): colors that move along the row titles here and, where the build
     * has Show follow status, along your own name and @username at the top of your profile. The
     * page is built again so every row it already bound takes the pick.
     */
    private ChoicePreference animatedTextRow(Context context) {
        ChoicePreference animated = new ChoicePreference(context, "Animated text", Settings.ANIMATED_TEXT,
                new String[]{"Off", "Gradient", "Rainbow"},
                new String[]{AnimatedText.OFF, AnimatedText.GRADIENT, AnimatedText.RAINBOW})
                .withNote(SettingsStatus.followStatusEnabled
                        ? "Moves colors along the row titles in these settings and along your name and @username at the top of your profile. When the phone's animations are off, the colors hold still."
                        : "Moves colors along the row titles in these settings. When the phone's animations are off, the colors hold still.");
        mark(animated, SettingsIcons.APPEARANCE);
        animated.setOnPreferenceChangeListener((preference, value) -> {
            Settings.ANIMATED_TEXT.save(String.valueOf(value));
            Activity activity = getActivity();
            if (activity != null) activity.getWindow().getDecorView().post(activity::recreate);
            return true;
        });
        return animated;
    }

    /**
     * Animated text on TikTok's own text (#606), right under its row: comments where the build has
     * the comment tools, and the counts the build reaches, the ones under a video's buttons and
     * the view counts on profile grids.
     */
    private static void addAnimatedTikTokTextRows(PreferenceGroup screen, Context context) {
        if (SettingsStatus.commentToolsEnabled) {
            screen.addPreference(mark(new TogglePreference(context, "Animated comments",
                    "Moves Animated text's colors along the text of comments too.",
                    Settings.ANIMATED_TEXT_COMMENTS), SettingsIcons.APPEARANCE));
        }
        boolean feed = SettingsStatus.videoOverlaysEnabled;
        boolean grids = ProfileGridCount.hooked();
        if (!feed && !grids) return;
        String summary = feed && grids
                ? "Moves Animated text's colors along the counts under a video's buttons, and along the view counts on profile grids."
                : feed ? "Moves Animated text's colors along the counts under a video's buttons."
                : "Moves Animated text's colors along the view counts on profile grids.";
        screen.addPreference(mark(new TogglePreference(context, "Animated counts", summary,
                Settings.ANIMATED_TEXT_COUNTS), SettingsIcons.APPEARANCE));
    }

    /**
     * Hushfeed language (#431): these pages and Hushfeed's messages in TikTok's language, or in
     * one picked here whatever TikTok shows. The page is built again so every row reads the pick.
     */
    private ChoicePreference languageRow(Context context) {
        ChoicePreference language = new ChoicePreference(context, "Metra language", Settings.HUSHFEED_LANGUAGE,
                L10n.PICK_LABELS, L10n.PICK_VALUES)
                .withNote("For Metra's settings and messages. TikTok keeps its own language.");
        language.setIcon(SettingsMenuPreference.lineIconDrawable(context, SettingsMenuPreference.Icon.REGION));
        language.setOnPreferenceChangeListener((preference, value) -> {
            Settings.HUSHFEED_LANGUAGE.save(String.valueOf(value));
            Activity activity = getActivity();
            if (activity != null) activity.getWindow().getDecorView().post(activity::recreate);
            return true;
        });
        return language;
    }

    /** The paused status card's action: safe mode, the switch and the marker file all go. */
    private void turnHushfeedBackOn() {
        Context context = getActivity();
        if (context == null) return;
        boolean pausedBefore = BaseSettings.PAUSED.savedValue();
        boolean safeModeBefore = BaseSettings.SAFE_MODE.savedValue();
        // What this process runs with goes on record before the save. The store's listener
        // reaches this page as soon as the save lands and reads the value "before" the change
        // from the setting, which by then already holds the new one, so it would record the
        // switch as never having changed and the restart it owes would go unsaid.
        noteRestartPending(BaseSettings.PAUSED, pausedBefore);
        noteRestartPending(BaseSettings.SAFE_MODE, safeModeBefore);
        boolean turnedOn = HushfeedPause.turnBackOn(context);
        // A save that didn't land leaves the switch where it was, and the row says so.
        boolean notSaved = BaseSettings.SAFE_MODE.savedValue() || BaseSettings.PAUSED.savedValue();
        Preference row = findPreference(BaseSettings.PAUSED.key);
        if (row instanceof TogglePreference) ((TogglePreference) row).setChecked(BaseSettings.PAUSED.savedValue());
        noteRestartPending(BaseSettings.PAUSED, pausedBefore);
        noteRestartPending(BaseSettings.SAFE_MODE, safeModeBefore);
        if (turnedOn && HushfeedPause.reason() == HushfeedPause.Reason.MARKER_FILE) {
            // The file is no setting, but the start it paused owes a restart all the same.
            AbstractPreferenceFragment.restartPending.add(HushfeedPause.MARKER_FILE_NAME);
            refreshRestartPending();
        }
        refreshStatusCard();
        if (turnedOn) {
            SettingsActionBanner.showRestart(context,
                    L10n.t(context, "Metra turns back on when TikTok restarts."));
        } else if (notSaved) {
            SettingsActionBanner.showNotice(context, L10n.t(context, "Couldn't save the change. Try again."));
        } else {
            SettingsActionBanner.showNotice(context, L10n.f(context,
                    "The file %1$s couldn't be removed. Delete it from TikTok's folder under Android/data to turn Metra back on.",
                    HushfeedPause.markerFileName(context)));
        }
    }

    /** The status card says again whether the next start still runs paused. */
    private void refreshStatusCard() {
        Preference status = findPreference(SettingsStatusPreference.KEY);
        if (status instanceof SettingsStatusPreference) ((SettingsStatusPreference) status).refresh();
    }

    /** A category's row on the main page: its tile and name, opening its page. */
    private SettingsMenuPreference addMenu(PreferenceScreen screen, Section section) {
        String description = L10n.t(getActivity(), section == Section.SCREEN_TIME
                ? "Budgets and reminders" : section.description);
        if (description.endsWith(".")) {
            description = description.substring(0, description.length() - 1);
        }
        SettingsMenuPreference row = new SettingsMenuPreference(
                getActivity(),
                section.title,
                description,
                section.icon,
                preference -> {
                    closeSearch();
                    openPage(section);
                    updateUIToSettingValues();
                    refreshRestartPending();
                    return true;
                }
        );
        row.setKey(sectionKey(section));
        row.setCompact(true);
        row.setExpandable(true);
        row.setOpensPage(true);
        row.setTileColor(section.tile());
        sectionMenus.put(section, row);
        screen.addPreference(row);
        return row;
    }

    private static String sectionKey(Section section) {
        return "section_" + section.name().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Every row the settings show, with the section row it sits under, for the dots on new
     * settings (#349). A checklist row's boxes are settings of their own, each on that row.
     */
    private List<NewSettingDots.Row> newSettingRows() {
        List<NewSettingDots.Row> rows = new ArrayList<>();
        for (SearchResult result : buildSearchIndex(getActivity(), FeatureGateLabRuntime.isInstalled())) {
            rows.add(new NewSettingDots.Row(
                    result.section == null ? null : sectionKey(result.section),
                    result.key,
                    result.member != null ? result.member : result.key));
        }
        return rows;
    }

    private void expandSection(Section section) {
        SettingsMenuPreference menu = sectionMenus.get(section);
        if (menu == null) return;
        if (builtSections.add(section)) {
            PreferenceScreen scratch = getPreferenceManager().createPreferenceScreen(getActivity());
            PreferenceCategory category = section == Section.DIAGNOSTICS && !DebugPreferenceCategory.isAvailable()
                    ? null : createCategory(getActivity(), scratch, section);
            if (category != null) {
                while (category.getPreferenceCount() > 0) {
                    Preference child = category.getPreference(0);
                    category.removePreference(child);
                    child.setOrder(menu.getPreferenceCount());
                    menu.addPreference(child);
                }
                scratch.removePreference(category);
            }
            if (section == Section.BACKUP) {
                menu.addPreference(new SectionHeadingPreference(getActivity(), "Your settings"));
                SettingsBackupPreference.addTo(this, menu);
            }
        }
        // Each time it opens: a row a section adds while it's closed gets its icon too.
        markRows(menu, SettingsIcons.forMenu(section.icon));
        menu.setExpanded(true);
    }

    private void expandAbout() {
        if (aboutMenu == null) return;
        if (aboutMenu.getPreferenceCount() == 0) createAboutMenu(getActivity(), aboutMenu);
        markRows(aboutMenu, SettingsIcons.ABOUT);
        aboutMenu.setExpanded(true);
    }

    private ArrayList<String> expandedGroups() {
        ArrayList<String> result = new ArrayList<>();
        for (Section section : Section.values()) {
            SettingsMenuPreference menu = sectionMenus.get(section);
            if (menu != null && menu.isExpanded()) result.add(section.name());
        }
        if (currentTopic != null) result.add(topicRoute(openPage) + currentTopic);
        if (aboutMenu != null && aboutMenu.isExpanded()) result.add(Hub.ABOUT.name());
        return result;
    }

    private void restoreExpanded(List<String> groups) {
        if (groups == null) return;
        for (String name : groups) {
            if (name.startsWith(FEED_ROUTE) || name.startsWith(PRIVACY_ROUTE)) {
                if (!hasTopics(openPage) || !name.startsWith(topicRoute(openPage))) continue;
                String topic = name.substring(topicRoute(openPage).length());
                if (topicLinks.containsKey(topic)) showTopic(topic);
            } else if (Hub.ABOUT.name().equals(name)) expandAbout();
            else {
                Section section;
                try { section = Section.valueOf(name); }
                catch (IllegalArgumentException gone) { continue; /* Removed sections stay absent. */ }
                if (settingsAsList()) expandSection(section);
                else openPage(section);
            }
        }
    }

    private void expandOwner(String key) {
        if (BuildDetailsPreference.KEY.equals(key) || ReleaseNotes.KEY.equals(key)
                || MorpheTikTokAboutPreference.KEY.equals(key) || LicensesPreference.KEY.equals(key)) {
            expandAbout();
            return;
        }
        if (findPreference(key) != null) return;
        for (SearchResult result : buildSearchIndex(getActivity(), FeatureGateLabRuntime.isInstalled())) {
            if (key.equals(result.key) || key.equals(result.member)) {
                openPage(result.section);
                return;
            }
        }
    }

    void refreshBackupSettings() { updateUIToSettingValues(); }

    /**
     * The settings page in front now, or null. After a rotation or a return from the file picker
     * it is not the page a file read or write started on, and that page is gone.
     */
    static TikTokPreferenceFragment active() {
        TikTokPreferenceFragment current = activeFragment;
        return current != null && current.isAdded() ? current : null;
    }

    /**
     * Opens Feed screen at one of its rows, for a row on another page that points there. The
     * page the pointer sits on is the one in front, so it opens in place, scrolls and flashes.
     */
    public static void openFeedScreenRow(String key) {
        TikTokPreferenceFragment open = active();
        if (open != null) open.openSection(Section.INTERFACE, key, null);
    }

    /**
     * Where a file read or write reports its outcome: the page open now, else the window it
     * started in, else the fallback, which the banner turns into a toast.
     */
    static Context reportWindow(java.lang.ref.WeakReference<Activity> started, Context fallback) {
        TikTokPreferenceFragment open = active();
        Activity activity = open != null ? open.getActivity() : null;
        if (activity == null) activity = started.get();
        return activity != null ? activity : fallback;
    }

    /** Reconciles a preset's batch write with the controls and restart debt on this screen. */
    static void onSettingsBatchChanged(java.util.Map<Setting<?>, Object> previousValues) {
        app.morphe.extension.tiktok.feed.FeedTextSize.onSettingChanged();
        app.morphe.extension.tiktok.comment.CommenterDetails.onSettingChanged();
        app.morphe.extension.tiktok.feed.GridSearch.onSettingChanged();
        TikTokPreferenceFragment current = activeFragment;
        if (current == null || !current.isAdded()) return;
        for (java.util.Map.Entry<Setting<?>, Object> entry : previousValues.entrySet()) {
            Setting<?> setting = entry.getKey();
            if (setting.rebootApp && !java.util.Objects.equals(entry.getValue(), setting.savedValue())) {
                current.noteRestartPending(setting, entry.getValue());
            }
        }
        current.updateUIToSettingValues();
        current.refreshRestartPending();
    }

    private void openSearch() {
        if (searchScreen != null) return;
        createSearchMenu(getActivity(), getPreferenceScreen());
        View view = getView();
        ListView list = view == null ? null : view.findViewById(android.R.id.list);
        if (list != null) list.post(() -> scrollToPreference(list, "action_search_settings", false));
    }

    private boolean closeSearch() {
        if (searchScreen == null) return false;
        hideKeyboard();
        removeSearchRows();
        searchScreen.removePreference(searchInput);
        searchScreen.addPreference(searchEntry);
        if (viewToggle != null) searchScreen.addPreference(viewToggle);
        searchScreen = null;
        updateSearchLongClicks();
        searchInput = null;
        searchIndex = null;
        shownSearch = "";
        restoreExpanded(searchExpanded);
        searchExpanded = null;
        if (settingsAsList()) showAsList(true);
        updateUIToSettingValues();
        refreshRestartPending();
        showTitle();
        return true;
    }

    private void openSection(Section section) { openSection(section, null, null); }

    /** A row found by a choice it isn't set to opens with that list showing, so the match is visible. */
    private void openChoices(Section section, String key) {
        openSection(section, key, null);
        View view = getView();
        if (view == null) return;
        view.post(() -> {
            if (!isAdded() || getView() == null) return;
            Preference row = findPreference(key);
            if (row instanceof ChoicePreference) ((ChoicePreference) row).openChoices();
        });
    }

    private void openHub(Hub hub, String targetKey) {
        closeSearch();
        expandAbout();
        revealInline(targetKey == null ? aboutMenu.getKey() : targetKey, null);
    }

    private void openSection(Section section, String targetKey, String targetMember) {
        closeSearch();
        openPage(section);
        revealTopicTarget(targetKey);
        updateUIToSettingValues();
        refreshRestartPending();
        SettingsMenuPreference menu = sectionMenus.get(section);
        revealInline(targetKey == null && menu != null ? menu.getKey() : targetKey, targetMember);
    }

    private void revealInline(String key, String member) {
        if (key == null) return;
        View view = getView();
        ListView list = view == null ? null : view.findViewById(android.R.id.list);
        if (list == null) return;
        list.post(() -> {
            if (!isAdded() || getView() == null) return;
            scrollToPreference(list, key);
            scrollUntilLaidOut(list, key);
            Preference row = findPreference(key);
            if (row == null) {
                SettingsActionBanner.showNotice(getActivity(), L10n.t(getActivity(),
                        "This setting isn't available. Search for another setting."));
                return;
            }
            if (member != null && row instanceof SwitchListPreference)
                ((SwitchListPreference) row).showChoicesAt(member);
        });
    }

    /**
     * A ListView scroll waits for the next layout, and a data change or a resize before then
     * (the rows of the opened page arriving, the keyboard closing) makes the list keep the rows
     * it was showing instead. A row deep in Feed screen opened at the page's top that way. Scroll
     * again after each layout until the row has been laid out on screen; later changes keep it.
     */
    private static void scrollUntilLaidOut(ListView list, String key) {
        long deadline = android.os.SystemClock.uptimeMillis() + 1000;
        android.view.ViewTreeObserver.OnGlobalLayoutListener listener =
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                int position = -1;
                if (list.isAttachedToWindow() && list.getAdapter() != null)
                    for (int i = 0; i < list.getCount(); i++) {
                        Object item = list.getItemAtPosition(i);
                        if (item instanceof Preference && key.equals(((Preference) item).getKey())) {
                            position = i;
                            break;
                        }
                    }
                boolean shown = position >= list.getFirstVisiblePosition()
                        && position <= list.getLastVisiblePosition();
                if (shown || !list.isAttachedToWindow()
                        || android.os.SystemClock.uptimeMillis() > deadline) {
                    android.view.ViewTreeObserver observer = list.getViewTreeObserver();
                    if (observer.isAlive()) observer.removeOnGlobalLayoutListener(this);
                    return;
                }
                // Before the page's rows reach the adapter there is nothing to scroll to yet. The
                // row keeps the room above it the first scroll gave it, without a second flash.
                if (position >= 0) scrollToPreference(list, key, SettingsUi.dp(list.getContext(), 24), false);
            }
        };
        list.getViewTreeObserver().addOnGlobalLayoutListener(listener);
    }

    /** Search consumes Back; expanded categories never create a navigation history. */
    public boolean closeInlineSearch() { return closeSearch() || closeTopic() || closePage(); }

    private void navigateBack() {
        if (!closeSearch() && !closeTopic() && !closePage()) closeSettings();
    }

    private void hideKeyboard() {
        View view = getView();
        if (view == null) return;
        InputMethodManager manager = (InputMethodManager) view.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (manager != null) manager.hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    private void closeSettings() {
        Activity activity = getActivity();
        if (activity != null) {
            activity.finish();
        }
    }

    /** Redraws the Screen time rows as this screen comes to the front and once a minute after. */
    private final android.os.Handler budgetTicks = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable budgetTick = new Runnable() {
        @Override public void run() {
            app.morphe.extension.tiktok.settings.preference.categories.ScreenTimePreferenceCategory.redrawOpenPages();
            budgetTicks.postDelayed(this, 60_000L);
        }
    };

    @Override
    public void onResume() {
        super.onResume();
        activeFragment = this;
        refreshStatusCard();
        // Back from a section onto the master menu: whatever was changed there is owed here.
        refreshRestartPending();
        // Back from a result's page onto the search: the index copied each row's summary when it
        // was built, so a list, number or text setting changed there still read its old value
        // (Caption background said Dark after it was set to TikTok default, S25 2026-10-18).
        if (searchIndexStale && searchScreen != null) {
            searchIndexStale = false;
            searchIndex = buildSearchIndex(getActivity(), FeatureGateLabRuntime.isInstalled());
            updateSearchResults(searchInput == null ? "" : searchInput.getQuery());
        }
        // A phone asleep over the day's start pauses this screen, so coming back is when the
        // Screen time rows are most likely to be out of date.
        budgetTicks.removeCallbacks(budgetTick);
        budgetTick.run();
    }

    @Override
    public void onPause() {
        budgetTicks.removeCallbacks(budgetTick);
        // The new rows the person has had on screen are no longer new next time.
        NewSettingDots.commit();
        super.onPause();
    }

    @Override
    public void onDestroy() {
        budgetTicks.removeCallbacks(budgetTick);
        if (activeFragment == this) {
            activeFragment = null;
            // The pending key deliberately survives: the picker destroys this fragment while it
            // is open, and clearing it here dropped the folder the reader had just chosen.
        }
        super.onDestroy();
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (ImportSeenVideoHistoryPreference.onResult(this, requestCode, resultCode, data)) return;
        if (SeenHistoryFilePreference.onResult(this, requestCode, resultCode, data)) return;
        if (SettingsBackupPreference.onResult(this, requestCode, resultCode, data)) return;
        if (ImportedFontPreference.onResult(this, requestCode, resultCode, data)) return;
        if (LikesExportPreference.onResult(this, requestCode, resultCode, data)) return;
        if (CustomBadgePreference.onResult(this, requestCode, resultCode, data)) return;
        if (requestCode != REQUEST_DOWNLOAD_PATH_FOLDER) {
            return;
        }

        String pendingKey = pendingDownloadPathKey;
        pendingDownloadPathKey = null;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            return;
        }

        Preference found = pendingKey == null ? null : findPreference(pendingKey);
        if (!(found instanceof DownloadPathPreference)) {
            app.morphe.extension.shared.Utils.showToastLong(
                    L10n.t("Couldn't tell which folder to update. Choose it again."));
            return;
        }
        DownloadPathPreference preference = (DownloadPathPreference) found;

        String relativePath = getRelativePrimaryStoragePath(data.getData());
        if (relativePath == null) {
            preference.applyPickedPath(null);
            return;
        }

        preference.applyPickedPath(relativePath);
    }

    private static String getRelativePrimaryStoragePath(Uri uri) {
        try {
            String treeDocumentId = DocumentsContract.getTreeDocumentId(uri);
            if (treeDocumentId == null) {
                return null;
            }

            String prefix = "primary:";
            if (!treeDocumentId.startsWith(prefix)) {
                return null;
            }

            return treeDocumentId.substring(prefix.length());
        } catch (Exception ignored) {
            return null;
        }
    }
}
