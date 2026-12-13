/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.app.Activity;
import android.os.Environment;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.ss.android.ugc.aweme.feed.model.Aweme;
import com.ss.android.ugc.aweme.profile.model.User;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

/**
 * Save whole profile (#549): the details file holds what anyone viewing the profile sees and
 * nothing a sign-in holds, every file goes in one folder named for the account, only the
 * account's own posts are taken from its grid, and the load stops before anything is saved when
 * something opens over the profile or it's left.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "en")
public class WholeProfileSaveTest {
    private static final String UID = "6812345678901234567";
    private static final String VIDEO_PATH = "DCIM/WholeProfileSaveTest";

    @Rule public final SettingsContextRule settings = new SettingsContextRule();
    private ActivityController<Activity> owner;
    private Activity activity;
    private boolean previousStatus;

    /** A picture's web addresses, the way TikTok's UrlModel hands them over. */
    public static final class Address {
        private final List<String> urls;

        Address(String... urls) {
            this.urls = List.of(urls);
        }

        public List<String> getUrlList() {
            return urls;
        }
    }

    /** TikTok's User model with what the details file reads, and values it must never write. */
    public static final class Account {
        public String uid = UID;
        public String uniqueId = "nasa";
        public String nickname = "NASA";
        public String secUid = "MS4wLjABAAAAnasa";
        public String signature = "Exploring the universe\nand \"more\"";
        public String bioUrl = "https://www.nasa.gov";
        public String bioEmail = " ";
        public int followerCount = 1_000_000;
        public int followingCount = 50;
        public int friendCount = 3;
        public int awemeCount = 4000;
        public long totalFavorited = 123_456_789_012L;
        public boolean isSecret;
        public String customVerify = "";
        public String enterpriseVerifyReason = "NASA official";
        public String region = "US";
        public Long _createTime = 1_262_304_000L;
        public Address avatarLarger = new Address("https://p16.example.com/larger.jpeg");
        public Address avatarThumb = new Address("https://p16.example.com/thumb.jpeg");
        public List<Object> coverUrls = new ArrayList<>(List.of(new Address("https://p16.example.com/cover.jpeg")));
        /** The banner the account set, TikTok's profile background picture (#549). */
        public List<String> profileBackgroundImageUrlList = new ArrayList<>(List.of("https://p16.example.com/banner.jpeg"));
        public String youTubeRefreshToken = "a-refresh-token";
        public String bindPhone = "+15550100";
        public String email = "someone@example.com";
    }

    /** A grid cell's post: its id, its author and whether it's an ad. */
    public static final class Post extends Aweme {
        final String aid;
        public final User author;
        boolean ad;

        Post(String aid, String authorUid) {
            this.aid = aid;
            this.author = new User();
            this.author.uid = authorUid;
        }

        @Override public String getAid() { return aid; }
        @Override public boolean isAd() { return ad; }
    }

    @Before public void setUp() {
        previousStatus = SettingsStatus.advancedDownloadsEnabled;
        SettingsStatus.advancedDownloadsEnabled = true;
        WholeProfileSave.resetForTests();
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        assertTrue("an earlier save was still running", MediaJobScheduler.idle());
        owner = Robolectric.buildActivity(Activity.class).setup().visible().windowFocusChanged(true);
        activity = owner.get();
        Utils.setActivity(activity);
        idle();
        ShadowToast.reset();
    }

    @After public void tearDown() throws Exception {
        try {
            awaitSaves();
            owner.pause().stop().destroy();
            delete(new File(Environment.getExternalStorageDirectory(), VIDEO_PATH));
        } finally {
            WholeProfileSave.resetForTests();
            Utils.setActivity(null);
            SettingsStatus.advancedDownloadsEnabled = previousStatus;
            Settings.SAVE_WHOLE_PROFILE.resetToDefault();
            Settings.WHOLE_PROFILE_POSTS.resetToDefault();
            Settings.WHOLE_PROFILE_QUALITY.resetToDefault();
            Settings.DOWNLOAD_VIDEO_QUALITY.resetToDefault();
            Settings.DOWNLOAD_VIDEO_PATH.resetToDefault();
        }
    }

    private static void delete(File file) {
        File[] inside = file.listFiles();
        if (inside != null) for (File each : inside) delete(each);
        if (file.exists()) assertTrue(file.delete());
    }

    private static void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private static void idleFor(long millis) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    private static void awaitSaves() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!MediaJobScheduler.idle()) {
            assertTrue("the profile save did not finish", System.nanoTime() < deadline);
            Thread.sleep(10);
        }
        idle();
    }

    private static List<String> keys(JSONObject object) {
        List<String> keys = new ArrayList<>();
        for (Iterator<String> each = object.keys(); each.hasNext(); ) keys.add(each.next());
        return keys;
    }

    private static final List<String> KEYS = List.of("username", "display_name", "user_id", "sec_uid",
            "profile_url", "bio", "bio_url", "bio_email", "avatar_url", "cover_url", "banner_url", "followers", "following",
            "friends", "posts", "likes", "private_account", "verified", "region", "created_at", "saved_at");

    @Test public void theDetailsFileHoldsWhatAViewerSeesInAFixedOrder() throws Exception {
        String json = WholeProfileSave.details(new Account(), 1_700_000_000_000L);

        assertTrue(json, json.startsWith("{\n  \"username\": \"nasa\",\n  \"display_name\": \"NASA\",\n"));
        assertTrue(json, json.endsWith("\n}\n"));
        JSONObject details = new JSONObject(json);
        assertEquals(KEYS, keys(details));
        assertEquals(UID, details.getString("user_id"));
        assertEquals("MS4wLjABAAAAnasa", details.getString("sec_uid"));
        assertEquals("https://www.tiktok.com/@nasa", details.getString("profile_url"));
        assertEquals("Exploring the universe\nand \"more\"", details.getString("bio"));
        assertEquals("https://www.nasa.gov", details.getString("bio_url"));
        assertTrue("a blank email", details.isNull("bio_email"));
        assertEquals("the largest picture", "https://p16.example.com/larger.jpeg", details.getString("avatar_url"));
        assertEquals("https://p16.example.com/cover.jpeg", details.getString("cover_url"));
        assertEquals("https://p16.example.com/banner.jpeg", details.getString("banner_url"));
        assertEquals(1_000_000, details.getInt("followers"));
        assertEquals(50, details.getInt("following"));
        assertEquals(3, details.getInt("friends"));
        assertEquals(4000, details.getInt("posts"));
        assertEquals(123_456_789_012L, details.getLong("likes"));
        assertFalse(details.getBoolean("private_account"));
        assertEquals("NASA official", details.getString("verified"));
        assertEquals("US", details.getString("region"));
        assertEquals("2010-01-01T00:00:00Z", details.getString("created_at"));
        assertEquals("2023-11-14T22:13:20Z", details.getString("saved_at"));
        assertFalse("a sign-in token", json.contains("a-refresh-token"));
        assertFalse("a phone number", json.contains("+15550100"));
        assertFalse("an account email", json.contains("someone@example.com"));
    }

    @Test public void whatTheModelDoesNotHoldIsNullNeverAGuess() throws Exception {
        User user = new User();
        user.uid = UID;
        user.uniqueId = "nasa";

        JSONObject details = new JSONObject(WholeProfileSave.details(user, 1_700_000_000_000L));

        assertEquals(KEYS, keys(details));
        for (String key : List.of("display_name", "sec_uid", "bio", "bio_url", "bio_email", "avatar_url",
                "cover_url", "banner_url", "followers", "following", "friends", "likes", "verified", "region",
                "created_at")) {
            assertTrue(key, details.isNull(key));
        }
        assertEquals(0, details.getInt("posts"));
    }

    @Test public void anAccountTimeComesInSecondsOrMilliseconds() {
        assertEquals(Long.valueOf(1_262_304_000L), WholeProfileSave.seconds(1_262_304_000L));
        assertEquals(Long.valueOf(1_262_304_000L), WholeProfileSave.seconds(1_262_304_000_000L));
        assertNull(WholeProfileSave.seconds(0L));
        assertNull(WholeProfileSave.seconds(null));
        assertNull(WholeProfileSave.seconds("1262304000"));
    }

    @Test public void beforeAndroid10TheFolderIsTheVideoPathsOwn() {
        assertEquals("DCIM/TikTok/nasa", WholeProfileSave.folder("DCIM/TikTok", "nasa"));
        assertEquals("a slash in a name", "DCIM/TikTok/a_b", WholeProfileSave.folder("DCIM/TikTok", "a/b"));
    }

    /** Android 10 and later only take the details file in Download, so the folder goes there. */
    @Config(sdk = 29)
    @Test public void fromAndroid10TheFolderIsInDownload() {
        assertEquals("Download/TikTok/nasa", WholeProfileSave.folder("DCIM/TikTok", "nasa"));
        assertEquals("Download/Saves/nasa", WholeProfileSave.folder("Download/Saves", "nasa"));
        assertEquals("Download/Mine/nasa", WholeProfileSave.folder("Movies/Mine", "nasa"));
    }

    @Test public void theFilesComeInOrderNamedForTheAccount() {
        Post first = new Post("1", UID);
        Post second = new Post("2", UID);

        List<Object> items = WholeProfileSave.items(new Account(), List.of(first, second), 0L);

        assertEquals(6, items.size());
        WholeProfileSave.Picture picture = (WholeProfileSave.Picture) items.get(0);
        assertEquals("nasa_profile", picture.base);
        assertEquals(List.of("https://p16.example.com/larger.jpeg"), picture.urls);
        WholeProfileSave.Picture cover = (WholeProfileSave.Picture) items.get(1);
        assertEquals("nasa_cover", cover.base);
        assertEquals(List.of("https://p16.example.com/cover.jpeg"), cover.urls);
        WholeProfileSave.Picture banner = (WholeProfileSave.Picture) items.get(2);
        assertEquals("nasa_banner", banner.base);
        assertEquals(List.of("https://p16.example.com/banner.jpeg"), banner.urls);
        WholeProfileSave.Details details = (WholeProfileSave.Details) items.get(3);
        assertEquals("nasa_details.json", details.name);
        assertTrue(details.text.contains("\"username\": \"nasa\""));
        assertSame(first, items.get(4));
        assertSame(second, items.get(5));
    }

    @Test public void noPictureAndNoCoverLeaveTheDetailsAndPosts() {
        Account account = new Account();
        account.avatarLarger = null;
        account.avatarThumb = null;
        account.coverUrls = new ArrayList<>(List.of(new Address("http://p16.example.com/not-https.jpeg")));
        account.profileBackgroundImageUrlList = null;
        Post post = new Post("1", UID);

        List<Object> items = WholeProfileSave.items(account, List.of(post), 0L);

        assertEquals(2, items.size());
        assertTrue(items.get(0) instanceof WholeProfileSave.Details);
        assertSame(post, items.get(1));
        assertNull(WholeProfileSave.coverUrl(account));
    }

    @Test public void theAccountsNameIsItsUsernameThenItsNameThenItsId() {
        User user = new User();
        assertEquals("profile", WholeProfileSave.accountName(user));
        user.uid = UID;
        assertEquals(UID, WholeProfileSave.accountName(user));
        user.nickname = "NASA";
        assertEquals("NASA", WholeProfileSave.accountName(user));
        user.uniqueId = "nasa";
        assertEquals("nasa", WholeProfileSave.accountName(user));
    }

    private GridPickerTest.RecyclerView grid(Object... rows) {
        GridPickerTest.RecyclerView grid = new GridPickerTest.RecyclerView(activity);
        for (Object row : rows) grid.data.add(row);
        return grid;
    }

    @Test public void theAccountsOwnPostsComeInGridOrderEachOnce() {
        Post a = new Post("a", UID);
        Post b = new Post("b", UID);
        Post someoneElses = new Post("c", "another");
        Post ad = new Post("ad", UID);
        ad.ad = true;
        Post d = new Post("d", UID);

        GridPickerTest.RecyclerView grid = grid(a, new GridPickerTest.Row(0, b), someoneElses, ad, "a header",
                a, new Post(null, UID), new GridPickerTest.Row(2, null), d);

        assertEquals(List.of(a, b, d), WholeProfileSave.ownPosts(grid, UID));
        assertTrue(WholeProfileSave.ownPosts(new FrameLayout(activity), UID).isEmpty());
    }

    @Test public void theGridIsTheListOnScreenHoldingTheAccountsPosts() {
        LinearLayout root = new LinearLayout(activity);
        GridPickerTest.RecyclerView liked = grid(new Post("x", "another"), new Post("y", "another"));
        GridPickerTest.RecyclerView own = grid(new Post("a", UID), new Post("b", UID));
        GridPickerTest.RecyclerView hidden = grid(new Post("1", UID), new Post("2", UID), new Post("3", UID));
        hidden.setVisibility(View.GONE);
        root.addView(liked);
        root.addView(own);
        root.addView(hidden);
        activity.setContentView(root, new ViewGroup.LayoutParams(-1, -1));

        View decor = activity.getWindow().getDecorView();
        assertSame(own, WholeProfileSave.gridOf(decor, UID));
        assertNull("another account's grid", WholeProfileSave.gridOf(decor, "nobody"));
    }

    @Test public void onlyABottomShortOfWhatTheProfileHasIsAStop() {
        assertTrue(WholeProfileSave.stoppedShort(ScrollLoader.End.BOTTOM, 20, 50, 4000));
        assertFalse("the profile has no more", WholeProfileSave.stoppedShort(ScrollLoader.End.BOTTOM, 20, 50, 20));
        assertFalse("all asked for came", WholeProfileSave.stoppedShort(ScrollLoader.End.BOTTOM, 50, 50, 4000));
        assertFalse(WholeProfileSave.stoppedShort(ScrollLoader.End.ENOUGH, 50, 50, 4000));
    }

    @Test public void theBannerSaysWhereItWentOrWhatLanded() {
        String folder = "Download/TikTok/nasa";
        assertEquals("Saved the profile to Download/TikTok/nasa",
                WholeProfileSave.message(new SaveProgress.Outcome(4, 4, 0, 0), folder, null));
        assertEquals("Saved the profile to Download/TikTok/nasa\nTikTok stopped loading more posts",
                WholeProfileSave.message(new SaveProgress.Outcome(4, 4, 0, 0), folder,
                        "TikTok stopped loading more posts"));
        assertEquals("Saved 3 of 5, 2 skipped",
                WholeProfileSave.message(new SaveProgress.Outcome(5, 3, 2, 0), folder, null));
    }

    @Test public void sameQualityFollowsVideoDownloadQuality() {
        Settings.DOWNLOAD_VIDEO_QUALITY.save("1080");
        assertEquals(WholeProfileSave.SAME_QUALITY, Settings.WHOLE_PROFILE_QUALITY.get());
        assertEquals("1080", WholeProfileSave.quality());
        Settings.WHOLE_PROFILE_QUALITY.save("lowest");
        assertEquals("lowest", WholeProfileSave.quality());
    }

    @Test public void itIsOnOnlyWithAdvancedDownloadsAndItsSwitch() {
        assertFalse("on by default", WholeProfileSave.enabled());
        Settings.SAVE_WHOLE_PROFILE.save(true);
        assertTrue(WholeProfileSave.enabled());
        SettingsStatus.advancedDownloadsEnabled = false;
        assertFalse(WholeProfileSave.enabled());
    }

    /** No posts asked for: the details file lands in the account's folder without a scroll. */
    @Test public void aSaveWithNoPostsWritesTheDetailsIntoTheAccountsFolder() throws Exception {
        Settings.DOWNLOAD_VIDEO_PATH.save(VIDEO_PATH);
        Settings.WHOLE_PROFILE_POSTS.save(0);
        Account account = new Account();
        account.avatarLarger = null;
        account.avatarThumb = null;
        account.coverUrls = null;
        account.profileBackgroundImageUrlList = null;
        View button = new View(activity);
        activity.setContentView(button);

        WholeProfileSave.start(account, button);
        awaitSaves();

        File saved = new File(Environment.getExternalStorageDirectory(), VIDEO_PATH + "/nasa/nasa_details.json");
        assertTrue("no details file at " + saved, saved.isFile());
        JSONObject details = new JSONObject(new String(Files.readAllBytes(saved.toPath()), StandardCharsets.UTF_8));
        assertEquals("nasa", details.getString("username"));
        assertEquals(KEYS, keys(details));
    }

    @Test public void withoutStorageBeforeAndroid10NothingStarts() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .denyPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE);

        WholeProfileSave.start(new Account(), new View(activity));
        idle();

        assertEquals("Allow storage for TikTok to save profile pictures", ShadowToast.getTextOfLatestToast());
        assertTrue(MediaJobScheduler.idle());
    }

    /** The sheet is still open: the save waits for it, a second tap is told so, and it gives up in time. */
    @Test public void aSecondTapWaitsItsTurnAndAnOpenSheetGivesUp() {
        owner.windowFocusChanged(false);
        idle();

        WholeProfileSave.start(new Account(), new View(activity));
        WholeProfileSave.start(new Account(), new View(activity));
        idle();
        assertEquals("A profile is already being saved", ShadowToast.getTextOfLatestToast());

        idleFor(WholeProfileSave.SHEET_WAIT_MS + 1);
        assertEquals("Close the share sheet and try again", ShadowToast.getTextOfLatestToast());
        assertTrue("nothing was queued", MediaJobScheduler.idle());

        ShadowToast.reset();
        WholeProfileSave.start(new Account(), new View(activity));
        idle();
        assertNull("the give-up left it busy", ShadowToast.getTextOfLatestToast());
    }

    /** A CAPTCHA or a sheet opening over the profile while its posts load stops it with nothing saved. */
    @Test public void somethingOverTheProfileStopsTheLoadWithNothingSaved() throws Exception {
        Settings.WHOLE_PROFILE_POSTS.save(10);
        Settings.DOWNLOAD_VIDEO_PATH.save(VIDEO_PATH);
        GridPickerTest.RecyclerView own = grid(new Post("a", UID), new Post("b", UID));
        activity.setContentView(own, new ViewGroup.LayoutParams(-1, -1));

        WholeProfileSave.start(new Account(), own);
        idle();
        assertEquals("Loading the profile's posts", ShadowToast.getTextOfLatestToast());

        owner.windowFocusChanged(false);
        idleFor(ScrollLoader.STEP_MS);

        assertEquals("Stopped. Something opened over the profile.", ShadowToast.getTextOfLatestToast());
        awaitSaves();
        assertFalse(new File(Environment.getExternalStorageDirectory(), VIDEO_PATH).exists());
    }

    @Test public void leavingTheProfileStopsTheLoadWithNothingSaved() throws Exception {
        Settings.WHOLE_PROFILE_POSTS.save(10);
        Settings.DOWNLOAD_VIDEO_PATH.save(VIDEO_PATH);
        GridPickerTest.RecyclerView own = grid(new Post("a", UID), new Post("b", UID));
        activity.setContentView(own, new ViewGroup.LayoutParams(-1, -1));

        WholeProfileSave.start(new Account(), own);
        idle();
        activity.setContentView(new View(activity));
        idleFor(ScrollLoader.STEP_MS);

        assertEquals("Stopped because you left the profile", ShadowToast.getTextOfLatestToast());
        awaitSaves();
        assertFalse(new File(Environment.getExternalStorageDirectory(), VIDEO_PATH).exists());
    }
}
