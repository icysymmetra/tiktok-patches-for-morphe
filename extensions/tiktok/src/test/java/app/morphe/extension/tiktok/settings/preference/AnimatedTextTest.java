/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.settings.preference;

import static org.junit.Assert.*;

import android.animation.ValueAnimator;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Shader;
import android.os.Looper;
import android.preference.Preference;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.TextView;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.SignedInUser;
import app.morphe.extension.tiktok.comment.CommentTools;
import app.morphe.extension.tiktok.profile.FollowStatus;
import app.morphe.extension.tiktok.profile.FollowStatusTest;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;

/** #549: Animated text moves colors along a few named texts, from one loop, and holds still with animations off. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "w480dp-h960dp-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SuppressWarnings("deprecation")
public class AnimatedTextTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private ActivityController<SettingsThemeTest.PageActivity> owner;
    private SettingsThemeTest.PageActivity activity;
    private boolean previousFollowStatus;

    @Before public void setUp() {
        forgetEarlierTexts();
        scale(1f);
        HookStatus.clear();
        Settings.ANIMATED_TEXT.save(AnimatedText.OFF);
        previousFollowStatus = SettingsStatus.followStatusEnabled;
        owner = Robolectric.buildActivity(SettingsThemeTest.PageActivity.class).setup().visible();
        activity = owner.get();
        Utils.setContext(activity);
    }

    @After public void tearDown() {
        // Every worn text off the screen, so the one loop sees none and ends before the next test.
        java.util.List<String> wornAtEnd = attachedWornTexts();
        if (activity != null) activity.setContentView(new View(activity));
        frames(AnimatedText.HIDDEN_CHECK_MS + 100);
        java.util.List<String> wornAfterFrames = attachedWornTexts();
        Settings.ANIMATED_TEXT.resetToDefault();
        Settings.ANIMATED_TEXT_COMMENTS.resetToDefault();
        Settings.ANIMATED_TEXT_COUNTS.resetToDefault();
        Settings.SHOW_FOLLOW_STATUS.resetToDefault();
        SettingsStatus.followStatusEnabled = previousFollowStatus;
        SignedInUser.idForTests = null;
        HookStatus.clear();
        scale(1f);
        if (owner != null) owner.close();
        idle();
        assertFalse("the loop outlived its texts: at the end " + wornAtEnd + ", after the frames "
                + wornAfterFrames + ", now " + attachedWornTexts(), AnimatedText.running());
    }

    /**
     * AnimatedText's state is static and outlives a test class. A text an earlier class wore (a
     * settings row's title) stays in it until it's collected, and one whose activity was never
     * destroyed still reads as attached, so a pick here re-wears it and keeps the loop going past
     * this test. A loop an earlier class left going lost its frame when the looper was reset.
     */
    private static void forgetEarlierTexts() {
        for (String held : new String[] {"LOOKS", "WORN", "SPOTS"}) {
            Object kept = ReflectionHelpers.getStaticField(AnimatedText.class, held);
            if (kept instanceof java.util.Collection) ((java.util.Collection<?>) kept).clear();
            else ((java.util.Map<?, ?>) kept).clear();
        }
        ReflectionHelpers.setStaticField(AnimatedText.class, "running", false);
    }

    /** The worn texts still attached to a window, each with the views above it, for a failure message. */
    private static java.util.List<String> attachedWornTexts() {
        java.util.List<String> found = new java.util.ArrayList<>();
        java.util.List<?> looks = ReflectionHelpers.getStaticField(AnimatedText.class, "LOOKS");
        for (Object look : looks) {
            java.lang.ref.WeakReference<TextView> held = ReflectionHelpers.getField(look, "text");
            TextView text = held.get();
            if (text == null || !text.isAttachedToWindow()) continue;
            StringBuilder chain = new StringBuilder("\"" + text.getText() + "\"");
            for (Object at = text.getParent(); at != null; at = ((android.view.ViewParent) at).getParent()) {
                chain.append(" < ").append(at.getClass().getSimpleName());
            }
            found.add(chain.toString());
        }
        return found;
    }

    @Test public void itStartsOffAndAnOddValueReadsAsOff() {
        assertEquals(AnimatedText.OFF, Settings.ANIMATED_TEXT.defaultValue);
        assertFalse(Settings.ANIMATED_TEXT.rebootApp);
        assertTrue(Settings.ANIMATED_TEXT.includeWithImportExport);
        assertEquals(AnimatedText.OFF, AnimatedText.choice());
        Settings.ANIMATED_TEXT.save("sparkles");
        assertEquals(AnimatedText.OFF, AnimatedText.choice());
        Settings.ANIMATED_TEXT.save(AnimatedText.RAINBOW);
        assertEquals(AnimatedText.RAINBOW, AnimatedText.choice());

        TextView text = shown("Metra", Color.WHITE);
        Settings.ANIMATED_TEXT.save(AnimatedText.OFF);
        AnimatedText.wearChosen(text, "test");
        assertNull(text.getPaint().getShader());
        assertFalse(AnimatedText.wears(text));
    }

    @Test public void aGradientDriftsFromOneLoopAndStopsWhenTheTextGoes() {
        TextView first = shown("Your name", Color.WHITE);
        TextView second = shown("@your_name", Color.WHITE);
        AnimatedText.wear(first, AnimatedText.GRADIENT, "test");
        AnimatedText.wear(second, AnimatedText.GRADIENT, "test");
        Shader shader = first.getPaint().getShader();
        assertTrue(shader instanceof LinearGradient);
        assertTrue(AnimatedText.running());
        float before = offset(first);
        frames(500);
        assertNotEquals("the colors didn't move", before, offset(first), 0.01f);
        assertNotSame("each text has its own gradient", shader, second.getPaint().getShader());

        // Again is no second look, and the same gradient keeps going.
        AnimatedText.wear(first, AnimatedText.GRADIENT, "test");
        assertSame(shader, first.getPaint().getShader());

        ((LinearLayout) first.getParent()).removeAllViews();
        frames(200);
        assertFalse("the loop keeps running with nothing on screen", AnimatedText.running());
        assertNotNull("a detached text keeps its look for when it's back", first.getPaint().getShader());
    }

    /**
     * A ListView drops spare rows from its scrap heap without detaching them, so a settings row
     * can say it's attached with no window above it after a page opens. The loop goes by the
     * window, and a bind that puts such a row back starts it again.
     */
    @Test public void aRowAListDroppedWithoutDetachingItDoesntKeepTheLoopGoing() {
        Settings.ANIMATED_TEXT.save(AnimatedText.GRADIENT);
        Rows rows = new Rows(activity);
        activity.setContentView(rows);
        TextView title = new TextView(activity);
        title.setText("Privacy");
        title.setTextColor(Color.WHITE);
        rows.addView(title);
        AnimatedText.wearChosen(title, "settings row");
        assertTrue(AnimatedText.running());

        rows.drop(title);
        assertTrue("the row should still say it's attached, the way a dropped scrap row does",
                title.isAttachedToWindow());
        frames(AnimatedText.HIDDEN_CHECK_MS + 100);
        assertFalse("a row with no window kept the loop going", AnimatedText.running());

        rows.putBack(title);
        AnimatedText.wearChosen(title, "settings row");
        assertTrue("the bind that put the row back didn't start the loop", AnimatedText.running());
    }

    /** Detaches and attaches a child the way a ListView's scrap heap does, with no window events. */
    static final class Rows extends LinearLayout {
        Rows(android.content.Context context) {
            super(context);
            setOrientation(VERTICAL);
        }

        void drop(View row) {
            detachViewFromParent(row);
        }

        void putBack(View row) {
            attachViewToParent(row, -1, row.getLayoutParams());
        }
    }

    @Test public void removeAnimationsDrawsItStill() {
        scale(0f);
        TextView text = shown("Your name", Color.WHITE);
        AnimatedText.wear(text, AnimatedText.RAINBOW, "test");
        assertTrue("still colors, but colors", text.getPaint().getShader() instanceof LinearGradient);
        assertFalse(AnimatedText.running());
        float still = offset(text);
        frames(500);
        assertEquals(still, offset(text), 0.001f);

        // Animations back on, the next bind starts it moving.
        scale(1f);
        AnimatedText.wear(text, AnimatedText.RAINBOW, "test");
        column.removeView(text);
        column.addView(text);
        idle();
        assertTrue(AnimatedText.running());
    }

    @Test public void offTakesItAllBackAndTheInkPicksThePalette() {
        TextView dark = shown("light letters", Color.WHITE);
        TextView light = shown("dark letters", 0xFF16161C);
        AnimatedText.wear(dark, AnimatedText.RAINBOW, "test");
        AnimatedText.wear(light, AnimatedText.RAINBOW, "test");
        assertArrayEquals(AnimatedText.RAINBOW_ON_DARK, lookOf(dark).stops);
        assertArrayEquals(AnimatedText.RAINBOW_ON_LIGHT, lookOf(light).stops);
        AnimatedText.wear(dark, AnimatedText.GRADIENT, "test");
        assertArrayEquals(ShimmerTitle.COLORS_ON_DARK, lookOf(dark).stops);
        assertEquals("the letters keep their own color", Color.WHITE, dark.getCurrentTextColor());

        AnimatedText.takeOff(dark);
        AnimatedText.takeOff(light);
        assertNull(dark.getPaint().getShader());
        assertNull(light.getPaint().getShader());
        assertFalse(AnimatedText.wears(dark));

        // The settings header's own shimmer is left alone.
        TextView title = shown("Metra", Color.WHITE);
        ShimmerTitle.wear(title);
        AnimatedText.wear(title, AnimatedText.RAINBOW, "test");
        assertFalse(AnimatedText.wears(title));
    }

    @Test public void colorsAndLanguageOffersTheChoiceBesideTheThemeAndTheRowTitlesMove() {
        SettingsStatus.followStatusEnabled = true;
        TikTokPreferenceFragment home = show();
        Preference row = home.findPreference(Settings.ANIMATED_TEXT.key);
        assertNotNull("Colors and language has no Animated text row", row);
        ChoicePreference choice = (ChoicePreference) row;
        assertEquals("Animated text", String.valueOf(choice.getTitle()));
        assertArrayEquals(new CharSequence[]{"off", "gradient", "rainbow"}, choice.getEntryValues());
        assertArrayEquals(new CharSequence[]{"Off", "Gradient", "Rainbow"}, choice.getEntries());
        assertNotNull(choice.getIcon());
        String summary = String.valueOf(choice.getSummary());
        assertTrue(summary, summary.contains("row titles in these settings"));
        assertTrue(summary, summary.contains("@username"));
        assertEquals("right after Settings theme", home.findPreference(Settings.SETTINGS_THEME.key).getOrder() + 1,
                choice.getOrder());
        openLook(home);
        assertTitleWears(home, Settings.SETTINGS_THEME.key, false);
        assertTitleWears(home, Settings.ANIMATED_TEXT.key, false);

        assertTrue(choice.getOnPreferenceChangeListener().onPreferenceChange(choice, AnimatedText.GRADIENT));
        assertEquals(AnimatedText.GRADIENT, Settings.ANIMATED_TEXT.get());
        idle();
        assertEquals("the pick rebuilds the page", 1, activity.recreated);
        TikTokPreferenceFragment again = show();
        openLook(again);
        assertTitleWears(again, Settings.SETTINGS_THEME.key, true);
        assertTitleWears(again, Settings.ANIMATED_TEXT.key, true);
        String report = String.join(" ", HookStatus.report());
        assertTrue(report, report.contains(AnimatedText.FAMILY + ": "));

        // Without Show follow status in the build, the note leaves your profile out.
        SettingsStatus.followStatusEnabled = false;
        String plain = String.valueOf(show().findPreference(Settings.ANIMATED_TEXT.key).getSummary());
        assertTrue(plain, plain.contains("row titles in these settings"));
        assertFalse(plain, plain.contains("@username"));
    }

    @Test public void yourOwnNameAndUsernameMoveAndSomeoneElsesDont() {
        SettingsStatus.followStatusEnabled = true;
        Settings.SHOW_FOLLOW_STATUS.save(true);
        SignedInUser.idForTests = "me";
        Settings.ANIMATED_TEXT.save(AnimatedText.RAINBOW);
        TextView name = shown("Me Myself", Color.WHITE);
        TextView handle = shown("@me_myself", Color.WHITE);
        TextView bio = shown("Exploring", Color.WHITE);
        FollowStatusTest.CommonInfo mine = info("me", "me_myself", "Me Myself");
        for (TextView item : new TextView[]{name, handle, bio}) FollowStatus.onHeaderText(item, mine);
        idle();
        assertTrue(AnimatedText.wears(name));
        assertTrue(AnimatedText.wears(handle));
        assertFalse("only the name and the @username", AnimatedText.wears(bio));

        // The same item views bound to someone else's profile give it up.
        FollowStatusTest.CommonInfo theirs = info("2", "nasa", "NASA");
        name.setText("NASA");
        handle.setText("@nasa");
        for (TextView item : new TextView[]{name, handle}) FollowStatus.onHeaderText(item, theirs);
        idle();
        assertFalse(AnimatedText.wears(name));
        assertFalse(AnimatedText.wears(handle));

        // Off, nothing's worn, even with every Show follow status switch off.
        name.setText("Me Myself");
        FollowStatus.onHeaderText(name, mine);
        idle();
        assertTrue(AnimatedText.wears(name));
        Settings.ANIMATED_TEXT.save(AnimatedText.OFF);
        Settings.SHOW_FOLLOW_STATUS.save(false);
        FollowStatus.onHeaderText(name, mine);
        idle();
        assertFalse(AnimatedText.wears(name));
        assertNull(name.getPaint().getShader());
    }

    @Test public void aNewPickReachesYourProfileWithoutTikTokBindingItAgain() {
        SettingsStatus.followStatusEnabled = true;
        SignedInUser.idForTests = "me";
        // The header was bound once, while Off, the way TikTok keeps it when you come back.
        TextView name = shown("Me Myself", Color.WHITE);
        TextView handle = shown("@me_myself", Color.WHITE);
        TextView bio = shown("Exploring", Color.WHITE);
        FollowStatusTest.CommonInfo mine = info("me", "me_myself", "Me Myself");
        for (TextView item : new TextView[]{name, handle, bio}) FollowStatus.onHeaderText(item, mine);
        idle();
        assertFalse(AnimatedText.wears(handle));
        assertFalse(bound().toString(), bound().contains("profile username"));

        Settings.ANIMATED_TEXT.save(AnimatedText.RAINBOW);
        idle();
        assertTrue("Rainbow didn't reach the @username", AnimatedText.wears(handle));
        assertTrue(AnimatedText.wears(name));
        assertFalse(AnimatedText.wears(bio));
        assertTrue(handle.getPaint().getShader() instanceof LinearGradient);
        assertEquals(AnimatedText.RAINBOW, lookOf(handle).choice);
        // What hookdetails prints on a phone.
        assertTrue(bound().toString(), bound().contains("profile username"));
        assertTrue(bound().toString(), bound().contains("profile name"));

        Settings.ANIMATED_TEXT.save(AnimatedText.GRADIENT);
        idle();
        assertEquals(AnimatedText.GRADIENT, lookOf(handle).choice);

        Settings.ANIMATED_TEXT.save(AnimatedText.OFF);
        idle();
        assertFalse("Off left the @username colored", AnimatedText.wears(handle));
        assertFalse(AnimatedText.wears(name));
        assertNull(handle.getPaint().getShader());

        // Someone else's profile bound to the same views isn't dressed by a later pick.
        FollowStatusTest.CommonInfo theirs = info("2", "tiktok", "TikTok");
        name.setText("TikTok");
        handle.setText("@tiktok");
        for (TextView item : new TextView[]{name, handle}) FollowStatus.onHeaderText(item, theirs);
        idle();
        Settings.ANIMATED_TEXT.save(AnimatedText.RAINBOW);
        idle();
        assertFalse(AnimatedText.wears(name));
        assertFalse(AnimatedText.wears(handle));
    }

    @Test public void tikToksOwnTextHasTwoSwitchesThatStartOff() {
        for (app.morphe.extension.shared.settings.BooleanSetting setting : new app.morphe.extension.shared.settings.BooleanSetting[]{
                Settings.ANIMATED_TEXT_COMMENTS, Settings.ANIMATED_TEXT_COUNTS}) {
            assertFalse(setting.key, setting.defaultValue);
            assertFalse(setting.key, setting.rebootApp);
            assertTrue(setting.key, setting.includeWithImportExport);
        }
        Settings.ANIMATED_TEXT_COUNTS.save(true);
        assertFalse("nothing's offered while Off", AnimatedText.offered(Settings.ANIMATED_TEXT_COUNTS));
        Settings.ANIMATED_TEXT.save(AnimatedText.GRADIENT);
        assertTrue(AnimatedText.offered(Settings.ANIMATED_TEXT_COUNTS));
        assertFalse(AnimatedText.offered(Settings.ANIMATED_TEXT_COMMENTS));
    }

    @Test public void theSwitchesSitRightUnderAnimatedTextWhereTheBuildHasTheirText() {
        boolean comments = SettingsStatus.commentToolsEnabled, overlays = SettingsStatus.videoOverlaysEnabled;
        boolean rate = SettingsStatus.engagementRateEnabled, dates = SettingsStatus.alwaysShowPublishDateEnabled;
        boolean downloads = SettingsStatus.advancedDownloadsEnabled;
        try {
            SettingsStatus.commentToolsEnabled = true;
            SettingsStatus.videoOverlaysEnabled = true;
            SettingsStatus.engagementRateEnabled = true;
            SettingsStatus.alwaysShowPublishDateEnabled = false;
            SettingsStatus.advancedDownloadsEnabled = false;
            TikTokPreferenceFragment home = show();
            int animated = home.findPreference(Settings.ANIMATED_TEXT.key).getOrder();
            TogglePreference onComments = (TogglePreference) home.findPreference(Settings.ANIMATED_TEXT_COMMENTS.key);
            TogglePreference onCounts = (TogglePreference) home.findPreference(Settings.ANIMATED_TEXT_COUNTS.key);
            assertNotNull("no Animated comments row", onComments);
            assertNotNull("no Animated counts row", onCounts);
            assertEquals("Animated comments", String.valueOf(onComments.getTitle()));
            assertEquals("Animated counts", String.valueOf(onCounts.getTitle()));
            assertEquals("right under Animated text", animated + 1, onComments.getOrder());
            assertEquals(animated + 2, onCounts.getOrder());
            assertFalse(onComments.isChecked());
            assertFalse(onCounts.isChecked());
            assertEquals("Moves Animated text's colors along the text of comments too.",
                    String.valueOf(onComments.getSummary()));
            assertEquals("Moves Animated text's colors along the counts under a video's buttons, "
                    + "and along the view counts on profile grids.", String.valueOf(onCounts.getSummary()));

            // Only the counts a build hooks are named, and a build with none has no row.
            SettingsStatus.engagementRateEnabled = false;
            assertEquals("Moves Animated text's colors along the counts under a video's buttons.",
                    String.valueOf(show().findPreference(Settings.ANIMATED_TEXT_COUNTS.key).getSummary()));
            SettingsStatus.videoOverlaysEnabled = false;
            SettingsStatus.alwaysShowPublishDateEnabled = true;
            assertEquals("Moves Animated text's colors along the view counts on profile grids.",
                    String.valueOf(show().findPreference(Settings.ANIMATED_TEXT_COUNTS.key).getSummary()));
            SettingsStatus.alwaysShowPublishDateEnabled = false;
            SettingsStatus.commentToolsEnabled = false;
            TikTokPreferenceFragment bare = show();
            assertNull(bare.findPreference(Settings.ANIMATED_TEXT_COUNTS.key));
            assertNull(bare.findPreference(Settings.ANIMATED_TEXT_COMMENTS.key));
        } finally {
            SettingsStatus.commentToolsEnabled = comments;
            SettingsStatus.videoOverlaysEnabled = overlays;
            SettingsStatus.engagementRateEnabled = rate;
            SettingsStatus.alwaysShowPublishDateEnabled = dates;
            SettingsStatus.advancedDownloadsEnabled = downloads;
        }
    }

    @Test public void aCommentsOwnWordsWearThePickWhileItsSwitchIsOn() {
        Settings.ANIMATED_TEXT.save(AnimatedText.RAINBOW);
        // The commenter's name holds the comment's letters, and sits first in the cell.
        TextView name = shown("nasa fan", 0xFF16161C);
        TextView words = shown("nasa", 0xFF16161C);
        CellComment comment = new CellComment("7", "nasa");
        CommentTools.registerCommentCell(column, comment);
        idle();
        assertFalse("off to start with", AnimatedText.wears(words));

        Settings.ANIMATED_TEXT_COMMENTS.save(true);
        CommentTools.registerCommentCell(column, comment);
        idle();
        assertTrue("the comment's text didn't take the pick", AnimatedText.wears(words));
        assertFalse("the name isn't the comment", AnimatedText.wears(name));
        assertArrayEquals("dark letters on a light sheet", AnimatedText.RAINBOW_ON_LIGHT, lookOf(words).stops);
        assertTrue(bound().toString(), bound().contains("comment text"));

        // A long comment TikTok cut with its own "more" is found by its start.
        String said = "Saw the launch from the beach this morning and the whole sky lit up orange";
        TextView cut = shown(said.substring(0, 30) + (char) 0x2026 + " more", 0xFF16161C);
        CommentTools.registerCommentCell(column, new CellComment("8", said));
        idle();
        assertTrue("TikTok's cut of a long comment", AnimatedText.wears(cut));

        // The switch going off takes it back on the open sheet, with no bind.
        Settings.ANIMATED_TEXT_COMMENTS.save(false);
        idle();
        assertFalse(AnimatedText.wears(words));
        assertFalse(AnimatedText.wears(cut));
        assertNull(words.getPaint().getShader());
    }

    @Test public void aGridsViewCountTakesTheSwitchWithoutAnotherBind() {
        Settings.ANIMATED_TEXT.save(AnimatedText.GRADIENT);
        TextView count = shown("12.3K", Color.WHITE);
        app.morphe.extension.tiktok.feed.ProfileGridCount.show(count, "12.3K");
        assertFalse("off to start with", AnimatedText.wears(count));
        Settings.ANIMATED_TEXT_COUNTS.save(true);
        idle();
        assertTrue("a grid already bound didn't take the switch", AnimatedText.wears(count));
        assertTrue(bound().toString(), bound().contains("grid view count"));
        Settings.ANIMATED_TEXT.save(AnimatedText.OFF);
        idle();
        assertFalse(AnimatedText.wears(count));
    }

    @Test public void aTextPastTheScreensEdgeStaysStillAndTheLoopKeepsNoDeadLooks() {
        TextView playing = shown("1.2M", Color.WHITE);
        TextView next = shown("3,456", Color.WHITE);
        AnimatedText.wear(playing, AnimatedText.GRADIENT, "test");
        AnimatedText.wear(next, AnimatedText.GRADIENT, "test");
        // The next video's cell, attached and shown but a screen below the playing one, the way
        // the feed keeps it.
        next.setTranslationY(5000f);
        assertTrue(AnimatedText.onScreen(playing));
        assertFalse(AnimatedText.onScreen(next));
        float playingBefore = offset(playing), nextBefore = offset(next);
        frames(500);
        assertNotEquals("the colors on screen stopped", playingBefore, offset(playing), 0.01f);
        assertEquals("a text off the screen was drawn", nextBefore, offset(next), 0.001f);

        // Taken off, a look leaves the list the frame walks.
        int before = AnimatedText.looks();
        AnimatedText.takeOff(next);
        assertEquals(before - 1, AnimatedText.looks());
    }

    // ---- helpers ----

    /** The bound comment the way a comment cell hands it over: an id, its words and a user. */
    public static final class CellComment {
        private final String cid;
        private final String text;

        CellComment(String cid, String text) {
            this.cid = cid;
            this.text = text;
        }

        public String getCid() {
            return cid;
        }

        public String getText() {
            return text;
        }

        public Object getUser() {
            return null;
        }
    }

    /** Opens Colors and language, the page the theme and Animated text rows are on. */
    private static void openLook(TikTokPreferenceFragment page) {
        Preference look = page.findPreference("section_look");
        assertNotNull("no Colors and language row", look);
        assertTrue(look.getOnPreferenceClickListener().onPreferenceClick(look));
        idle();
    }

    /** Binds the page's row for {@code key} through the list's own adapter and reads its title. */
    private static void assertTitleWears(TikTokPreferenceFragment page, String key, boolean wanted) {
        ListView list = page.getView().findViewById(android.R.id.list);
        assertNotNull(list);
        ListAdapter adapter = list.getAdapter();
        assertTrue(adapter instanceof SettingsListAdapter);
        Preference row = page.findPreference(key);
        for (int position = 0; position < adapter.getCount(); position++) {
            if (adapter.getItem(position) != row) continue;
            View bound = adapter.getView(position, null, list);
            // A title is shaded once it has a layout to shade.
            bound.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            bound.layout(0, 0, 480, bound.getMeasuredHeight());
            TextView title = bound.findViewById(android.R.id.title);
            assertNotNull(key, title);
            assertEquals(key, wanted, AnimatedText.wears(title));
            assertEquals(key, wanted, title.getPaint().getShader() instanceof LinearGradient);
            return;
        }
        fail("no row for " + key);
    }

    private TikTokPreferenceFragment show() {
        TikTokPreferenceFragment page = new TikTokPreferenceFragment();
        activity.getFragmentManager().beginTransaction().replace(android.R.id.content, page).commit();
        activity.getFragmentManager().executePendingTransactions();
        idle();
        return page;
    }

    private LinearLayout column;

    private TextView shown(String value, int color) {
        if (column == null || column.getParent() == null) {
            column = new LinearLayout(activity);
            column.setTag("column");
            column.setOrientation(LinearLayout.VERTICAL);
            activity.setContentView(column);
        }
        TextView text = new TextView(activity);
        text.setText(value);
        text.setTextColor(color);
        column.addView(text);
        column.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.AT_MOST));
        column.layout(0, 0, 480, column.getMeasuredHeight());
        idle();
        return text;
    }

    private static FollowStatusTest.CommonInfo info(String uid, String username, String nickname) {
        FollowStatusTest.CommonInfo info = new FollowStatusTest.CommonInfo();
        info.userProfileInfo.uid = uid;
        info.userProfileInfo.username = username;
        info.userProfileInfo.nickname = nickname;
        return info;
    }

    /** The names hookdetails prints for the family. */
    private static java.util.Collection<?> bound() {
        java.util.Map<?, ?> families = ReflectionHelpers.getStaticField(HookStatus.class, "FAMILIES");
        Object family = families.get(AnimatedText.FAMILY);
        return family == null ? java.util.List.of() : ReflectionHelpers.getField(family, "bound");
    }

    private static AnimatedText.Look lookOf(TextView text) {
        java.util.Map<TextView, AnimatedText.Look> worn = ReflectionHelpers.getStaticField(AnimatedText.class, "WORN");
        AnimatedText.Look look = worn.get(text);
        assertNotNull(look);
        return look;
    }

    private static float offset(TextView text) {
        Matrix matrix = new Matrix();
        text.getPaint().getShader().getLocalMatrix(matrix);
        float[] values = new float[9];
        matrix.getValues(values);
        return values[Matrix.MTRANS_X];
    }

    private static void scale(float scale) {
        ReflectionHelpers.callStaticMethod(ValueAnimator.class, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(float.class, scale));
    }

    private static void frames(long millis) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    private static void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }
}
