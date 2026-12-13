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

/** Issue #610: the Popular LIVE list on the search page before you type. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SearchPopularLiveTest {
    private static final String SERVED = "aweme://lynxview/?channel=fe_tiktok_lynx_search_transfer"
            + "&bundle=template.js&group=fe_tiktok_lynx_search_transfer"
            + "&ab_params=show_most_visited_account,show_suggest_search_words,"
            + "intermediate_show_trending_billboard,is_lynx_request_suggest,show_popular_live,"
            + "intermediateLiveCard";

    @Before
    public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        BaseSettings.DEBUG.save(false);
        SettingsStatus.hideSearchSuggestionsEnabled = true;
        SearchPopularLive.resetForTests();
    }

    @After
    public void tearDown() {
        Settings.HIDE_SEARCH_POPULAR_LIVE.resetToDefault();
        Settings.HIDE_SEARCH_SUGGESTIONS.resetToDefault();
        SettingsStatus.hideSearchSuggestionsEnabled = false;
        SearchPopularLive.resetForTests();
    }

    /** The page's LIVE switches are answered off only while the switch is on and the patch is in. */
    @Test
    public void liveSwitchesThePageNamesAreAnsweredOffOnlyWhileHidden() {
        assertSame(SERVED, SearchPopularLive.noteMiddlePageSchema(SERVED));
        assertSame("hid a section with the switch off",
                Boolean.TRUE, SearchSuggestions.filterLynxParameter("show_popular_live", Boolean.TRUE));

        Settings.HIDE_SEARCH_POPULAR_LIVE.save(true);
        assertEquals(Boolean.FALSE, SearchSuggestions.filterLynxParameter("show_popular_live", Boolean.TRUE));
        assertEquals("an int switch got another type back",
                0, SearchSuggestions.filterLynxParameter("intermediateLiveCard", 1));
        assertEquals(Boolean.FALSE, SearchSuggestions.filterLynxParameter("show_popular_live", null));

        SettingsStatus.hideSearchSuggestionsEnabled = false;
        assertSame("an unpatched build answered for a hook it does not have",
                Boolean.TRUE, SearchSuggestions.filterLynxParameter("show_popular_live", Boolean.TRUE));
    }

    /**
     * Only LIVE switches the search page's own address names: the page's other sections, a LIVE
     * switch another Lynx page asks the same reader for, and suggestions keep TikTok's answers.
     */
    @Test
    public void otherSectionsAndOtherPagesKeepTikToksAnswers() {
        SearchPopularLive.noteMiddlePageSchema(SERVED);
        Settings.HIDE_SEARCH_POPULAR_LIVE.save(true);
        Object visited = new Object();
        assertSame(visited, SearchSuggestions.filterLynxParameter("show_most_visited_account", visited));
        assertSame(visited, SearchSuggestions.filterLynxParameter("intermediate_show_trending_billboard", visited));
        assertSame("a LIVE switch of another page was answered",
                visited, SearchSuggestions.filterLynxParameter("enable_ec_webcast_live_in_search", visited));
        assertSame("Popular LIVE took the suggestions with it",
                visited, SearchSuggestions.filterLynxParameter("show_suggest_search_words", visited));

        Settings.HIDE_SEARCH_SUGGESTIONS.save(true);
        assertEquals("suggestions lost their own switch",
                0, SearchSuggestions.filterLynxParameter("show_suggest_search_words", 1));
        assertEquals(Boolean.FALSE, SearchSuggestions.filterLynxParameter("show_popular_live", Boolean.TRUE));
    }

    /** A page whose address drops a LIVE switch stops having it answered, and an empty one falls back. */
    @Test
    public void thePageAddressTikTokReadsLastDecides() {
        Settings.HIDE_SEARCH_POPULAR_LIVE.save(true);
        SearchPopularLive.noteMiddlePageSchema(SERVED);
        assertEquals(Boolean.FALSE, SearchSuggestions.filterLynxParameter("show_popular_live", Boolean.TRUE));

        assertEquals("", SearchPopularLive.noteMiddlePageSchema(""));
        assertEquals(new LinkedHashSet<>(Arrays.asList("show_most_visited_account", "show_suggest_search_words",
                        "intermediate_show_trending_billboard", "is_lynx_request_suggest")),
                SearchPopularLive.pageSwitchesForTests());
        assertSame(Boolean.TRUE, SearchSuggestions.filterLynxParameter("show_popular_live", Boolean.TRUE));
        assertSame(null, SearchPopularLive.noteMiddlePageSchema(null));
    }

    @Test
    public void switchesAreReadFromAbParamsOnly() {
        assertEquals(new LinkedHashSet<>(Arrays.asList("a_live", "b")),
                SearchPopularLive.switchesOf("aweme://lynxview/?channel=x_live&ab_params=a_live%2Cb&bundle=t.js#c"));
        assertTrue(SearchPopularLive.switchesOf("aweme://lynxview/?channel=x").isEmpty());
        assertTrue(SearchPopularLive.switchesOf("no address").isEmpty());
    }

    @Test
    public void liveIsReadAsAWordNotAPieceOfOne() {
        for (String live : new String[]{"show_popular_live", "intermediateLiveCard", "live_rooms", "LIVE_LIST",
                "search_lives"}) {
            assertTrue(live, SearchPopularLive.namesLive(live));
        }
        for (String other : new String[]{"search_lynx_midpage_keeplive_update", "deliver_alive", "olive",
                "show_most_visited_account", "", null}) {
            assertFalse(String.valueOf(other), SearchPopularLive.namesLive(other));
        }
    }

    @Test
    public void defaultIsOffWithNoRestart() {
        assertEquals(Boolean.FALSE, Settings.HIDE_SEARCH_POPULAR_LIVE.defaultValue);
        assertFalse(Settings.HIDE_SEARCH_POPULAR_LIVE.rebootApp);
        assertEquals(Settings.HIDE_SEARCH_SUGGESTIONS.defaultValue, Settings.HIDE_SEARCH_POPULAR_LIVE.defaultValue);
    }
}
