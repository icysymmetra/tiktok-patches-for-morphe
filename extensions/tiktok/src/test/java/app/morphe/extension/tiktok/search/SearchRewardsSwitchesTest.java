package app.morphe.extension.tiktok.search;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.LinkedHashSet;

/**
 * Issue #522: the search page's own rewards switches. Its address names them beside its sections,
 * and its template asks the Lynx parameter reader for each one.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SearchRewardsSwitchesTest {
    /** The rewards switches of the address a 48.0.4 search page asked for on the S22. */
    private static final String[] ANSWERED_OFF = {
            "search_incentive_task_transfer_popup",
            "search_coin_task_manual_search",
            "search_incentive_task_opt",
            "search_incentive_task_middle_page_use_banner_opt",
            "search_incentive_task_optimize_settings",
            "search_incentive_task_multiday",
            "search_incentive_task_middle_page_banner_enable",
    };
    /** Its switches that only make the rewards gentler or closable. */
    private static final String[] TONED_DOWN = {
            "search_coin_task_weaken_disturbance",
            "search_incentive_task_banner_close_opt",
    };
    /** A slice of that address with its LIVE, suggestions and rewards switches mixed in. */
    private static final String SERVED = "aweme://lynxview/?channel=fe_tiktok_lynx_search_transfer"
            + "&bundle=template.js&group=fe_tiktok_lynx_search_transfer"
            + "&ab_params=show_suggest_search_words,tiktok_search,search_history_counts,"
            + "search_point_add_promotion_label_experiment,has_transfer_tab_live,"
            + "search_incentive_task_transfer_popup,search_coin_task_weaken_disturbance,"
            + "search_coin_task_manual_search,search_incentive_task_opt,"
            + "search_incentive_task_middle_page_use_banner_opt,search_incentive_task_banner_close_opt,"
            + "search_incentive_task_optimize_settings,search_incentive_task_multiday,"
            + "search_incentive_task_middle_page_banner_enable,show_activity_banner,coinPendantStyle";

    @Before
    public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        BaseSettings.DEBUG.save(false);
        SettingsStatus.hideSearchSuggestionsEnabled = true;
        SearchPopularLive.resetForTests();
        SearchSuggestions.resetForTests();
        SearchPopularLive.noteMiddlePageSchema(SERVED);
    }

    @After
    public void tearDown() {
        Settings.HIDE_SEARCH_REWARDS.resetToDefault();
        Settings.HIDE_SEARCH_POPULAR_LIVE.resetToDefault();
        Settings.HIDE_SEARCH_SUGGESTIONS.resetToDefault();
        SettingsStatus.hideSearchSuggestionsEnabled = false;
        SearchPopularLive.resetForTests();
        SearchSuggestions.resetForTests();
    }

    /** With `Hide search rewards` on, each rewards switch the page names comes back off, in TikTok's type. */
    @Test
    public void thePagesRewardsSwitchesAreAnsweredOffWithTheSwitchOn() {
        Settings.HIDE_SEARCH_REWARDS.save(true);
        for (String key : ANSWERED_OFF) {
            assertEquals(key, Boolean.FALSE, SearchSuggestions.filterLynxParameter(key, Boolean.TRUE));
            assertEquals(key + " got another type back", 0, SearchSuggestions.filterLynxParameter(key, 1));
            assertEquals(key, 0L, SearchSuggestions.filterLynxParameter(key, 2L));
            assertEquals(key, "0", SearchSuggestions.filterLynxParameter(key, "1"));
            assertEquals(key + " left unset reads as on to a template", Boolean.FALSE,
                    SearchSuggestions.filterLynxParameter(key, null));
        }
        assertEquals("a rewards switch named only by the page was left on",
                0, SearchSuggestions.filterLynxParameter("coinPendantStyle", 1));
        assertEquals(new LinkedHashSet<>(Arrays.asList(
                        "search_incentive_task_transfer_popup", "search_coin_task_manual_search",
                        "search_incentive_task_opt", "search_incentive_task_middle_page_use_banner_opt",
                        "search_incentive_task_optimize_settings", "search_incentive_task_multiday",
                        "search_incentive_task_middle_page_banner_enable", "coinPendantStyle")),
                new LinkedHashSet<>(SearchSuggestions.rewardsNotedForTests()));
    }

    /** The search results' cards ask the same reader with their own addresses, so a search rewards switch is answered there too. */
    @Test
    public void aSearchRewardsSwitchThePageDoesNotNameIsAnsweredOffToo() {
        Settings.HIDE_SEARCH_REWARDS.save(true);
        assertEquals(Boolean.FALSE, SearchSuggestions.filterLynxParameter("search_coin_task_feed_bubble", Boolean.TRUE));
        assertEquals(0, SearchSuggestions.filterLynxParameter("ec_search_coin_task_count", 3));
        assertEquals(Boolean.FALSE, SearchSuggestions.filterLynxParameter("searchIncentiveCard", Boolean.TRUE));
    }

    /** A lighter coin task or a banner's close button stays as TikTok answered, so a card that still shows can be closed. */
    @Test
    public void switchesThatOnlyToneTheRewardsDownKeepTikToksAnswer() {
        Settings.HIDE_SEARCH_REWARDS.save(true);
        Object served = new Object();
        for (String key : TONED_DOWN) {
            assertSame(key, served, SearchSuggestions.filterLynxParameter(key, served));
            assertSame(key, Boolean.TRUE, SearchSuggestions.filterLynxParameter(key, Boolean.TRUE));
        }
        assertSame(served, SearchSuggestions.filterLynxParameter(
                "search_incentive_task_pendant_close_hide_opt_no_agree", served));
        assertTrue("the kept ones are logged once too",
                SearchSuggestions.rewardsNotedForTests().containsAll(Arrays.asList(TONED_DOWN)));
    }

    /** With the switch off, or the patch left out, every rewards switch keeps TikTok's answer. */
    @Test
    public void rewardsSwitchesKeepTikToksAnswersWithTheSwitchOff() {
        Object served = new Object();
        for (String key : ANSWERED_OFF) {
            assertSame(key, served, SearchSuggestions.filterLynxParameter(key, served));
        }
        assertSame(Boolean.TRUE, SearchSuggestions.filterLynxParameter("search_coin_task_feed_bubble", Boolean.TRUE));
        assertTrue(SearchSuggestions.rewardsNotedForTests().isEmpty());

        Settings.HIDE_SEARCH_REWARDS.save(true);
        SettingsStatus.hideSearchSuggestionsEnabled = false;
        for (String key : ANSWERED_OFF) {
            assertSame("an unpatched build answered " + key, served, SearchSuggestions.filterLynxParameter(key, served));
        }
    }

    /**
     * Only rewards switches: the page's other sections, its LIVE and suggestions switches, LIVE's
     * own coin tasks and a "point" switch that is about search events keep TikTok's answers.
     */
    @Test
    public void switchesThatAreNotSearchRewardsKeepTikToksAnswers() {
        Settings.HIDE_SEARCH_REWARDS.save(true);
        Object served = new Object();
        for (String key : new String[]{"tiktok_search", "search_history_counts", "show_activity_banner",
                "search_point_add_promotion_label_experiment", "has_transfer_tab_live", "show_suggest_search_words",
                "live_incentive_task_config", "ug_coin_incentive_task", "live_coin_task_operate", "has_coin_task",
                "bitcoin_search", "search_recoin", null}) {
            assertSame(String.valueOf(key), served, SearchSuggestions.filterLynxParameter(key, served));
        }
        assertTrue(SearchSuggestions.rewardsNotedForTests().isEmpty());
    }

    /** LIVE and suggestions keep their own switches beside the rewards one. */
    @Test
    public void theOtherSearchSwitchesStillAnswerTheirOwn() {
        Settings.HIDE_SEARCH_REWARDS.save(true);
        Settings.HIDE_SEARCH_POPULAR_LIVE.save(true);
        Settings.HIDE_SEARCH_SUGGESTIONS.save(true);
        assertEquals(Boolean.FALSE, SearchSuggestions.filterLynxParameter("has_transfer_tab_live", Boolean.TRUE));
        assertEquals(0, SearchSuggestions.filterLynxParameter("show_suggest_search_words", 1));
        assertEquals(Boolean.FALSE, SearchSuggestions.filterLynxParameter("search_incentive_task_opt", Boolean.TRUE));
        assertTrue(SearchSuggestions.isRewardsSwitch("search_incentive_task_opt"));
        assertFalse(SearchSuggestions.isRewardsSwitch("has_transfer_tab_live"));
    }
}
