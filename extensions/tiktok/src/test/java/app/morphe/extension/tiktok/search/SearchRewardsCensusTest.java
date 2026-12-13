package app.morphe.extension.tiktok.search;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.List;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.shared.settings.preference.LogBufferManager;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

/**
 * The export says what the search page built (#522): the points card shows on a Vietnam account
 * and never on ours, so the reporter's own export has to name it, by class, resource name and
 * template, without a word of what it says.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SearchRewardsCensusTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String PAGE = "SearchResultActivity";
    private static final String CARD_TEXT = "Type 12 searches to get 864 points";
    private static final String TEMPLATE = "aweme://lynxview/?channel=tiktok_search_incentive"
            + "&bundle=pages%2Fbanner%2Ftemplate.js&enter_from=%40dana&user_id=987654321"
            + "&surl=https%3A%2F%2Flf16-gecko-source.tiktokcdn.com%2Fobj%2Fbyte-gurd-source-sg%2Ftiktok"
            + "%2Ffe%2Fsearch_incentive%2Fpages%2Fbanner%2Ftemplate.js%3Fuser_id%3D987654321#top";

    /** TikTok's Lynx view, which answers with the template it loads. */
    public static final class LynxView extends FrameLayout {
        String templateUrl;

        public LynxView(Context context) {
            super(context);
        }

        public String getTemplateUrl() {
            return templateUrl;
        }
    }

    /** A card under one of TikTok's renamed classes. */
    public static final class Card extends FrameLayout {
        public Card(Context context) {
            super(context);
        }
    }

    /** One of TikTok's search windows, by its package. */
    public static final class SearchActivity extends Activity {
    }

    @Before public void setUp() {
        SearchRewardsCensus.resetForTests();
        PausedProcess.set(false);
        ReflectionHelpers.setStaticField(SettingsStatus.class, "hideSearchSuggestionsEnabled", true);
        Settings.HIDE_SEARCH_REWARDS.save(true);
        BaseSettings.DEBUG.save(true);
    }

    @After public void tearDown() {
        Settings.HIDE_SEARCH_REWARDS.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        ReflectionHelpers.setStaticField(SettingsStatus.class, "hideSearchSuggestionsEnabled", false);
        SearchRewardsCensus.resetForTests();
    }

    @Test public void eachViewIsRecordedOnceByClassNameAndTemplateWithNoTextOrAddress() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout page = page(activity);
        activity.setContentView(page);
        shadowOf(Looper.getMainLooper()).idle();

        SearchRewardsCensus.walk(PAGE, page);
        SearchRewardsCensus.walk(PAGE, page);

        String card = PAGE + ": " + Card.class.getName() + " #summary, shown, seen in 2 walks";
        String lynx = PAGE + ": " + LynxView.class.getName() + " template lynxview"
                + " channel tiktok_search_incentive bundle pages/banner/template.js"
                + " surl obj/byte-gurd-source-sg/tiktok/fe/search_incentive/pages/banner/template.js"
                + ", shown, seen in 2 walks";
        // This test's own classes carry "Rewards" in their names, so the card and the Lynx view
        // are listed first, ahead of the page that was walked before them.
        List<String> lines = SearchRewardsCensus.sectionForTests().lines();
        assertEquals(List.of(
                "Each view once: class, resource name, template; never its text. Reward-like names first.",
                card,
                lynx,
                PAGE + ": android.widget.FrameLayout, shown, seen in 2 walks",
                PAGE + ": android.widget.TextView #text1, hidden, seen in 2 walks"), lines);
        for (String line : lines) {
            for (String secret : new String[]{"864", "searches", "Dana", "dana", "987654321", "user_id",
                    "tiktokcdn", "lf16", "#top", "://"}) {
                assertFalse(line, line.contains(secret));
            }
        }

        LogBufferManager.appendEvent(DiagnosticCategory.FEED_AND_NAVIGATION, "Test", "INFO", "something worth reporting");
        String report = LogBufferManager.buildExportText();
        assertTrue(report, report.contains("\n[" + SearchRewardsCensus.TITLE + "]\n"
                + "Each view once: class, resource name, template; never its text. Reward-like names first.\n"
                + card + "\n" + lynx + "\n"));
        assertFalse(report, report.contains(CARD_TEXT));
    }

    @Test public void nothingIsRecordedUnlessHideSearchRewardsAndLogDiagnosticsAreBothOn() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout page = page(activity);

        BaseSettings.DEBUG.save(false);
        SearchRewardsCensus.walk(PAGE, page);
        SearchRewardsCensus.rewardsModuleAsked(true);
        assertEquals(List.of(), SearchRewardsCensus.sectionForTests().lines());

        BaseSettings.DEBUG.save(true);
        Settings.HIDE_SEARCH_REWARDS.save(false);
        SearchRewardsCensus.walk(PAGE, page);
        SearchRewardsCensus.rewardsModuleAsked(true);
        assertEquals(List.of(), SearchRewardsCensus.sectionForTests().lines());
    }

    @Test public void theRewardsModuleAnswerIsCountedWhenAGetterAsks() {
        assertFalse(SearchSuggestions.filterRewardsLoaded(true));
        assertFalse(SearchSuggestions.filterRewardsLoaded(false));
        assertEquals(List.of("Rewards module asked for 2 times, loaded 1 of them, answered not loaded each time"),
                SearchRewardsCensus.sectionForTests().lines());
    }

    @Test public void shopSearchsCoinPendantGoesOnlyWithTheSwitchOnAndStaysRemovedInTheReport() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout pendant = new FrameLayout(activity);

        Settings.HIDE_SEARCH_REWARDS.save(false);
        SearchRewardsCensus.hideShopSearchCoin(pendant);
        assertEquals(View.VISIBLE, pendant.getVisibility());

        Settings.HIDE_SEARCH_REWARDS.save(true);
        BaseSettings.DEBUG.save(false);
        SearchRewardsCensus.hideShopSearchCoin(pendant);
        assertEquals(View.GONE, pendant.getVisibility());
        assertEquals(List.of(), SearchRewardsCensus.sectionForTests().lines());

        BaseSettings.DEBUG.save(true);
        pendant.setVisibility(View.VISIBLE);
        SearchRewardsCensus.hideShopSearchCoin(pendant);
        assertEquals(View.GONE, pendant.getVisibility());
        SearchRewardsCensus.walk("Shop search", pendant);
        assertEquals(List.of(
                "Shop search coin pendant removed 1 time",
                "Each view once: class, resource name, template; never its text. Reward-like names first.",
                "Shop search: android.widget.FrameLayout, removed by Hide search rewards, seen in 2 walks"),
                SearchRewardsCensus.sectionForTests().lines());
    }

    @Test public void aSearchWindowIsWalkedOnceItSettlesAndOtherWindowsAreNot() {
        ActivityController<Activity> main = Robolectric.buildActivity(Activity.class).create();
        SearchRewardsCensus.install(main.get());
        main.start().resume().visible();

        ActivityController<SearchActivity> search = Robolectric.buildActivity(SearchActivity.class).create();
        Card card = new Card(search.get());
        card.setId(android.R.id.summary);
        search.get().setContentView(card);
        search.start().resume().visible();
        shadowOf(Looper.getMainLooper()).idleFor(SearchRewardsCensus.SETTLE_MS + 50, TimeUnit.MILLISECONDS);

        List<String> lines = SearchRewardsCensus.sectionForTests().lines();
        assertTrue(lines.toString(), lines.stream().anyMatch(line ->
                line.startsWith("SearchActivity: " + Card.class.getName() + " #summary, shown")));
        assertFalse(lines.toString(), lines.stream().anyMatch(line -> line.startsWith("Activity: ")));
        search.pause().stop().destroy();
        main.pause().stop().destroy();
    }

    /** TikTok's search page, which since 48.0.4 is a fragment inside the main window. */
    public static final class SearchResultFragmentNew {
    }

    @Test public void theSearchPageInsideTheMainWindowIsWalkedWithWhatLooksLikeARewardAroundIt() {
        Activity main = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout window = new FrameLayout(main);
        FrameLayout feed = new FrameLayout(main);
        TextView caption = new TextView(main);
        caption.setId(android.R.id.text2);
        feed.addView(caption);
        Card pendant = new Card(main);
        pendant.setId(android.R.id.icon);
        Card hiddenPendant = new Card(main);
        hiddenPendant.setId(android.R.id.empty);
        hiddenPendant.setVisibility(View.GONE);
        FrameLayout page = page(main);
        // Handed over from the page's onViewCreated, before it is attached.
        SearchRewardsCensus.watchSearchPage(new SearchResultFragmentNew(), page);
        window.addView(feed);
        window.addView(pendant);
        window.addView(hiddenPendant);
        window.addView(page);
        main.setContentView(window);
        settle();

        String card = "SearchResultFragmentNew: " + Card.class.getName() + " #summary, shown";
        String floating = "SearchResultFragmentNew window: " + Card.class.getName() + " #icon, shown";
        List<String> lines = SearchRewardsCensus.sectionForTests().lines();
        assertTrue(lines.toString(), walks(card) > 0);
        assertTrue(lines.toString(), walks("SearchResultFragmentNew: android.widget.TextView #text1, hidden") > 0);
        assertTrue("a pendant floating over the page " + lines, walks(floating) > 0);
        for (String line : lines) {
            assertFalse("the feed under the page: " + line, line.contains("#text2"));
            assertFalse("a hidden pendant outside the page: " + line, line.contains("#empty"));
            assertFalse("the window around the page: " + line, line.startsWith("SearchResultFragmentNew window: android."));
            assertFalse("the main window isn't a search window: " + line, line.startsWith("Activity: "));
        }

        // Leaving the page walks it one last time, and its window's layouts no longer reach it.
        int before = walks(card);
        window.removeView(page);
        assertEquals(before + 1, walks(card));
        window.requestLayout();
        settle();
        assertEquals(before + 1, walks(card));

        // A page inside one of the search windows is left to that window's own walk.
        SearchActivity search = Robolectric.buildActivity(SearchActivity.class).setup().get();
        FrameLayout inside = page(search);
        SearchRewardsCensus.watchSearchPage(new SearchResultFragmentNew(), inside);
        search.setContentView(inside);
        settle();
        assertEquals(before + 1, walks(card));
    }

    private static void settle() {
        shadowOf(Looper.getMainLooper()).idleFor(SearchRewardsCensus.SETTLE_MS + 50, TimeUnit.MILLISECONDS);
    }

    /** How many walks saw the view a census line starts with, 0 when none did. */
    private static int walks(String start) {
        for (String line : SearchRewardsCensus.sectionForTests().lines()) {
            if (line.equals(start)) return 1;
            if (line.startsWith(start + ", seen in ")) {
                return Integer.parseInt(line.substring(start.length() + ", seen in ".length()).split(" ")[0]);
            }
        }
        return 0;
    }

    private static FrameLayout page(Activity activity) {
        FrameLayout page = new FrameLayout(activity);
        Card card = new Card(activity);
        card.setId(android.R.id.summary);
        TextView text = new TextView(activity);
        text.setText(CARD_TEXT);
        text.setContentDescription("Dana's points");
        card.addView(text);
        LynxView lynx = new LynxView(activity);
        lynx.templateUrl = TEMPLATE;
        TextView hidden = new TextView(activity);
        hidden.setId(android.R.id.text1);
        hidden.setVisibility(View.GONE);
        page.addView(card);
        page.addView(lynx);
        page.addView(hidden);
        return page;
    }
}
