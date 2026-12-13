/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.inbox;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.tiktok.inbox.NoticeKinds.Kind;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * #558: the kinds of notification taken off the Inbox badge, summed the way TikTok sums its own
 * totals. TikTok files each group's count in one map and the group's attributes in another; a
 * group adds to the red count when its showType is ShowNum and to the dot when it's ShowDot,
 * and a muted group or one of 210, 214 and 342 adds nothing.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class NoticeKindsTest {
    /** Stand-ins for TikTok's showType and muteType enums, which only their names identify. */
    enum ShowType { ShowDefault, ShowDot, ShowNum }
    enum MuteType { MUTE, UN_MUTE }

    /** NoticeGroupAttrs as TikTok declares the two fields read here. */
    static final class Attrs {
        final ShowType showType;
        final MuteType muteType;

        Attrs(ShowType showType, MuteType muteType) {
            this.showType = showType;
            this.muteType = muteType;
        }
    }

    private final Map<Integer, Integer> counts = new HashMap<>();
    private final Map<Integer, Attrs> attrs = new HashMap<>();

    private void group(int group, int count, ShowType type) {
        group(group, count, type, MuteType.UN_MUTE);
    }

    private void group(int group, int count, ShowType type, MuteType mute) {
        counts.put(group, count);
        attrs.put(group, new Attrs(type, mute));
    }

    private int num(int total, Kind... hidden) {
        return NoticeKinds.without(total, counts, attrs, set(hidden), NoticeKinds.SHOW_NUM);
    }

    private int dot(int total, Kind... hidden) {
        return NoticeKinds.without(total, counts, attrs, set(hidden), NoticeKinds.SHOW_DOT);
    }

    private static Set<Kind> set(Kind... kinds) {
        Set<Kind> set = EnumSet.noneOf(Kind.class);
        for (Kind kind : kinds) set.add(kind);
        return set;
    }

    @Test public void eachGroupBelongsToItsKind() {
        assertEquals(Kind.LIKES, NoticeKinds.ofGroup(3));
        assertEquals(Kind.COMMENTS, NoticeKinds.ofGroup(44));
        assertEquals(Kind.MENTIONS, NoticeKinds.ofGroup(26));
        assertEquals(Kind.FOLLOWERS, NoticeKinds.ofGroup(7));
        assertEquals(Kind.MESSAGES, NoticeKinds.ofGroup(99));
        assertEquals(Kind.MESSAGES, NoticeKinds.ofGroup(30004));
        assertEquals(Kind.LIVE, NoticeKinds.ofGroup(260));
        assertEquals(Kind.LIVE, NoticeKinds.ofGroup(275));
        assertEquals("Add Yours", Kind.OTHER, NoticeKinds.ofGroup(84));
        assertEquals("upvotes", Kind.OTHER, NoticeKinds.ofGroup(228));
        assertEquals("a system notice group", Kind.OTHER, NoticeKinds.ofGroup(1));
        assertNull("TikTok's default group can hold every kind", NoticeKinds.ofGroup(602));
        for (int total : new int[] {19999, 29999, 30000, 30001, 30003}) {
            assertNull("TikTok's total " + total + " is no kind", NoticeKinds.ofGroup(total));
        }
    }

    @Test public void aSavedListReadsBackWhateverItsSpacingOrCase() {
        assertEquals(EnumSet.noneOf(Kind.class), NoticeKinds.parse(""));
        assertEquals(EnumSet.noneOf(Kind.class), NoticeKinds.parse(null));
        assertEquals(EnumSet.of(Kind.LIVE, Kind.OTHER), NoticeKinds.parse("live, other"));
        assertEquals(EnumSet.of(Kind.LIVE, Kind.OTHER), NoticeKinds.parse(" LIVE ,other\n"));
        assertEquals("a word a later build added is skipped", EnumSet.of(Kind.LIKES), NoticeKinds.parse("likes, shop"));
    }

    @Test public void theBadgeOffersEveryKindButMessages() {
        assertEquals(6, NoticeKinds.BADGE_KINDS.size());
        assertTrue(EnumSet.copyOf(NoticeKinds.BADGE_KINDS).equals(EnumSet.complementOf(EnumSet.of(Kind.MESSAGES))));
    }

    /** The reporter's case: likes and comments counted, LIVE and system notices left out. */
    @Test public void hidingLiveAndSystemNoticesLeavesTheLikesAndComments() {
        group(3, 4, ShowType.ShowNum);
        group(44, 2, ShowType.ShowNum);
        group(260, 1, ShowType.ShowDot);
        group(1, 3, ShowType.ShowNum);
        counts.put(29999, 9);
        counts.put(19999, 1);

        assertEquals(6, num(9, Kind.LIVE, Kind.OTHER));
        assertEquals("the dot was LIVE's alone", 0, dot(1, Kind.LIVE, Kind.OTHER));
        assertEquals("nothing picked, TikTok's count", 9, num(9));
        assertEquals(1, dot(1));
    }

    @Test public void aGroupOnlyLeavesTheTotalItAddsTo() {
        group(3, 4, ShowType.ShowDot);
        group(44, 2, ShowType.ShowNum);
        assertEquals("likes went to the dot, not the count", 2, num(2, Kind.LIKES));
        assertEquals(0, dot(4, Kind.LIKES));
        group(26, 5, ShowType.ShowDefault);
        assertEquals("a group that adds to neither leaves both alone", 2, num(2, Kind.MENTIONS));
        assertEquals(4, dot(4, Kind.MENTIONS));
    }

    @Test public void aMutedGroupOrOneTikTokLeavesOutIsNotTakenOff() {
        group(3, 4, ShowType.ShowNum, MuteType.MUTE);
        group(210, 3, ShowType.ShowNum);
        group(214, 3, ShowType.ShowNum);
        group(342, 3, ShowType.ShowNum);
        group(44, 2, ShowType.ShowNum);
        assertEquals(2, num(2, Kind.LIKES, Kind.OTHER));
        assertEquals(0, num(2, Kind.LIKES, Kind.OTHER, Kind.COMMENTS));
    }

    @Test public void aGroupWithoutAttributesAddsToNoTotal() {
        counts.put(3, 4);
        group(44, 2, ShowType.ShowNum);
        assertEquals(2, num(2, Kind.LIKES));
    }

    @Test public void theTotalsAreNeverTakenOffAndTheCountNeverGoesBelowZero() {
        group(3, 7, ShowType.ShowNum);
        counts.put(29999, 7);
        attrs.put(29999, new Attrs(ShowType.ShowNum, MuteType.UN_MUTE));
        assertEquals(0, num(7, NoticeKinds.BADGE_KINDS.toArray(new Kind[0])));
        assertEquals("a total older than the groups", 0, num(3, Kind.LIKES));
        assertEquals("no count stays no count", 0, num(0, Kind.LIKES));
    }

    @Test public void oddMapsLeaveTheCountAsItWas() {
        assertEquals(5, NoticeKinds.without(5, null, attrs, set(Kind.LIKES), NoticeKinds.SHOW_NUM));
        Map<Object, Object> odd = new HashMap<>();
        odd.put("3", 4);
        odd.put(44, "2");
        assertEquals(5, NoticeKinds.without(5, odd, null, set(Kind.LIKES, Kind.COMMENTS), NoticeKinds.SHOW_NUM));
        group(3, 4, ShowType.ShowNum);
        assertEquals("no attributes map, nothing to judge by", 5,
                NoticeKinds.without(5, counts, null, set(Kind.LIKES), NoticeKinds.SHOW_NUM));
    }

    @Test public void theLogLineListsEachGroupWithACountInOrder() {
        group(260, 1, ShowType.ShowDot);
        group(3, 4, ShowType.ShowNum, MuteType.MUTE);
        group(44, 0, ShowType.ShowNum);
        counts.put(29999, 4);
        assertEquals("3=4/ShowNum muted, 260=1/ShowDot, 29999=4/none", NoticeKinds.describe(counts, attrs));
        assertEquals("", NoticeKinds.describe(null, attrs));
    }
}
