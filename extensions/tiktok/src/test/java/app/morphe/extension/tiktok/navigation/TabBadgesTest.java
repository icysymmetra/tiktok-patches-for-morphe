/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.View;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * The unread badges on the bottom tabs, answered in the tab icon's own visibility setters, and the
 * bubble over Inbox, answered where its show starts.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class TabBadgesTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @After public void tearDown() {
        Settings.HIDE_TAB_BADGES.resetToDefault();
        Settings.BADGE_HIDDEN_KINDS.resetToDefault();
        Settings.INBOX_HIDDEN_KINDS.resetToDefault();
        PausedProcess.set(false);
        HookStatus.clear();
    }

    /** Stand-ins for TikTok's NoticeGroupAttrs enums, which only their names identify. */
    enum ShowType { ShowDot, ShowNum }
    enum MuteType { MUTE, UN_MUTE }

    static final class Attrs {
        final ShowType showType;
        final MuteType muteType = MuteType.UN_MUTE;

        Attrs(ShowType showType) {
            this.showType = showType;
        }
    }

    /** TikTok's two maps: 4 likes and 2 comments on the count, a LIVE and a system notice on the dot. */
    private static Map<Integer, Object>[] maps() {
        Map<Integer, Object> counts = new ConcurrentHashMap<>();
        Map<Integer, Object> attrs = new ConcurrentHashMap<>();
        counts.put(3, 4);
        attrs.put(3, new Attrs(ShowType.ShowNum));
        counts.put(44, 2);
        attrs.put(44, new Attrs(ShowType.ShowNum));
        counts.put(260, 1);
        attrs.put(260, new Attrs(ShowType.ShowDot));
        counts.put(1, 1);
        attrs.put(1, new Attrs(ShowType.ShowDot));
        counts.put(29999, 6);
        counts.put(19999, 2);
        @SuppressWarnings("unchecked") Map<Integer, Object>[] both = new Map[] {counts, attrs};
        return both;
    }

    /** #558: nothing picked, the badge counts what TikTok counted. */
    @Test public void nothingPickedTheCountAndDotStayTikToks() {
        Map<Integer, Object>[] maps = maps();
        assertEquals(6, TabBadges.badgeNum(maps[0], maps[1], 6));
        assertEquals(2, TabBadges.badgeDot(maps[0], maps[1], 2));
        assertEquals(3, TabBadges.bubbleCount(260, 3));
    }

    /** #558: count the likes and comments, but not LIVE or system notices. */
    @Test public void theBadgeLeavesOutThePickedKinds() {
        Settings.BADGE_HIDDEN_KINDS.save("live, other");
        Map<Integer, Object>[] maps = maps();
        assertEquals("likes and comments still count", 6, TabBadges.badgeNum(maps[0], maps[1], 6));
        assertEquals("the dot came from LIVE and a system notice", 0, TabBadges.badgeDot(maps[0], maps[1], 2));

        Settings.BADGE_HIDDEN_KINDS.save("likes");
        assertEquals(2, TabBadges.badgeNum(maps[0], maps[1], 6));
        assertEquals(2, TabBadges.badgeDot(maps[0], maps[1], 2));
    }

    @Test public void aBubbleSlotOfAPickedKindCountsNothing() {
        Settings.BADGE_HIDDEN_KINDS.save("live, other");
        assertEquals(0, TabBadges.bubbleCount(260, 3));
        assertEquals("upvotes are other notices", 0, TabBadges.bubbleCount(228, 2));
        assertEquals(4, TabBadges.bubbleCount(3, 4));
        assertEquals(2, TabBadges.bubbleCount(44, 2));
        assertEquals("messages aren't on the list", 5, TabBadges.bubbleCount(30004, 5));
        assertEquals(0, TabBadges.bubbleCount(7, 0));
    }

    /** #558: a kind kept out of the Inbox isn't on the badge either, whatever the badge list says. */
    @Test public void aKindKeptOutOfTheInboxLeavesTheBadgeToo() {
        Settings.INBOX_HIDDEN_KINDS.save("live");
        Settings.BADGE_HIDDEN_KINDS.save("other");
        Map<Integer, Object>[] maps = maps();
        assertEquals("LIVE and the system notice were the dot", 0, TabBadges.badgeDot(maps[0], maps[1], 2));
        assertEquals(6, TabBadges.badgeNum(maps[0], maps[1], 6));
        assertEquals(0, TabBadges.bubbleCount(260, 3));
        assertEquals(0, TabBadges.bubbleCount(1, 1));
        assertEquals(4, TabBadges.bubbleCount(3, 4));

        Settings.BADGE_HIDDEN_KINDS.save("");
        assertEquals(1, TabBadges.badgeDot(maps[0], maps[1], 2));
        assertEquals(0, TabBadges.bubbleCount(260, 3));
        PausedProcess.set(true);
        assertEquals(3, TabBadges.bubbleCount(260, 3));
    }

    @Test public void pausedThePickedKindsCountAgain() {
        Settings.BADGE_HIDDEN_KINDS.save("live, other, likes");
        PausedProcess.set(true);
        Map<Integer, Object>[] maps = maps();
        assertEquals(6, TabBadges.badgeNum(maps[0], maps[1], 6));
        assertEquals(2, TabBadges.badgeDot(maps[0], maps[1], 2));
        assertEquals(3, TabBadges.bubbleCount(260, 3));
    }

    @Test public void somethingThatIsNotAMapLeavesTheBadgeAlone() {
        Settings.BADGE_HIDDEN_KINDS.save("likes");
        assertEquals(6, TabBadges.badgeNum(null, null, 6));
        assertEquals(2, TabBadges.badgeDot("counts", 3, 2));
    }

    @Test public void theExportNamesTheBadgeKindsFamilyOnceItWasReached() {
        Map<Integer, Object>[] maps = maps();
        TabBadges.badgeNum(maps[0], maps[1], 6);
        TabBadges.badgeDot(maps[0], maps[1], 2);
        TabBadges.bubbleCount(3, 4);
        assertTrue(HookStatus.report().toString(),
                HookStatus.report().stream().anyMatch(line -> line.startsWith(TabBadges.KINDS_FAMILY + ": 2 found, 0 missing")));
    }

    @Test public void offTheBadgesShowAsTikTokAsks() {
        assertEquals(View.VISIBLE, TabBadges.countDotVisibility(View.VISIBLE));
        assertEquals(View.INVISIBLE, TabBadges.countDotVisibility(View.INVISIBLE));
        assertEquals(View.VISIBLE, TabBadges.tabDotVisibility(View.VISIBLE));
        assertEquals(View.GONE, TabBadges.tabDotVisibility(View.GONE));
    }

    @Test public void onEveryShowIsGoneHoweverOftenTikTokAsks() {
        Settings.HIDE_TAB_BADGES.save(true);
        assertEquals(View.GONE, TabBadges.countDotVisibility(View.VISIBLE));
        assertEquals(View.GONE, TabBadges.tabDotVisibility(View.VISIBLE));
        // A native update after the hide: the answer is the same, so nothing comes back.
        assertEquals(View.GONE, TabBadges.countDotVisibility(View.VISIBLE));
        assertEquals(View.GONE, TabBadges.countDotVisibility(View.INVISIBLE));
        assertEquals(View.GONE, TabBadges.tabDotVisibility(View.GONE));
    }

    @Test public void pausedTheBadgesShowAgain() {
        Settings.HIDE_TAB_BADGES.save(true);
        PausedProcess.set(true);
        assertEquals(View.VISIBLE, TabBadges.countDotVisibility(View.VISIBLE));
        assertEquals(View.VISIBLE, TabBadges.tabDotVisibility(View.VISIBLE));
    }

    /**
     * #170: the bubble over Inbox counting new likes, followers and who's LIVE came up every time
     * TikTok opened, with the badges hidden. It goes with them, and Pause brings it back.
     */
    @Test public void theBubbleOverInboxStaysDownWithTheBadges() {
        assertFalse("off, TikTok's bubble still shows", TabBadges.hideInboxBubble());
        Settings.HIDE_TAB_BADGES.save(true);
        assertTrue("the bubble over Inbox still came up with the badges hidden", TabBadges.hideInboxBubble());
        // A second count change asks again, and the answer holds.
        assertTrue(TabBadges.hideInboxBubble());
        PausedProcess.set(true);
        assertFalse("Pause kept the bubble down", TabBadges.hideInboxBubble());
    }

    @Test public void theExportNamesTheFamilyOnceItWasReached() {
        TabBadges.countDotVisibility(View.VISIBLE);
        TabBadges.tabDotVisibility(View.GONE);
        TabBadges.hideInboxBubble();
        assertTrue(HookStatus.report().toString(),
                HookStatus.report().stream().anyMatch(line -> line.startsWith(TabBadges.FAMILY + ": 3 found, 0 missing")));
    }
}
