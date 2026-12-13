/*
 * Copyright 2026 icysymmetra/tiktok-patches-for-morphe contributors
 * https://github.com/icysymmetra/tiktok-patches-for-morphe
 */
package app.morphe.extension.tiktok.settings.preference.categories;

import android.content.Context;
import android.preference.PreferenceScreen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.tiktok.captions.CaptionStyle;
import app.morphe.extension.tiktok.cleardisplay.RememberClearDisplayPatch;
import app.morphe.extension.tiktok.feed.BurnInGuard;
import app.morphe.extension.tiktok.feed.AuthorRegion;
import app.morphe.extension.tiktok.feed.FeedTextSize;
import app.morphe.extension.tiktok.feed.GridSort;
import app.morphe.extension.tiktok.interaction.GestureActions;
import app.morphe.extension.tiktok.interaction.TapConfirmation;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.ChoicePreference;
import app.morphe.extension.tiktok.settings.preference.InputTextPreference;
import app.morphe.extension.tiktok.settings.preference.NumberInputPreference;
import app.morphe.extension.tiktok.settings.preference.PopupLabelChecklistPreference;
import app.morphe.extension.tiktok.settings.preference.SectionHeadingPreference;
import app.morphe.extension.tiktok.settings.preference.SwitchListPreference;
import app.morphe.extension.tiktok.settings.preference.SavedVideoMemoryPreference;
import app.morphe.extension.tiktok.settings.preference.TogglePreference;

/**
 * Everything drawn on the feed itself, grouped by where it sits: the right column, the buttons
 * Hushfeed adds, the text beside the video, what is around it, what pops over it, then
 * captions, clear display and gestures. The status bar and screenshot switches cover the whole
 * app, so they're on App. The page used to be one 27-row "Feed controls" card after the
 * captions, in the order the patches were written.
 */
@SuppressWarnings("deprecation")
public final class InterfacePreferenceCategory extends ConditionalPreferenceCategory {
    public InterfacePreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen);
        setTitle("Feed screen");
    }

    /** Whether this page has anything on it. The row into it asks the same question. */
    public static boolean isAvailable() {
        return SettingsStatus.videoOverlaysEnabled
                || SettingsStatus.musicDiscSpinEnabled
                || SettingsStatus.feedTextSizeEnabled
                || SettingsStatus.hideFeedFollowButtonEnabled
                || SettingsStatus.hideFeedSaveButtonEnabled
                || SettingsStatus.exactCountsEnabled
                || SettingsStatus.avatarRingsEnabled
                || SettingsStatus.storyOverLiveEnabled
                || SettingsStatus.alwaysShowPublishDateEnabled
                || SettingsStatus.authorRegionEnabled
                || SettingsStatus.engagementRateEnabled
                || SettingsStatus.hideFeedLiveButtonEnabled
                || SettingsStatus.hideFeedSidebarButtonEnabled
                || SettingsStatus.feedSidebarSwipeEnabled
                || SettingsStatus.hideFeedSearchButtonEnabled
                || SettingsStatus.feedFilterEnabled
                || SettingsStatus.promotionalBannersEnabled
                || SettingsStatus.captchaPopupSuppressionEnabled
                || SettingsStatus.sensitiveWarningsEnabled
                || SettingsStatus.popupLabelsEnabled
                || SettingsStatus.subtitleToolsEnabled
                || SettingsStatus.captionsAvailableEnabled
                || SettingsStatus.blockAuthorEnabled
                || SettingsStatus.notInterestedEnabled
                || SettingsStatus.feedMuteEnabled
                || SettingsStatus.advancedDownloadsEnabled
                || SettingsStatus.hideSoundPageButtonsEnabled
                || SettingsStatus.automaticClearDisplayEnabled
                || SettingsStatus.doubleTapEnabled
                || SettingsStatus.swipeLeftEnabled
                || SettingsStatus.longPressEnabled
                || SettingsStatus.longPressSpeedLockEnabled
                || SettingsStatus.disableLongPressQuickShareEnabled
                || SettingsStatus.disableLongPressRepostEnabled
                || SettingsStatus.confirmInteractionsEnabled;
    }

    @Override
    public boolean getSettingsStatus() {
        return isAvailable();
    }

    @Override
    public void addPreferences(Context context) {
        addRightColumn(context);
        addButtonsOnVideos(context);
        addVideoInfo(context);
        addAroundTheVideo(context);
        addPopups(context);
        addCaptions(context);
        addClearDisplay(context);
        addGestures(context);
    }

    private void addRightColumn(Context context) {
        boolean any = SettingsStatus.videoOverlaysEnabled
                || SettingsStatus.musicDiscSpinEnabled
                || SettingsStatus.hideFeedFollowButtonEnabled
                || SettingsStatus.hideFeedSaveButtonEnabled
                || SettingsStatus.exactCountsEnabled
                || SettingsStatus.avatarRingsEnabled
                || SettingsStatus.storyOverLiveEnabled;
        if (!any) return;
        addPreference(new SectionHeadingPreference(context, "Right column"));
        if (SettingsStatus.videoOverlaysEnabled) {
            // One row over the six hides and the counts. Six rows that each said "Hide the ...
            // button" read the same choice seven times over; the row's second line says what
            // is hidden at a glance.
            List<SwitchListPreference.Item> hides = new ArrayList<>();
            hides.add(new SwitchListPreference.Item(L10n.t(context, "Avatar and follow button"), Settings.HIDE_RAIL_FOLLOW));
            hides.add(new SwitchListPreference.Item(L10n.t(context, "Like"), Settings.HIDE_RAIL_LIKE));
            hides.add(new SwitchListPreference.Item(L10n.t(context, "Comments"), Settings.HIDE_RAIL_COMMENTS));
            hides.add(new SwitchListPreference.Item(L10n.t(context, "Save"), Settings.HIDE_RAIL_FAVOURITE));
            hides.add(new SwitchListPreference.Item(L10n.t(context, "Share"), Settings.HIDE_RAIL_SHARE));
            hides.add(new SwitchListPreference.Item(L10n.t(context, "Music disc"), Settings.HIDE_RAIL_MUSIC));
            hides.add(new SwitchListPreference.Item(L10n.t(context, "Counts under the buttons"), Settings.HIDE_RAIL_COUNTS));
            addPreference(new SwitchListPreference(context, "feed_right_column_hides",
                    "Hide buttons in the right column",
                    "Pick the buttons to take off the column. The rest stay where they are.",
                    hides));
            addPreference(new TogglePreference(
                    context,
                    "Hide the right column",
                    "Hide the whole column on the right, from the avatar down to the music disc.",
                    Settings.HIDE_FEED_ACTION_BAR
            ));
            // Two choices, not four. The right column has no room between its slots, so a
            // glyph grown by more than a quarter lands on the count under it or the button
            // above it (S22, 2026-09-17); 1.5x and 2x were offered before that was measured.
            addPreference(new ChoicePreference(context, "Feed button size", Settings.TOUCH_TARGET_SCALE,
                    new String[]{"Normal", "Larger (1.25x)"},
                    new String[]{"1", "1.25"}));
        }
        // TikTok 47.1.4 holds the disc still by default (#68); these answer the setting that does.
        if (SettingsStatus.musicDiscSpinEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Spin the music disc",
                    "Turn the music disc at the bottom of the right column while a video plays, the way TikTok used to.",
                    Settings.SPIN_MUSIC_DISC
            ));
            addPreference(new TogglePreference(
                    context,
                    "Keep the music disc still",
                    "Hold the music disc at the bottom of the right column still, even where TikTok turns it. This overrides Spin the music disc.",
                    Settings.STOP_MUSIC_DISC_SPIN
            ));
        }
        if (SettingsStatus.hideFeedFollowButtonEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide the follow button on the feed",
                    "Hide the plus button under the creator's picture in the right column. Ticking Avatar and follow button above hides the picture with it.",
                    Settings.HIDE_FEED_FOLLOW_BUTTON
            ));
        }
        if (SettingsStatus.hideFeedSaveButtonEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide the save button on the feed",
                    "Hide the save button in the right column. Ticking Save in the list above hides it too.",
                    Settings.HIDE_FEED_SAVE_BUTTON
            ));
        }
        if (SettingsStatus.exactCountsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Show exact counts",
                    "Show counts as full numbers, like 1,234,567 instead of 1.2M.",
                    Settings.SHOW_EXACT_COUNTS
            ));
        }
        if (SettingsStatus.avatarRingsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Remove story rings",
                    "Take the story ring off profile pictures on the feed, in comments and on profiles. Tapping a picture opens the profile instead of the story.",
                    Settings.HIDE_STORY_RINGS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Remove the LIVE ring",
                    "Take the pulsing LIVE ring off profile pictures on the feed, in comments and on profiles. Tapping the picture of a creator who's live opens their profile instead of the LIVE.",
                    Settings.HIDE_LIVE_RING
            ));
            // #351: where the two switches above reach, one screen each. The Inbox, chats and
            // search follow the two switches alone.
            addPreference(new TogglePreference(
                    context,
                    "Remove rings on the feed",
                    "Take the rings off the creator's picture in the feed's right column. Needs Remove story rings or Remove the LIVE ring.",
                    Settings.HIDE_RINGS_FEED
            ));
            addPreference(new TogglePreference(
                    context,
                    "Remove rings in comments",
                    "Take the rings off profile pictures in comments. Needs Remove story rings or Remove the LIVE ring.",
                    Settings.HIDE_RINGS_COMMENTS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Remove rings on profiles",
                    "Take the rings off the big picture at the top of a profile. Needs Remove story rings or Remove the LIVE ring.",
                    Settings.HIDE_RINGS_PROFILES
            ));
        }
        if (SettingsStatus.storyOverLiveEnabled) {
            // #233. TikTok's profile picture and Inbox chat picture open the LIVE over a Story.
            // With this on the Story comes first, and the next tap on the same picture still
            // joins the LIVE.
            addPreference(new TogglePreference(
                    context,
                    "Open the Story when a creator is LIVE",
                    "When a creator who's LIVE also has a Story, tapping their picture on their profile or on your chat with them in the Inbox opens the Story. Tap the picture again to join the LIVE.",
                    Settings.OPEN_STORY_OVER_LIVE
            ));
        }
    }

    /**
     * Every control Hushfeed draws on the video, in one card. They were split between Feed filter
     * and Playback, so nobody could see in one place which of them would show up. Each starts off,
     * except Block sound on sound pages, which only shows on a page someone opened on purpose.
     */
    private void addButtonsOnVideos(Context context) {
        boolean any = SettingsStatus.blockAuthorEnabled || SettingsStatus.notInterestedEnabled
                || SettingsStatus.feedMuteEnabled || SettingsStatus.advancedDownloadsEnabled
                || (SettingsStatus.soundPageBlockEnabled && SettingsStatus.feedFilterEnabled)
                || SettingsStatus.hideSoundPageButtonsEnabled;
        if (!any) return;
        addPreference(new SectionHeadingPreference(context, "Buttons on videos"));
        if (SettingsStatus.blockAuthorEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Show the block button on videos",
                    "Block the creator in one tap. Once TikTok confirms, skip to the next video. "
                            + "A small Unblock button appears at the top left for two seconds. "
                            + "You can also unblock later in TikTok's Privacy > Blocked accounts.",
                    Settings.BLOCK_AUTHOR_BUTTON
            ));
        }
        // These two act through the feed filter's lists, and without it they would draw nothing.
        if (SettingsStatus.blockAuthorEnabled && SettingsStatus.feedFilterEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Show the hide button on videos",
                    "Add a button that hides the current creator on this phone without blocking them.",
                    Settings.LOCAL_HIDE_BUTTON
            ));
            addPreference(new TogglePreference(
                    context,
                    "Show the block sound button",
                    "Add a separate button that skips videos using the current sound.",
                    Settings.BLOCK_SOUND_BUTTON
            ));
        }
        // Not on the video but beside its block sound button, since it's the same block.
        if (SettingsStatus.soundPageBlockEnabled && SettingsStatus.feedFilterEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Show Block sound on sound pages",
                    "Add a Block sound button under Save on a sound's page, the one the spinning record on a video opens. It skips every video that uses that sound.",
                    Settings.SOUND_PAGE_BLOCK_BUTTON
            ));
        }
        if (SettingsStatus.hideSoundPageButtonsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide sound page buttons",
                    "Hide Jam Sound and Use sound at the bottom of a sound's page, the one the spinning record on a video opens.",
                    Settings.HIDE_SOUND_PAGE_BUTTONS
            ));
        }
        if (SettingsStatus.notInterestedEnabled) {
            addPreference(new TogglePreference(context, "Show the Not interested button",
                    "Add a button beside the block control to send feedback about the current video.",
                    Settings.NOT_INTERESTED_BUTTON));
            // The chooser adds to the feed filter's lists, so it needs the feed filter.
            if (SettingsStatus.feedFilterEnabled) {
                addPreference(new TogglePreference(context, "Also filter it",
                        "After you tap Not interested, offer to skip the video's creator, sound or hashtags from now on.",
                        Settings.NOT_INTERESTED_ALSO_FILTER));
            }
        }
        if (SettingsStatus.feedMuteEnabled) {
            addPreference(new TogglePreference(context, "Show the mute button on videos",
                    "Add a button beside the block control that turns the feed's sound off and on.",
                    Settings.FEED_MUTE_BUTTON));
        }
        if (SettingsStatus.advancedDownloadsEnabled) {
            addPreference(new TogglePreference(context, "Show the save button on videos",
                    "Add a button beside the block control that saves the video on screen in one tap. Drag it wherever you like.",
                    Settings.DOWNLOAD_BUTTON));
        }
        // #433: how big this card's buttons are, and where they stand.
        addPreference(new ChoicePreference(context, "Size of the buttons on videos", Settings.VIDEO_BUTTON_SIZE,
                new String[]{"Smallest", "Small", "Normal", "Large"},
                new String[]{"32", "40", "48", "56"}));
        addPreference(new TogglePreference(context, "Line them up over the right column",
                "Stack the buttons above TikTok's own on the right, starting over the avatar. They follow the column instead of staying where you dragged them.",
                Settings.VIDEO_BUTTONS_OVER_RAIL));
    }

    private void addVideoInfo(Context context) {
        boolean any = SettingsStatus.alwaysShowPublishDateEnabled
                || SettingsStatus.authorRegionEnabled
                || SettingsStatus.engagementRateEnabled
                || SettingsStatus.feedTextSizeEnabled
                || SettingsStatus.videoOverlaysEnabled;
        if (!any) return;
        addPreference(new SectionHeadingPreference(context, "Video info"));
        if (SettingsStatus.feedTextSizeEnabled) {
            NumberInputPreference descriptionSize = new NumberInputPreference(context, "Description text size",
                    L10n.f(context, "Use 0 for TikTok's size, or %1$d to %2$d. Sizes the description below the author's name and keeps Android's font scaling.",
                            FeedTextSize.MIN_TEXT_SIZE, FeedTextSize.MAX_TEXT_SIZE),
                    Settings.FEED_DESCRIPTION_TEXT_SIZE, "%1$s point", "%1$s points") {
                @Override protected int clamp(int value) { return FeedTextSize.clampSize(value); }
            };
            descriptionSize.zeroMeans("TikTok's size");
            addPreference(descriptionSize);
            NumberInputPreference authorSize = new NumberInputPreference(context, "Author text size",
                    L10n.f(context, "Use 0 for TikTok's size, or %1$d to %2$d. Sizes the author's name and the post date next to it, and keeps Android's font scaling.",
                            FeedTextSize.MIN_TEXT_SIZE, FeedTextSize.MAX_TEXT_SIZE),
                    Settings.FEED_AUTHOR_TEXT_SIZE, "%1$s point", "%1$s points") {
                @Override protected int clamp(int value) { return FeedTextSize.clampSize(value); }
            };
            authorSize.zeroMeans("TikTok's size");
            addPreference(authorSize);
            addPreference(new ChoicePreference(context, "Video text color", Settings.FEED_TEXT_COLOR,
                    new String[]{"TikTok's color", "White", "Light gray", "Gray", "Black", "Yellow"},
                    new String[]{"off", "white", "light_gray", "gray", "black", "yellow"})
                    .withNote("Colors the description, the author's name and the post date on videos."));
            addPreference(new ChoicePreference(context, "Backdrop behind video text", Settings.FEED_TEXT_BACKDROP,
                    new String[]{"None", "Black", "Dark gray", "Gray", "White"},
                    new String[]{"off", "black", "dark_gray", "gray", "white"})
                    .withNote("Puts a band of color behind the description, the author's name and the post date, so they stay readable on bright videos."));
        }
        if (SettingsStatus.alwaysShowPublishDateEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Always show publish date",
                    "Always show the publish date in video author information. Restart TikTok to apply this.",
                    Settings.ALWAYS_SHOW_PUBLISH_DATE
            ));
            addPreference(new TogglePreference(
                    context,
                    "Show the time to the second",
                    "Show when a video was posted down to the second, with your time zone, in place of TikTok's short date by the creator's name.",
                    Settings.PUBLISH_DATE_EXACT_TIME
            ));
            addPreference(new TogglePreference(
                    context,
                    "Show the time zone",
                    "Puts your time zone after the time to the second, like EDT.",
                    Settings.PUBLISH_DATE_TIME_ZONE
            ));
            addPreference(new TogglePreference(
                    context,
                    "Short date",
                    "Writes the date before the time to the second the short way your language does, like 10/7/25.",
                    Settings.PUBLISH_DATE_SHORT_DATE
            ));
            addPreference(new TogglePreference(
                    context,
                    "Day before month",
                    "Writes TikTok's date by the creator's name day first, like 29.09, with the year after it for an older video. Ages like 2d ago stay as they are.",
                    Settings.PUBLISH_DATE_DAY_FIRST
            ));
            addPreference(new TogglePreference(
                    context,
                    "Write the month as a word",
                    "Writes TikTok's date by the creator's name with the month's name, like Oct 12. Day before month makes it 12 Oct.",
                    Settings.PUBLISH_DATE_MONTH_NAME
            ));
            addPreference(new TogglePreference(
                    context,
                    "Date instead of age",
                    "Recent videos show the date they were posted by the creator's name, like 10-12, in place of an age like 2d ago. Day before month and Write the month as a word change it the same way.",
                    Settings.PUBLISH_DATE_INSTEAD_OF_AGE
            ));
            // Comments, chats and search cards are TikTok's alone; Lite hooks none of them.
            if (SettingsStatus.publishDateEverywhereEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Use this date format everywhere",
                        "Writes the dates on comments, the date headers in chats and the dates on search results the way the three rows above write the date by the creator's name.",
                        Settings.PUBLISH_DATE_EVERYWHERE
                ));
            }
        }
        // TikTok Lite's profile grids are its own: its cell takes the dates, lengths and hidden
        // counts (#588), but none of the corner, gap or sort hooks below (#502).
        if (SettingsStatus.alwaysShowPublishDateEnabled
                && (SettingsStatus.publishDateGridsEnabled || SettingsStatus.liteGridDatesEnabled)) {
            addPreference(new TogglePreference(
                    context,
                    "Show dates on profile grids",
                    "Show the day each video was posted under its view count on profile grids.",
                    Settings.PUBLISH_DATE_ON_GRID
            ));
            addPreference(new TogglePreference(
                    context,
                    "Write grid dates the way TikTok does",
                    "Profile grids show the date the way TikTok writes it by the creator's name, like 2d ago or 10-12, in place of Oct 12. Day before month, Write the month as a word and Date instead of age change it the same way.",
                    Settings.PUBLISH_DATE_GRID_LIKE_TIKTOK
            ));
            addPreference(new ChoicePreference(context, "Where the date goes on grids", Settings.PUBLISH_DATE_GRID_SPOT,
                    new String[]{"Under the view count", "After the view count", "Above the view count"},
                    new String[]{"under", "beside", "above"})
                    .withNote("Above the view count takes the video length along with the date."));
            addPreference(new TogglePreference(
                    context,
                    "Show video length on profile grids",
                    "Show how long each video runs under its view count on profile grids. Photo posts and videos TikTok sent no length for show none.",
                    Settings.VIDEO_LENGTH_ON_GRID
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide view counts on profile grids",
                    "Takes the view count and its play icon off each video on profile grids. Dates, lengths and the engagement rate you turned on move up in its place.",
                    Settings.HIDE_GRID_VIEW_COUNT
            ));
        }
        if (SettingsStatus.alwaysShowPublishDateEnabled && SettingsStatus.publishDateGridsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Round the corners on profile grids",
                    "Gives each video on profile grids rounded corners, on your own profile and on Liked and Favorites too.",
                    Settings.ROUNDED_GRID_CORNERS
            ));
            addPreference(new NumberInputPreference(context, "Corner size on profile grids",
                    "How round the corners are, in dp. TikTok's own cards use about 8.",
                    Settings.GRID_CORNER_RADIUS, "%1$s dp", "%1$s dp"));
            addPreference(new NumberInputPreference(context, "Gap between videos on profile grids",
                    "Adds space between the videos on profile grids, on top of TikTok's own thin line. Use 0 for TikTok's spacing.",
                    Settings.GRID_GAP, "%1$s dp", "%1$s dp").zeroMeans("Default"));
            if (SettingsStatus.gridSortEnabled) {
                addPreference(new ChoicePreference(context, "Sort loaded videos on profile grids",
                        Settings.PROFILE_GRID_SORT,
                        new String[]{"Original order", "Newest first", "Oldest first", "Longest first",
                                "Shortest first", "Most viewed first", "Least viewed first",
                                "Most liked first", "Least liked first"},
                        new String[]{"off", "newest", "oldest", "longest", "shortest", "most_viewed",
                                "least_viewed", "most_liked", "least_liked"})
                        .withNote(L10n.f(context, "Sorts a profile or Liked grid with pinned videos first. While an order is on, the grid keeps loading by itself up to %1$s videos, so the order covers more than the first screen. A button in the grid's top corner changes the order right there.",
                                java.text.NumberFormat.getIntegerInstance().format(GridSort.LOAD_CAP))));
                addPreference(new TogglePreference(
                        context,
                        "Sort pinned videos with the rest",
                        "Pinned videos take their place in the order instead of staying at the top, so Newest first puts them at the date they were posted.",
                        Settings.SORT_PINNED_WITH_REST
                ));
                if (SettingsStatus.likedGridSortEnabled) {
                    addPreference(new ChoicePreference(context, "Sort loaded videos on Liked grids",
                            Settings.LIKED_GRID_SORT,
                            new String[]{"Same as profile grids", "Original order", "Newest first", "Oldest first",
                                    "Longest first", "Shortest first", "Most viewed first", "Least viewed first",
                                    "Most liked first", "Least liked first"},
                            new String[]{"profile", "off", "newest", "oldest", "longest", "shortest", "most_viewed",
                                    "least_viewed", "most_liked", "least_liked"}));
                    addPreference(new ChoicePreference(context, "Sort loaded videos on Favorites grids",
                            Settings.FAVORITES_GRID_SORT,
                            new String[]{"Same as profile grids", "Original order", "Newest first", "Oldest first",
                                    "Longest first", "Shortest first", "Most viewed first", "Least viewed first",
                                    "Most liked first", "Least liked first"},
                            new String[]{"profile", "off", "newest", "oldest", "longest", "shortest", "most_viewed",
                                    "least_viewed", "most_liked", "least_liked"}));
                }
                if (SettingsStatus.collectionGridSortEnabled) {
                    addPreference(new ChoicePreference(context, "Sort loaded videos in collections",
                            Settings.COLLECTION_GRID_SORT,
                            new String[]{"Same as Favorites grids", "Original order", "Newest first", "Oldest first",
                                    "Longest first", "Shortest first", "Most viewed first", "Least viewed first",
                                    "Most liked first", "Least liked first"},
                            new String[]{"favorites", "off", "newest", "oldest", "longest", "shortest", "most_viewed",
                                    "least_viewed", "most_liked", "least_liked"}));
                }
                if (SettingsStatus.likedJumpEnabled) {
                    addPreference(new TogglePreference(
                            context,
                            "Jump to a date on Liked grids",
                            "Adds a button to the Liked grid's top corner that starts your likes at a year or month you pick, so older ones load without scrolling past newer ones. Pick Newest likes there to go back.",
                            Settings.LIKED_JUMP_TO_DATE
                    ));
                }
                if (SettingsStatus.favoritesJumpEnabled) {
                    addPreference(new TogglePreference(
                            context,
                            "Jump to a date on Favorites grids",
                            "Adds a button to the Favorites grid's top corner that starts your saved videos at a year or month you pick, so older saves load without scrolling past newer ones. Pick Newest saves there to go back.",
                            Settings.FAVORITES_JUMP_TO_DATE
                    ));
                    addPreference(new TogglePreference(
                            context,
                            "Remember saved videos",
                            "Keeps the cover, creator, caption and post date of each video in your Favorites on this phone as the grid loads it. If one is later deleted or made private, its tile shows the kept cover and creator instead of a grey box, and a tap shows the rest. Videos that were already gone can't be recovered.",
                            Settings.REMEMBER_SAVED_VIDEOS
                    ));
                    addPreference(new SavedVideoMemoryPreference(context));
                }
                if (SettingsStatus.likedGridSortEnabled) {
                    addPreference(new TogglePreference(
                            context,
                            "Search Liked and Favorites grids",
                            "Adds a Search button to the top of the Liked and Favorites grids. Type a word from a caption, a creator or a sound to see only the loaded videos that have it.",
                            Settings.GRID_SEARCH
                    ));
                }
                if (SettingsStatus.soundGridSortEnabled) {
                    addPreference(new ChoicePreference(context, "Sort loaded videos on sound pages",
                            Settings.SOUND_GRID_SORT,
                            new String[]{"Original order", "Newest first", "Oldest first", "Longest first",
                                    "Shortest first", "Most viewed first", "Least viewed first",
                                    "Most liked first", "Least liked first"},
                            new String[]{"off", "newest", "oldest", "longest", "shortest", "most_viewed",
                                    "least_viewed", "most_liked", "least_liked"})
                            .withNote(L10n.f(context, "Sorts the videos on a sound's page the same way, loading up to %1$s of them while an order is on.",
                                    java.text.NumberFormat.getIntegerInstance().format(GridSort.LOAD_CAP))));
                }
                addPreference(new TogglePreference(
                        context,
                        "Drag handle and jump buttons on grids",
                        "On long profile, Liked and sound grids, scrolling brings up a handle you can drag through what's loaded, plus Top, Back and End buttons. Back returns to where you were.",
                        Settings.GRID_POSITION_CONTROLS
                ));
            }
        }
        if (SettingsStatus.authorRegionEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Show where a video was posted",
                    "Show the country a video was posted from next to the creator's name.",
                    Settings.SHOW_AUTHOR_REGION
            ));
            addPreference(new TogglePreference(
                    context,
                    "Show the country as a flag",
                    "Shows the country's flag in place of its two letters, by the creator's name and by a commenter's time.",
                    Settings.REGION_AS_FLAG
            ));
            addPreference(new TogglePreference(
                    context,
                    "Keep the letters after the flag",
                    "Shows the country's two letters next to its flag, so a flag you don't recognize still tells you where it is.",
                    Settings.REGION_FLAG_WITH_CODE
            ));
            addPreference(new ChoicePreference(context, "Country code letters", Settings.REGION_CODE_LETTERS,
                    new String[]{"Two letters", "Three letters"},
                    new String[]{AuthorRegion.LETTERS_TWO, AuthorRegion.LETTERS_THREE})
                    .withNote("Two letters reads US, three reads USA. It applies by the creator's name, by a commenter's time and in Account facts."));
            addPreference(new InputTextPreference(
                    context,
                    "Keep two letters for",
                    "Countries that keep their two letters with Three letters picked. Separate codes with commas, like FJ, PNG.",
                    Settings.REGION_CODE_KEEP_TWO)
                    .withCheck(AuthorRegion::keepTwoProblem)
                    .withNameKeyboard());
        }
        // TikTok Lite (#502) only adds the country after the date by the creator's name.
        if (SettingsStatus.authorRegionEnabled && SettingsStatus.authorRegionFullRowEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Show the country and date under the caption",
                    "Moves the country and the post date off the creator's row onto a line of their own below the caption.",
                    Settings.COUNTRY_DATE_UNDER_CAPTION
            ));
            NumberInputPreference countryDateSize = new NumberInputPreference(context, "Country and date text size",
                    L10n.f(context, "Use 0 to match the post date's size, or %1$d to %2$d. Sizes only the line under the caption and keeps Android's font scaling.",
                            FeedTextSize.MIN_TEXT_SIZE, FeedTextSize.MAX_TEXT_SIZE),
                    Settings.COUNTRY_DATE_TEXT_SIZE, "%1$s point", "%1$s points") {
                @Override protected int clamp(int value) { return FeedTextSize.clampSize(value); }
            };
            countryDateSize.zeroMeans("Post date's size");
            addPreference(countryDateSize);
            addPreference(new NumberInputPreference(
                    context,
                    "Country and date opacity",
                    "How solid the line under the caption is drawn, from 10 to 100. Lower lets more of the video show through.",
                    Settings.COUNTRY_DATE_OPACITY, "%1$s%%"
            ));
            addPreference(new TogglePreference(
                    context,
                    "Shadow under the country and date",
                    "Draws a dark shadow under the line's letters so it stays readable on bright videos.",
                    Settings.COUNTRY_DATE_SHADOW
            ));
            addPreference(new TogglePreference(
                    context,
                    "Show the handle instead of the name",
                    "Show @username beside a video instead of the display name the creator chose.",
                    Settings.SHOW_AUTHOR_HANDLE
            ));
        }
        if (SettingsStatus.engagementRateEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Show engagement rate",
                    "Show likes, comments, shares and saves as a percentage of views, next to the creator's name and after the view count on profile grids.",
                    Settings.SHOW_ENGAGEMENT_RATE
            ));
        }
        if (SettingsStatus.videoOverlaysEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide the caption",
                    "Hide the description under the creator's name on the feed.",
                    Settings.HIDE_FEED_CAPTION
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide the music line",
                    "Hide the track name beside the caption.",
                    Settings.HIDE_FEED_MUSIC
            ));
        }
    }

    private void addAroundTheVideo(Context context) {
        boolean any = SettingsStatus.videoOverlaysEnabled
                || SettingsStatus.hideFeedLiveButtonEnabled
                || SettingsStatus.hideFeedSidebarButtonEnabled
                || SettingsStatus.feedSidebarSwipeEnabled
                || SettingsStatus.hideFeedSearchButtonEnabled
                || SettingsStatus.feedFilterEnabled;
        if (!any) return;
        addPreference(new SectionHeadingPreference(context, "Around the video"));
        if (SettingsStatus.videoOverlaysEnabled || SettingsStatus.hideFeedLiveButtonEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide the LIVE button",
                    "Hide the LIVE button in the top left corner of the feed.",
                    Settings.HIDE_LIVE_ENTRANCE
            ));
        }
        // TikTok builds the side menu button in code with no view id, so only the LIVE patch's
        // toolbar check can take it away; the video overlay hider has nothing to find it by.
        // A build the patch doesn't declare can leave that check out, so the row has its flag.
        if (SettingsStatus.hideFeedSidebarButtonEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide the side menu button",
                    "Hide the button at the top left of the feed that opens TikTok's side menu, with Your orders, TikTok Minis and more.",
                    Settings.HIDE_FEED_SIDEBAR_BUTTON
            ));
        }
        if (SettingsStatus.feedSidebarSwipeEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Turn off the swipe to the side menu",
                    "Swiping right on the For You feed no longer opens TikTok's side menu, with Your orders, TikTok Minis and more.",
                    Settings.DISABLE_FEED_SIDEBAR_SWIPE
            ));
        }
        if (SettingsStatus.hideFeedSearchButtonEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide the search button on the feed",
                    "Hide the magnifying glass at the top right of the feed and the one over the video while comments are open. Search in Inbox and suggestions above comments stay unchanged.",
                    Settings.HIDE_FEED_SEARCH_BUTTON
            ));
            // The overlay hider's layout pass takes the box away, so the row needs that patch too.
            if (SettingsStatus.videoOverlaysEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Also on opened videos",
                        "Hide the search bar at the top of videos you open from search, a profile or your watch history. The Back button stays.",
                        Settings.HIDE_OPENED_VIDEO_SEARCH
                ));
                addPreference(new TogglePreference(
                        context,
                        "Hide the Back button there too",
                        "Hide the Back button beside that search bar as well. Your phone's back gesture or button still takes you back.",
                        Settings.HIDE_OPENED_VIDEO_BACK
                ));
            }
        }
        if (SettingsStatus.videoOverlaysEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide the Full screen button",
                    "Hide the Full screen button over videos. Playback and automatic rotation keep working as before.",
                    Settings.HIDE_FULLSCREEN_BUTTON
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide the Report button on videos",
                    "Hide the flag button TikTok puts above the creator's picture in some regions. You can still report a video from the share menu.",
                    Settings.HIDE_FEED_REPORT_BUTTON
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide location labels",
                    "Hide place badges on videos, including cards with multiple places. Videos and your location permissions stay unchanged.",
                    Settings.HIDE_LOCATION_LABELS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide effect and template tags",
                    "Hide the tags above a video's description that invite you to try an effect, a template, CapCut or an AI style. Location labels and the music line have their own switches.",
                    Settings.HIDE_CREATION_TAGS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide surveys",
                    "Hide the question cards TikTok slides over a video near its end, and the buttons that ask if you're interested in it.",
                    Settings.HIDE_FEED_SURVEYS
            ));
            if (SettingsStatus.mayKnowTagEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide the people you may know tag",
                        "Hide the small tag next to the creator's name that says you may know them. The video stays.",
                        Settings.HIDE_MAY_KNOW_TAG
                ));
            }
            if (SettingsStatus.pauseIconEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide the pause icon",
                        "A tap still pauses and plays the video, but the big play icon doesn't show over it.",
                        Settings.HIDE_PAUSE_ICON
                ));
            }
            if (SettingsStatus.footnotesEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide Footnotes",
                        "Hide the Footnotes banner TikTok shows on a video that has a note attached. The video and its comments stay as they are.",
                        Settings.HIDE_FOOTNOTES
                ));
            }
            if (SettingsStatus.followingSkylightEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide the LIVE row on Following",
                        "Hide the row of LIVE and story circles across the top of the Following feed, and the pill that counts them. For You is left as it is.",
                        Settings.HIDE_FOLLOWING_LIVE_ROW
                ));
            }
            addPreference(new TogglePreference(
                    context,
                    "Glass Stories button on Following",
                    "The Stories button at the top of the Following feed turns to glass with round ends. On Android 12 and up, the video behind it is blurred too.",
                    Settings.GLASS_STORIES_PILL
            ));
            if (SettingsStatus.storyRowButtonsEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide the All button on Following",
                        "Hide the All button at the end of the story row on the Following feed. The row and its stories stay.",
                        Settings.HIDE_FOLLOWING_ALL_BUTTON
                ));
                addPreference(new TogglePreference(
                        context,
                        "Hide the Create circle in story rows",
                        "Hide the Create circle at the start of the story row on the Following feed and in the Inbox. Your own Story still shows there once you post one.",
                        Settings.HIDE_STORY_CREATE
                ));
            }
            if (SettingsStatus.repostChipEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide the repost chip",
                        "Takes out the small bar above the progress bar that says a friend reposted the video, or asks you to repost it.",
                        Settings.HIDE_REPOST_CHIP
                ));
            }
            if (SettingsStatus.quickCommentBarEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide the quick comment bar",
                        "Takes out the Comment bar with one-tap emoji that TikTok puts under some videos, like your friends' posts. The comment button on the right still opens comments.",
                        Settings.HIDE_QUICK_COMMENT_BAR
                ));
            }
            addPreference(new TogglePreference(
                    context,
                    "Hide Search this image prompts",
                    "Hide the \"Search this image\" prompt shown over videos. The feed search button and suggestions above comments are separate settings.",
                    Settings.HIDE_VISUAL_SEARCH
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide the comment bar on opened videos",
                    "Take the Add comment bar off videos you open from a profile, a hashtag, a sound or search, so the video fills the screen down to the bottom. The comment button on the right still opens comments.",
                    Settings.HIDE_DETAIL_COMMENT_BAR
            ));
        }
        // Feed filter rows that hide things drawn around a video rather than videos.
        // They were the tail of the Feed filter page under "Feed elements", a page about
        // which videos arrive.
        if (SettingsStatus.feedFilterEnabled) {
            // TikTok Lite's Feed filter (#48) filters items only, so these three do nothing there.
            if (SettingsStatus.fullFeedFilterEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide the search bar below videos",
                        "Hide the suggested-search strip above the bottom tabs and let video details and side controls use its space. The top search button and comments stay unchanged.",
                        Settings.HIDE_BOTTOM_SEARCH_BAR
                ));
                addPreference(new TogglePreference(
                        context,
                        "Hide the playlist bar",
                        "Hide the playlist bar along the bottom of videos that belong to a series.",
                        Settings.HIDE_PLAYLIST_BAR
                ));
                addPreference(new TogglePreference(
                        context,
                        "Hide the event badge",
                        "Hide the floating promotional badge over the feed.",
                        Settings.HIDE_EVENT_BADGE
                ));
            }
            addPreference(new TogglePreference(
                    context,
                    "Hide inserted cards",
                    "Hide the friend recommendation card and the other cards TikTok slots between videos.",
                    Settings.HIDE_INSERTED_CARDS
            ));
        }
    }

    private void addPopups(Context context) {
        boolean any = SettingsStatus.promotionalBannersEnabled
                || SettingsStatus.captchaPopupSuppressionEnabled
                || SettingsStatus.sensitiveWarningsEnabled
                || SettingsStatus.popupLabelsEnabled
                || SettingsStatus.videoOverlaysEnabled;
        if (!any) return;
        addPreference(new SectionHeadingPreference(context, "Popups"));
        if (SettingsStatus.promotionalBannersEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide floating promotions",
                    "Hide floating promotion badges, coins, and timer banners on the feed.",
                    Settings.HIDE_HOMEPAGE_COIN
            ));
        }
        if (SettingsStatus.captchaPopupSuppressionEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide CAPTCHA popups",
                    "Skip the puzzle TikTok shows while you're just browsing. A puzzle right after "
                            + "you like, follow, comment or repost still shows, and so do sign-in, "
                            + "SMS and two-step checks. If something stops working, turn this off.",
                    Settings.HIDE_CAPTCHA_POPUPS
            ));
        }
        if (SettingsStatus.popupLabelsEnabled) {
            addPreference(new PopupLabelChecklistPreference(context));
            addPreference(new TogglePreference(
                    context,
                    "Hide the LIVE bubble",
                    "Stop the bubble TikTok floats at the top of the feed to point you to a LIVE.",
                    Settings.HIDE_LIVE_BUBBLE
            ));
            // Left out with its hook on a build where the triggers' check wasn't found.
            if (SettingsStatus.windDownScreensEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide TikTok's wind-down screens",
                        "Stops the bedtime wind-down, the breathing exercise and the daily "
                                + "limit screen TikTok puts over the feed. Works only on "
                                + "accounts TikTok knows belong to adults. Teen accounts, and "
                                + "ones a parent links with Family Pairing, keep them. With "
                                + "Leave when TikTok says time is up on, the daily limit screen "
                                + "still shows so that switch can work.",
                        Settings.HIDE_WIND_DOWN_SCREENS
                ));
            }
        }
        if (SettingsStatus.sensitiveWarningsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Skip content warnings",
                    "Plays videos that TikTok covers with a content warning without asking you "
                            + "to tap through first.",
                    Settings.HIDE_SENSITIVE_WARNINGS
            ));
            // Left out with its hook on a build where the risk model getter wasn't found.
            if (SettingsStatus.unverifiedNoticesEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide unverified content notices",
                        "Hide the Check sources banner TikTok puts on videos it marks as unverified, "
                                + "and the warnings it shows when you share one.",
                        Settings.HIDE_UNVERIFIED_NOTICES
                ));
            }
            // Left out with its hooks on a build where the Know the facts gate or prompt wasn't found.
            if (SettingsStatus.checkYourSourcesEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide Check your sources warnings",
                        "Hide the Check your sources banner TikTok puts across the top of some videos, "
                                + "and the prompt it shows when you share one.",
                        Settings.HIDE_CHECK_YOUR_SOURCES
                ));
            }
        }
        if (SettingsStatus.videoOverlaysEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide the share prompt after a like",
                    "Stop the bubble that asks you to share a video with friends after you like it.",
                    Settings.HIDE_SHARE_GUIDE
            ));
        }
    }

    private void addCaptions(Context context) {
        if (SettingsStatus.subtitleToolsEnabled || SettingsStatus.captionsAvailableEnabled) {
            addPreference(new SectionHeadingPreference(context, "Captions"));
        }
        if (SettingsStatus.captionsAvailableEnabled) {
            addPreference(new TogglePreference(context, "Keep captions available",
                    "Bring back TikTok's captions switch in its accessibility settings, and the caption controls on videos, "
                            + "when TikTok leaves them out. Captions only show on videos that have them.",
                    Settings.KEEP_CAPTIONS_AVAILABLE));
        }
        if (SettingsStatus.subtitleToolsEnabled) {
            NumberInputPreference captionSize = new NumberInputPreference(context, "Caption text size",
                    L10n.f(context, "Use 0 for TikTok's size, or %1$d to %2$d. Applies to the next caption.",
                            CaptionStyle.MIN_TEXT_SIZE, CaptionStyle.MAX_TEXT_SIZE),
                    Settings.CAPTION_TEXT_SIZE, "%1$s point", "%1$s points") {
                @Override protected int clamp(int value) { return CaptionStyle.clampSize(value); }
            };
            captionSize.zeroMeans("TikTok's size");
            addPreference(captionSize);
            addPreference(captionHeight(context, "Caption height",
                    "Lifts spoken captions above TikTok's spot while the phone is upright. Use 0 for TikTok's spot, or up to %1$d.",
                    Settings.CAPTION_BOTTOM_OFFSET));
            addPreference(captionHeight(context, "Caption height in landscape",
                    "Lifts spoken captions above TikTok's spot while the phone is sideways. Use 0 for TikTok's spot, or up to %1$d.",
                    Settings.CAPTION_LANDSCAPE_OFFSET));
            addPreference(new ChoicePreference(context, "Caption boldness", Settings.CAPTION_FONT_WEIGHT,
                    new String[]{"TikTok default", "Light", "Normal", "Medium", "Semi-bold", "Bold", "Extra bold"},
                    new String[]{"default", "300", "400", "500", "600", "700", "800"}));
            addPreference(new ChoicePreference(context, "Caption background", Settings.CAPTION_BACKGROUND,
                    new String[]{"TikTok default", "Transparent", "Dark", "Black"},
                    new String[]{"default", "transparent", "dark", "black"}));
            addPreference(new TogglePreference(context, "Keep captions in Clear display",
                    "Show the current spoken caption while the other controls are hidden.", Settings.KEEP_CAPTIONS_CLEAR_DISPLAY));
            addPreference(new ChoicePreference(context, "Caption spot in Clear display", Settings.CAPTION_CLEAR_DISPLAY_SPOT,
                    new String[]{"Where TikTok shows it", "Lower, near the bottom"},
                    new String[]{"tiktok", "bottom"}));
            addPreference(captionHeight(context, "Caption height in Clear display",
                    "Lifts the kept caption above its usual spot in Clear display. Use 0 for the usual spot, or up to %1$d.",
                    Settings.CAPTION_CLEAR_DISPLAY_OFFSET));
        }
    }

    private static NumberInputPreference captionHeight(Context context, String title, String summary, IntegerSetting setting) {
        NumberInputPreference height = new NumberInputPreference(context, title,
                L10n.f(context, summary, CaptionStyle.MAX_HEIGHT_DP), setting, "%1$s dp", "%1$s dp") {
            @Override protected int clamp(int value) { return CaptionStyle.clampHeight(value); }
        };
        height.zeroMeans("Default");
        return height;
    }

    private void addClearDisplay(Context context) {
        if (SettingsStatus.automaticClearDisplayEnabled || SettingsStatus.videoOverlaysEnabled) {
            addPreference(new SectionHeadingPreference(context, "Clear display"));
        }
        if (SettingsStatus.automaticClearDisplayEnabled) {
            addPreference(new TogglePreference(context, "Automatic Clear display",
                    "Hide controls after each video starts. Tap to restore them.", Settings.AUTOMATIC_CLEAR_DISPLAY));
            NumberInputPreference delay = new NumberInputPreference(context, "Clear display delay",
                    "Wait before hiding the controls.", Settings.AUTOMATIC_CLEAR_DISPLAY_DELAY,
                    "%1$s millisecond", "%1$s milliseconds");
            delay.zeroMeans("No delay");
            addPreference(delay);
            addPreference(new TogglePreference(context, "Fade the controls out",
                    "The buttons, caption and tabs fade away instead of vanishing at once, and a touch during the fade brings them back. With Android's animations turned off they still vanish at once.",
                    Settings.CLEAR_DISPLAY_FADE_OUT));
            addPreference(new TogglePreference(context, "Tap brings the controls back",
                    L10n.f(context, "A tap shows the hidden controls again instead of pausing the video. They hide again after the delay, or after %1$d seconds if the delay is shorter.",
                            (int) (RememberClearDisplayPatch.TAP_SHOW_MS / 1000)),
                    Settings.TAP_SHOWS_CLEARED_CONTROLS));
        }
        // Beside the automatic switch rather than at the end of Around the video, where the #84
        // reporter couldn't find it. It belongs to the overlay patch, so it shows without the
        // automatic one too.
        if (SettingsStatus.videoOverlaysEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide the Clear display controls",
                    "While Clear display is on, also hide the progress bar, the close button and the pause and speed buttons at the bottom. You can still drag along the bottom edge to move through the video. To leave Clear display, press and hold the video and tap Restore display, or pinch the screen.",
                    Settings.HIDE_CLEAR_DISPLAY_CONTROLS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Keep the progress bar",
                    "Hide the Clear display controls leaves the progress bar in sight, so you can still see and drag it.",
                    Settings.KEEP_CLEAR_DISPLAY_SEEK_BAR
            ));
        }
        // #232: below the controls row, which stays right under the automatic switch for #84.
        if (SettingsStatus.automaticClearDisplayEnabled) {
            addPreference(new TogglePreference(context, "Keep Clear display across videos",
                    "Clear display you turn on stays on as you swipe to the next video. Off, each new video starts with its controls showing.",
                    Settings.REMEMBER_CLEAR_DISPLAY_ON_SCROLL));
        }
        if (SettingsStatus.videoOverlaysEnabled) {
            addPreference(new NumberInputPreference(
                    context,
                    "Fade the video controls",
                    "Fade the buttons, caption and tabs over the video to this level instead of hiding them. 100 leaves them as TikTok draws them. Faded controls still take taps. At 0 the buttons and caption are hidden, and the tabs stay at 10.",
                    Settings.FADE_CONTROLS_OPACITY, "%1$s%%"
            ));
            addPreference(new NumberInputPreference(
                    context,
                    "Fade the name, date and caption",
                    "Draws the creator's name, the date, the caption and the music line over the video at this level, and they still take taps. At 100 they follow Fade the video controls. At 0 they're hidden.",
                    Settings.FADE_CAPTION_OPACITY, "%1$s%%"
            ));
            addPreference(new TogglePreference(
                    context,
                    "Keep faded controls in Clear display",
                    "With the fade below 100, the buttons and caption stay on screen at that level in Clear display, and taps go through them to the video. Off, Clear display hides them the way it does at 100.",
                    Settings.FADE_IN_CLEAR_DISPLAY
            ));
            // #374: the fade at 0 on a tap, with every control still where it was.
            addPreference(new TogglePreference(
                    context,
                    "Invisible controls button",
                    "A small eye button at the top left of the main feed. Tap it and the buttons, caption and tabs go invisible but still take taps, which helps against burn-in on OLED screens. Tap it again to bring them back. They stay the way you left them across videos and restarts. Videos you open from a profile or search keep their controls.",
                    Settings.INVISIBLE_CONTROLS_BUTTON
            ));
            addPreference(new TogglePreference(
                    context,
                    "Keep the caption in sight",
                    "While the controls are invisible on the main feed, the creator's name, the caption and the music line stay in sight.",
                    Settings.INVISIBLE_CONTROLS_KEEP_CAPTION
            ));
            addPreference(new TogglePreference(
                    context,
                    "See-through bottom bar",
                    "Let the video reach the bottom of the screen on the main feed and show the tabs over it with no bar behind them.",
                    Settings.SEE_THROUGH_BOTTOM_BAR
            ));
            addPreference(new TogglePreference(
                    context,
                    "Stop the blink under the bar",
                    "If the feed's video blinks as you swipe with See-through bottom bar on, this draws it inside TikTok instead of on a layer of its own. It can use a little more battery. Needs See-through bottom bar.",
                    Settings.SEE_THROUGH_VIDEO_IN_WINDOW
            ));
            // #436: Community and the other pages that stop at the bar, under it.
            addPreference(new TogglePreference(
                    context,
                    "Pages under the bar",
                    "Lets Home's Community grid and other pages that stop above the tabs run on under the see-through bar, so they show through it in place of the black or white band. Their last row still scrolls up clear of the tabs. Needs See-through bottom bar.",
                    Settings.PAGES_UNDER_BOTTOM_BAR
            ));
            addPreference(new TogglePreference(
                    context,
                    "Floating bottom bar",
                    "Show the main feed's tabs on a rounded, see-through dark pill that floats over the video. Needs See-through bottom bar.",
                    Settings.FLOATING_BOTTOM_BAR
            ));
            addPreference(new ChoicePreference(context, "Pill height", Settings.GLASS_BAR_HEIGHT,
                    new String[]{"Compact", "Standard"},
                    new String[]{"compact", "standard"})
                    .withNote("How tall the main feed's floating pill is inside the bar. Compact leaves more of the video showing around it. The tabs keep their size and their taps."));
            addPreference(new ChoicePreference(context, "Pill corners", Settings.GLASS_CORNERS,
                    new String[]{"Standard", "Rounder", "Fully round"},
                    new String[]{"standard", "rounder", "round"})
                    .withNote("How round the main feed's floating pill and its glass lens are. Fully round gives them half circle ends."));
            addPreference(new TogglePreference(
                    context,
                    "Liquid glass look",
                    "Draw the main feed's floating pill as glass, lighter and more see-through, with a bright rim along its top edge. Needs Floating bottom bar.",
                    Settings.LIQUID_GLASS_BOTTOM_BAR
            ));
            addPreference(new ChoicePreference(context, "Glass opacity", Settings.GLASS_OPACITY,
                    new String[]{"Most see-through", "More see-through", "Standard", "Frosted"},
                    new String[]{"clear", "light", "standard", "frosted"})
                    .withNote("How much of the video shows through the glass pill on the main feed. Most see-through shows the most and Frosted the least."));
            addPreference(new TogglePreference(
                    context,
                    "Glass lens on the current tab",
                    "On the main feed, a raised bubble of glass sits behind the tab you're on and slides to the next tab you pick. Works on any bottom bar, with or without Liquid glass look.",
                    Settings.GLASS_TAB_LENS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Slide across the tabs",
                    "On the main feed, slide a finger along the tabs and the lens follows it. Let go and that tab opens. Taps and long presses work as before. Needs Glass lens on the current tab.",
                    Settings.GLASS_TAB_SLIDE
            ));
            addPreference(new TogglePreference(
                    context,
                    "Liquid glass when held",
                    "On the main feed, hold a finger on the tabs and the glass lens slides under it and swells, the tab beneath it grows, and they wobble back when you let go. On Android 13 and up the tabs bend at the lens's edge and split into color, and with Blur the video behind the bar so does the video. Needs Glass lens on the current tab.",
                    Settings.GLASS_LIQUID_HOLD
            ));
            addPreference(new TogglePreference(
                    context,
                    "Haptics on the tabs",
                    "On the main feed, a light tick each time the glass lens passes a tab, as it slides after a tap or under your finger. Needs Glass lens on the current tab.",
                    Settings.GLASS_HAPTICS
            ));
            addPreference(new ChoicePreference(context, "Haptic style", Settings.GLASS_HAPTIC_STYLE,
                    new String[]{"Short pulse", "Phone's click", "Soft tick", "Full tick"},
                    new String[]{"short", "system", "soft", "full"})
                    .withNote("The tick on the main feed's tabs. Short pulse is one quick tap of the motor. Phone's click is the click your phone makes elsewhere. Soft tick rings a little longer. Full tick is the phone's strongest tick."));
            addPreference(new TogglePreference(
                    context,
                    "Blur the video behind the bar",
                    "Blur the part of the video that sits behind the glass pill on the main feed, so it looks like frosted glass. Needs Liquid glass look and Android 12 and up.",
                    Settings.GLASS_VIDEO_BLUR
            ));
            addPreference(new ChoicePreference(context, "Blur strength", Settings.GLASS_BLUR_STRENGTH,
                    new String[]{"Soft blur", "Standard", "Strong blur"},
                    new String[]{"light", "standard", "strong"})
                    .withNote("How much the video behind the glass pill on the main feed is blurred."));
            addPreference(new TogglePreference(
                    context,
                    "Bend the video at the edges",
                    "The glass pill's edges bend the blurred feed video behind them, like the rim of real glass, and its colors come through a little richer. Needs Blur the video behind the bar and Android 13 and up.",
                    Settings.GLASS_REFRACTION
            ));
            addPreference(new TogglePreference(
                    context,
                    "Light the glass rim",
                    "Light the main feed's glass pill from the top left, so its rim shines on the curve facing the light and stays faint where it turns away, in place of the plain bright line along the top. Needs Liquid glass look and Android 13 and up.",
                    Settings.GLASS_EDGE_LIGHT
            ));
            addPreference(new TogglePreference(
                    context,
                    "Glass sheets and menus",
                    "Draws the comment sheet, the share sheet, a video's long-press menu, the profile's side menu and Metra's own windows as glass in their own color, with a thin bright edge. On Android 12 and up what's behind them is blurred. Glass opacity and Pill corners set how solid and how round they are. A LIVE room's own panels stay as they are.",
                    Settings.GLASS_SHEETS
            ));
            addPreference(new TogglePreference(
                    context,
                    "See-through status bar",
                    "Let the video reach the top of the screen, with the clock and status icons over it. Works on the main feed and on videos you open from search, a profile or your Liked and Favorites. The tabs at the top stay where they are.",
                    Settings.SEE_THROUGH_STATUS_BAR
            ));
            addPreference(new TogglePreference(
                    context,
                    "Shade behind the status bar",
                    "A soft dark fade behind the clock and status icons, so they stay easy to read over a bright video. Needs See-through status bar.",
                    Settings.STATUS_BAR_SHADE
            ));
            addPreference(new ChoicePreference(context, "Burn-in guard", Settings.BURN_IN_GUARD,
                    new String[]{"Off", "Dim when idle", "Dim when idle and shift"},
                    new String[]{BurnInGuard.OFF, BurnInGuard.DIM, BurnInGuard.DIM_AND_SHIFT})
                    .withNote("For OLED screens. The buttons, caption and tabs over the video dim a few seconds after you last woke them, and the switches below pick what wakes them. Shift also moves everything on the feed a few pixels every 2 minutes."));
            addPreference(new NumberInputPreference(context, "Dim after",
                    "How long the controls stay bright after they last woke.",
                    Settings.BURN_IN_DIM_AFTER, "%1$s second", "%1$s seconds"));
            addPreference(new NumberInputPreference(context, "Dim to",
                    "How bright the dimmed controls are, compared with how TikTok draws them.",
                    Settings.BURN_IN_DIM_LEVEL, "%1$s%%"));
            List<SwitchListPreference.Item> wakes = new ArrayList<>();
            wakes.add(new SwitchListPreference.Item(L10n.t(context, "I tap a dimmed control"), Settings.BURN_IN_WAKE_CONTROL));
            wakes.add(new SwitchListPreference.Item(L10n.t(context, "I tap the video"), Settings.BURN_IN_WAKE_VIDEO));
            wakes.add(new SwitchListPreference.Item(L10n.t(context, "I scroll or swipe"), Settings.BURN_IN_WAKE_SCROLL));
            wakes.add(new SwitchListPreference.Item(L10n.t(context, "I come back from another screen"), Settings.BURN_IN_WAKE_RETURN));
            wakes.add(new SwitchListPreference.Item(L10n.t(context, "I press and hold"), Settings.BURN_IN_WAKE_HOLD));
            addPreference(new SwitchListPreference(context, "burn_in_wakes",
                    "Wake the controls when",
                    "Pick what brings the dimmed controls back. A tap still does what it always does.",
                    wakes, "Wakes when: %1$s", "Nothing wakes them. They stay dimmed."));
            List<SwitchListPreference.Item> dims = new ArrayList<>();
            dims.add(new SwitchListPreference.Item(L10n.t(context, "Buttons over the video"), Settings.BURN_IN_DIM_RAIL));
            dims.add(new SwitchListPreference.Item(L10n.t(context, "Caption and music"), Settings.BURN_IN_DIM_CAPTION));
            dims.add(new SwitchListPreference.Item(L10n.t(context, "Top tabs and search"), Settings.BURN_IN_DIM_TOP));
            dims.add(new SwitchListPreference.Item(L10n.t(context, "Bottom tabs and bars"), Settings.BURN_IN_DIM_BOTTOM));
            dims.add(new SwitchListPreference.Item(L10n.t(context, "Subtitles"), Settings.BURN_IN_DIM_SUBTITLES));
            addPreference(new SwitchListPreference(context, "burn_in_dims",
                    "What dims",
                    "Pick the parts of the screen the guard dims.",
                    dims, "Dims: %1$s", "Nothing is dimmed."));
        }
    }

    private void addGestures(Context context) {
        boolean any = SettingsStatus.doubleTapEnabled || SettingsStatus.longPressEnabled
                || SettingsStatus.swipeLeftEnabled
                || SettingsStatus.longPressSpeedLockEnabled
                || SettingsStatus.disableLongPressQuickShareEnabled
                || SettingsStatus.disableLongPressRepostEnabled
                || SettingsStatus.confirmInteractionsEnabled
                || SettingsStatus.videoOverlaysEnabled;
        if (!any) return;
        addPreference(new SectionHeadingPreference(context, "Gestures"));
        if (SettingsStatus.videoOverlaysEnabled) {
            addPreference(new TogglePreference(context, "Swipe for brightness and volume",
                    "Drag up or down along the left or right edge of a video to change what that edge strip is set "
                            + "to below. By default that's the screen brightness on the left and the volume on the "
                            + "right. Swiping anywhere else still scrolls the feed.",
                    Settings.SWIPE_LEVELS));
            // Speed is the playing video's, so it is only offered where the Playback speed patch
            // is in the bundle and found the player on screen. Brightness and volume stay where
            // they were on each side.
            String[] stripLabels = SettingsStatus.liveSpeedEnabled
                    ? new String[]{"Brightness", "Volume", "Speed"}
                    : new String[]{"Brightness", "Volume"};
            String[] stripValues = SettingsStatus.liveSpeedEnabled
                    ? new String[]{"brightness", "volume", "speed"}
                    : new String[]{"brightness", "volume"};
            addPreference(new ChoicePreference(context, "Left edge strip", Settings.SWIPE_LEVELS_LEFT,
                    stripLabels, stripValues));
            addPreference(new ChoicePreference(context, "Right edge strip", Settings.SWIPE_LEVELS_RIGHT,
                    stripLabels, stripValues));
            addPreference(new NumberInputPreference(context, "Edge strip width",
                    "How wide each edge strip is, as a percent of the screen width.",
                    Settings.SWIPE_LEVELS_STRIP_PERCENT, "%1$s%%"));
        }
        if (SettingsStatus.doubleTapEnabled) {
            // Long press's actions, which GestureActions runs the same way for both gestures. The
            // speed toggle changes the playing video's speed, so it needs the Playback speed patch's
            // player bridge, and Clear display posts TikTok's own event through Remember clear
            // display's bridge (#136). Like or unlike is the double tap's own: TikTok's default
            // already likes, and only ever likes (#248). So is Seek back / forward, which a long
            // press has as Seek from the edges (#555).
            List<String> tapLabels = new ArrayList<>(Arrays.asList("TikTok default", "Do nothing",
                    "Like or unlike the video", "Open comments",
                    "Save the original sound", "Copy the video link", "Copy the sound link",
                    "Find the sound on YouTube Music", "Identify the song with Shazam",
                    "Set a sleep timer that closes TikTok",
                    "Save the frame on screen as a photo", "Save the video's cover", "Open the search page",
                    "Seek back / forward"));
            List<String> tapValues = new ArrayList<>(Arrays.asList("default", "nothing", "like_toggle", "comments",
                    "original_sound", "copy_link", "copy_sound_link", "youtube_music", "identify_song", "sleep_timer",
                    "save_frame",
                    "save_cover", "open_search", GestureActions.SEEK));
            if (SettingsStatus.advancedDownloadsEnabled) {
                // The save button's save, so it needs Advanced downloads (#463).
                tapLabels.add("Save this video");
                tapValues.add("save_video");
            }
            if (SettingsStatus.liveSpeedEnabled) {
                tapLabels.add("Speed up this video, double tap again to undo");
                tapValues.add("speed_toggle");
            }
            if (SettingsStatus.automaticClearDisplayEnabled) {
                tapLabels.add("Turn Clear display on or off");
                tapValues.add("clear_display");
            }
            if (SettingsStatus.notInterestedEnabled) {
                tapLabels.add("Not interested in this video");
                tapValues.add("not_interested");
            }
            String[] tapLabelArray = tapLabels.toArray(new String[0]);
            String[] tapValueArray = tapValues.toArray(new String[0]);
            addPreference(new ChoicePreference(context, "Double tap", Settings.DOUBLE_TAP_ACTION,
                    tapLabelArray, tapValueArray));
            // Seek back / forward's own jump, apart from the long press's edge seek (#555).
            addPreference(new NumberInputPreference(context, "Double tap seeks by",
                    "How far a double tap on the left or right third moves the video. "
                            + "A double tap in the middle still likes it.",
                    Settings.DOUBLE_TAP_SEEK_SECONDS, "%1$s s"));
            // Four corners with the same choices, after OmerKurdi79's version (#232).
            addPreference(new TogglePreference(context, "Double tap by corner",
                    "Give each quarter of the video its own double tap choice. The Double tap row above is used while this is off.",
                    Settings.DOUBLE_TAP_SPLIT_ZONES));
            addPreference(new ChoicePreference(context, "Top left double tap",
                    Settings.DOUBLE_TAP_TOP_LEFT_ACTION, tapLabelArray, tapValueArray));
            addPreference(new ChoicePreference(context, "Top right double tap",
                    Settings.DOUBLE_TAP_TOP_RIGHT_ACTION, tapLabelArray, tapValueArray));
            addPreference(new ChoicePreference(context, "Bottom left double tap",
                    Settings.DOUBLE_TAP_BOTTOM_LEFT_ACTION, tapLabelArray, tapValueArray));
            addPreference(new ChoicePreference(context, "Bottom right double tap",
                    Settings.DOUBLE_TAP_BOTTOM_RIGHT_ACTION, tapLabelArray, tapValueArray));
        }
        if (SettingsStatus.swipeLeftEnabled) {
            addPreference(new ChoicePreference(context, "Swipe left", Settings.SWIPE_LEFT_ACTION,
                    new String[]{"TikTok default (open the creator's profile)", "Do nothing", "Open comments", "Save to a collection"},
                    new String[]{"default", "nothing", "comments", "collection"}));
        }
        if (SettingsStatus.longPressEnabled) {
            // Double tap's actions and a like, which TikTok's own double tap already does.
            List<String> pressLabels = new ArrayList<>(Arrays.asList("TikTok default (hold to speed up, quick share)",
                    "Do nothing", "Like the video", "Open comments", "Save the original sound",
                    "Copy the video link", "Copy the sound link", "Find the sound on YouTube Music",
                    "Identify the song with Shazam",
                    "Set a sleep timer that closes TikTok", "Save the frame on screen as a photo",
                    "Save the video's cover", "Open the search page"));
            List<String> pressValues = new ArrayList<>(Arrays.asList("default", "nothing", "like", "comments",
                    "original_sound", "copy_link", "copy_sound_link", "youtube_music", "identify_song", "sleep_timer",
                    "save_frame",
                    "save_cover", "open_search"));
            if (SettingsStatus.advancedDownloadsEnabled) {
                pressLabels.add("Save this video");
                pressValues.add("save_video");
            }
            if (SettingsStatus.automaticClearDisplayEnabled) {
                pressLabels.add("Turn Clear display on or off");
                pressValues.add("clear_display");
            }
            if (SettingsStatus.notInterestedEnabled) {
                pressLabels.add("Not interested in this video");
                pressValues.add("not_interested");
            }
            addPreference(new ChoicePreference(context, "Long press", Settings.LONG_PRESS_ACTION,
                    pressLabels.toArray(new String[0]), pressValues.toArray(new String[0])));
            addPreference(new TogglePreference(context, "Only on the sides of the video",
                    "Your Long press choice runs only on the left and right thirds of the video. "
                            + "A press in the middle still opens TikTok's own menu. "
                            + "It needs a Long press choice other than TikTok default.",
                    Settings.LONG_PRESS_SIDES_ONLY));
            addPreference(new TogglePreference(context, "Full long-press menu on a creator's videos",
                    "A long press on a video you opened from someone's profile opens the same menu as on For You, "
                            + "not the small share sheet. It needs Long press on TikTok default.",
                    Settings.LONG_PRESS_FULL_MENU_ON_PROFILES));
            addPreference(new TogglePreference(context, "Full long-press menu in search results",
                    "A long press on a video you opened from search opens the same menu as on For You. "
                            + "It needs Long press on TikTok default.",
                    Settings.LONG_PRESS_FULL_MENU_IN_SEARCH));
            addPreference(new TogglePreference(context, "Compact long-press menu everywhere",
                    "A long press on a video opens TikTok's small share sheet on For You too, the same one a "
                            + "creator's videos get. It wins over the two full-menu switches above. It needs "
                            + "Long press on TikTok default.",
                    Settings.LONG_PRESS_COMPACT_MENU));
            addPreference(new TogglePreference(context, "Seek from the edges",
                    "Press and hold the left or right third of the screen to jump back or forward. "
                            + "The middle third keeps the Long press action.", Settings.EDGE_SEEK));
            addPreference(new NumberInputPreference(context, "Seek by",
                    "How far each edge press moves the video.", Settings.EDGE_SEEK_SECONDS, "%1$s s"));
            addPreference(new TogglePreference(context, "Hold speed on Comment",
                    "A long press on Comment plays the video at the hold speed instead of opening the emoji row. "
                            + "It needs Long press on TikTok default and Seek from the edges off.",
                    Settings.RAIL_HOLD_COMMENT));
            addPreference(new TogglePreference(context, "Hold speed on Share",
                    "A long press on Share plays the video at the hold speed instead of opening the quick share row. "
                            + "It needs Long press on TikTok default and Seek from the edges off.",
                    Settings.RAIL_HOLD_SHARE));
            addPreference(new TogglePreference(context, "Hold speed on Favorites",
                    "A long press on Favorites plays the video at the hold speed instead of offering a new collection. "
                            + "It needs Long press on TikTok default and Seek from the edges off.",
                    Settings.RAIL_HOLD_FAVORITES));
            // #433: TikTok's own long press on Favorites, which the hook above can skip.
            if (SettingsStatus.advancedDownloadsEnabled) {
                addPreference(new TogglePreference(context, "Hold TikTok's save button to download",
                        "Press and hold the save button in the right column to save the video with your download "
                                + "settings. A tap still adds it to Favorites. It wins over Hold speed on Favorites.",
                        Settings.HOLD_SAVE_TO_DOWNLOAD));
                // #570: the hold and Download can go to different places.
                addPreference(new ChoicePreference(context, "Hold saves with", Settings.HOLD_SAVE_WITH,
                        new String[]{"Same as Download", "Metra", "Your other app"},
                        new String[]{"same", "hushfeed", "app"})
                        .withNote("Your other app is the one set in Send links to another app. With Metra, "
                                + "the hold saves here even when that's set. With Your other app, only the hold "
                                + "sends the link there and every other save stays here."));
            }
        }
        // Three more long presses, each its own patch. They sat under Player on the App page,
        // two pages away from the Long press row they belong beside.
        if (SettingsStatus.longPressSpeedLockEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Lock the hold speed with a pull down",
                    "Use TikTok's own hold, pull down and release gesture to keep playing at the hold speed, "
                            + "2x unless Playback sets another.",
                    Settings.ENABLE_LONG_PRESS_SPEED_LOCK
            ));
        }
        if (SettingsStatus.disableLongPressQuickShareEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Keep long press from quick sharing",
                    "Stop a long press on Share from opening TikTok's quick share action.",
                    Settings.DISABLE_LONG_PRESS_QUICK_SHARE
            ));
        }
        if (SettingsStatus.disableLongPressRepostEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Keep long press from reposting",
                    "Stop a long press on Like from opening TikTok's repost action.",
                    Settings.DISABLE_LONG_PRESS_REPOST
            ));
        }
        if (SettingsStatus.confirmInteractionsEnabled) {
            addPreference(new TogglePreference(context, "Confirm before following",
                    L10n.f(context, "Tap the feed Follow button twice within %1$d seconds.",
                            TapConfirmation.CONFIRM_WINDOW_SECONDS),
                    Settings.CONFIRM_FOLLOW));
            addPreference(new TogglePreference(context, "Confirm before liking",
                    L10n.f(context, "Tap the like heart twice within %1$d seconds. Removing a like stays immediate.",
                            TapConfirmation.CONFIRM_WINDOW_SECONDS),
                    Settings.CONFIRM_LIKE));
            addPreference(new TogglePreference(context, "Confirm before liking a comment",
                    L10n.f(context, "Tap a comment's heart twice within %1$d seconds. A double tap on the comment needs a second one too. Removing a like stays immediate.",
                            TapConfirmation.CONFIRM_WINDOW_SECONDS),
                    Settings.CONFIRM_COMMENT_LIKE));
            addPreference(new TogglePreference(context, "Confirm before liking a story",
                    L10n.f(context, "Tap a story's heart twice within %1$d seconds. Removing a like stays immediate.",
                            TapConfirmation.CONFIRM_WINDOW_SECONDS),
                    Settings.CONFIRM_STORY_LIKE));
            addPreference(new TogglePreference(context, "Confirm before a quick repost",
                    L10n.f(context, "Tap Repost on the bar under a video twice within %1$d seconds. A repost with a note is left alone.",
                            TapConfirmation.CONFIRM_WINDOW_SECONDS),
                    Settings.CONFIRM_QUICK_REPOST));
            // #619: a count of what went out today, the reader's own limits, and a wait between taps.
            addPreference(new TogglePreference(context, "Count my likes and follows",
                    "After each like or follow you send, a short note says how many you've sent in the last "
                            + "24 hours. Unlikes and unfollows don't count. The count stays on this phone.",
                    Settings.COUNT_LIKES_FOLLOWS));
            addPreference(new ChoicePreference(context, "Daily like limit", Settings.DAILY_LIKE_LIMIT,
                    limitLabels(context, true), LIMIT_VALUES)
                    .withNote("A reminder you set for yourself, not one from TikTok. The note after each like "
                            + "says when you're close to it and when you've reached it, and the like still goes "
                            + "through. It needs Count my likes and follows on."));
            addPreference(new ChoicePreference(context, "Daily follow limit", Settings.DAILY_FOLLOW_LIMIT,
                    limitLabels(context, false), LIMIT_VALUES)
                    .withNote("A reminder you set for yourself, not one from TikTok. The note after each follow "
                            + "says when you're close to it and when you've reached it, and the follow still goes "
                            + "through. It needs Count my likes and follows on."));
            addPreference(new ChoicePreference(context, "Wait between likes and follows", Settings.LIKE_FOLLOW_WAIT,
                    new String[]{"Off", "1 second", "2 seconds", "3 seconds", "5 seconds"},
                    new String[]{"0", "1", "2", "3", "5"})
                    .withNote("A like from the heart or a double tap, or a tap on Follow, that comes sooner than "
                            + "this after your last like or follow doesn't go through, and a note asks you to wait. "
                            + "Unlikes and unfollows aren't held."));
        }
    }

    /** The daily limits' values, "0" for none; Count my likes and follows reads them. */
    private static final String[] LIMIT_VALUES = {"0", "100", "200", "300", "500", "1000"};

    /** Each daily limit's choices: Off, then each count worded for likes or for follows. */
    private static String[] limitLabels(Context context, boolean likes) {
        String[] labels = new String[LIMIT_VALUES.length];
        labels[0] = "Off";
        for (int index = 1; index < LIMIT_VALUES.length; index++) {
            int count = Integer.parseInt(LIMIT_VALUES[index]);
            labels[index] = likes ? L10n.f(context, "%1$d likes a day", count)
                    : L10n.f(context, "%1$d follows a day", count);
        }
        return labels;
    }
}
