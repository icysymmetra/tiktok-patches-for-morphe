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
import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceActivity;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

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
 * #449: Stories tray shows and Story circle size, for the trays at the top of the Inbox and the
 * Following feed. The cells come in through the same bind hooks the tray's hide switches use.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class StoryTrayTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final int CELL_WIDTH = 100;
    private static final int CIRCLE = 60;
    private static final int NAME_HEIGHT = 20;
    private static final int MARGIN = 8;

    /** TikTok's PowerCell, read through the same field name. */
    public static final class Cell {
        public final View itemView;

        Cell(View itemView) {
            this.itemView = itemView;
        }
    }

    /** Stands in for TikTok's AvatarComponentView, found by its class name the same way. */
    public static final class AvatarComponentView extends FrameLayout {
        public AvatarComponentView(Context context) {
            super(context);
        }
    }

    /** The Inbox tray's story item, which says whether it's the viewer's own. */
    public static final class InboxStory {
        private final boolean me;

        InboxStory(boolean me) {
            this.me = me;
        }

        public boolean isMe() {
            return me;
        }

        public boolean isUnfollow() {
            return false;
        }

        public Object getUser() {
            return new Object();
        }
    }

    /** The Following tray's story item, which says whose it is only by uid. */
    public static final class FollowingStory {
        private final String uid;

        FollowingStory(String uid) {
            this.uid = uid;
        }

        public String getUid() {
            return uid;
        }

        public boolean isUnfollow() {
            return false;
        }

        public Object getUser() {
            return new Object();
        }
    }

    /** A followed account's LIVE in the Inbox tray. */
    public static final class Live {
        public boolean isUnfollow() {
            return false;
        }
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
        tray = new LinearLayout(owner.get());
        tray.setOrientation(LinearLayout.HORIZONTAL);
        owner.get().setContentView(tray);
    }

    @After public void tearDown() {
        HookStatus.clear();
        StoryTray.resetForTests();
        SignedInUser.idForTests = null;
        Settings.STORY_TRAY_SHOWS.resetToDefault();
        Settings.STORY_CIRCLE_SIZE.resetToDefault();
        Settings.HIDE_INBOX_SUGGESTED_LIVES.resetToDefault();
        owner.close();
    }

    /** A tray cell the way TikTok builds one: the circle in its own box, the name under it. */
    private LinearLayout cell() {
        Context context = owner.get();
        LinearLayout cell = new LinearLayout(context);
        cell.setOrientation(LinearLayout.VERTICAL);
        FrameLayout box = new FrameLayout(context);
        box.addView(new AvatarComponentView(context), new FrameLayout.LayoutParams(CIRCLE, CIRCLE));
        TextView badge = new TextView(context);
        badge.setText("LIVE");
        box.addView(badge, new FrameLayout.LayoutParams(CIRCLE, 10, android.view.Gravity.BOTTOM));
        cell.addView(box, new LinearLayout.LayoutParams(CIRCLE, CIRCLE));
        TextView name = new TextView(context);
        name.setText("name");
        cell.addView(name, new LinearLayout.LayoutParams(CELL_WIDTH, NAME_HEIGHT));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(CELL_WIDTH, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginStart(MARGIN);
        params.setMarginEnd(MARGIN);
        tray.addView(cell, params);
        return cell;
    }

    @Test public void theTraysShowStoriesAndLivesUntilAPickSaysOtherwise() {
        assertEquals("all", Settings.STORY_TRAY_SHOWS.defaultValue);
        assertEquals("tiktok", Settings.STORY_CIRCLE_SIZE.defaultValue);
        LinearLayout live = cell();
        LinearLayout following = cell();
        LinearLayout story = cell();
        InboxFilter.onLiveCellBound(new Cell(live), new Live());
        InboxFilter.onTrayLiveCellBound(new Cell(following));
        InboxFilter.onStoryCellBound(new Cell(story), new InboxStory(false));
        layOut();
        for (View view : new View[]{live, following, story}) {
            assertEquals(View.VISIBLE, view.getVisibility());
            assertEquals(CELL_WIDTH, view.getWidth());
            assertEquals(1f, ((ViewGroup) view).getChildAt(0).getScaleX(), 0f);
        }
    }

    @Test public void storiesOnlyTakesTheLivesOutOfBothTrays() {
        Settings.STORY_TRAY_SHOWS.save(StoryTray.SHOWS_STORIES);
        LinearLayout live = cell();
        LinearLayout following = cell();
        LinearLayout story = cell();
        Cell liveCell = new Cell(live);
        Cell followingCell = new Cell(following);
        InboxFilter.onLiveCellBound(liveCell, new Live());
        InboxFilter.onTrayLiveCellBound(followingCell);
        InboxFilter.onStoryCellBound(new Cell(story), new InboxStory(false));
        layOut();
        assertEquals(View.GONE, live.getVisibility());
        assertEquals(View.GONE, following.getVisibility());
        assertEquals(View.VISIBLE, story.getVisibility());
        assertEquals("the story moved up into the LIVEs' place", MARGIN, story.getLeft());
        assertTrue(HookStatus.report().contains("story tray: 1 found, 0 missing"));

        Settings.STORY_TRAY_SHOWS.save("all");
        InboxFilter.onLiveCellBound(liveCell, new Live());
        InboxFilter.onTrayLiveCellBound(followingCell);
        layOut();
        assertEquals(View.VISIBLE, live.getVisibility());
        assertEquals(CELL_WIDTH, live.getWidth());
        assertEquals(View.VISIBLE, following.getVisibility());
        assertEquals(CELL_WIDTH, following.getWidth());
    }

    @Test public void livesOnlyKeepsYourOwnCircleInBothTrays() {
        Settings.STORY_TRAY_SHOWS.save(StoryTray.SHOWS_LIVES);
        SignedInUser.idForTests = "100";
        LinearLayout someone = cell();
        LinearLayout mine = cell();
        LinearLayout followingSomeone = cell();
        LinearLayout followingMine = cell();
        LinearLayout live = cell();
        InboxFilter.onStoryCellBound(new Cell(someone), new InboxStory(false));
        InboxFilter.onStoryCellBound(new Cell(mine), new InboxStory(true));
        InboxFilter.onStoryCellBound(new Cell(followingSomeone), new FollowingStory("200"));
        InboxFilter.onStoryCellBound(new Cell(followingMine), new FollowingStory("100"));
        InboxFilter.onLiveCellBound(new Cell(live), new Live());
        layOut();
        assertEquals(View.GONE, someone.getVisibility());
        assertEquals(View.GONE, followingSomeone.getVisibility());
        assertEquals("your own circle stays", CELL_WIDTH, mine.getWidth());
        assertEquals("your own circle stays", CELL_WIDTH, followingMine.getWidth());
        assertEquals(CELL_WIDTH, live.getWidth());
    }

    @Test public void aLargeCircleGrowsDownFromItsTopAndTheNameMovesUnderIt() {
        Settings.STORY_CIRCLE_SIZE.save(StoryTray.SIZE_LARGE);
        LinearLayout story = cell();
        View box = story.getChildAt(0);
        TextView name = (TextView) story.getChildAt(1);
        float textSize = name.getTextSize();
        InboxFilter.onStoryCellBound(new Cell(story), new InboxStory(false));
        layOut();
        layOut();

        assertEquals("the circle and the LIVE label over it grow together", 1.2f, box.getScaleX(), 0.0001f);
        assertEquals(1.2f, box.getScaleY(), 0.0001f);
        assertEquals("it grows from its top, so it never reaches above the tray", 0f, box.getPivotY(), 0f);
        assertEquals(CIRCLE / 2f, box.getPivotX(), 0f);
        int grown = Math.round(0.2f * CIRCLE);
        assertEquals("the name moves down by what the circle gained", grown, name.getTranslationY(), 0f);
        assertEquals("the name keeps its size", 1f, name.getScaleX(), 0f);
        assertEquals(textSize, name.getTextSize(), 0f);
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) story.getLayoutParams();
        assertEquals("the next circle moves over by half the growth", MARGIN + grown / 2, params.getMarginStart());
        assertEquals(MARGIN + grown / 2, params.getMarginEnd());
        assertEquals("the tray grows by the same height", grown, params.bottomMargin);
        assertFalse("the cell no longer clips the grown circle", story.getClipChildren());
        assertTrue(HookStatus.report().contains("story tray: 1 found, 0 missing"));

        Settings.STORY_CIRCLE_SIZE.save("tiktok");
        StoryTray.apply(story);
        layOut();
        assertEquals(1f, box.getScaleX(), 0f);
        assertEquals(1f, box.getScaleY(), 0f);
        assertEquals(0f, name.getTranslationY(), 0f);
        assertEquals(MARGIN, params.getMarginStart());
        assertEquals(MARGIN, params.getMarginEnd());
        assertEquals(0, params.bottomMargin);
        assertTrue(story.getClipChildren());
    }

    @Test public void aSmallCircleTakesTheNameAndTheNextCircleCloser() {
        Settings.STORY_CIRCLE_SIZE.save(StoryTray.SIZE_SMALL);
        LinearLayout live = cell();
        View box = live.getChildAt(0);
        View name = live.getChildAt(1);
        InboxFilter.onTrayLiveCellBound(new Cell(live));
        layOut();
        layOut();
        assertEquals(0.8f, box.getScaleX(), 0.0001f);
        int lost = Math.round(-0.2f * CIRCLE);
        assertEquals(lost, name.getTranslationY(), 0f);
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) live.getLayoutParams();
        assertEquals(MARGIN + lost / 2, params.getMarginStart());
        assertEquals(lost, params.bottomMargin);
    }

    @Test public void aCellWithNoAvatarIsLeftAsItIs() {
        Settings.STORY_CIRCLE_SIZE.save(StoryTray.SIZE_LARGE);
        LinearLayout plain = new LinearLayout(owner.get());
        TextView only = new TextView(owner.get());
        plain.addView(only, new LinearLayout.LayoutParams(CELL_WIDTH, NAME_HEIGHT));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(CELL_WIDTH, NAME_HEIGHT);
        params.setMarginStart(MARGIN);
        tray.addView(plain, params);
        InboxFilter.onWidgetGuideBound(new Cell(plain));
        layOut();
        assertEquals(MARGIN, params.getMarginStart());
        assertEquals(0f, only.getTranslationY(), 0f);
        assertTrue(plain.getClipChildren());
    }

    @Test public void theTwoPicksShowOnlyWhereTheTraysWereHooked() {
        boolean layout = SettingsStatus.storyTrayLayoutEnabled;
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            SettingsStatus.storyTrayLayoutEnabled = false;
            PreferenceScreen without = activity.getPreferenceManager().createPreferenceScreen(activity);
            new InboxPreferenceCategory(activity, without);
            assertNull(byTitle(without, "Stories tray shows"));
            assertNull(byTitle(without, "Story circle size"));

            SettingsStatus.storyTrayLayoutEnabled = true;
            assertTrue(InboxPreferenceCategory.isAvailable());
            PreferenceScreen with = activity.getPreferenceManager().createPreferenceScreen(activity);
            new InboxPreferenceCategory(activity, with);
            Preference shows = byTitle(with, "Stories tray shows");
            assertNotNull(shows);
            assertEquals(Settings.STORY_TRAY_SHOWS.key, shows.getKey());
            Preference size = byTitle(with, "Story circle size");
            assertNotNull(size);
            assertEquals(Settings.STORY_CIRCLE_SIZE.key, size.getKey());
        } finally {
            SettingsStatus.storyTrayLayoutEnabled = layout;
        }
    }

    private void layOut() {
        tray.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.AT_MOST));
        tray.layout(0, 0, tray.getMeasuredWidth(), tray.getMeasuredHeight());
    }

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
