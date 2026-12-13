package app.morphe.extension.tiktok.inbox;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.os.Looper;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;

import com.ss.android.ugc.profile.business.ur.following.ui.FollowRelationTabActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** The one bind every suggestion cell passes through, fed a cell shaped like a ViewHolder. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SuggestedAccountCellsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** What a RecyclerView ViewHolder gives the bind: a real-named, public, final itemView. */
    public static final class Cell {
        public final View itemView;

        Cell(View itemView) {
            this.itemView = itemView;
        }
    }

    @After public void restoreSwitch() {
        Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(false);
        Settings.KEEP_PROFILE_SUGGESTED_ACCOUNTS.save(false);
        SuggestedAccountCells.namesForTests = null;
    }

    /**
     * A profile page as 47.9.3 lays it out around the suggestions it opens after a follow. One
     * opened on its own page sits in a view_profile root, and one opened from a video in the feed
     * has none. Without the panel header it's any other list of the cells, like the Inbox's.
     */
    private static final class Profile {
        final Map<View, String> names = new HashMap<>();
        final FrameLayout page;
        final View buttons;
        final FrameLayout outer;
        final View list;
        final View card;

        Profile(Activity activity, boolean ownPage, boolean panelHeader) {
            page = new FrameLayout(activity);
            if (ownPage) names.put(page, "view_profile");
            LinearLayout header = new LinearLayout(activity);
            header.setOrientation(LinearLayout.VERTICAL);
            page.addView(header);
            buttons = new View(activity);
            header.addView(buttons, new LinearLayout.LayoutParams(1080, 113));
            // Two plain frames, then the panel: its title row, and the list in its own frames.
            outer = new FrameLayout(activity);
            header.addView(outer, new LinearLayout.LayoutParams(1080, 669));
            FrameLayout inner = new FrameLayout(activity);
            outer.addView(inner);
            LinearLayout panel = new LinearLayout(activity);
            panel.setOrientation(LinearLayout.VERTICAL);
            inner.addView(panel);
            LinearLayout titleRow = new LinearLayout(activity);
            panel.addView(titleRow);
            View viewAll = new View(activity);
            if (panelHeader) names.put(viewAll, "user_card_horizontal_right_widget");
            titleRow.addView(viewAll);
            FrameLayout listFrame = new FrameLayout(activity);
            panel.addView(listFrame, new LinearLayout.LayoutParams(1080, 551));
            LinearLayout cards = new LinearLayout(activity);
            listFrame.addView(cards);
            list = cards;
            card = new View(activity);
            cards.addView(card, new LinearLayout.LayoutParams(416, 551));
            activity.setContentView(page);
            SuggestedAccountCells.namesForTests = names::get;
        }
    }

    private static void runPosted() {
        shadowOf(Looper.getMainLooper()).idle();
    }

    /**
     * #462: with the switch on, following someone opened a "Suggested accounts" header over an
     * empty box on their profile. The panel now goes with its cards, and nothing else on the
     * page moves.
     */
    @Test public void aProfilesSuggestionPanelGoesWithItsCards() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            Profile profile = new Profile(activity, true, true);

            Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(true);
            SuggestedAccountCells.onBind(new Cell(profile.card));
            runPosted();

            assertEquals("the card was left", View.GONE, profile.card.getVisibility());
            assertEquals("the panel's box was left as a gap", View.GONE, profile.outer.getVisibility());
            assertEquals(0, profile.outer.getLayoutParams().height);
            assertEquals("the profile's buttons were touched", View.VISIBLE, profile.buttons.getVisibility());
            assertEquals(113, profile.buttons.getLayoutParams().height);

            Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(false);
            SuggestedAccountCells.onBind(new Cell(profile.card));
            runPosted();
            assertEquals("the panel didn't come back", View.VISIBLE, profile.outer.getVisibility());
            assertEquals(669, profile.outer.getLayoutParams().height);
            assertEquals(View.VISIBLE, profile.card.getVisibility());
        }
    }

    /** Keep suggestions on profiles leaves a profile's cards and panel while the rest stay hidden. */
    @Test public void keepSuggestionsOnProfilesLeavesTheProfilesPanel() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            Profile profile = new Profile(activity, true, true);

            Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(true);
            Settings.KEEP_PROFILE_SUGGESTED_ACCOUNTS.save(true);
            SuggestedAccountCells.onBind(new Cell(profile.card));
            runPosted();

            assertEquals("a kept profile card was hidden", View.VISIBLE, profile.card.getVisibility());
            assertEquals(416, profile.card.getLayoutParams().width);
            assertEquals(View.VISIBLE, profile.outer.getVisibility());
            assertEquals(669, profile.outer.getLayoutParams().height);
        }
    }

    /**
     * #462 again: a profile opened from a video in the feed has no view_profile root, so the
     * panel was never found there. A follow still left the header over an empty box, and Keep
     * suggestions on profiles couldn't bring the cards back either.
     */
    @Test public void aProfileOpenedFromTheFeedLosesItsPanelToo() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            Profile fromFeed = new Profile(activity, false, true);

            Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(true);
            SuggestedAccountCells.onBind(new Cell(fromFeed.card));
            runPosted();

            assertEquals(View.GONE, fromFeed.card.getVisibility());
            assertEquals("the panel's box was left as a gap", View.GONE, fromFeed.outer.getVisibility());
            assertEquals(0, fromFeed.outer.getLayoutParams().height);
            assertEquals("the profile's buttons were touched", View.VISIBLE, fromFeed.buttons.getVisibility());

            Settings.KEEP_PROFILE_SUGGESTED_ACCOUNTS.save(true);
            SuggestedAccountCells.onBind(new Cell(fromFeed.card));
            runPosted();
            assertEquals("a kept profile card stayed hidden", View.VISIBLE, fromFeed.card.getVisibility());
            assertEquals(416, fromFeed.card.getLayoutParams().width);
            assertEquals(View.VISIBLE, fromFeed.outer.getVisibility());
            assertEquals(669, fromFeed.outer.getLayoutParams().height);
        }
    }

    /**
     * #462: View all on a profile's suggestions opens the relations page on its Suggested tab.
     * With Keep suggestions on profiles on, that list came up empty, so its cells now stay, drawn
     * through a themed wrapper like TikTok's inflater gives them. With Keep off they still go.
     */
    @Test public void keepSuggestionsOnProfilesFillsThePageViewAllOpens() {
        try (var owner = Robolectric.buildActivity(FollowRelationTabActivity.class).setup()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            LinearLayout list = new LinearLayout(activity);
            View item = new View(new ContextThemeWrapper(activity, android.R.style.Theme));
            list.addView(item, new LinearLayout.LayoutParams(1080, 220));
            activity.setContentView(list);
            Cell cell = new Cell(item);

            Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(true);
            SuggestedAccountCells.onBind(cell);
            runPosted();
            assertEquals("Keep is off, so the page's cells go", View.GONE, item.getVisibility());

            Settings.KEEP_PROFILE_SUGGESTED_ACCOUNTS.save(true);
            SuggestedAccountCells.onBind(cell);
            runPosted();
            assertEquals("View all opened an empty list", View.VISIBLE, item.getVisibility());
            assertEquals(220, item.getLayoutParams().height);
        }
    }

    /** A list with no panel header above it, like the Inbox's, loses only its cells. */
    @Test public void aListWithNoPanelHeaderKeepsItsBox() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            Profile elsewhere = new Profile(activity, false, false);

            Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(true);
            Settings.KEEP_PROFILE_SUGGESTED_ACCOUNTS.save(true);
            SuggestedAccountCells.onBind(new Cell(elsewhere.card));
            runPosted();

            assertEquals("Keep suggestions on profiles kept a card off a profile", View.GONE,
                    elsewhere.card.getVisibility());
            assertEquals(View.VISIBLE, elsewhere.outer.getVisibility());
            assertEquals(669, elsewhere.outer.getLayoutParams().height);
        }
    }

    /**
     * A cell bound with the switch on is collapsed to nothing, and one bound with it off is
     * put back at its own size. A GONE child of a horizontal list keeps its width in some
     * layouts, which is why the size goes too, and why it has to come back.
     */
    @Test public void aCellIsCollapsedWhileTheSwitchIsOnAndComesBackAtItsOwnSize() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            LinearLayout list = new LinearLayout(activity);
            View item = new View(activity);
            list.addView(item, new LinearLayout.LayoutParams(300, 420));
            Cell cell = new Cell(item);

            Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(true);
            SuggestedAccountCells.onBind(cell);
            assertEquals("the cell was left visible", View.GONE, item.getVisibility());
            assertEquals("the cell kept its width", 0, item.getLayoutParams().width);
            assertEquals("the cell kept its height", 0, item.getLayoutParams().height);

            // Bound again while still on: still collapsed, and the remembered size is the real
            // one rather than the zeros it now carries.
            SuggestedAccountCells.onBind(cell);
            assertEquals(View.GONE, item.getVisibility());

            Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(false);
            SuggestedAccountCells.onBind(cell);
            assertEquals("the cell did not come back", View.VISIBLE, item.getVisibility());
            assertEquals("the cell came back at the wrong width", 300, item.getLayoutParams().width);
            assertEquals("the cell came back at the wrong height", 420, item.getLayoutParams().height);
        }
    }

    /**
     * A cell TikTok had out of sight, with margins, comes back exactly that way. Forcing it
     * VISIBLE would show what TikTok had hidden, and margins left standing hold space in
     * every layout.
     */
    @Test public void aCellComesBackWithTheVisibilityAndMarginsItHad() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            LinearLayout list = new LinearLayout(activity);
            View item = new View(activity);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(300, 420);
            params.setMargins(12, 8, 12, 8);
            list.addView(item, params);
            item.setVisibility(View.INVISIBLE);

            Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(true);
            SuggestedAccountCells.onBind(new Cell(item));
            LinearLayout.LayoutParams collapsed = (LinearLayout.LayoutParams) item.getLayoutParams();
            assertEquals(View.GONE, item.getVisibility());
            assertEquals("the collapsed cell kept a margin", 0, collapsed.topMargin);
            assertEquals(0, collapsed.leftMargin + collapsed.rightMargin + collapsed.bottomMargin);

            Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(false);
            SuggestedAccountCells.onBind(new Cell(item));
            LinearLayout.LayoutParams restored = (LinearLayout.LayoutParams) item.getLayoutParams();
            assertEquals("a cell TikTok had hidden was made visible", View.INVISIBLE, item.getVisibility());
            assertEquals(12, restored.leftMargin);
            assertEquals(8, restored.topMargin);
            assertEquals(12, restored.rightMargin);
            assertEquals(8, restored.bottomMargin);
            assertEquals(300, restored.width);
            assertEquals(420, restored.height);
        }
    }

    /** Negative margins are real layout values, including -1, and survive repeated binds. */
    @Test public void aCellComesBackWithNegativeMarginsAfterRepeatedBinds() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            LinearLayout list = new LinearLayout(activity);
            for (int left : new int[]{-1, -12}) {
                View item = new View(activity);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(300, 420);
                params.setMargins(left, -8, 12, -4);
                list.addView(item, params);
                Cell cell = new Cell(item);

                Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(true);
                SuggestedAccountCells.onBind(cell);
                SuggestedAccountCells.onBind(cell);
                assertEquals(0, params.leftMargin);
                assertEquals(0, params.topMargin);

                Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(false);
                SuggestedAccountCells.onBind(cell);
                assertEquals(left, params.leftMargin);
                assertEquals(-8, params.topMargin);
                assertEquals(12, params.rightMargin);
                assertEquals(-4, params.bottomMargin);
                assertEquals(300, params.width);
                assertEquals(420, params.height);
                assertEquals(View.VISIBLE, item.getVisibility());
            }
        }
    }

    /** A cell that was never collapsed is left exactly as TikTok bound it. */
    @Test public void aCellNeverCollapsedIsNotTouchedWhenTheSwitchIsOff() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            FrameLayout list = new FrameLayout(activity);
            View item = new View(activity);
            list.addView(item, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 200));
            item.setVisibility(View.INVISIBLE);

            Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(false);
            assertFalse(SuggestedAccountCells.apply(item, false));
            assertEquals("a cell nobody collapsed was made visible", View.INVISIBLE, item.getVisibility());
            assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, item.getLayoutParams().width);
            assertEquals(200, item.getLayoutParams().height);
        }
    }

    /** An object that is not a ViewHolder, or a cell with no view yet, is left alone. */
    @Test public void aCellWithoutAViewIsSkipped() {
        Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(true);
        SuggestedAccountCells.onBind(new Object());
        SuggestedAccountCells.onBind(new Cell(null));
        assertTrue(true);
    }

    /** What the Following tab's Trending creators request answers, with SuperAccountList's getter. */
    public static final class Answer {
        private final List<Object> users;

        Answer(int count) {
            users = new ArrayList<>(Collections.nCopies(count, new Object()));
        }

        public List<Object> getUserList() {
            return users;
        }
    }

    /** #449: with the switch off the Following tab gets TikTok's answer back as it came. */
    @Test public void theFollowingTabKeepsTrendingCreatorsWhileTheSwitchIsOff() {
        Answer answer = new Answer(12);
        assertSame(answer, SuggestedAccountCells.followingTabCreators(answer));
        assertNull(SuggestedAccountCells.followingTabCreators(null));
    }

    /**
     * #449: with the switch on the answer comes back empty, so TikTok's own no-suggestions branch
     * hides the grid and its Trending creators title. One whose list can't be read goes too.
     */
    @Test public void theFollowingTabGetsNoTrendingCreatorsWhileTheSwitchIsOn() {
        Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(true);
        assertNull(SuggestedAccountCells.followingTabCreators(new Answer(12)));
        assertNull(SuggestedAccountCells.followingTabCreators(new Object()));
        assertNull(SuggestedAccountCells.followingTabCreators(null));
    }

    /** Pause Hushfeed puts TikTok's Trending creators back without touching the saved switch. */
    @Test public void pausedTheFollowingTabKeepsTrendingCreators() {
        Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS.save(true);
        Answer answer = new Answer(3);
        PausedProcess.set(true);
        try {
            assertSame(answer, SuggestedAccountCells.followingTabCreators(answer));
        } finally {
            PausedProcess.set(false);
        }
        assertNull(SuggestedAccountCells.followingTabCreators(answer));
    }
}
