package app.morphe.extension.tiktok.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.blockauthor.FeedVisibility;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.concurrent.atomic.AtomicInteger;

/** Search in the bottom bar: a sixth tab after Profile opens TikTok's search, and TikTok's tabs stay put (#558). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SearchBottomTabTest {
    private static final int HOME_ID = 0x7f0a4b89;

    private ActivityController<Activity> owner;
    private Activity activity;
    private LinearLayout bar;
    private SearchInsteadOfHomeTest.FakeTab home;
    private SearchInsteadOfHomeTest.FakeTab inbox;
    private SearchInsteadOfHomeTest.FakeTab profile;
    private final AtomicInteger homeTaps = new AtomicInteger();

    @Before public void setUp() {
        HomeTabSettingsShortcut.resetForTests();
        ReflectionHelpers.setStaticField(SettingsStatus.class, "feedNavigationEnabled", true);
        owner = Robolectric.buildActivity(Activity.class).setup().visible();
        activity = owner.get();
        Utils.setContext(activity);
        PausedProcess.set(false);
        FrameLayout content = new FrameLayout(activity);
        // TikTok's bar on 48.1.3: a horizontal LinearLayout, each tab 0 wide with a weight of 1.
        bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        content.addView(bar, new FrameLayout.LayoutParams(-1, 138, Gravity.BOTTOM));
        activity.setContentView(content);
        fillBar();
        FeedVisibility.resolveForTests(activity.getPackageName(), "48.1.3:osc", HOME_ID);
        Settings.SEARCH_BOTTOM_TAB.save(true);
    }

    /** What TikTok does each time it builds the bar: clear it, then one cell per tab. */
    private void fillBar() {
        bar.removeAllViews();
        home = tab("Home");
        home.setId(HOME_ID);
        home.setOnClickListener(view -> homeTaps.incrementAndGet());
        inbox = tab("Inbox");
        profile = tab("Profile");
        idle();
    }

    private SearchInsteadOfHomeTest.FakeTab tab(String name) {
        SearchInsteadOfHomeTest.FakeTab tab = new SearchInsteadOfHomeTest.FakeTab(activity);
        tab.title.setText(name);
        bar.addView(tab, new LinearLayout.LayoutParams(0, -1, 1f));
        return tab;
    }

    @After public void tearDown() {
        PausedProcess.set(false);
        HomeTabSettingsShortcut.resetForTests();
        FeedVisibility.resolveForTests(activity.getPackageName(), "48.1.3:osc", 0);
        ReflectionHelpers.setStaticField(SettingsStatus.class, "feedNavigationEnabled", false);
        Settings.SEARCH_BOTTOM_TAB.resetToDefault();
        Settings.SEARCH_INSTEAD_OF_HOME.resetToDefault();
        owner.pause().stop().destroy();
    }

    @Test public void theSearchTabComesAfterProfileAndOpensTikToksSearch() {
        installAndResume();

        View search = assertTabsThenSearch();
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) search.getLayoutParams();
        assertEquals("the tab doesn't take an even share of the bar", 1f, params.weight, 0f);
        assertEquals(0, params.width);
        assertTrue("the tab was never laid out", search.getWidth() > 0);
        assertEquals("the tabs don't share the bar evenly", home.getWidth(), search.getWidth(), 1);
        assertEquals("Search", String.valueOf(search.getContentDescription()));

        assertTrue(search.performClick());
        Intent opened = Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedActivity();
        assertNotNull("a tap opened nothing", opened);
        assertEquals(Intent.ACTION_VIEW, opened.getAction());
        Uri page = opened.getData();
        assertNotNull(page);
        assertEquals("snssdk1233", page.getScheme());
        assertEquals("search", page.getHost());
        assertEquals("search opened outside TikTok", activity.getPackageName(), opened.getPackage());
        assertEquals("the tap reached Home", 0, homeTaps.get());
    }

    @Test public void aBarTikTokRebuiltGetsTheTabBackAtTheEnd() {
        installAndResume();
        View first = assertTabsThenSearch();

        fillBar();
        layoutPass();
        assertSame("a second Search tab was built", first, assertTabsThenSearch());

        // A tab TikTok adds after the Search tab pushes it back to the end, once.
        SearchInsteadOfHomeTest.FakeTab late = tab("Shop");
        layoutPass();
        layoutPass();
        assertEquals(5, bar.getChildCount());
        assertSame(late, bar.getChildAt(3));
        assertSame(first, bar.getChildAt(4));
    }

    @Test public void offPausedOrWithSearchInsteadOfHomeTheBarIsTikToksOwn() {
        installAndResume();
        assertTabsThenSearch();

        Settings.SEARCH_BOTTOM_TAB.save(false);
        layoutPass();
        assertOnlyTikToksTabs();

        Settings.SEARCH_BOTTOM_TAB.save(true);
        layoutPass();
        assertTabsThenSearch();

        PausedProcess.set(true);
        layoutPass();
        assertOnlyTikToksTabs();
        PausedProcess.set(false);

        Settings.SEARCH_INSTEAD_OF_HOME.save(true);
        layoutPass();
        assertOnlyTikToksTabs();
    }

    /**
     * The switch is flipped in Hushfeed's settings, a window of its own over TikTok's. Coming back
     * resumes the main window, and that alone adds or takes away the tab, with no restart and
     * without waiting for TikTok to lay the bar out again.
     */
    @Test public void theSwitchTakesEffectWhenTikTokComesBackWithoutARestart() {
        installAndResume();
        assertTabsThenSearch();

        owner.pause();
        Settings.SEARCH_BOTTOM_TAB.save(false);
        owner.resume();
        assertOnlyTikToksTabs();

        owner.pause();
        Settings.SEARCH_BOTTOM_TAB.save(true);
        owner.resume();
        assertTabsThenSearch();
    }

    @Test public void theTabLooksLikeTikToksUnselectedTabs() {
        home.setSelected(true);
        home.title.setTextColor(0xFFFFFFFF);
        inbox.title.setTextColor(0xFF8A8A8A);
        profile.title.setTextColor(0xFF8A8A8A);
        installAndResume();
        SearchBottomTab.Cell search = (SearchBottomTab.Cell) assertTabsThenSearch();

        preDraw();
        assertEquals("Search", search.name.getText().toString());
        assertEquals("the name took the selected tab's colour", 0xFF8A8A8A, search.name.getCurrentTextColor());
        assertEquals("the magnifier isn't the name's colour", 0xFF8A8A8A, search.glyph.getColor());
        assertEquals(profile.title.getTextSize(), search.name.getTextSize(), 0f);

        // Hide the bottom tab names takes TikTok's names away: the Search tab's goes too.
        inbox.title.setVisibility(View.GONE);
        profile.title.setVisibility(View.GONE);
        preDraw();
        assertEquals(View.GONE, search.name.getVisibility());
    }

    private View assertTabsThenSearch() {
        assertEquals("the bar isn't TikTok's three tabs and Search", 4, bar.getChildCount());
        assertSame(home, bar.getChildAt(0));
        assertSame(inbox, bar.getChildAt(1));
        assertSame(profile, bar.getChildAt(2));
        View search = bar.getChildAt(3);
        assertSame(SearchBottomTab.cellForTests(), search);
        return search;
    }

    private void assertOnlyTikToksTabs() {
        assertEquals(3, bar.getChildCount());
        assertSame(home, bar.getChildAt(0));
        assertSame(inbox, bar.getChildAt(1));
        assertSame(profile, bar.getChildAt(2));
    }

    @Test public void aBarOfAnotherShapeIsLeftAlone() {
        assertNull(SearchBottomTab.bar(null));
        FrameLayout other = new FrameLayout(activity);
        View tab = new View(activity);
        other.addView(tab);
        assertNull("a bar that isn't a LinearLayout took a tab", SearchBottomTab.bar(tab));
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        View cell = new View(activity);
        column.addView(cell);
        assertNull("a vertical layout took a tab", SearchBottomTab.bar(cell));
    }

    private void installAndResume() {
        HomeTabSettingsShortcut.install(activity);
        owner.pause().resume();
        idle();
    }

    private void layoutPass() {
        activity.getWindow().getDecorView().getViewTreeObserver().dispatchOnGlobalLayout();
        idle();
    }

    private void preDraw() {
        activity.getWindow().getDecorView().getViewTreeObserver().dispatchOnPreDraw();
    }

    private static void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }
}
