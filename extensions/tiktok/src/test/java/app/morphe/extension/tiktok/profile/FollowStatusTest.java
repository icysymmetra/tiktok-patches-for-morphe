package app.morphe.extension.tiktok.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.os.Looper;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.method.SingleLineTransformationMethod;
import android.text.style.AbsoluteSizeSpan;
import android.util.TypedValue;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ss.android.ugc.aweme.profile.model.User;

import java.util.Locale;
import java.util.TimeZone;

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

import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.SignedInUser;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 28, qualifiers = "en")
public class FollowStatusTest {
    private ActivityController<Activity> owner;
    private Activity activity;
    private boolean previousSetting, previousJoinDate, previousVideoCount, previousStatus;
    private float previousStatWord;
    private TimeZone previousZone;

    /** 2020-01-31T23:59:59 UTC, so the month turns over an hour east of Greenwich. */
    private static final String JANUARY_2020 = "6788261090535932003";

    /** A profile header's common info, with the members the extension reads by name. */
    public static final class Profile {
        public String uid;
        public String username;
        public String nickname;
    }

    public static final class Relation {
        public Integer followStatus;
        public Integer followerStatus;
    }

    public static final class Statics {
        public Integer awemeCount;
    }

    public static final class CommonInfo {
        public Profile userProfileInfo = new Profile();
        public Relation userRelationInfo = new Relation();
        public Statics userStaticsInfo = new Statics();
    }

    /** A follow list item: TikTok's holds its account in one field of the User type. */
    public static final class Item {
        public int index;
        public User account;
    }

    @Before public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        previousSetting = Settings.SHOW_FOLLOW_STATUS.get();
        previousJoinDate = Settings.SHOW_JOIN_DATE.get();
        previousVideoCount = Settings.SHOW_PROFILE_VIDEO_COUNT.get();
        previousStatus = SettingsStatus.followStatusEnabled;
        previousZone = TimeZone.getDefault();
        previousStatWord = FollowStatus.statWordPx;
        FollowStatus.statWordPx = 0f;
        Settings.SHOW_FOLLOW_STATUS.save(true);
        Settings.SHOW_JOIN_DATE.save(false);
        Settings.SHOW_PROFILE_VIDEO_COUNT.save(false);
        SettingsStatus.followStatusEnabled = true;
        SignedInUser.idForTests = "me";
        owner = Robolectric.buildActivity(Activity.class).setup();
        activity = owner.get();
    }

    @After public void tearDown() {
        Settings.SHOW_FOLLOW_STATUS.save(previousSetting);
        Settings.SHOW_JOIN_DATE.save(previousJoinDate);
        Settings.SHOW_PROFILE_VIDEO_COUNT.save(previousVideoCount);
        SettingsStatus.followStatusEnabled = previousStatus;
        TimeZone.setDefault(previousZone);
        FollowStatus.statWordPx = previousStatWord;
        SignedInUser.idForTests = null;
        if (owner != null) owner.close();
    }

    @Test public void theRelationNumbersPickTheLabel() {
        assertEquals(FollowStatus.FOLLOWS_YOU, FollowStatus.headerLabel(0, 1));
        assertEquals(FollowStatus.FOLLOWS_YOU, FollowStatus.headerLabel(1, 1));
        assertEquals("a mutual follow follows you", FollowStatus.FOLLOWS_YOU, FollowStatus.headerLabel(2, null));
        assertEquals(FollowStatus.NOT_FOLLOWING_BACK, FollowStatus.headerLabel(1, 0));
        assertNull(FollowStatus.headerLabel(0, 0));
        assertNull(FollowStatus.headerLabel(null, null));

        assertEquals(FollowStatus.NOT_FOLLOWING_BACK, FollowStatus.listLabel(1, 0));
        assertNull("a list doesn't repeat Follows you on every follower", FollowStatus.listLabel(0, 1));
        assertNull(FollowStatus.listLabel(2, 1));
        assertNull(FollowStatus.listLabel(1, 1));
        assertNull(FollowStatus.listLabel(null, null));
    }

    @Test public void theHandleMatchesWithOrWithoutItsAtSignAndBadges() {
        assertTrue(FollowStatus.isHandle("@nasa", "nasa"));
        assertTrue(FollowStatus.isHandle("nasa", "nasa"));
        assertTrue("the verified badge is a placeholder at the end", FollowStatus.isHandle("@nasa ￼", "nasa"));
        assertFalse(FollowStatus.isHandle("@nasa2", "nasa"));
        assertFalse(FollowStatus.isHandle("NASA", "nasa"));
        assertFalse(FollowStatus.isHandle("@nasa", null));
    }

    @Test public void aProfileThatFollowsYouSaysSoUnderItsHandle() {
        LinearLayout header = column();
        TextView name = text(header, "NASA");
        TextView handle = text(header, "@nasa");
        TextView bio = text(header, "Exploring the universe");

        CommonInfo info = info("1", "nasa", 0, 1);
        for (TextView item : new TextView[]{name, handle, bio}) FollowStatus.onHeaderText(item, info);
        idle();

        assertEquals(4, header.getChildCount());
        TextView label = (TextView) header.getChildAt(2);
        assertEquals(FollowStatus.LABEL_TAG, label.getTag());
        assertEquals("Follows you", label.getText().toString());
        assertEquals(View.VISIBLE, label.getVisibility());

        // A rebind of the same header reuses the label, and a profile you follow one way changes it.
        FollowStatus.onHeaderText(handle, info("1", "nasa", 1, 0));
        idle();
        assertEquals(4, header.getChildCount());
        assertEquals("Doesn't follow you back", label.getText().toString());

        FollowStatus.onHeaderText(handle, info("1", "nasa", 0, 0));
        idle();
        assertEquals(View.GONE, label.getVisibility());
    }

    @Test public void yourOwnProfileAndAnOffSwitchShowNothing() {
        LinearLayout header = column();
        TextView handle = text(header, "@me_myself");
        FollowStatus.onHeaderText(handle, info("me", "me_myself", 0, 1));
        idle();
        assertEquals(1, header.getChildCount());

        FollowStatus.onHeaderText(handle, info("2", "me_myself", 0, 1));
        idle();
        assertEquals(2, header.getChildCount());
        Settings.SHOW_FOLLOW_STATUS.save(false);
        FollowStatus.onHeaderText(handle, info("2", "me_myself", 0, 1));
        idle();
        assertEquals(View.GONE, header.getChildAt(1).getVisibility());
    }

    @Test public void anAccountsIdGivesTheMonthItWasMade() {
        long now = 1_700_000_000_000L;
        TimeZone utc = TimeZone.getTimeZone("UTC");
        // The pattern is the locale's own (Robolectric hands the skeleton back as it is), so only
        // its parts are checked: the month, then the year.
        String january = FollowStatus.joinMonth(JANUARY_2020, now, Locale.US, utc);
        assertTrue(january, january.matches("Jan\\W*2020"));
        String february = FollowStatus.joinMonth(JANUARY_2020, now, Locale.US, TimeZone.getTimeZone("GMT+01:00"));
        assertTrue(february, february.matches("Feb\\W*2020"));
        assertNull("musical.ly's short IDs carry no time", FollowStatus.joinMonth("107955", now, Locale.US, utc));
        assertNull("a time after now isn't one", FollowStatus.joinMonth(JANUARY_2020, 1_500_000_000_000L, Locale.US, utc));
        assertNull(FollowStatus.joinMonth("nasa", now, Locale.US, utc));
        assertNull(FollowStatus.joinMonth(null, now, Locale.US, utc));
    }

    /** #519: TikTok's count of a profile's videos ends the label, on your own profile too. */
    @Test public void theVideoCountEndsTheLabelOnAnyProfileYoursIncluded() {
        Locale locale = Locale.getDefault();
        Locale.setDefault(Locale.US);
        try {
            assertFalse(Settings.SHOW_PROFILE_VIDEO_COUNT.defaultValue);
            Settings.SHOW_FOLLOW_STATUS.save(false);
            Settings.SHOW_PROFILE_VIDEO_COUNT.save(true);
            LinearLayout header = column();
            TextView handle = text(header, "@nasa");
            CommonInfo info = info(JANUARY_2020, "nasa", 0, 1);
            info.userStaticsInfo.awemeCount = 1234;

            FollowStatus.onHeaderText(handle, info);
            idle();
            assertEquals(2, header.getChildCount());
            TextView label = (TextView) header.getChildAt(1);
            assertEquals("1,234 videos", label.getText().toString());

            Settings.SHOW_FOLLOW_STATUS.save(true);
            FollowStatus.onHeaderText(handle, info);
            idle();
            assertEquals("Follows you\n1,234 videos", label.getText().toString());

            info.userStaticsInfo.awemeCount = 1;
            FollowStatus.onHeaderText(handle, info);
            idle();
            assertEquals("Follows you\n1 video", label.getText().toString());

            // Your own profile has no follow label, but its count shows.
            SignedInUser.idForTests = JANUARY_2020;
            FollowStatus.onHeaderText(handle, info);
            idle();
            assertEquals("1 video", label.getText().toString());
            assertEquals(View.VISIBLE, label.getVisibility());

            // A profile TikTok sent no count for shows the rest only.
            SignedInUser.idForTests = "me";
            info.userStaticsInfo.awemeCount = null;
            FollowStatus.onHeaderText(handle, info);
            idle();
            assertEquals("Follows you", label.getText().toString());

            // Off again, the count goes.
            info.userStaticsInfo.awemeCount = 22;
            Settings.SHOW_PROFILE_VIDEO_COUNT.save(false);
            FollowStatus.onHeaderText(handle, info);
            idle();
            assertEquals("Follows you", label.getText().toString());
        } finally {
            Locale.setDefault(locale);
        }
    }

    /**
     * #519: the count read too small at the label's small print. It takes the size of the word
     * under each of the header's numbers (Followers), read as the stats bind, and the handle's own
     * size until one has. The rest of the line stays as it was.
     */
    @Test public void theVideoCountReadsAtTheSizeOfTheStatWords() {
        Locale locale = Locale.getDefault();
        Locale.setDefault(Locale.US);
        try {
            Settings.SHOW_PROFILE_VIDEO_COUNT.save(true);
            // 48.1.3's header: the name block over the stats row, each stat a box holding its
            // number over its word.
            LinearLayout header = column();
            LinearLayout names = child(header, LinearLayout.VERTICAL);
            TextView handle = text(child(names, LinearLayout.HORIZONTAL), "@nasa");
            handle.setTextSize(TypedValue.COMPLEX_UNIT_PX, 36f);
            LinearLayout followers = child(child(header, LinearLayout.HORIZONTAL), LinearLayout.VERTICAL);
            TextView number = text(followers, "97.4M");
            number.setTextSize(TypedValue.COMPLEX_UNIT_PX, 52f);
            TextView word = text(followers, "Followers");
            word.setTextSize(TypedValue.COMPLEX_UNIT_PX, 40f);
            CommonInfo info = info("1", "nasa", 0, 1);
            info.userStaticsInfo.awemeCount = 146;

            // The header is labelled before any stat bound: the count takes the handle's size.
            FollowStatus.onHeaderText(handle, info);
            idle();
            TextView label = (TextView) names.getChildAt(1);
            assertEquals(FollowStatus.LABEL_TAG, label.getTag());
            assertEquals("Follows you\n146 videos", label.getText().toString());
            assertCount(label, "146 videos", 36);
            assertEquals("the rest of the line keeps its size", 36f * 0.85f, label.getTextSize(), 0.01f);

            // A number with no word beside it changes nothing.
            LinearLayout lone = child(header, LinearLayout.VERTICAL);
            TextView bare = text(lone, "12");
            text(lone, "3");
            LocalProfileCounts.boundOlderCount(new Object(), bare, "12");
            idle();
            assertCount(label, "146 videos", 36);

            // The stats bind: the count copies the word's size, and the line its words.
            LocalProfileCounts.boundCount(new Object(), 0, 97_400_000, "", number);
            idle();
            assertCount(label, "146 videos", 40);
            assertEquals("Follows you\n146 videos", label.getText().toString());
            assertEquals(36f * 0.85f, label.getTextSize(), 0.01f);

            // The next profile's label knows the size already.
            info = info("2", "nasa", 1, 0);
            info.userStaticsInfo.awemeCount = 1;
            FollowStatus.onHeaderText(handle, info);
            idle();
            assertEquals("Doesn't follow you back\n1 video", label.getText().toString());
            assertCount(label, "1 video", 40);

            // A label with no count has nothing to size.
            Settings.SHOW_PROFILE_VIDEO_COUNT.save(false);
            FollowStatus.onHeaderText(handle, info);
            idle();
            assertEquals("Doesn't follow you back", label.getText().toString());
            CharSequence plain = label.getText();
            assertEquals(0, plain instanceof Spanned
                    ? ((Spanned) plain).getSpans(0, plain.length(), AbsoluteSizeSpan.class).length : 0);
        } finally {
            Locale.setDefault(locale);
        }
    }

    /**
     * #519: follow status, the join month and the count at the stat words' size ran past the
     * avatar on one line, which cut the count to "37…". The count now takes a line of its own,
     * still at the stat size with the rest at the label's, and the label stops being one line so
     * nothing in it is cut. A label of the count alone (@tiktok) or of no count stays one line.
     */
    @Test public void theVideoCountTakesALineOfItsOwnAfterTheRest() {
        Locale locale = Locale.getDefault();
        Locale.setDefault(Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        try {
            Settings.SHOW_JOIN_DATE.save(true);
            Settings.SHOW_PROFILE_VIDEO_COUNT.save(true);
            LinearLayout header = column();
            TextView handle = text(header, "@nasa");
            handle.setTextSize(TypedValue.COMPLEX_UNIT_PX, 36f);
            CommonInfo info = info(JANUARY_2020, "nasa", 1, 0);
            info.userStaticsInfo.awemeCount = 376;
            String joined = "Joined " + FollowStatus.joinMonth(JANUARY_2020, System.currentTimeMillis(),
                    Locale.US, TimeZone.getDefault());

            FollowStatus.onHeaderText(handle, info);
            idle();
            assertEquals(2, header.getChildCount());
            TextView label = (TextView) header.getChildAt(1);
            assertEquals("Doesn't follow you back · " + joined + "\n376 videos", label.getText().toString());
            assertCount(label, "376 videos", 36);
            assertEquals("the rest keeps the label's size", 36f * 0.85f, label.getTextSize(), 0.01f);
            assertLines(label, true);

            // The count alone, as on @tiktok's page or your own: the one line it was.
            Settings.SHOW_FOLLOW_STATUS.save(false);
            Settings.SHOW_JOIN_DATE.save(false);
            FollowStatus.onHeaderText(handle, info);
            idle();
            assertEquals("376 videos", label.getText().toString());
            assertCount(label, "376 videos", 36);
            assertLines(label, false);

            // Both parts back on: the same label takes the second line again.
            Settings.SHOW_FOLLOW_STATUS.save(true);
            Settings.SHOW_JOIN_DATE.save(true);
            FollowStatus.onHeaderText(handle, info);
            idle();
            assertEquals("Doesn't follow you back · " + joined + "\n376 videos", label.getText().toString());
            assertLines(label, true);

            // No count: one line, cut at its end if it must be, as before #519.
            Settings.SHOW_PROFILE_VIDEO_COUNT.save(false);
            FollowStatus.onHeaderText(handle, info);
            idle();
            assertEquals("Doesn't follow you back · " + joined, label.getText().toString());
            assertLines(label, false);
            assertEquals(2, header.getChildCount());
        } finally {
            Locale.setDefault(locale);
        }
    }

    /** A label of two lines keeps its line break and is never cut to one; any other is one line. */
    private static void assertLines(TextView label, boolean two) {
        if (two) {
            assertTrue("a two-line label shows every line", label.getMaxLines() > 1);
            assertNull("its line break isn't turned into a space", label.getTransformationMethod());
        } else {
            assertEquals(1, label.getMaxLines());
            assertTrue(label.getTransformationMethod() instanceof SingleLineTransformationMethod);
            assertEquals(TextUtils.TruncateAt.END, label.getEllipsize());
        }
    }

    @Test public void aStatsWordIsTheTextBesideItsNumberThatShowsNoDigit() {
        LinearLayout box = column();
        TextView number = text(box, "97.4M");
        TextView word = text(box, "Followers");
        assertSame(word, FollowStatus.statWord(number));

        // A row that holds every number hands back the word, never another number.
        LinearLayout row = column();
        TextView following = text(row, "2");
        text(row, "471M");
        TextView likes = text(row, "Likes");
        assertSame(likes, FollowStatus.statWord(following));

        // No word beside the number: nothing, and no size is kept.
        LinearLayout lone = column();
        TextView bare = text(lone, "12");
        text(lone, "3");
        assertNull(FollowStatus.statWord(bare));
        FollowStatus.statBound(bare);
        assertEquals(0f, FollowStatus.statWordPx, 0f);
        assertNull(FollowStatus.statWord(new TextView(activity)));
        assertNull(FollowStatus.statWord(null));
    }

    private static void assertCount(TextView label, String count, int px) {
        Spanned text = (Spanned) label.getText();
        AbsoluteSizeSpan[] sizes = text.getSpans(0, text.length(), AbsoluteSizeSpan.class);
        assertEquals(1, sizes.length);
        assertEquals(count, text.subSequence(text.getSpanStart(sizes[0]), text.getSpanEnd(sizes[0])).toString());
        assertEquals(px, sizes[0].getSize());
    }

    private LinearLayout child(LinearLayout parent, int orientation) {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(orientation);
        parent.addView(layout);
        return layout;
    }

    @Test public void theJoinDateSharesTheLabelAndShowsWithFollowStatusOff() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Settings.SHOW_JOIN_DATE.save(true);
        LinearLayout header = column();
        TextView handle = text(header, "@nasa");

        FollowStatus.onHeaderText(handle, info(JANUARY_2020, "nasa", 0, 1));
        idle();
        assertEquals(2, header.getChildCount());
        TextView label = (TextView) header.getChildAt(1);
        String joined = "Joined " + FollowStatus.joinMonth(JANUARY_2020, System.currentTimeMillis(), Locale.getDefault(), TimeZone.getDefault());
        assertTrue(joined, joined.matches("Joined Jan\\W*2020"));
        assertEquals("Follows you · " + joined, label.getText().toString());

        // No follow relation leaves the date alone.
        FollowStatus.onHeaderText(handle, info(JANUARY_2020, "nasa", 0, 0));
        idle();
        assertEquals(joined, label.getText().toString());
        assertEquals(View.VISIBLE, label.getVisibility());

        Settings.SHOW_FOLLOW_STATUS.save(false);
        FollowStatus.onHeaderText(handle, info(JANUARY_2020, "nasa", 0, 1));
        idle();
        assertEquals(joined, label.getText().toString());

        // An ID with no time in it has nothing to add.
        FollowStatus.onHeaderText(handle, info("107955", "nasa", 0, 1));
        idle();
        assertEquals(View.GONE, label.getVisibility());

        // Your own profile shows neither.
        Settings.SHOW_FOLLOW_STATUS.save(true);
        SignedInUser.idForTests = JANUARY_2020;
        FollowStatus.onHeaderText(handle, info(JANUARY_2020, "nasa", 0, 1));
        idle();
        assertEquals(View.GONE, label.getVisibility());

        // Both switches off hides it.
        SignedInUser.idForTests = "me";
        FollowStatus.onHeaderText(handle, info(JANUARY_2020, "nasa", 0, 1));
        idle();
        assertEquals(View.VISIBLE, label.getVisibility());
        Settings.SHOW_FOLLOW_STATUS.save(false);
        Settings.SHOW_JOIN_DATE.save(false);
        FollowStatus.onHeaderText(handle, info(JANUARY_2020, "nasa", 0, 1));
        idle();
        assertEquals(View.GONE, label.getVisibility());
        assertEquals(2, header.getChildCount());
    }

    @Test public void aHandleInAHorizontalRowGetsTheLabelInTheColumnAbove() {
        LinearLayout header = column();
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        header.addView(row);
        TextView handle = text(row, "@nasa");
        text(header, "Exploring the universe");

        FollowStatus.onHeaderText(handle, info("1", "nasa", 0, 1));
        idle();

        assertEquals(1, row.getChildCount());
        assertEquals(3, header.getChildCount());
        assertEquals(FollowStatus.LABEL_TAG, header.getChildAt(1).getTag());
    }

    @Test public void aLayoutThatIsntALinearLayoutGetsNothing() {
        // Deeper than the label ever climbs, so no LinearLayout of the window's own is in reach.
        FrameLayout outer = new FrameLayout(activity);
        activity.setContentView(outer);
        FrameLayout header = outer;
        for (int depth = 0; depth < 4; depth++) {
            FrameLayout inner = new FrameLayout(activity);
            header.addView(inner);
            header = inner;
        }
        TextView handle = new TextView(activity);
        handle.setText("@nasa");
        header.addView(handle);

        FollowStatus.onHeaderText(handle, info("1", "nasa", 0, 1));
        idle();

        assertEquals(0, labels(activity.getWindow().getDecorView()));
    }

    @Test public void aFollowListCellMarksOnlyWhoDoesntFollowBackAndARecycledCellLetsGo() {
        LinearLayout cell = column();
        LinearLayout names = new LinearLayout(activity);
        names.setOrientation(LinearLayout.VERTICAL);
        cell.addView(names);
        TextView nickname = text(names, "Jo");
        TextView handle = text(names, "jo.smith");

        FollowStatus.onRelationCell(cell, item(user("5", "jo.smith", "Jo", 1, 0)));
        idle();
        assertEquals(3, names.getChildCount());
        TextView label = (TextView) names.getChildAt(2);
        assertEquals("Doesn't follow you back", label.getText().toString());

        // The same cell, recycled for a mutual friend.
        nickname.setText("Sam");
        handle.setText("sam");
        FollowStatus.onRelationCell(cell, item(user("6", "sam", "Sam", 2, 1)));
        idle();
        assertEquals(View.GONE, label.getVisibility());

        // An item with no account in it does nothing at all.
        FollowStatus.onRelationCell(cell, new Object());
        idle();
        assertEquals(3, names.getChildCount());
    }

    @Test public void aFollowListCellWithoutALinearLayoutLeavesThePageAlone() {
        // The page around the list is a vertical column, within the label's climb from the name.
        LinearLayout page = column();
        FrameLayout cell = new FrameLayout(activity);
        page.addView(cell);
        TextView handle = new TextView(activity);
        handle.setText("jo.smith");
        cell.addView(handle);

        FollowStatus.onRelationCell(cell, item(user("5", "jo.smith", "Jo", 1, 0)));
        idle();

        assertEquals(1, page.getChildCount());
        assertEquals(0, labels(activity.getWindow().getDecorView()));
    }

    @Test public void theListItemsAccountIsFoundByItsType() {
        User account = user("5", "jo.smith", "Jo", 1, 0);
        assertSame(account, FollowStatus.userOf(item(account)));
        assertNull(FollowStatus.userOf(new Object()));
        assertNull(FollowStatus.userOf(null));
    }

    private static int labels(View view) {
        if (FollowStatus.LABEL_TAG.equals(view.getTag())) return 1;
        if (!(view instanceof android.view.ViewGroup)) return 0;
        android.view.ViewGroup group = (android.view.ViewGroup) view;
        int count = 0;
        for (int index = 0; index < group.getChildCount(); index++) count += labels(group.getChildAt(index));
        return count;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        activity.setContentView(layout);
        return layout;
    }

    private TextView text(LinearLayout parent, String value) {
        TextView view = new TextView(activity);
        view.setText(value);
        parent.addView(view);
        return view;
    }

    private static CommonInfo info(String uid, String username, int followStatus, int followerStatus) {
        CommonInfo info = new CommonInfo();
        info.userProfileInfo.uid = uid;
        info.userProfileInfo.username = username;
        info.userRelationInfo.followStatus = followStatus;
        info.userRelationInfo.followerStatus = followerStatus;
        return info;
    }

    private static User user(String uid, String handle, String nickname, int followStatus, int followerStatus) {
        User user = new User();
        user.uid = uid;
        user.uniqueId = handle;
        user.nickname = nickname;
        user.followStatus = followStatus;
        user.followerStatus = followerStatus;
        return user;
    }

    private static Item item(User account) {
        Item item = new Item();
        item.account = account;
        return item;
    }

    private static void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }
}
