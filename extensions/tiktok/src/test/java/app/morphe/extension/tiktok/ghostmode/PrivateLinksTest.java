/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.ghostmode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.preference.Preference;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsPagesTest.PageActivity;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.TikTokPreferenceFragment;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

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
import org.robolectric.shadows.ShadowLog;
import org.robolectric.shadows.ShadowToast;

/**
 * Open shared links privately (#613): a TikTok link from another app reaches TikTok without the
 * parts that name who shared it, and a short link is opened on the phone, once, before TikTok gets
 * the full link it points to.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PrivateLinksTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String POST = "https://www.tiktok.com/@some.user/video/7301234567890123456";
    private static final String SHARED_POST = POST
            + "?_r=1&_t=ZT-8abcdEFG&u_code=dk1h2l3m&share_app_id=1233&is_from_webapp=1&sender_device=pc"
            + "&web_id=7300000000000000001&lang=en";
    private static final String SHORT = "https://vm.tiktok.com/ZMh1a2b3c/";

    private boolean installed;
    private PrivateLinks.Hop hop;
    private Executor opener;
    private PrivateLinks.Starter starter;
    private final List<Intent> started = new ArrayList<>();
    private final List<String> hops = new ArrayList<>();

    @Before public void setUp() {
        installed = SettingsStatus.ghostModePrivateLinksEnabled;
        hop = PrivateLinks.hop;
        opener = PrivateLinks.opener;
        starter = PrivateLinks.starter;
        PrivateLinks.opener = Runnable::run;
        PrivateLinks.starter = started::add;
        PrivateLinks.resetForTests();
        on();
        ShadowLog.clear();
    }

    @After public void tearDown() {
        PausedProcess.set(false);
        SettingsStatus.ghostModePrivateLinksEnabled = installed;
        PrivateLinks.hop = hop;
        PrivateLinks.opener = opener;
        PrivateLinks.starter = starter;
        PrivateLinks.resetForTests();
        Settings.GHOST_MODE.resetToDefault();
        Settings.GHOST_PRIVATE_LINKS.resetToDefault();
        Utils.setActivity(null);
    }

    private static void on() {
        SettingsStatus.ghostModePrivateLinksEnabled = true;
        Settings.GHOST_MODE.save(true);
        Settings.GHOST_PRIVATE_LINKS.save(true);
    }

    private static Intent view(String link) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(link));
    }

    private static void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void theSwitchStartsOffUnderGhostMode() {
        assertEquals(Boolean.FALSE, Settings.GHOST_PRIVATE_LINKS.defaultValue);
        assertEquals(List.of(Settings.GHOST_MODE), Settings.GHOST_PRIVATE_LINKS.getParentSettings());
    }

    @Test public void aPostOrProfileKeepsOnlyItsAddress() {
        PrivateLinks.Cleaned post = PrivateLinks.cleaned(SHARED_POST);
        assertEquals(POST, post.link);
        assertEquals("4 who shared it, 3 share tracking, 1 other", post.summary());

        PrivateLinks.Cleaned profile = PrivateLinks.cleaned("https://www.tiktok.com/@some.user?_t=ZT-8abc&_r=1#tab");
        assertEquals("https://www.tiktok.com/@some.user", profile.link);
        assertEquals("1 who shared it, 1 share tracking", profile.summary());

        assertEquals("https://www.tiktok.com/@some.user/photo/7301234567890123457/",
                PrivateLinks.cleaned("https://www.tiktok.com/@some.user/photo/7301234567890123457/?u_code=x").link);
        assertEquals("https://m.tiktok.com/v/7301234567890123456.html",
                PrivateLinks.cleaned("https://m.tiktok.com/v/7301234567890123456.html?u_code=x&region=US").link);
        assertEquals("https://www.tiktok.com/share/video/7301234567890123456",
                PrivateLinks.cleaned("https://www.tiktok.com/share/video/7301234567890123456?sec_user_id=MS4w").link);
    }

    @Test public void anotherPageLosesOnlyTheSharersPartsAndKeepsTheRestAsItCame() {
        PrivateLinks.Cleaned music = PrivateLinks.cleaned(
                "https://www.tiktok.com/music/some-song-7301234567890123456?q=a%20b&%75_code=x&lang=en&utm_source=copy&x=%2F#top");
        assertEquals("https://www.tiktok.com/music/some-song-7301234567890123456?q=a%20b&lang=en&x=%2F#top", music.link);
        assertEquals("1 who shared it, 1 share tracking", music.summary());

        String plain = "https://www.tiktok.com/tag/cats?lang=en";
        PrivateLinks.Cleaned untouched = PrivateLinks.cleaned(plain);
        assertSame("nothing to drop hands back the link as it came", plain, untouched.link);
        assertTrue(untouched.dropped.isEmpty());
        assertTrue(PrivateLinks.cleaned(POST + "#comments").dropped.isEmpty());
    }

    @Test public void onlyTikTokWebLinksAreTakenAndShortOnesAreKnown() {
        assertTrue(PrivateLinks.isTikTokWeb(Uri.parse("https://www.tiktok.com/@a")));
        assertTrue(PrivateLinks.isTikTokWeb(Uri.parse("http://m.tiktok.com/v/1.html")));
        assertTrue(PrivateLinks.isTikTokWeb(Uri.parse("https://tiktok.com/@a")));
        assertFalse(PrivateLinks.isTikTokWeb(Uri.parse("snssdk1233://aweme/detail/1")));
        assertFalse(PrivateLinks.isTikTokWeb(Uri.parse("https://nottiktok.com/@a")));
        assertFalse(PrivateLinks.isTikTokWeb(Uri.parse("https://tiktok.com.example.net/@a")));

        assertTrue(PrivateLinks.isShort(SHORT));
        assertTrue(PrivateLinks.isShort("https://vt.tiktok.com/ZSabcd123/"));
        assertTrue(PrivateLinks.isShort("https://www.tiktok.com/t/ZT8abcdEF/"));
        assertFalse(PrivateLinks.isShort("https://www.tiktok.com/t/ab/"));
        assertFalse(PrivateLinks.isShort(POST));
    }

    @Test public void aFullLinkIsCleanedWhereItLiesAndTheLogNamesOnlyKinds() {
        Intent intent = view(SHARED_POST);
        PrivateLinks.onNewLink(intent);
        assertEquals(POST, intent.getDataString());
        assertEquals(Intent.ACTION_VIEW, intent.getAction());
        assertTrue(started.isEmpty());
        String line = logged("Open shared links privately: dropped ");
        assertEquals("Open shared links privately: dropped 4 who shared it, 3 share tracking, 1 other", line);

        Activity activity = Robolectric.buildActivity(Activity.class, view(SHARED_POST)).get();
        PrivateLinks.onLinkScreenCreate(activity);
        assertEquals("the screen's own start link too", POST, activity.getIntent().getDataString());
    }

    @Test public void theStartupCheckSkipsAShortLinkAndCleansAFullOne() {
        Intent shortLink = view(SHORT);
        assertTrue(PrivateLinks.holdStartupLink(shortLink));
        assertEquals("the screen opens it, so it stays for the screen", SHORT, shortLink.getDataString());
        assertTrue(hops.isEmpty());

        Intent full = view(SHARED_POST);
        assertFalse(PrivateLinks.holdStartupLink(full));
        assertEquals(POST, full.getDataString());
        assertFalse(PrivateLinks.holdStartupLink(view("snssdk1233://aweme/detail/1")));
        assertFalse(PrivateLinks.holdStartupLink(null));
    }

    @Test public void aShortLinkIsOpenedOnThePhoneAndTikTokGetsTheCleanedFullLink() {
        PrivateLinks.hop = link -> {
            hops.add(link);
            return SHARED_POST;
        };
        Intent intent = view("http://vm.tiktok.com/ZMh1a2b3c/");
        intent.addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY);
        PrivateLinks.onNewLink(intent);
        assertEquals("TikTok gets nothing to look up meanwhile", Intent.ACTION_MAIN, intent.getAction());
        assertNull(intent.getData());
        idle();

        assertEquals("one hop, over HTTPS", List.of(SHORT), hops);
        assertEquals(1, started.size());
        Intent handed = started.get(0);
        assertEquals(Intent.ACTION_VIEW, handed.getAction());
        assertEquals(POST, handed.getDataString());
        assertTrue(handed.getBooleanExtra(PrivateLinks.HANDED_OVER, false));
        assertEquals(RuntimeEnvironment.getApplication().getPackageName(), handed.getPackage());
        int wanted = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP;
        assertEquals(wanted, handed.getFlags() & wanted);
        assertEquals(0, handed.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY);
        String line = logged("Open shared links privately: opened a short link");
        assertEquals("Open shared links privately: opened a short link on this phone, dropped 4 who shared it, "
                + "3 share tracking, 1 other", line);
        assertFalse("the log never holds the link", line.contains("vm.tiktok") || line.contains("some.user"));

        // What it hands TikTok comes back through the same hooks, and is left as it is.
        PrivateLinks.onNewLink(handed);
        assertEquals(POST, handed.getDataString());
        assertTrue(PrivateLinks.holdStartupLink(view(SHORT)));
        Intent again = new Intent(handed).setData(Uri.parse(SHORT));
        assertFalse("a short link handed over is TikTok's to open", PrivateLinks.holdStartupLink(again));
        PrivateLinks.onNewLink(again);
        idle();
        assertEquals(1, hops.size());
        assertEquals(1, started.size());
    }

    @Test public void aShortLinkThatCantBeOpenedHereGoesToTikTokAsItCameWithAToast() {
        PrivateLinks.hop = link -> {
            throw new IOException("vm.tiktok.com answered 403 for " + link);
        };
        PrivateLinks.onNewLink(view(SHORT));
        idle();
        assertEquals(1, started.size());
        Intent handed = started.get(0);
        assertEquals(SHORT, handed.getDataString());
        assertEquals(Intent.ACTION_VIEW, handed.getAction());
        assertTrue(handed.getBooleanExtra(PrivateLinks.HANDED_OVER, false));
        assertEquals("Link opened the usual way", ShadowToast.getTextOfLatestToast());
        String line = logged("Open shared links privately: a short link couldn't be opened");
        assertTrue(line, line.contains("(IOException)"));
        assertFalse("the log never holds the link or the host", line.contains("vm.tiktok"));

        // A redirect anywhere but a full TikTok page is a failure too.
        for (String elsewhere : new String[]{"https://example.com/@a/video/1", "http://www.tiktok.com/@a/video/1",
                "https://vt.tiktok.com/ZSabcd123/", null}) {
            PrivateLinks.hop = link -> elsewhere;
            PrivateLinks.onNewLink(view(SHORT));
            idle();
            assertEquals(String.valueOf(elsewhere), SHORT, started.get(started.size() - 1).getDataString());
        }
        assertEquals(5, started.size());
    }

    @Test public void withNoThreadToOpenItTheShortLinkGoesStraightToTikTok() {
        PrivateLinks.opener = task -> {
            throw new RejectedExecutionException("no thread");
        };
        PrivateLinks.hop = link -> {
            hops.add(link);
            return POST;
        };
        PrivateLinks.onNewLink(view(SHORT));
        assertEquals(1, started.size());
        assertEquals(SHORT, started.get(0).getDataString());
        assertTrue(hops.isEmpty());
    }

    @Test public void aShortLinkBeingOpenedIsntOpenedTwice() {
        List<Runnable> waiting = new ArrayList<>();
        PrivateLinks.opener = waiting::add;
        PrivateLinks.hop = link -> {
            hops.add(link);
            return POST;
        };
        PrivateLinks.onNewLink(view(SHORT));
        PrivateLinks.onNewLink(view(SHORT));
        assertEquals(1, waiting.size());
        waiting.get(0).run();
        idle();
        assertEquals(1, started.size());
        PrivateLinks.onNewLink(view(SHORT));
        assertEquals("once it's handed over, the next tap opens it again", 2, waiting.size());
    }

    @Test public void offPausedOrNotInTheBuildLeavesEveryLinkToTikTok() {
        PrivateLinks.hop = link -> {
            hops.add(link);
            return POST;
        };
        Runnable[] offs = {
                () -> Settings.GHOST_PRIVATE_LINKS.save(false),
                () -> Settings.GHOST_MODE.save(false),
                () -> SettingsStatus.ghostModePrivateLinksEnabled = false,
                () -> PausedProcess.set(true),
        };
        for (Runnable off : offs) {
            on();
            PausedProcess.set(false);
            off.run();
            Intent full = view(SHARED_POST);
            PrivateLinks.onNewLink(full);
            assertEquals(SHARED_POST, full.getDataString());
            Intent shortLink = view(SHORT);
            assertFalse(PrivateLinks.holdStartupLink(shortLink));
            PrivateLinks.onNewLink(shortLink);
            assertEquals(SHORT, shortLink.getDataString());
            assertEquals(Intent.ACTION_VIEW, shortLink.getAction());
        }
        idle();
        assertTrue(hops.isEmpty());
        assertTrue(started.isEmpty());
    }

    @Test public void theRowSitsUnderGhostModeWithTheRedMarkOnlyWhenPatched() throws Exception {
        boolean ghost = SettingsStatus.ghostModeEnabled;
        SettingsStatus.ghostModeEnabled = true;
        try {
            SettingsStatus.ghostModePrivateLinksEnabled = false;
            try (var owner = Robolectric.buildActivity(PageActivity.class).setup().visible()) {
                assertNull(privacy(owner.get()).findPreference(Settings.GHOST_PRIVATE_LINKS.key));
            }
            SettingsStatus.ghostModePrivateLinksEnabled = true;
            try (var owner = Robolectric.buildActivity(PageActivity.class).setup().visible()) {
                TikTokPreferenceFragment page = privacy(owner.get());
                Preference row = page.findPreference(Settings.GHOST_PRIVATE_LINKS.key);
                assertNotNull(row);
                assertEquals("Open shared links privately", String.valueOf(row.getTitle()));
                String summary = String.valueOf(row.getSummary());
                assertTrue(summary, summary.startsWith("A TikTok link you open from another app loses the parts"));
                assertTrue(summary, summary.endsWith("Needs Ghost mode on."));
                assertTrue("it comes after Ghost mode's own row",
                        row.getOrder() > page.findPreference(Settings.GHOST_MODE.key).getOrder());
            }
        } finally {
            SettingsStatus.ghostModeEnabled = ghost;
        }
        assertTrue("a switch that changes what TikTok's servers are told carries the red mark",
                tiktokSees().contains(Settings.GHOST_PRIVATE_LINKS.key));
    }

    /** The one log line that starts with {@code start}. */
    private static String logged(String start) {
        List<String> lines = new ArrayList<>();
        for (ShadowLog.LogItem item : ShadowLog.getLogs()) {
            if (item.msg != null && item.msg.startsWith(start)) lines.add(item.msg);
        }
        assertEquals("lines starting " + start + ": " + lines, 1, lines.size());
        return lines.get(0);
    }

    private static TikTokPreferenceFragment privacy(Activity activity) {
        Utils.setContext(activity);
        Utils.setActivity(activity);
        TikTokPreferenceFragment page = new TikTokPreferenceFragment();
        Bundle arguments = new Bundle();
        arguments.putString("morphe_settings_section", "PRIVACY");
        page.setArguments(arguments);
        activity.getFragmentManager().beginTransaction().replace(android.R.id.content, page).commit();
        activity.getFragmentManager().executePendingTransactions();
        idle();
        return page;
    }

    /** RowMarks' set of marked keys; it's package-private to the settings pages. */
    @SuppressWarnings("unchecked")
    private static Set<String> tiktokSees() throws ReflectiveOperationException {
        Field field = Class.forName("app.morphe.extension.tiktok.settings.preference.RowMarks")
                .getDeclaredField("TIKTOK_SEES");
        field.setAccessible(true);
        return (Set<String>) field.get(null);
    }
}
