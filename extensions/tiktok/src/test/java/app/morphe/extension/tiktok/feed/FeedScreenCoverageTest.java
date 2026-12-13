/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.view.View;
import android.widget.FrameLayout;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.download.AdvancedDownloadsTest;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.SwitchListPreference;
import app.morphe.extension.tiktok.settings.preference.categories.InterfacePreferenceCategory;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Every row on the Feed screen page, with the windows it reaches: the main feed (For You,
 * Following and the other top tabs), the detail pager a video opens in from a profile, a hashtag,
 * a sound or search, and a LIVE room.
 *
 * <p>#47 and #50 were the same gap twice: a switch written for the main feed, and a user finding
 * it missing on videos opened from a profile. Coverage was decided one switch at a time and
 * written down nowhere. Now a new row fails here until it says where it works, and a switch that
 * leaves out a window where TikTok draws the thing it changes says so on its own row.
 *
 * <p>The entries come from reading each switch's hook, 2026-10-10. A hook on a model getter, a
 * gate or a parser that every window goes through counts as reaching every window that shows the
 * thing. The ones the code can't settle are {@link Reach#UNCHECKED}, and only the rows in
 * {@link #WAITING_FOR_A_DEVICE} may say that, so the list can only shrink.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class FeedScreenCoverageTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    enum Reach {
        /** The switch works there. */
        YES,
        /** TikTok draws the thing there and the switch leaves it be: the row has to say so. */
        NO,
        /** TikTok doesn't draw the thing there, so there is nothing to reach. */
        NONE,
        /** The code can't say; a phone has to. */
        UNCHECKED
    }

    static final class Coverage {
        final Reach main, detail, live;
        /** For a row with a NO, the words on the row that say which window it leaves out. */
        final String saysSo;

        Coverage(Reach main, Reach detail, Reach live, String saysSo) {
            this.main = main;
            this.detail = detail;
            this.live = live;
            this.saysSo = saysSo;
        }

        boolean any(Reach reach) {
            return main == reach || detail == reach || live == reach;
        }
    }

    private static final Reach YES = Reach.YES, NONE = Reach.NONE, UNCHECKED = Reach.UNCHECKED;

    /**
     * The rows whose reach in one window only a phone can settle. Each needs a look with the
     * switch on, in a video opened from a profile or search (or a LIVE room for the LIVE ones),
     * after which its entry says YES, NO or NONE and it comes off this list.
     */
    static final Set<String> WAITING_FOR_A_DEVICE = Set.of(
            "show_exact_counts", "hide_story_rings", "hide_live_ring", "hide_feed_search_button",
            "hide_playlist_bar", "hide_event_badge", "hide_inserted_cards", "hide_share_guide",
            "caption_text_size", "caption_background", "keep_captions_clear_display", "caption_font_weight",
            "caption_bottom_offset", "caption_landscape_offset", "caption_clear_display_offset",
            "caption_clear_display_spot",
            "double_tap_action", "double_tap_seek_seconds", "double_tap_split_zones", "double_tap_top_left_action",
            "double_tap_top_right_action", "double_tap_bottom_left_action", "double_tap_bottom_right_action",
            "confirm_quick_repost");

    static final Map<String, Coverage> TABLE = new LinkedHashMap<>();

    private static void put(String key, Reach main, Reach detail, Reach live) {
        put(key, main, detail, live, null);
    }

    private static void put(String key, Reach main, Reach detail, Reach live, String saysSo) {
        if (TABLE.put(key, new Coverage(main, detail, live, saysSo)) != null) {
            throw new IllegalStateException("two entries for " + key);
        }
    }

    static {
        // Right column. The rail lives in each video's cell, which the overlay walk reaches in
        // both windows (#47). A LIVE room has its own screen with no rail.
        for (String rail : new String[]{"hide_rail_follow", "hide_rail_like", "hide_rail_comments",
                "hide_rail_favourite", "hide_rail_share", "hide_rail_music", "hide_rail_counts"}) {
            put(rail, YES, YES, NONE);
        }
        put("hide_feed_action_bar", YES, YES, NONE);
        put("touch_target_scale", YES, YES, NONE);
        // The disc's turn hangs on two AB settings read once per launch, which the cover assem
        // of every cell asks, in either window (#68).
        put("spin_music_disc", YES, YES, NONE);
        put("stop_music_disc_spin", YES, YES, NONE);
        put("hide_feed_follow_button", YES, YES, NONE);
        put("hide_feed_save_button", YES, YES, NONE);
        // Formatters and model getters every screen reads; whether a LIVE room reads them too
        // is the open part.
        put("show_exact_counts", YES, YES, UNCHECKED);
        put("hide_story_rings", YES, YES, UNCHECKED);
        put("hide_live_ring", YES, YES, UNCHECKED);
        // Where the two ring switches reach (#351): the feed column and the comment sheet live in
        // both feed windows, a LIVE room draws neither, and profiles are none of the three.
        put("hide_rings_feed", YES, YES, NONE);
        put("hide_rings_comments", YES, YES, NONE);
        put("hide_rings_profiles", NONE, NONE, NONE);
        // The picture at the top of a creator's profile, which none of the three windows draws (#233).
        put("open_story_over_live", NONE, NONE, NONE);

        // Buttons on videos: Hushfeed's own overlay, attached to whichever feed window is in
        // front, main or detail. It isn't drawn in a LIVE room.
        for (String button : new String[]{"block_author_button", "local_hide_button",
                "block_sound_button", "not_interested_button", "feed_mute_button", "download_button"}) {
            put(button, YES, YES, NONE);
        }
        // The chooser after a Not interested tap, so it reaches where that button does.
        put("not_interested_also_filter", YES, YES, NONE);
        // Their size and the line over TikTok's column go wherever the buttons do (#433). TikTok's
        // save button is in both feed windows' column, and the overlay pass that watches it runs
        // in both; a LIVE room has neither.
        put("video_button_size", YES, YES, NONE);
        put("video_buttons_over_rail", YES, YES, NONE);
        put("hold_save_to_download", YES, YES, NONE);
        put("hold_save_with", YES, YES, NONE);

        // Video info. The text sizes, the date and the creator row hook TikTok's own owners,
        // which both windows share.
        put("feed_description_text_size", YES, YES, NONE);
        put("feed_author_text_size", YES, YES, NONE);
        put("feed_text_color", YES, YES, NONE);
        put("feed_text_backdrop", YES, YES, NONE);
        put("always_show_publish_date", YES, YES, NONE);
        put("publish_date_exact_time", YES, YES, NONE);
        // Both only shape the exact time, so they reach where it does.
        put("publish_date_time_zone", YES, YES, NONE);
        put("publish_date_short_date", YES, YES, NONE);
        // Day first rewrites TikTok's own date by the creator's name, so it reaches where that row does (#438).
        put("publish_date_day_first", YES, YES, NONE);
        put("publish_date_month_name", YES, YES, NONE);
        // The same row's age written as a date, so it reaches where that row does (#461).
        put("publish_date_instead_of_age", YES, YES, NONE);
        // The same rows on comment times (#536): the comment sheet opens over a video in either
        // feed window, and a LIVE room's chat isn't one. Chats and search cards are none of the three.
        put("publish_date_everywhere", YES, YES, NONE);
        // Profile grids only.
        put("publish_date_on_grid", NONE, NONE, NONE);
        // How that grid date is written and where it sits on the tile (#546), grids only too.
        put("publish_date_grid_like_tiktok", NONE, NONE, NONE);
        put("publish_date_grid_spot", NONE, NONE, NONE);
        put("video_length_on_grid", NONE, NONE, NONE);
        put("hide_grid_view_count", NONE, NONE, NONE);
        // The grid cell's own corners (#487), drawn in the profile grids, none of the three windows.
        put("rounded_grid_corners", NONE, NONE, NONE);
        // That corner's size and the gap between tiles (#549), the same grids.
        put("grid_corner_radius_dp", NONE, NONE, NONE);
        put("grid_gap_dp", NONE, NONE, NONE);
        // The order of the profile, Liked, Favorites and sound page grids (#180). A cell opened from
        // the grid swipes through the grid's order on the video page (GridSort.beforeOpen), and a
        // grid narrowed to a search plays its matches first, so all of them reach the detail pager.
        put("profile_grid_sort", NONE, YES, NONE);
        put("sort_pinned_with_rest", NONE, YES, NONE);
        put("liked_grid_sort", NONE, YES, NONE);
        put("favorites_grid_sort", NONE, YES, NONE);
        put("collection_grid_sort", NONE, YES, NONE);
        put("sound_grid_sort", NONE, YES, NONE);
        put("grid_search", NONE, YES, NONE);
        // Block sound under Save on the sound page the spinning record opens, a screen of its own.
        put("sound_page_block_button", NONE, NONE, NONE);
        // Jam Sound and Use sound at the foot of that same sound page (#535).
        put("hide_sound_page_buttons", NONE, NONE, NONE);
        // Where the Liked grid's list starts, which neither window draws (#350).
        put("liked_jump_to_date", NONE, NONE, NONE);
        // The same for the Favorites grid (#508).
        put("favorites_jump_to_date", NONE, NONE, NONE);
        // A deleted favorite's kept cover and creator, drawn on the Favorites grid tile, and the
        // page listing them (#516). Neither window draws either.
        put("remember_saved_videos", NONE, NONE, NONE);
        put("action_unavailable_saved_videos", NONE, NONE, NONE);
        // Controls over the profile, Liked and sound grids, which neither window draws (#378).
        put("grid_position_controls", NONE, NONE, NONE);
        put("show_author_region", YES, YES, NONE);
        // Only how the region label shows its code, so it reaches where the label does (#157).
        put("region_as_flag", YES, YES, NONE);
        // The letters kept after that flag (#547), the same label again.
        put("region_flag_with_code", YES, YES, NONE);
        // How many letters that code has, and the countries that keep two (#592), the same label again.
        put("region_code_letters", YES, YES, NONE);
        put("region_code_keep_two", YES, YES, NONE);
        // The same row's country and date, moved under the caption beside it (#410).
        put("country_date_under_caption", YES, YES, NONE);
        // How that line looks, so it reaches where the line does (#500).
        put("country_date_text_size", YES, YES, NONE);
        put("country_date_opacity", YES, YES, NONE);
        put("country_date_shadow", YES, YES, NONE);
        put("show_author_handle", YES, YES, NONE);
        put("show_engagement_rate", YES, YES, NONE);
        put("hide_feed_caption", YES, YES, NONE);
        put("hide_feed_music", YES, YES, NONE);

        // Around the video. The LIVE button and the side menu button are the home toolbar's,
        // which an opened video doesn't have.
        put("hide_live_entrance", YES, NONE, NONE);
        put("hide_feed_sidebar_button", YES, NONE, NONE);
        // The swipe to that same side menu, which an opened video doesn't have (#213).
        put("disable_feed_sidebar_swipe", YES, NONE, NONE);
        // Whether an opened video shows a search button of its own is the open part.
        put("hide_feed_search_button", YES, UNCHECKED, NONE);
        put("hide_fullscreen_button", YES, YES, NONE);
        put("hide_feed_report_button", YES, YES, NONE);
        put("hide_location_labels", YES, YES, NONE);
        put("hide_creation_tags", YES, YES, NONE);
        put("hide_feed_surveys", YES, YES, NONE);
        put("hide_footnotes", YES, YES, NONE);
        put("hide_may_know_tag", YES, YES, NONE);
        // The play icon is the shared feed panel's PlayButtonComponent, which every video cell
        // builds in both windows; a LIVE room has no tap-to-pause icon (#489).
        put("hide_pause_icon", YES, YES, NONE);
        // The Following tab's LIVE row is the main feed's; an opened video has none (#262).
        put("hide_following_live_row", YES, NONE, NONE);
        // All and Create sit in the Following row (and the Inbox's, which is no video window).
        put("hide_following_all_button", YES, NONE, NONE);
        put("hide_story_create", YES, NONE, NONE);
        // The Stories pill is the Following tab's, found by the main feed's overlay pass (#409).
        put("glass_stories_pill", YES, NONE, NONE);
        // The chip is a cell component, and the feed and the detail pager build the same cell (#319).
        put("hide_repost_chip", YES, YES, NONE);
        // The quick comment bar's triggers sit in the same cell's bottom button container (#576).
        put("hide_quick_comment_bar", YES, YES, NONE);
        put("hide_visual_search", YES, YES, NONE);
        // The bar is an opened post's: the detail pager's videos and, on 47.1.4, a photo from
        // search in the main activity. The main feed has the tabs there.
        put("hide_detail_comment_bar", NONE, YES, NONE);
        // The search box in an opened video's top bar; the main feed has the home toolbar there (#158).
        put("hide_opened_video_search", NONE, YES, NONE);
        put("hide_opened_video_back", NONE, YES, NONE);
        put("hide_bottom_search_bar", YES, YES, NONE);
        put("hide_playlist_bar", YES, UNCHECKED, NONE);
        put("hide_event_badge", YES, UNCHECKED, NONE);
        put("hide_inserted_cards", YES, UNCHECKED, NONE);

        // Popups. The promotion and popup hooks sit where TikTok parses or raises them, which
        // every window goes through.
        put("hide_homepage_coin", YES, YES, NONE);
        // SecApiImpl's puzzle entry points serve every window, and LiveHostUser has its own copy.
        put("hide_browsing_captcha_popups", YES, YES, YES);
        put("popup_label_checklist", YES, YES, YES);
        put("hide_live_bubble", YES, YES, NONE);
        put("hide_wind_down_screens", YES, YES, NONE);
        put("hide_sensitive_warnings", YES, YES, NONE);
        put("hide_unverified_notices", YES, YES, NONE);
        // A feed cell slot both pagers build, and a prompt every video share package goes through.
        put("hide_check_your_sources", YES, YES, NONE);
        // The main feed's panel; whether an opened video raises the prompt through another is open.
        put("hide_share_guide", YES, UNCHECKED, NONE);

        // Captions: a hook on the caption renderer, if an opened video uses the same one.
        put("caption_text_size", YES, UNCHECKED, NONE);
        put("caption_background", YES, UNCHECKED, NONE);
        put("keep_captions_clear_display", YES, UNCHECKED, NONE);
        // The same caption layout the size reaches (#158), and its container (#206).
        put("caption_font_weight", YES, UNCHECKED, NONE);
        put("caption_bottom_offset", YES, UNCHECKED, NONE);
        put("caption_landscape_offset", YES, UNCHECKED, NONE);
        // The kept line Hushfeed draws itself, beside keep_captions_clear_display.
        put("caption_clear_display_offset", YES, UNCHECKED, NONE);
        // Where that kept line sits, the same line (#428).
        put("caption_clear_display_spot", YES, UNCHECKED, NONE);
        // One answer every caption control asks, wherever the video plays (#217).
        put("keep_captions_available", YES, YES, NONE);

        // Clear display follows TikTok's own mode in either window (#84).
        put("automatic_clear_display", YES, YES, NONE);
        put("automatic_clear_display_delay", YES, YES, NONE);
        // The tap comes through the list panel's message handler, which the opened post's panel
        // inherits (#501).
        put("tap_shows_cleared_controls", YES, YES, NONE);
        // The fade runs where the automatic clear does, in the window of the video it clears (#501).
        put("clear_display_fade_out", YES, YES, NONE);
        put("remember_clear_display_on_scroll", YES, YES, NONE);
        put("hide_clear_display_controls", YES, YES, NONE);
        put("keep_clear_display_seek_bar", YES, YES, NONE);
        put("fade_caption_opacity", YES, YES, NONE);
        put("fade_controls_opacity", YES, YES, NONE);
        put("fade_in_clear_display", YES, YES, NONE);
        // The eye button sits on the main feed alone; an opened video keeps its controls (#374).
        put("invisible_controls_button", YES, Reach.NO, NONE,
                "Videos you open from a profile or search keep their controls.");
        put("invisible_controls_keep_caption", YES, Reach.NO, NONE, "on the main feed");
        // The tab bar belongs to the main feed; an opened video has none (#145).
        put("see_through_bottom_bar", YES, NONE, NONE);
        // How the video under that same bar is drawn (#232).
        put("see_through_video_in_window", YES, NONE, NONE);
        // The tab pages under that same bar (#436), Community's grid, profiles and the inbox: none
        // of the three windows, whose feed it leaves where it is.
        put("pages_under_bottom_bar", NONE, NONE, NONE);
        // Only the look of that same bar (#124).
        put("floating_bottom_bar", YES, NONE, NONE);
        // And of that pill (#218).
        put("liquid_glass_bottom_bar", YES, NONE, NONE);
        // And of the lens inside it (#231).
        put("glass_tab_lens", YES, NONE, NONE);
        // And of the blur behind that pill (#231).
        put("glass_video_blur", YES, NONE, NONE);
        // And of the bent edge of that blur (#231).
        put("glass_refraction", YES, NONE, NONE);
        // And of that pill's lit rim (#573).
        put("glass_edge_light", YES, NONE, NONE);
        // The pill's height, corners, opacity and blur strength, and the lens's slide and ticks.
        put("glass_bar_height", YES, NONE, NONE);
        put("glass_corners", YES, NONE, NONE);
        put("glass_opacity", YES, NONE, NONE);
        put("glass_blur_strength", YES, NONE, NONE);
        put("glass_tab_slide", YES, NONE, NONE);
        put("glass_liquid_hold", YES, NONE, NONE);
        put("glass_haptics", YES, NONE, NONE);
        put("glass_haptic_style", YES, NONE, NONE);
        // The sheets open from a video in either window (#549). A LIVE room's share sheet is a TUX
        // sheet too, but its own comment and gift panels aren't hooked.
        put("glass_sheets", YES, YES, Reach.NO, "A LIVE room's own panels stay as they are.");
        // An opened video keeps the feed's status bar spacer, so it goes under the bar too (#407).
        put("see_through_status_bar", YES, YES, NONE);
        put("status_bar_shade", YES, YES, NONE);
        // The guard runs with the overlay pass, which walks both windows and no LIVE room.
        put("burn_in_guard", YES, YES, NONE);
        // Its delay, level, wake and dim switches are read by the same pass and the same
        // window watcher, so they reach the same windows (#191).
        put("burn_in_dim_after", YES, YES, NONE);
        put("burn_in_dim_level", YES, YES, NONE);
        put("burn_in_wake_control", YES, YES, NONE);
        put("burn_in_wake_video", YES, YES, NONE);
        put("burn_in_wake_scroll", YES, YES, NONE);
        put("burn_in_wake_return", YES, YES, NONE);
        put("burn_in_wake_hold", YES, YES, NONE);
        put("burn_in_dim_rail", YES, YES, NONE);
        put("burn_in_dim_caption", YES, YES, NONE);
        put("burn_in_dim_top", YES, YES, NONE);
        put("burn_in_dim_bottom", YES, YES, NONE);
        put("burn_in_dim_subtitles", YES, YES, NONE);

        // Gestures.
        put("swipe_levels", YES, YES, NONE);
        put("swipe_levels_left", YES, YES, NONE);
        put("swipe_levels_right", YES, YES, NONE);
        put("swipe_levels_strip_percent", YES, YES, NONE);
        put("double_tap_action", YES, UNCHECKED, NONE);
        // Seek back / forward's jump, read by the same tap hook (#555).
        put("double_tap_seek_seconds", YES, UNCHECKED, NONE);
        // The same tap hook, read by where the tap landed (#232).
        for (String corner : new String[]{"double_tap_split_zones", "double_tap_top_left_action",
                "double_tap_top_right_action", "double_tap_bottom_left_action", "double_tap_bottom_right_action"}) {
            put(corner, YES, UNCHECKED, NONE);
        }
        put("swipe_left_action", YES, YES, NONE);
        put("long_press_action", YES, YES, NONE);
        // The same press hook as the choice it narrows, so it reaches the same windows (#136).
        put("long_press_sides_only", YES, YES, NONE);
        // Only the profile-opened video's compact menu changes; For You already has the full menu.
        put("long_press_full_menu_on_profiles", NONE, YES, NONE);
        // The same for a video opened from search, which opens in the detail pager (#120).
        put("long_press_full_menu_in_search", NONE, YES, NONE);
        // For You gets the compact sheet, and it wins over the two full-menu switches on opened
        // videos, so both windows follow it (#334).
        put("long_press_compact_menu", YES, YES, NONE);
        put("edge_seek", YES, YES, NONE);
        put("edge_seek_seconds", YES, YES, NONE);
        put("rail_hold_comment", YES, YES, NONE);
        put("rail_hold_share", YES, YES, NONE);
        put("rail_hold_favorites", YES, YES, NONE);
        put("enable_long_press_speed_lock", YES, YES, NONE);
        put("disable_long_press_quick_share", YES, YES, NONE);
        put("disable_long_press_repost", YES, YES, NONE);
        put("confirm_follow", YES, YES, NONE);
        put("confirm_like", YES, YES, NONE);
        // The comments sheet, opened from either window.
        put("confirm_comment_like", YES, YES, NONE);
        // The story viewer only.
        put("confirm_story_like", NONE, NONE, NONE);
        put("confirm_quick_repost", YES, UNCHECKED, NONE);
        // Counted where TikTok sends the like or follow, whichever window it came from, a LIVE
        // room's Follow included (#619).
        put("count_likes_follows", YES, YES, YES);
        put("daily_like_limit", YES, YES, YES);
        put("daily_follow_limit", YES, YES, YES);
        // The wait holds the heart, a double tap and Follow, which a LIVE room doesn't have.
        put("like_follow_wait", YES, YES, NONE);
    }

    private final Map<Field, Boolean> statuses = new LinkedHashMap<>();

    @Before public void turnEveryPatchOn() throws Exception {
        for (Field field : SettingsStatus.class.getDeclaredFields()) {
            if (field.getType() == boolean.class && Modifier.isStatic(field.getModifiers())
                    && !Modifier.isFinal(field.getModifiers())) {
                field.setAccessible(true);
                statuses.put(field, field.getBoolean(null));
                field.setBoolean(null, true);
            }
        }
    }

    @After public void putThePatchesBack() throws Exception {
        for (Map.Entry<Field, Boolean> status : statuses.entrySet()) {
            status.getKey().setBoolean(null, status.getValue());
        }
    }

    /** The Feed screen page as a phone with every patch builds it, by key. */
    private static Map<String, Preference> page() {
        try (var controller = Robolectric.buildActivity(AdvancedDownloadsTest.TestActivity.class).setup()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            PreferenceScreen screen = ((android.preference.PreferenceActivity) activity)
                    .getPreferenceManager().createPreferenceScreen(activity);
            new InterfacePreferenceCategory(activity, screen);
            Map<String, Preference> rows = new LinkedHashMap<>();
            collect(screen, rows);
            return rows;
        }
    }

    private static void collect(Preference preference, Map<String, Preference> into) {
        if (preference instanceof SwitchListPreference) {
            // One row, several switches: each is its own entry.
            for (BooleanSetting setting : ((SwitchListPreference) preference).settings()) {
                into.put(setting.key, preference);
            }
        } else if (preference.getKey() != null) {
            into.put(preference.getKey(), preference);
        }
        if (preference instanceof PreferenceGroup) {
            PreferenceGroup group = (PreferenceGroup) preference;
            for (int i = 0; i < group.getPreferenceCount(); i++) collect(group.getPreference(i), into);
        }
    }

    /** What's wrong between the page's rows and the table, in words a failure can print. */
    static List<String> problems(Map<String, CharSequence> summaries, Map<String, Coverage> table,
                                 Set<String> waiting) {
        List<String> problems = new ArrayList<>();
        for (String key : summaries.keySet()) {
            if (!table.containsKey(key)) {
                problems.add(key + " is on the Feed screen page with no entry saying which windows it reaches");
            }
        }
        for (String key : table.keySet()) {
            if (!summaries.containsKey(key)) problems.add(key + " has an entry but no row any more");
        }
        for (Map.Entry<String, Coverage> entry : table.entrySet()) {
            String key = entry.getKey();
            Coverage coverage = entry.getValue();
            CharSequence summary = summaries.get(key);
            String text = summary == null ? "" : summary.toString();
            if (coverage.any(Reach.NO)) {
                if (coverage.saysSo == null || coverage.saysSo.isEmpty()) {
                    problems.add(key + " leaves a window out and its entry doesn't say what the row tells the reader");
                } else if (summary != null && !text.contains(coverage.saysSo)) {
                    problems.add(key + " leaves a window out and its row doesn't say \"" + coverage.saysSo + "\"");
                }
            }
            // A home-feed control, absent from opened videos, is placed on the feed by its row.
            if (coverage.main == Reach.YES && coverage.detail == Reach.NONE && summary != null
                    && !text.contains("feed")) {
                problems.add(key + " is the main feed's alone and its row doesn't say it's on the feed");
            }
            if (coverage.any(Reach.UNCHECKED) && !waiting.contains(key)) {
                problems.add(key + " is unchecked but not on the list waiting for a phone");
            }
            if (!coverage.any(Reach.UNCHECKED) && waiting.contains(key)) {
                problems.add(key + " is settled, so it comes off the list waiting for a phone");
            }
        }
        for (String key : waiting) {
            if (!table.containsKey(key)) problems.add(key + " is waiting for a phone but has no entry");
        }
        return problems;
    }

    private static Map<String, CharSequence> summaries(Map<String, Preference> rows) {
        Map<String, CharSequence> summaries = new LinkedHashMap<>();
        for (Map.Entry<String, Preference> row : rows.entrySet()) {
            summaries.put(row.getKey(), row.getValue().getSummary());
        }
        return summaries;
    }

    @Test public void everyFeedScreenRowSaysWhichWindowsItReaches() {
        Map<String, Preference> rows = page();
        assertTrue("the page came out nearly empty, so the patch flags didn't take: " + rows.keySet(),
                rows.size() > 60);
        List<String> problems = problems(summaries(rows), TABLE, WAITING_FOR_A_DEVICE);
        assertEquals("Feed screen coverage:\n" + String.join("\n", problems), 0, problems.size());
    }

    /** Each rule above reports what it's for, so a green run means the table was read. */
    @Test public void theCoverageCheckCanActuallyFail() {
        Map<String, CharSequence> summaries = new LinkedHashMap<>();
        summaries.put("new_switch", "Hide a thing.");
        summaries.put("gap", "Hide a thing on videos.");
        summaries.put("toolbar", "Hide the top button.");
        summaries.put("guess", "Hide another thing.");
        Map<String, Coverage> table = new LinkedHashMap<>();
        table.put("gap", new Coverage(YES, Reach.NO, NONE, "Opened videos keep it."));
        table.put("toolbar", new Coverage(YES, NONE, NONE, null));
        table.put("guess", new Coverage(YES, UNCHECKED, NONE, null));
        table.put("gone", new Coverage(YES, YES, NONE, null));
        summaries.put("settled", "Hide one more thing.");
        table.put("settled", new Coverage(YES, YES, NONE, null));
        summaries.put("fine", "Hide the button at the top of the feed.");
        table.put("fine", new Coverage(YES, NONE, NONE, null));

        Set<String> found = new TreeSet<>();
        for (String problem : problems(summaries, table, Set.of("settled_long_ago", "settled"))) {
            found.add(problem.substring(0, problem.indexOf(' ')));
        }
        assertEquals(new TreeSet<>(Arrays.asList("gap", "gone", "guess", "new_switch", "settled",
                "settled_long_ago", "toolbar")), found);
    }

    /**
     * The overlay walk's switches, run in both windows the table says they reach. A video
     * opened from a profile plays in DetailActivity with the same cell and ids as the feed.
     */
    @Test public void theOverlaySwitchesHideInTheFeedAndInAnOpenedVideo() throws Exception {
        // The walk runs with the patch flags a phone starts with, as in VideoOverlayHiderTest,
        // not with every patch on as the page needs.
        putThePatchesBack();
        int cellId = 0x7f0a1c01;
        Map<String, Integer> ids = new LinkedHashMap<>();
        ids.put("desc", 0x7f0a1c02);
        ids.put("48.1.3:oaw", 0x7f0a1c03);
        ids.put("48.1.3:llj", 0x7f0a1c04);
        ids.put("48.1.3:ffk", 0x7f0a1c05);
        Map<BooleanSetting, String> switches = new LinkedHashMap<>();
        switches.put(Settings.HIDE_FEED_CAPTION, "desc");
        switches.put(Settings.HIDE_FEED_MUSIC, "48.1.3:oaw");
        switches.put(Settings.HIDE_FEED_ACTION_BAR, "48.1.3:llj");
        switches.put(Settings.HIDE_FEED_SURVEYS, "48.1.3:ffk");
        for (BooleanSetting setting : switches.keySet()) {
            Coverage coverage = TABLE.get(setting.key);
            assertNotNull(setting.key, coverage);
            assertEquals(setting.key, YES, coverage.main);
            assertEquals(setting.key, YES, coverage.detail);
        }

        VideoOverlayHider.resolveForTests("view_rootview", cellId);
        for (Map.Entry<String, Integer> id : ids.entrySet()) VideoOverlayHider.resolveForTests(id.getKey(), id.getValue());
        try (var main = Robolectric.buildActivity(com.ss.android.ugc.aweme.main.MainActivity.class).create().start();
             var detail = Robolectric.buildActivity(
                     com.ss.android.ugc.aweme.detail.ui.DetailActivity.class).create().start()) {
            for (var window : List.of(main, detail)) {
                Activity activity = window.get();
                Utils.setContext(activity);
                FrameLayout cell = new FrameLayout(activity);
                cell.setId(cellId);
                Map<BooleanSetting, View> views = new LinkedHashMap<>();
                for (Map.Entry<BooleanSetting, String> entry : switches.entrySet()) {
                    View view = new View(activity);
                    view.setId(ids.get(entry.getValue()));
                    cell.addView(view);
                    views.put(entry.getKey(), view);
                }
                FrameLayout root = new FrameLayout(activity);
                root.addView(cell);
                activity.setContentView(root);
                window.resume();
                String where = activity.getClass().getSimpleName();

                for (BooleanSetting setting : switches.keySet()) setting.save(true);
                VideoOverlayHider.applyTo(activity);
                for (Map.Entry<BooleanSetting, View> view : views.entrySet()) {
                    assertEquals(view.getKey().key + " in " + where, View.GONE, view.getValue().getVisibility());
                }
                for (BooleanSetting setting : switches.keySet()) setting.save(false);
                VideoOverlayHider.applyTo(activity);
                for (Map.Entry<BooleanSetting, View> view : views.entrySet()) {
                    assertEquals(view.getKey().key + " back in " + where, View.VISIBLE, view.getValue().getVisibility());
                }
            }
        } finally {
            for (BooleanSetting setting : switches.keySet()) setting.save(false);
            VideoOverlayHider.resolveForTests("view_rootview", 0);
            for (String name : ids.keySet()) VideoOverlayHider.resolveForTests(name, 0);
        }
    }

}
