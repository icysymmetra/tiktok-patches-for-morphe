/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.os.Environment;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.ss.android.ugc.aweme.profile.model.User;
import com.ss.android.ugc.profile.business.ur.following.ui.viewholder.assem.RelationUserCellAssem;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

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

import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.download.ScrollLoader;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

/**
 * Export on someone's Followers and Following lists (#549): the button reads the accounts the
 * list's own rows hold, scrolls for more only through {@link ScrollLoader}, never past the count
 * asked for, and stops at once on TikTok's anti-crawler check, its error page, anything over the
 * screen and Stop, saving what loaded with a note that the file is partial.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "en")
public class FollowListExportTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private ActivityController<Activity> owner;
    private Activity activity;
    private boolean advanced;
    private boolean button;
    private int count;
    private String format;

    /** A suggested account shown in the same list: it holds an account too, in another row type. */
    public static final class Suggestion {
        public final User user;

        Suggestion(User user) {
            this.user = user;
        }
    }

    /** TikTok's rows sit one field down in its renamed adapter, beside other lists. */
    public static final class Rows {
        final List<Object> items = new ArrayList<>();
    }

    public static final class Adapter {
        final Rows rows = new Rows();
        final List<String> headers = new ArrayList<>(List.of("Suggested for you"));
    }

    /** The list, which grows a page half a second after a scroll near its end, as TikTok's does. */
    public static final class RecyclerView extends FrameLayout {
        final Adapter adapter = new Adapter();
        final List<Long> scrolledAt = new ArrayList<>();
        int perPage = 20;
        int max = 1000;
        int added;
        /** Suggested accounts below the list's own rows keep it scrolling past its end. */
        boolean suggestionsBelow;
        Runnable afterPage;

        RecyclerView(Context context) {
            super(context);
        }

        public Adapter getAdapter() {
            return adapter;
        }

        void addFollows(int howMany) {
            for (int index = 0; index < howMany && added < max; index++) {
                added++;
                adapter.rows.items.add(new RelationUserCellAssem.Item(user("10" + added, "nasa_fan_" + added)));
            }
        }

        @Override public boolean canScrollVertically(int direction) {
            return direction > 0 && (suggestionsBelow || added < max);
        }

        @Override public void scrollBy(int x, int y) {
            scrolledAt.add(SystemClock.uptimeMillis());
            postDelayed(() -> {
                addFollows(perPage);
                if (afterPage != null) afterPage.run();
            }, 500);
        }
    }

    /** TikTok's list view models' base, by the name the export knows it by. */
    public static class AssemListViewModel {
    }

    /** The payload's has-more flag, alone in an object of its own as in TikTok's. */
    public static final class More {
        final boolean value;

        More(boolean value) {
            this.value = value;
        }
    }

    /** The state's payload: the flag beside the page cursor and other numbers. */
    public static final class Payload {
        final More more;
        final int cursor = 20;
        final boolean friends = true;
        final long time = 0L;

        Payload(boolean more) {
            this.more = new More(more);
        }
    }

    public static final class State {
        private final Payload payload;

        State(boolean more) {
            payload = new Payload(more);
        }

        public Payload getPayload() {
            return payload;
        }
    }

    public static final class ListModel extends AssemListViewModel {
        State state = new State(true);

        public State getState() {
            return state;
        }
    }

    /** The screen keeps its view model behind a lazy that makes it on first use. */
    public static final class ModelLazy {
        final ListModel model = new ListModel();
        boolean made = true;

        public boolean isInitialized() {
            return made;
        }

        public Object getValue() {
            made = true;
            return model;
        }
    }

    /** The list screen, holding the account the list belongs to and the arguments it opened with. */
    public static final class Fragment {
        private final User user;
        private final Bundle arguments = new Bundle();
        ModelLazy lists;

        Fragment(User user, String uid) {
            this.user = user;
            arguments.putString("uid", uid);
        }

        public Bundle getArguments() {
            return arguments;
        }
    }

    static User user(String uid, String handle) {
        User user = new User();
        user.uid = uid;
        user.uniqueId = handle;
        user.nickname = "Name " + handle;
        user.secUid = "sec" + uid;
        user.followStatus = 1;
        return user;
    }

    @Before public void setUp() {
        advanced = SettingsStatus.advancedDownloadsEnabled;
        button = Settings.FOLLOW_LIST_EXPORT_BUTTON.get();
        count = Settings.FOLLOW_LIST_EXPORT_COUNT.get();
        format = Settings.FOLLOW_LIST_EXPORT_FORMAT.get();
        SettingsStatus.advancedDownloadsEnabled = true;
        Settings.FOLLOW_LIST_EXPORT_BUTTON.save(true);
        Settings.FOLLOW_LIST_EXPORT_COUNT.save(0);
        Settings.FOLLOW_LIST_EXPORT_FORMAT.save("csv");
        FollowListExport.resetForTests();
        ShadowToast.reset();
        for (File file : files("tiktok-follow")) assertTrue(file.delete());
        owner = Robolectric.buildActivity(Activity.class).setup().visible().windowFocusChanged(true);
        activity = owner.get();
        idle();
    }

    @After public void tearDown() {
        FollowListExport.resetForTests();
        owner.pause().stop().destroy();
        SettingsStatus.advancedDownloadsEnabled = advanced;
        Settings.FOLLOW_LIST_EXPORT_BUTTON.save(button);
        Settings.FOLLOW_LIST_EXPORT_COUNT.save(count);
        Settings.FOLLOW_LIST_EXPORT_FORMAT.save(format);
    }

    /** @nasa's Followers screen with {@code follows} rows loaded, a suggestion and a repeat among them. */
    private RecyclerView followers(int follows, FollowLists.Kind kind) {
        return followers(follows, kind, null);
    }

    /** The same, with the screen's list view model behind {@code lists}. */
    private RecyclerView followers(int follows, FollowLists.Kind kind, ModelLazy lists) {
        FrameLayout root = new FrameLayout(activity);
        RecyclerView list = new RecyclerView(activity);
        list.addFollows(follows);
        if (follows > 0) {
            list.adapter.rows.items.add(1, new Suggestion(user("999", "suggested_account")));
            list.adapter.rows.items.add(new RelationUserCellAssem.Item(user("101", "nasa_fan_1")));
        } else {
            list.adapter.rows.items.add(new Suggestion(user("999", "suggested_account")));
        }
        root.addView(list, new ViewGroup.LayoutParams(-1, -1));
        activity.setContentView(root, new ViewGroup.LayoutParams(-1, -1));
        Fragment fragment = new Fragment(user("11", "NASA"), "11");
        fragment.lists = lists;
        FollowListExport.attach(fragment, root, kind);
        // Laid out on the next frame, a moment on.
        idleFor(50);
        return list;
    }

    private FollowListExport.Pill pill() {
        View found = activity.findViewById(android.R.id.content).findViewWithTag(FollowListExport.PILL_TAG);
        return found instanceof FollowListExport.Pill ? (FollowListExport.Pill) found : null;
    }

    private static List<File> files(String prefix) {
        File documents = RuntimeEnvironment.getApplication().getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
        List<File> found = new ArrayList<>();
        File[] all = documents == null ? null : documents.listFiles();
        if (all == null) return found;
        for (File file : all) if (file.getName().startsWith(prefix)) found.add(file);
        return found;
    }

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    /** The save runs on a thread of its own and says how it went back on the main thread. */
    private static String awaitSaid() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (FollowListExport.lastSaid == null) {
            assertTrue("the list export never said how it went", System.nanoTime() < deadline);
            Thread.sleep(10);
            idle();
        }
        return FollowListExport.lastSaid;
    }

    private static void idleFor(long millis) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    private static void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void theButtonShowsOnlyWithItsSwitchOnAndNamesTheFileType() {
        Settings.FOLLOW_LIST_EXPORT_BUTTON.save(false);
        followers(5, FollowLists.Kind.FOLLOWERS);
        assertNull("a button with the switch off", pill());

        Settings.FOLLOW_LIST_EXPORT_BUTTON.save(true);
        followers(5, FollowLists.Kind.FOLLOWERS);
        FollowListExport.Pill pill = pill();
        assertNotNull(pill);
        assertEquals(View.VISIBLE, pill.getVisibility());
        assertEquals("Export CSV", pill.getText().toString());

        Settings.FOLLOW_LIST_EXPORT_FORMAT.save("json");
        FollowListExport.refresh(activity);
        assertEquals("Export JSON", pill.getText().toString());

        Settings.FOLLOW_LIST_EXPORT_BUTTON.save(false);
        FollowListExport.refresh(activity);
        assertEquals(View.GONE, pill.getVisibility());
    }

    /** A pager keeps the other tab's list attached and shown, only moved aside. */
    @Test public void theButtonHidesWhenTheListIsSwipedAside() {
        followers(5, FollowLists.Kind.FOLLOWERS);
        View root = activity.findViewById(android.R.id.content);
        View screen = ((ViewGroup) root).getChildAt(0);
        assertTrue(screen.getWidth() > 0);
        assertEquals(View.VISIBLE, pill().getVisibility());

        screen.setTranslationX(screen.getWidth());
        FollowListExport.refresh(activity);

        assertEquals(View.GONE, pill().getVisibility());
    }

    @Test public void zeroSavesTheLoadedFollowsWithNoScroll() throws Exception {
        RecyclerView list = followers(3, FollowLists.Kind.FOLLOWERS);

        pill().performClick();
        String said = awaitSaid();

        assertTrue(said, said.startsWith("Saved 3 accounts to "));
        assertFalse(said, said.contains("\n"));
        assertTrue("it scrolled with nothing more asked for", list.scrolledAt.isEmpty());
        List<File> saved = files("tiktok-followers-nasa-");
        assertEquals(1, saved.size());
        assertTrue(saved.get(0).getName().endsWith(".csv"));
        String csv = read(saved.get(0));
        assertTrue(csv, csv.contains("nasa_fan_1") && csv.contains("nasa_fan_3"));
        assertFalse("a suggested account in the file", csv.contains("suggested_account"));
        assertEquals("the header and one line an account, each once", 4, csv.trim().split("\n").length);
    }

    @Test public void moreThanLoadedScrollsAtAPersonsPaceAndStopsAtTheCount() throws Exception {
        Settings.FOLLOW_LIST_EXPORT_COUNT.save(50);
        RecyclerView list = followers(20, FollowLists.Kind.FOLLOWERS);

        pill().performClick();
        idle();
        assertTrue(ShadowToast.showedToast("Loading more of the list"));
        assertEquals("Stop (20)", pill().getText().toString());
        idleFor(30_000);
        String said = awaitSaid();

        assertEquals("a scroll past the count asked for", 2, list.scrolledAt.size());
        long gap = list.scrolledAt.get(1) - list.scrolledAt.get(0);
        assertTrue("two pages " + gap + " ms apart", gap >= ScrollLoader.STEP_MS);
        assertTrue(said, said.startsWith("Saved 50 accounts to "));
        assertTrue(said, said.endsWith("\nOnly the first 50 are in the file."));
        String csv = read(files("tiktok-followers-nasa-").get(0));
        assertEquals(51, csv.trim().split("\n").length);
        assertTrue(csv.contains("nasa_fan_50"));
        assertFalse(csv.contains("nasa_fan_51"));
        assertEquals("Export CSV", pill().getText().toString());
    }

    /**
     * #549 on the S22: the own Followers list held 8, 60 were asked for, and the suggested
     * accounts under it kept it scrolling. TikTok says the list has no more, so the 8 are the
     * whole list, saved at once with no scroll and no word of a partial file.
     */
    @Test public void aShortListTikTokSaysHasEndedIsSavedWholeAtOnce() throws Exception {
        Settings.FOLLOW_LIST_EXPORT_COUNT.save(60);
        ModelLazy lists = new ModelLazy();
        lists.model.state = new State(false);
        RecyclerView list = followers(8, FollowLists.Kind.FOLLOWERS, lists);
        list.max = 8;
        list.suggestionsBelow = true;

        pill().performClick();
        String said = awaitSaid();

        assertTrue(said, said.startsWith("Saved 8 accounts to "));
        assertFalse(said, said.contains("\n"));
        assertTrue("it scrolled a list that had ended", list.scrolledAt.isEmpty());
        assertEquals(9, read(files("tiktok-followers-nasa-").get(0)).trim().split("\n").length);
    }

    /** The word can come with the last page: the load ends one look later and says it's whole. */
    @Test public void theLoadEndsALookAfterTikTokSaysTheListHasNoMore() throws Exception {
        Settings.FOLLOW_LIST_EXPORT_COUNT.save(500);
        ModelLazy lists = new ModelLazy();
        RecyclerView list = followers(20, FollowLists.Kind.FOLLOWERS, lists);
        list.max = 30;
        list.suggestionsBelow = true;
        list.afterPage = () -> {
            if (list.added >= list.max) lists.model.state = new State(false);
        };

        pill().performClick();
        idle();
        assertEquals(1, list.scrolledAt.size());
        idleFor(2 * ScrollLoader.STEP_MS + 100);
        String said = awaitSaid();

        assertTrue(said, said.startsWith("Saved 30 accounts to "));
        assertFalse(said, said.contains("\n"));
        assertEquals("a scroll after TikTok said the list had no more", 1, list.scrolledAt.size());
        assertEquals("Export CSV", pill().getText().toString());
    }

    /** A load that ran out of rows: TikTok's own word decides, the scroll only without it. */
    @Test public void tikToksWordDecidesWhetherAListThatRanOutIsWhole() {
        assertEquals("the S22's own Followers list", FollowLists.End.DONE, FollowListExport.bottomEnd(false, true));
        assertEquals(FollowLists.End.DONE, FollowListExport.bottomEnd(false, false));
        assertEquals("TikTok has more but sent none", FollowLists.End.FAILED, FollowListExport.bottomEnd(true, false));
        assertEquals(FollowLists.End.FAILED, FollowListExport.bottomEnd(null, true));
        assertEquals(FollowLists.End.DONE, FollowListExport.bottomEnd(null, false));
    }

    @Test public void theFlagIsReadOnlyFromAViewModelTheScreenAlreadyMade() {
        Fragment fragment = new Fragment(user("11", "NASA"), "11");
        assertNull("no view model", FollowListExport.hasMore(fragment));
        assertNull(FollowListExport.hasMore(null));

        fragment.lists = new ModelLazy();
        fragment.lists.made = false;
        assertNull(FollowListExport.hasMore(fragment));
        assertFalse("it made the view model", fragment.lists.made);

        fragment.lists.made = true;
        assertEquals(Boolean.TRUE, FollowListExport.hasMore(fragment));
        fragment.lists.model.state = new State(false);
        assertEquals(Boolean.FALSE, FollowListExport.hasMore(fragment));
    }

    /** Two objects in the payload that could each be the flag: neither is trusted. */
    @Test public void aPayloadWithTwoPossibleFlagsGivesNoAnswer() {
        assertEquals(Boolean.FALSE, FollowListExport.flagIn(new Payload(false)));
        assertNull(FollowListExport.flagIn(new Object() {
            final More one = new More(false);
            final More two = new More(true);
        }));
        assertNull(FollowListExport.flagIn(null));
    }

    @Test public void tikToksAntiCrawlerCheckStopsItAtOnce() throws Exception {
        Settings.FOLLOW_LIST_EXPORT_COUNT.save(500);
        RecyclerView list = followers(20, FollowLists.Kind.FOLLOWERS);
        pill().performClick();
        idle();
        assertEquals(1, list.scrolledAt.size());

        FollowListExport.onAntiCrawler();
        String said = awaitSaid();
        idleFor(60_000);

        assertTrue(ShadowToast.showedToast("Stopped. TikTok asked for a check."));
        assertEquals("a scroll after the check", 1, list.scrolledAt.size());
        assertTrue(said, said.startsWith("Saved 20 accounts to "));
        assertTrue(said, said.endsWith("\nIt stopped before the end of the list, so the file is partial."));
        assertEquals(1, files("tiktok-followers-nasa-").size());
    }

    @Test public void tikToksErrorPageStopsItAndSaysTheFileIsPartial() throws Exception {
        Settings.FOLLOW_LIST_EXPORT_COUNT.save(500);
        RecyclerView list = followers(20, FollowLists.Kind.FOLLOWERS);
        pill().performClick();
        idle();

        FollowListExport.onListError();
        String said = awaitSaid();
        idleFor(60_000);

        assertTrue(ShadowToast.showedToast("Stopped. TikTok showed an error."));
        assertTrue(said, said.endsWith("\nTikTok stopped answering before the end of the list, so the file is partial."));
        assertEquals(1, list.scrolledAt.size());
    }

    /** A CAPTCHA, a sign-in prompt or a sheet over the screen takes its window focus. */
    @Test public void somethingOverTheListStopsIt() throws Exception {
        Settings.FOLLOW_LIST_EXPORT_COUNT.save(500);
        RecyclerView list = followers(20, FollowLists.Kind.FOLLOWERS);
        pill().performClick();
        idle();

        owner.windowFocusChanged(false);
        idleFor(ScrollLoader.STEP_MS);
        String said = awaitSaid();

        assertTrue(ShadowToast.showedToast("Stopped. Something opened over the list."));
        assertTrue(said, said.endsWith("\nIt stopped before the end of the list, so the file is partial."));
        idleFor(60_000);
        assertEquals(1, list.scrolledAt.size());
    }

    @Test public void stopKeepsWhatLoaded() throws Exception {
        Settings.FOLLOW_LIST_EXPORT_COUNT.save(500);
        RecyclerView list = followers(20, FollowLists.Kind.FOLLOWERS);
        pill().performClick();
        idleFor(ScrollLoader.STEP_MS);
        assertEquals(2, list.scrolledAt.size());
        assertEquals("Stop (40)", pill().getText().toString());

        pill().performClick();
        String said = awaitSaid();

        assertTrue(said, said.startsWith("Saved 40 accounts to "));
        assertTrue(said, said.endsWith("\nIt stopped before the end of the list, so the file is partial."));
        idleFor(60_000);
        assertEquals(2, list.scrolledAt.size());
    }

    /** A private list draws no rows of its own, so nothing is read and no file is made. */
    @Test public void aListWithNobodyOnItSavesNothing() throws Exception {
        Settings.FOLLOW_LIST_EXPORT_COUNT.save(500);
        RecyclerView list = followers(0, FollowLists.Kind.FOLLOWERS);

        pill().performClick();
        idleFor(60_000);

        assertEquals("No accounts are showing in this list", FollowListExport.lastSaid);
        assertTrue(ShadowToast.showedToast("No accounts are showing in this list"));
        assertTrue(list.scrolledAt.isEmpty());
        assertTrue(files("tiktok-follow").isEmpty());
    }

    @Test public void theFollowingListSavesAsJsonUnderItsOwnName() throws Exception {
        Settings.FOLLOW_LIST_EXPORT_FORMAT.save("json");
        followers(2, FollowLists.Kind.FOLLOWING);

        pill().performClick();
        awaitSaid();

        List<File> saved = files("tiktok-following-nasa-");
        assertEquals(1, saved.size());
        assertTrue(saved.get(0).getName().endsWith(".json"));
        String json = read(saved.get(0));
        assertTrue(json, json.contains("nasa_fan_2"));
        assertFalse(json, json.contains("suggested_account"));
    }

    @Test public void theFileIsNamedForTheListsOwner() {
        assertEquals("nasa", FollowListExport.ownerName(new Fragment(user("11", "nasa"), "11")));
        assertEquals("nasa", FollowListExport.ownerName(new Fragment(user("11", "nasa"), "")));
        // The screen's account isn't the one the list opened for: its user ID names the file.
        assertEquals("22", FollowListExport.ownerName(new Fragment(user("11", "nasa"), "22")));
        assertEquals("33", FollowListExport.ownerName(new Fragment(null, "33")));
        assertEquals("", FollowListExport.ownerName(null));
    }

    /** The diagnostic report shows each hook that ran, so a button that never showed can be told apart. */
    @Test public void theHooksThatRanAreInTheDiagnosticReport() {
        HookStatus.clear();
        try {
            followers(2, FollowLists.Kind.FOLLOWERS);
            followers(2, FollowLists.Kind.FOLLOWING);
            FollowListExport.onAntiCrawler();
            FollowListExport.onListError();

            List<String> report = HookStatus.report();
            assertTrue(report.toString(), report.stream().anyMatch(line -> line.startsWith(FollowListExport.HOOK_FAMILY + ": 4 found")));
        } finally {
            HookStatus.clear();
        }
    }

    @Test public void theRowTypeReadIsTheOneTheFollowListCellBinds() {
        assertSame(RelationUserCellAssem.Item.class,
                FollowListExport.relationItem(RelationUserCellAssem.class.getClassLoader()));
        assertNull(FollowListExport.userIn(new Suggestion(user("1", "a"))));
        assertNotNull(FollowListExport.userIn(new RelationUserCellAssem.Item(user("1", "a"))));
    }
}
