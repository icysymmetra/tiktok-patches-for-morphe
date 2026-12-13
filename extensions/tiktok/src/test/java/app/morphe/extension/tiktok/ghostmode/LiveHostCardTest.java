package app.morphe.extension.tiktok.ghostmode;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;

import com.bytedance.android.live.base.model.user.FollowInfo;
import com.bytedance.android.live.base.model.user.User;
import com.bytedance.android.livesdkapi.depend.model.live.Room;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

/**
 * #554: a tap on the host's pill over a LIVE watched unseen opens Hushfeed's own card of the host,
 * built from what the room already holds, with Open profile and Copy username and no Follow.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class LiveHostCardTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private Locale locale;

    @Before public void setUp() {
        locale = Locale.getDefault();
        Locale.setDefault(Locale.US);
        LiveUnseenRoomBar.resetForTests();
    }

    @After public void tearDown() {
        LiveHostCard.dismiss();
        Settings.SHOW_EXACT_COUNTS.resetToDefault();
        Locale.setDefault(locale);
        LiveUnseenRoomBar.resetForTests();
    }

    private static LiveUnseenRoomBar.Host host(String handle, long followers) {
        return new LiveUnseenRoomBar.Host("Some Host", handle, "https://images.example/avatar.webp", followers);
    }

    @Test public void theCardShowsWhatTheRoomHoldsAndHasNoFollowButton() {
        Context context = RuntimeEnvironment.getApplication();
        int[] taps = new int[3];
        LiveHostCard card = new LiveHostCard(context, host("some.host", 1_234),
                () -> taps[0]++, () -> taps[1]++, () -> taps[2]++);

        assertEquals("Some Host", card.name.getText().toString());
        assertEquals("@some.host", card.handle.getText().toString());
        assertEquals(View.VISIBLE, card.handle.getVisibility());
        assertEquals("1.2K followers", card.followers.getText().toString());
        assertEquals(View.VISIBLE, card.followers.getVisibility());
        assertEquals("Open profile", card.openProfile.getText().toString());
        assertEquals("Copy username", card.copyUsername.getText().toString());
        assertEquals(View.VISIBLE, card.openProfile.getVisibility());
        assertEquals(View.VISIBLE, card.copyUsername.getVisibility());
        List<String> words = texts(card.screen);
        assertTrue("the host's initial stands in for the picture here: " + words, words.contains("S"));
        for (String word : words) {
            assertFalse("no Follow on the card: " + words, word.toLowerCase(Locale.US).contains("follow ")
                    || word.equalsIgnoreCase("Follow") || word.equalsIgnoreCase("Following"));
        }
        assertEquals("two buttons and nothing else to press", 2, buttons(card.screen).size());

        // AMOLED black with a rounded top and square bottom, at the bottom of the dimmed room.
        GradientDrawable background = (GradientDrawable) card.card.getBackground();
        assertEquals(Color.BLACK, background.getColor().getDefaultColor());
        float[] corners = background.getCornerRadii();
        assertTrue(corners[0] > 0 && corners[2] > 0);
        assertArrayEquals(new float[]{0, 0, 0, 0}, new float[]{corners[4], corners[5], corners[6], corners[7]}, 0f);

        assertTrue(card.openProfile.performClick());
        assertTrue(card.copyUsername.performClick());
        card.card.performClick();
        assertEquals("a tap on the card itself closes nothing", 0, taps[2]);
        card.screen.performClick();
        assertArrayEquals(new int[]{1, 1, 1}, taps);
    }

    @Test public void followerCountsAreShortenedOrWholeAndLeftOutWhenTheRoomDoesntSay() {
        Context context = RuntimeEnvironment.getApplication();
        assertNull(LiveHostCard.followers(context, 0));
        assertNull(LiveHostCard.followers(context, -1));
        assertEquals("1 follower", LiveHostCard.followers(context, 1));
        assertEquals("999 followers", LiveHostCard.followers(context, 999));
        assertEquals("never rounded up", "1.9K followers", LiveHostCard.followers(context, 1_999));
        assertEquals("12.3M followers", LiveHostCard.followers(context, 12_345_678));
        Settings.SHOW_EXACT_COUNTS.save(true);
        assertEquals("1,234 followers", LiveHostCard.followers(context, 1_234));

        LiveHostCard card = new LiveHostCard(context, host("some.host", 0), () -> { }, () -> { }, () -> { });
        assertEquals(View.GONE, card.followers.getVisibility());
    }

    @Test public void aHostWithNoUsernameHasNothingToOpenOrCopy() {
        Context context = RuntimeEnvironment.getApplication();
        LiveHostCard none = new LiveHostCard(context, host(null, 5), () -> { }, () -> { }, () -> { });
        assertEquals(View.GONE, none.handle.getVisibility());
        assertEquals(View.GONE, none.openProfile.getVisibility());
        assertEquals(View.GONE, none.copyUsername.getVisibility());
        assertNull(LiveHostCard.username(host("  ", 0)));

        // A username that makes no profile link can still be copied.
        LiveHostCard odd = new LiveHostCard(context, host("two words", 0), () -> { }, () -> { }, () -> { });
        assertEquals(View.GONE, odd.openProfile.getVisibility());
        assertEquals(View.VISIBLE, odd.copyUsername.getVisibility());
    }

    @Test public void openProfileOpensTheHostsProfileInTikTokAndClosesTheCard() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        try {
            assertTrue(LiveHostCard.showOver(activity, host("some.host", 1_234)));
            Dialog dialog = LiveHostCard.shownForTests();
            assertNotNull(dialog);
            assertTrue(dialog.isShowing());
            assertNull("the card is no screen of its own over the room",
                    Shadows.shadowOf(activity).getNextStartedActivity());

            assertTrue(button(dialog, "Open profile").performClick());
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertFalse(dialog.isShowing());
            Intent started = Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull(started);
            assertEquals(Intent.ACTION_VIEW, started.getAction());
            assertEquals("https://www.tiktok.com/@some.host", started.getDataString());
            assertEquals(activity.getPackageName(), started.getPackage());
            assertTrue("leaving for the profile isn't leaving TikTok",
                    (started.getFlags() & Intent.FLAG_ACTIVITY_NO_USER_ACTION) != 0);
        } finally {
            activity.finish();
        }
    }

    @Test public void copyUsernameCopiesItWithoutTheAtAndClosesTheCard() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        try {
            assertTrue(LiveHostCard.showOver(activity, host(" some.host ", 0)));
            Dialog dialog = LiveHostCard.shownForTests();
            assertTrue(button(dialog, "Copy username").performClick());
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertFalse(dialog.isShowing());
            ClipboardManager clipboard = (ClipboardManager) RuntimeEnvironment.getApplication()
                    .getSystemService(Context.CLIPBOARD_SERVICE);
            assertEquals("some.host", clipboard.getPrimaryClip().getItemAt(0).getText().toString());
            assertEquals("Username copied", ShadowToast.getTextOfLatestToast());
            assertNull("nothing opened", Shadows.shadowOf(activity).getNextStartedActivity());
        } finally {
            activity.finish();
        }
    }

    @Test public void aNewCardReplacesTheOldOneAndDismissClosesIt() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        try {
            assertTrue(LiveHostCard.showOver(activity, host("some.host", 0)));
            Dialog first = LiveHostCard.shownForTests();
            assertTrue(LiveHostCard.showOver(activity, host("other.host", 0)));
            assertFalse("one card at a time", first.isShowing());
            Dialog second = LiveHostCard.shownForTests();
            assertTrue(second.isShowing());
            LiveHostCard.dismiss();
            assertFalse(second.isShowing());
            assertNull(LiveHostCard.shownForTests());
            assertFalse("no host, no card", LiveHostCard.showOver(activity, null));
        } finally {
            activity.finish();
        }
    }

    /** The count comes with the host from the room TikTok loaded, or from the room data a page holds. */
    @Test public void theFollowerCountComesWithTheHostFromTheRoom() {
        Room room = new Room();
        User owner = new User(7_000_000_001L, "Some Host");
        owner.username = "some.host";
        room.owner = owner;
        assertEquals("no follow info, no count", 0, LiveUnseenRoomBar.host(room).followers);
        owner.followInfo = new FollowInfo();
        owner.followInfo.followerCount = 5_000L;
        assertEquals(5_000L, LiveUnseenRoomBar.host(room).followers);

        String json = "{\"id_str\":\"7571234567890123456\",\"owner\":{\"id_str\":\"7000000001\","
                + "\"nickname\":\"Json Host\",\"display_id\":\"json.host\",\"follow_info\":{\"follower_count\":42}}}";
        LiveUnseenRoomBar.Host fromJson = LiveUnseenRoomBar.fromRoomJson(json, "7571234567890123456", null, false);
        assertNotNull(fromJson);
        assertEquals(42L, fromJson.followers);
        String bare = json.replace(",\"follow_info\":{\"follower_count\":42}", "");
        assertEquals(0L, LiveUnseenRoomBar.fromRoomJson(bare, "7571234567890123456", null, false).followers);
    }

    /** The card's button labeled {@code label}; the room bar's tests tap through it too. */
    static Button button(Dialog dialog, String label) {
        for (Button button : buttons(dialog.getWindow().getDecorView())) {
            if (label.contentEquals(button.getText())) return button;
        }
        throw new AssertionError("no " + label + " on the card");
    }

    private static List<Button> buttons(View root) {
        List<Button> found = new ArrayList<>();
        collect(root, found, null);
        return found;
    }

    private static List<String> texts(View root) {
        List<String> found = new ArrayList<>();
        collect(root, null, found);
        return found;
    }

    private static void collect(View view, List<Button> buttons, List<String> texts) {
        if (view instanceof Button && buttons != null) buttons.add((Button) view);
        if (view instanceof TextView && texts != null) texts.add(((TextView) view).getText().toString());
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), buttons, texts);
        }
    }
}
