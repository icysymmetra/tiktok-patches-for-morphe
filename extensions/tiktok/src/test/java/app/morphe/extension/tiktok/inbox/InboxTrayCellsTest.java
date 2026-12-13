/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.inbox;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.preference.Preference;
import android.preference.PreferenceActivity;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.view.View;
import android.widget.LinearLayout;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.SignedInUser;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.categories.InboxPreferenceCategory;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

/**
 * #449: the LIVE circles TikTok mixes into the Inbox's stories tray from accounts the viewer
 * doesn't follow, and the Widget circle at the tray's end. The patched binds hand each cell over
 * first; a hidden cell gives up all its room, and the next bind of the same view decides again.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class InboxTrayCellsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final int CELL_WIDTH = 100;
    private static final int CELL_HEIGHT = 120;
    private static final int MARGIN = 8;

    /** TikTok's PowerCell is a RecyclerView ViewHolder, read through the same field name. */
    public static final class Cell {
        public final View itemView;

        Cell(View itemView) {
            this.itemView = itemView;
        }
    }

    /**
     * TikTok's LIVE item: the answer is declared on the shared base the single and the stacked
     * items extend, and the tray binds the subclass.
     */
    public static class LiveItemBase {
        private final boolean unfollow;

        LiveItemBase(boolean unfollow) {
            this.unfollow = unfollow;
        }

        public boolean isUnfollow() {
            return unfollow;
        }
    }

    public static final class LiveItem extends LiveItemBase {
        LiveItem(boolean unfollow) {
            super(unfollow);
        }
    }

    /** TikTok's story item, which answers for itself the way its LIVE items do. */
    public static final class StoryItem {
        private final boolean me;
        private final boolean unfollow;
        private final Object user;
        private final String uid;

        StoryItem(boolean me, boolean unfollow, Object user) {
            this(me, unfollow, user, null);
        }

        StoryItem(boolean me, boolean unfollow, Object user, String uid) {
            this.me = me;
            this.unfollow = unfollow;
            this.user = user;
            this.uid = uid;
        }

        public boolean isMe() {
            return me;
        }

        public boolean isUnfollow() {
            return unfollow;
        }

        public Object getUser() {
            return user;
        }

        public String getUid() {
            return uid;
        }
    }

    /** The Following feed's tray item: it says whose it is only by uid, with no isMe(). */
    public static final class FollowingStoryItem {
        private final String uid;
        private final boolean unfollow;

        FollowingStoryItem(String uid, boolean unfollow) {
            this.uid = uid;
            this.unfollow = unfollow;
        }

        public String getUid() {
            return uid;
        }

        public boolean isUnfollow() {
            return unfollow;
        }

        public Object getUser() {
            return new Object();
        }
    }

    /** A story page in the full-screen viewer, read the way TikTok's Aweme is: its author's uid. */
    public static final class Page {
        private final Author author;

        Page(String uid) {
            author = new Author(uid);
        }

        public Author getAuthor() {
            return author;
        }

        @Override public String toString() {
            return author.uid;
        }
    }

    public static final class Author {
        private final String uid;

        Author(String uid) {
            this.uid = uid;
        }

        public String getUid() {
            return uid;
        }
    }

    /** The story viewer's model, which holds the tray's items as TikTok's list view model does. */
    public static final class StoryListModel {
        private final List<Object> items;

        StoryListModel(Object... items) {
            this.items = java.util.Arrays.asList(items);
        }

        public List<Object> listGetAll() {
            return items;
        }
    }

    private static StoryItem story(boolean unfollow) {
        return new StoryItem(false, unfollow, new Object());
    }

    private static StoryItem story(String uid, boolean unfollow) {
        return new StoryItem(false, unfollow, new Object(), uid);
    }

    public static final class TestActivity extends PreferenceActivity {
        @Override public void onCreate(android.os.Bundle state) {
            setTheme(android.R.style.Theme_Material_NoActionBar);
            super.onCreate(state);
        }
    }

    private ActivityController<Activity> owner;
    private LinearLayout tray;

    @Before public void setUp() {
        owner = Robolectric.buildActivity(Activity.class).setup().visible();
        Activity activity = owner.get();
        tray = new LinearLayout(activity);
        tray.setOrientation(LinearLayout.HORIZONTAL);
        for (int index = 0; index < 3; index++) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(CELL_WIDTH, CELL_HEIGHT);
            params.setMarginStart(MARGIN);
            params.setMarginEnd(MARGIN);
            tray.addView(new View(activity), params);
        }
        activity.setContentView(tray);
    }

    @After public void tearDown() {
        HookStatus.clear();
        InboxFilter.resetStoryAccountsForTests();
        SignedInUser.idForTests = null;
        Settings.HIDE_INBOX_SUGGESTED_LIVES.resetToDefault();
        Settings.HIDE_INBOX_SUGGESTED_STORIES.resetToDefault();
        Settings.HIDE_INBOX_WIDGET_GUIDE.resetToDefault();
        Settings.HIDE_INBOX_THOUGHTS.resetToDefault();
        owner.close();
    }

    @Test public void bothSwitchesStartOff() {
        assertFalse(Settings.HIDE_INBOX_SUGGESTED_LIVES.defaultValue);
        assertFalse(Settings.HIDE_INBOX_WIDGET_GUIDE.defaultValue);
        View live = tray.getChildAt(0);
        InboxFilter.onLiveCellBound(new Cell(live), new LiveItem(true));
        View widget = tray.getChildAt(2);
        InboxFilter.onWidgetGuideBound(new Cell(widget));
        layOut();
        assertEquals(View.VISIBLE, live.getVisibility());
        assertEquals(CELL_WIDTH, live.getWidth());
        assertEquals(View.VISIBLE, widget.getVisibility());
        assertEquals(CELL_WIDTH, widget.getWidth());
    }

    @Test public void aLiveFromAnAccountYouDontFollowGivesUpItsPlace() {
        Settings.HIDE_INBOX_SUGGESTED_LIVES.save(true);
        View live = tray.getChildAt(0);
        InboxFilter.onLiveCellBound(new Cell(live), new LiveItem(true));
        layOut();
        assertCollapsed(live);
        assertEquals("a gap was left where the LIVE was", MARGIN, tray.getChildAt(1).getLeft());
        assertTrue(String.join(" ", HookStatus.report()).contains("suggested LIVEs"));
    }

    @Test public void aLiveFromAnAccountYouFollowStays() {
        Settings.HIDE_INBOX_SUGGESTED_LIVES.save(true);
        View live = tray.getChildAt(0);
        InboxFilter.onLiveCellBound(new Cell(live), new LiveItem(false));
        layOut();
        assertEquals(View.VISIBLE, live.getVisibility());
        assertEquals(CELL_WIDTH, live.getWidth());
        assertEquals(MARGIN + CELL_WIDTH + MARGIN + MARGIN, tray.getChildAt(1).getLeft());
    }

    @Test public void aRecycledCellThatNowShowsAFollowedLiveGetsItsSizeBack() {
        Settings.HIDE_INBOX_SUGGESTED_LIVES.save(true);
        View live = tray.getChildAt(0);
        Cell cell = new Cell(live);
        InboxFilter.onLiveCellBound(cell, new LiveItem(true));
        InboxFilter.onLiveCellBound(cell, new LiveItem(false));
        layOut();
        assertRestored(live);
    }

    @Test public void anItemWithoutTikToksAnswerIsLeftShowing() {
        Settings.HIDE_INBOX_SUGGESTED_LIVES.save(true);
        View live = tray.getChildAt(0);
        InboxFilter.onLiveCellBound(new Cell(live), new Object());
        InboxFilter.onLiveCellBound(new Cell(live), null);
        InboxFilter.onLiveCellBound(new Object(), new LiveItem(true));
        InboxFilter.onLiveCellBound(null, new LiveItem(true));
        layOut();
        assertEquals(View.VISIBLE, live.getVisibility());
        assertEquals(CELL_WIDTH, live.getWidth());
    }

    @Test public void aRecommendedStoryStaysUntilTheSwitchIsOn() {
        assertFalse(Settings.HIDE_INBOX_SUGGESTED_STORIES.defaultValue);
        View circle = tray.getChildAt(0);
        InboxFilter.onStoryCellBound(new Cell(circle), story(true));
        layOut();
        assertEquals(View.VISIBLE, circle.getVisibility());
        assertEquals(CELL_WIDTH, circle.getWidth());
    }

    @Test public void aStoryFromAnAccountYouDontFollowGivesUpItsPlace() {
        Settings.HIDE_INBOX_SUGGESTED_STORIES.save(true);
        View circle = tray.getChildAt(0);
        InboxFilter.onStoryCellBound(new Cell(circle), story(true));
        layOut();
        assertCollapsed(circle);
        assertEquals("a gap was left where the story was", MARGIN, tray.getChildAt(1).getLeft());
        assertTrue(String.join(" ", HookStatus.report()).contains("suggested stories"));
    }

    @Test public void storiesFromAccountsYouFollowStay() {
        Settings.HIDE_INBOX_SUGGESTED_STORIES.save(true);
        View circle = tray.getChildAt(0);
        InboxFilter.onStoryCellBound(new Cell(circle), story(false));
        layOut();
        assertEquals(View.VISIBLE, circle.getVisibility());
        assertEquals(CELL_WIDTH, circle.getWidth());
    }

    /** TikTok's isUnfollow() says true for both of these, and neither is a recommendation. */
    @Test public void yourOwnCircleAndAnItemWithNoAccountStay() {
        Settings.HIDE_INBOX_SUGGESTED_STORIES.save(true);
        View own = tray.getChildAt(0);
        InboxFilter.onStoryCellBound(new Cell(own), new StoryItem(true, true, new Object()));
        View noAccount = tray.getChildAt(1);
        InboxFilter.onStoryCellBound(new Cell(noAccount), new StoryItem(false, true, null));
        View unknown = tray.getChildAt(2);
        InboxFilter.onStoryCellBound(new Cell(unknown), new LiveItem(true));
        InboxFilter.onStoryCellBound(new Cell(unknown), null);
        layOut();
        assertEquals(CELL_WIDTH, own.getWidth());
        assertEquals(CELL_WIDTH, noAccount.getWidth());
        assertEquals(CELL_WIDTH, unknown.getWidth());
    }

    @Test public void aRecycledStoryCellGetsItsSizeBack() {
        Settings.HIDE_INBOX_SUGGESTED_STORIES.save(true);
        View circle = tray.getChildAt(0);
        Cell cell = new Cell(circle);
        InboxFilter.onStoryCellBound(cell, story(true));
        InboxFilter.onStoryCellBound(cell, story(false));
        layOut();
        assertRestored(circle);
    }

    /**
     * #449: the tray over the Following feed binds an item with no isMe(), so whose it is comes
     * from its uid against the signed-in account's. Your own circle stays, and so does every
     * circle while the account can't be read.
     */
    @Test public void theFollowingFeedsTrayLosesStoriesFromAccountsYouDontFollow() {
        Settings.HIDE_INBOX_SUGGESTED_STORIES.save(true);
        SignedInUser.idForTests = "100";
        View suggested = tray.getChildAt(0);
        InboxFilter.onStoryCellBound(new Cell(suggested), new FollowingStoryItem("200", true));
        View followed = tray.getChildAt(1);
        InboxFilter.onStoryCellBound(new Cell(followed), new FollowingStoryItem("300", false));
        View own = tray.getChildAt(2);
        InboxFilter.onStoryCellBound(new Cell(own), new FollowingStoryItem("100", true));
        layOut();
        assertCollapsed(suggested);
        assertEquals(CELL_WIDTH, followed.getWidth());
        assertEquals("your own circle stays", CELL_WIDTH, own.getWidth());

        SignedInUser.idForTests = "";
        InboxFilter.onStoryCellBound(new Cell(suggested), new FollowingStoryItem("200", true));
        layOut();
        assertRestored(suggested);
    }

    /**
     * #449: tapping a circle opens the full-screen viewer, whose pages TikTok maps from the tray's
     * items one by one. A story from an account you don't follow is dropped there too, so swiping
     * never reaches it, and only while the switch is on.
     */
    @Test public void aStoryFromAnAccountYouDontFollowIsNoViewerPage() {
        StoryItem suggested = story("200", true);
        assertFalse("off by default", InboxFilter.dropStoryPage(suggested));
        Settings.HIDE_INBOX_SUGGESTED_STORIES.save(true);
        assertTrue(InboxFilter.dropStoryPage(suggested));
        assertFalse(InboxFilter.dropStoryPage(story("300", false)));
        assertFalse("your own", InboxFilter.dropStoryPage(new StoryItem(true, true, new Object(), "100")));
        assertFalse("no account", InboxFilter.dropStoryPage(new StoryItem(false, true, null, "400")));
        assertFalse(InboxFilter.dropStoryPage(null));
        assertFalse("a highlight or anything else", InboxFilter.dropStoryPage(new Object()));
        SignedInUser.idForTests = "100";
        assertTrue(InboxFilter.dropStoryPage(new FollowingStoryItem("200", true)));
        assertFalse(InboxFilter.dropStoryPage(new FollowingStoryItem("100", true)));
        assertTrue(String.join(" ", HookStatus.report()).contains("suggested stories"));
    }

    /**
     * #449: behind one of TikTok's experiments the Inbox viewer reads its stories straight from
     * the tray's data. Every item the tray holds is asked as the list is read, the ones never
     * bound on screen too, and the list that comes back loses their stories.
     */
    @Test public void theViewersWholeListLosesTheStoriesOfAccountsYouDontFollow() {
        Settings.HIDE_INBOX_SUGGESTED_STORIES.save(true);
        StoryListModel model = new StoryListModel(story("200", true), story("300", false), new Object());
        List<Page> pages = java.util.Arrays.asList(new Page("300"), new Page("200"), new Page("500"));
        InboxFilter.onStoryListRead(model);
        assertEquals("[300, 500]", String.valueOf(InboxFilter.storyPages(pages)));

        List<Page> kept = java.util.Arrays.asList(new Page("300"), new Page("500"));
        assertTrue("nothing to drop hands the same list back", kept == InboxFilter.storyPages(kept));
        assertTrue(InboxFilter.storyPages(java.util.Collections.emptyList()).isEmpty());
        assertNull(InboxFilter.storyPages(null));

        Settings.HIDE_INBOX_SUGGESTED_STORIES.save(false);
        assertTrue("off leaves the list alone", pages == InboxFilter.storyPages(pages));

        // Following the account later takes it off the list of ones to drop.
        Settings.HIDE_INBOX_SUGGESTED_STORIES.save(true);
        InboxFilter.onStoryListRead(new StoryListModel(story("200", false)));
        assertTrue(pages == InboxFilter.storyPages(pages));
    }

    /** A circle bound in the tray counts for the viewer too, as soon as it's bound. */
    @Test public void aBoundCircleCountsForTheViewersList() {
        Settings.HIDE_INBOX_SUGGESTED_STORIES.save(true);
        InboxFilter.onStoryCellBound(new Cell(tray.getChildAt(0)), story("200", true));
        assertEquals("[300]", String.valueOf(InboxFilter.storyPages(
                java.util.Arrays.asList(new Page("200"), new Page("300")))));
    }

    @Test public void theStoriesRowShowsOnlyWhereTheBindWasHooked() {
        boolean inbox = SettingsStatus.inboxFilterEnabled;
        boolean stories = SettingsStatus.inboxSuggestedStoriesEnabled;
        String title = "Hide stories from accounts you don't follow";
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            SettingsStatus.inboxFilterEnabled = true;
            SettingsStatus.inboxSuggestedStoriesEnabled = false;
            PreferenceScreen without = activity.getPreferenceManager().createPreferenceScreen(activity);
            new InboxPreferenceCategory(activity, without);
            assertNull(byTitle(without, title));

            SettingsStatus.inboxSuggestedStoriesEnabled = true;
            PreferenceScreen with = activity.getPreferenceManager().createPreferenceScreen(activity);
            new InboxPreferenceCategory(activity, with);
            Preference row = byTitle(with, title);
            assertNotNull(row);
            assertEquals(Settings.HIDE_INBOX_SUGGESTED_STORIES.key, row.getKey());
        } finally {
            SettingsStatus.inboxFilterEnabled = inbox;
            SettingsStatus.inboxSuggestedStoriesEnabled = stories;
        }
    }

    @Test public void theWidgetCircleGoesAndComesBack() {
        Settings.HIDE_INBOX_WIDGET_GUIDE.save(true);
        View widget = tray.getChildAt(2);
        Cell cell = new Cell(widget);
        InboxFilter.onWidgetGuideBound(cell);
        layOut();
        assertCollapsed(widget);
        assertTrue(String.join(" ", HookStatus.report()).contains("widget circle"));

        Settings.HIDE_INBOX_WIDGET_GUIDE.save(false);
        InboxFilter.onWidgetGuideBound(cell);
        layOut();
        assertRestored(widget);
    }

    @Test public void aThoughtsCircleStaysUntilTheSwitchIsOn() {
        assertFalse(Settings.HIDE_INBOX_THOUGHTS.defaultValue);
        View thought = tray.getChildAt(1);
        InboxFilter.onThoughtCellBound(new Cell(thought));
        layOut();
        assertEquals(View.VISIBLE, thought.getVisibility());
        assertEquals(CELL_WIDTH, thought.getWidth());
        assertTrue(String.join(" ", HookStatus.report()).contains("inbox thoughts: 1 found, 0 missing"));
    }

    @Test public void aThoughtsCircleGivesUpItsPlaceAndComesBack() {
        Settings.HIDE_INBOX_THOUGHTS.save(true);
        View thought = tray.getChildAt(1);
        Cell cell = new Cell(thought);
        InboxFilter.onThoughtCellBound(cell);
        layOut();
        assertCollapsed(thought);
        assertRestored(tray.getChildAt(0));
        assertRestored(tray.getChildAt(2));

        Settings.HIDE_INBOX_THOUGHTS.save(false);
        InboxFilter.onThoughtCellBound(cell);
        layOut();
        assertRestored(thought);
    }

    @Test public void aThoughtsCellWithNoViewIsLeftAndCounted() {
        Settings.HIDE_INBOX_THOUGHTS.save(true);
        InboxFilter.onThoughtCellBound(new Object());
        assertEquals(1, HookStatus.missing("inbox thoughts").size());
        for (int index = 0; index < tray.getChildCount(); index++) {
            assertEquals(View.VISIBLE, tray.getChildAt(index).getVisibility());
        }
    }

    @Test public void theInboxPageCarriesEachRowOnlyWhereItsBindWasHooked() {
        boolean inbox = SettingsStatus.inboxFilterEnabled;
        boolean lives = SettingsStatus.inboxSuggestedLivesEnabled;
        boolean widget = SettingsStatus.inboxWidgetGuideEnabled;
        boolean thoughts = SettingsStatus.inboxThoughtsEnabled;
        String livesTitle = "Hide LIVEs from accounts you don't follow";
        String widgetTitle = "Hide the Widget circle";
        String thoughtsTitle = "Hide Thoughts in the Inbox";
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            SettingsStatus.inboxFilterEnabled = true;
            SettingsStatus.inboxSuggestedLivesEnabled = false;
            SettingsStatus.inboxWidgetGuideEnabled = false;
            SettingsStatus.inboxThoughtsEnabled = false;
            PreferenceScreen without = activity.getPreferenceManager().createPreferenceScreen(activity);
            new InboxPreferenceCategory(activity, without);
            assertNull(byTitle(without, livesTitle));
            assertNull(byTitle(without, widgetTitle));
            assertNull(byTitle(without, thoughtsTitle));

            SettingsStatus.inboxFilterEnabled = false;
            SettingsStatus.inboxThoughtsEnabled = true;
            assertTrue("the Thoughts row alone brings up the Inbox page", InboxPreferenceCategory.isAvailable());
            SettingsStatus.inboxFilterEnabled = true;
            SettingsStatus.inboxSuggestedLivesEnabled = true;
            SettingsStatus.inboxWidgetGuideEnabled = true;
            PreferenceScreen with = activity.getPreferenceManager().createPreferenceScreen(activity);
            new InboxPreferenceCategory(activity, with);
            Preference livesRow = byTitle(with, livesTitle);
            assertNotNull(livesRow);
            assertEquals(Settings.HIDE_INBOX_SUGGESTED_LIVES.key, livesRow.getKey());
            Preference widgetRow = byTitle(with, widgetTitle);
            assertNotNull(widgetRow);
            assertEquals(Settings.HIDE_INBOX_WIDGET_GUIDE.key, widgetRow.getKey());
            Preference thoughtsRow = byTitle(with, thoughtsTitle);
            assertNotNull(thoughtsRow);
            assertEquals(Settings.HIDE_INBOX_THOUGHTS.key, thoughtsRow.getKey());
        } finally {
            SettingsStatus.inboxFilterEnabled = inbox;
            SettingsStatus.inboxSuggestedLivesEnabled = lives;
            SettingsStatus.inboxWidgetGuideEnabled = widget;
            SettingsStatus.inboxThoughtsEnabled = thoughts;
        }
    }

    private static void assertCollapsed(View cell) {
        assertEquals(View.GONE, cell.getVisibility());
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) cell.getLayoutParams();
        assertEquals(0, params.width);
        assertEquals(0, params.height);
        assertEquals(0, params.getMarginStart());
        assertEquals(0, params.getMarginEnd());
    }

    private static void assertRestored(View cell) {
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) cell.getLayoutParams();
        assertEquals(View.VISIBLE, cell.getVisibility());
        assertEquals(CELL_WIDTH, params.width);
        assertEquals(CELL_HEIGHT, params.height);
        assertEquals(MARGIN, params.getMarginStart());
        assertEquals(MARGIN, params.getMarginEnd());
    }

    private void layOut() {
        tray.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.AT_MOST));
        tray.layout(0, 0, tray.getMeasuredWidth(), tray.getMeasuredHeight());
    }

    /** The one row with this title, or null when there's none. */
    private static Preference byTitle(PreferenceGroup group, String title) {
        List<Preference> found = new ArrayList<>();
        collect(group, title, found);
        assertTrue("rows titled " + title + ": " + found.size(), found.size() <= 1);
        return found.isEmpty() ? null : found.get(0);
    }

    private static void collect(PreferenceGroup group, String title, List<Preference> found) {
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference child = group.getPreference(i);
            if (child.getTitle() != null && title.contentEquals(child.getTitle())) found.add(child);
            if (child instanceof PreferenceGroup) collect((PreferenceGroup) child, title, found);
        }
    }
}
