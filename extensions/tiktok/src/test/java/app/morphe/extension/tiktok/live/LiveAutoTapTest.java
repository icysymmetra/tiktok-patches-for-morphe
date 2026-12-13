package app.morphe.extension.tiktok.live;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.TextView;

import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import com.bytedance.android.livesdkapi.depend.model.live.Room;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "en")
public class LiveAutoTapTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Runs the loop's steps by hand and keeps a clock from the delays it asks for. */
    static final class FakeHost implements LiveAutoTap.Loop.Host {
        final ArrayDeque<Runnable> queue = new ArrayDeque<>();
        final ArrayDeque<Long> due = new ArrayDeque<>();
        final List<Long> delays = new ArrayList<>();
        final List<Long> tapTimes = new ArrayList<>();
        long now;
        LiveAutoTap.End reason;
        boolean holding;
        boolean tapLands = true;
        int tapCalls;
        int stops;
        LiveAutoTap.End stoppedWhy;
        int stoppedTaps = -1;

        @Override public LiveAutoTap.End stopReason() { return reason; }
        @Override public boolean holding() { return holding; }
        @Override public boolean tap() {
            tapCalls++;
            if (tapLands) tapTimes.add(now);
            return tapLands;
        }
        @Override public void post(Runnable step, long delayMs) {
            delays.add(delayMs);
            queue.add(step);
            due.add(now + delayMs);
        }
        @Override public void stopped(LiveAutoTap.End why, int taps) {
            stops++;
            stoppedWhy = why;
            stoppedTaps = taps;
        }

        boolean runNext() {
            Runnable step = queue.poll();
            if (step == null) return false;
            now = due.poll();
            step.run();
            return true;
        }

        void run(int steps) {
            for (int i = 0; i < steps && runNext(); i++) { }
        }
    }

    @Test public void theRateIsHeldBetweenOneAndEight() {
        assertEquals(4, LiveAutoTap.rate("4"));
        assertEquals(2, LiveAutoTap.rate(" 2 "));
        assertEquals(8, LiveAutoTap.rate("12"));
        assertEquals(1, LiveAutoTap.rate("0"));
        assertEquals(1, LiveAutoTap.rate("-3"));
        assertEquals(4, LiveAutoTap.rate("fast"));
        assertEquals(4, LiveAutoTap.rate(null));
        assertEquals(8, new LiveAutoTap.Loop(new FakeHost(), 50, new Random(1)).rate());
        assertEquals(1, new LiveAutoTap.Loop(new FakeHost(), 0, new Random(1)).rate());
    }

    @Test public void theChoicesAreTheRatesTheyName() {
        assertEquals(String.valueOf(LiveAutoTap.DEFAULT_RATE), Settings.LIVE_AUTO_TAP_RATE.defaultValue);
        assertTrue(Arrays.asList(LiveAutoTap.RATE_VALUES).contains(Settings.LIVE_AUTO_TAP_RATE.defaultValue));
        assertEquals(LiveAutoTap.RATE_LABELS.length, LiveAutoTap.RATE_VALUES.length);
        for (int i = 0; i < LiveAutoTap.RATE_VALUES.length; i++) {
            int rate = LiveAutoTap.rate(LiveAutoTap.RATE_VALUES[i]);
            assertEquals(LiveAutoTap.RATE_VALUES[i], String.valueOf(rate));
            assertTrue(LiveAutoTap.RATE_LABELS[i].startsWith(rate + " taps"));
        }
        assertFalse(Settings.LIVE_AUTO_TAP.defaultValue);
    }

    @Test public void eightASecondNeverPutsNineTapsInOneSecond() {
        FakeHost host = new FakeHost();
        LiveAutoTap.Loop loop = new LiveAutoTap.Loop(host, 8, new Random(7));
        loop.start();
        host.run(2000);

        assertEquals("each step taps once", 2000, loop.taps());
        for (int i = 1; i < host.delays.size(); i++) {
            assertTrue("gap " + host.delays.get(i), host.delays.get(i) >= LiveAutoTap.MIN_GAP_MS);
        }
        for (int i = 8; i < host.tapTimes.size(); i++) {
            assertTrue("nine taps inside a second at " + i, host.tapTimes.get(i) - host.tapTimes.get(i - 8) >= 1000);
        }
    }

    @Test public void theAveragePaceMatchesTheRateWithJitter() {
        FakeHost host = new FakeHost();
        LiveAutoTap.Loop loop = new LiveAutoTap.Loop(host, 4, new Random(11));
        loop.start();
        host.run(1001);

        List<Long> gaps = host.delays.subList(1, host.delays.size());
        long sum = 0;
        long shortest = Long.MAX_VALUE;
        long longest = 0;
        for (long gap : gaps) {
            sum += gap;
            shortest = Math.min(shortest, gap);
            longest = Math.max(longest, gap);
        }
        double mean = (double) sum / gaps.size();
        assertTrue("mean " + mean, mean > 240 && mean < 260);
        // A quarter each way: the pace isn't a fixed metronome.
        assertTrue("shortest " + shortest, shortest >= 187 && shortest < 200);
        assertTrue("longest " + longest, longest > 300 && longest <= 313);
        assertEquals(LiveAutoTap.FIRST_TAP_MS, (long) host.delays.get(0));
    }

    @Test public void aStopReasonEndsTheLoopWithItsCount() {
        FakeHost host = new FakeHost();
        LiveAutoTap.Loop loop = new LiveAutoTap.Loop(host, 4, new Random(3));
        loop.start();
        host.run(3);
        assertEquals(3, loop.taps());

        host.reason = LiveAutoTap.End.OTHER_ROOM;
        host.run(5);

        assertFalse(loop.running());
        assertEquals(1, host.stops);
        assertEquals(LiveAutoTap.End.OTHER_ROOM, host.stoppedWhy);
        assertEquals(3, host.stoppedTaps);
        assertEquals(3, host.tapCalls);
        assertTrue("nothing left to run", host.queue.isEmpty());
    }

    @Test public void eachStopConditionEndsTheLoop() {
        for (LiveAutoTap.End why : new LiveAutoTap.End[]{LiveAutoTap.End.LEFT_ROOM, LiveAutoTap.End.BACKGROUND,
                LiveAutoTap.End.SCREEN_OFF, LiveAutoTap.End.SWITCHED_OFF, LiveAutoTap.End.PANEL}) {
            FakeHost host = new FakeHost();
            LiveAutoTap.Loop loop = new LiveAutoTap.Loop(host, 6, new Random(5));
            loop.start();
            host.run(2);
            host.reason = why;
            host.run(1);
            assertFalse(why.toString(), loop.running());
            assertEquals(why, host.stoppedWhy);
            assertEquals("the two steps before it tapped", 2, host.stoppedTaps);
        }
    }

    @Test public void holdingWaitsWithoutTappingOrStopping() {
        FakeHost host = new FakeHost();
        LiveAutoTap.Loop loop = new LiveAutoTap.Loop(host, 8, new Random(9));
        loop.start();
        host.run(2);
        host.holding = true;
        int before = host.delays.size();
        host.run(10);

        assertEquals(2, loop.taps());
        assertTrue(loop.running());
        for (long delay : host.delays.subList(before, host.delays.size())) {
            assertEquals(LiveAutoTap.HOLD_CHECK_MS, delay);
        }
        assertTrue(LiveAutoTap.HOLD_CHECK_MS >= LiveAutoTap.MIN_GAP_MS);

        host.holding = false;
        host.run(3);
        assertEquals(5, loop.taps());
    }

    @Test public void stopTurnsTheQueuedStepIntoNothing() {
        FakeHost host = new FakeHost();
        LiveAutoTap.Loop loop = new LiveAutoTap.Loop(host, 4, new Random(2));
        loop.start();
        host.run(2);
        loop.stop(LiveAutoTap.End.STOPPED);
        loop.stop(LiveAutoTap.End.STOPPED);
        host.run(5);

        assertEquals(1, host.stops);
        assertEquals(LiveAutoTap.End.STOPPED, host.stoppedWhy);
        assertEquals(2, host.stoppedTaps);
        assertEquals(2, host.tapCalls);
    }

    @Test public void aRestartLeavesTheOldStepDead() {
        FakeHost host = new FakeHost();
        LiveAutoTap.Loop loop = new LiveAutoTap.Loop(host, 4, new Random(2));
        loop.start();
        loop.start();
        assertEquals("a second start is ignored", 1, host.queue.size());
        loop.stop(LiveAutoTap.End.STOPPED);
        loop.start();
        assertEquals(2, host.queue.size());

        host.run(2);

        assertEquals("only the new loop's step tapped", 1, host.tapCalls);
        assertEquals(1, loop.taps());
    }

    @Test public void aTapWithNowhereToLandIsNotCounted() {
        FakeHost host = new FakeHost();
        host.tapLands = false;
        LiveAutoTap.Loop loop = new LiveAutoTap.Loop(host, 4, new Random(2));
        loop.start();
        host.run(4);

        assertEquals(0, loop.taps());
        assertEquals(4, host.tapCalls);
        assertTrue(loop.running());
    }

    @Test public void focusLostRightAfterATapMeansTheTapOpenedSomething() {
        assertTrue(LiveAutoTap.openedSomething(false, 1000, 0, 1500));
        assertFalse("still focused", LiveAutoTap.openedSomething(true, 1000, 0, 1500));
        assertFalse("long after the tap", LiveAutoTap.openedSomething(false, 1000, 0, 1000 + LiveAutoTap.PANEL_AFTER_TAP_MS));
        assertFalse("the finger came later", LiveAutoTap.openedSomething(false, 1000, 1200, 1500));
        assertFalse("no tap yet", LiveAutoTap.openedSomething(false, 0, 0, 100));
    }

    @Test public void aFingerHoldsTheTapsUntilAMomentAfterItLifts() {
        assertTrue(LiveAutoTap.fingerHolds(true, 0, 5000));
        assertTrue(LiveAutoTap.fingerHolds(false, 5000, 5000 + LiveAutoTap.FINGER_GRACE_MS - 1));
        assertFalse(LiveAutoTap.fingerHolds(false, 5000, 5000 + LiveAutoTap.FINGER_GRACE_MS));
        assertFalse(LiveAutoTap.fingerHolds(false, 0, 100));
    }

    @Test public void onlyAnotherRoomCountsAsARoomChange() {
        assertTrue(LiveAutoTap.sameRoom("7", "7"));
        assertFalse("unreadable ids never match", LiveAutoTap.sameRoom(null, null));
        assertFalse(LiveAutoTap.sameRoom("7", "8"));
        assertFalse(LiveAutoTap.sameRoom("7", null));
        assertFalse(LiveAutoTap.sameRoom(null, "8"));
    }

    @Test public void tapsLandOnTheHostsSideAndStayClearOfTargets() {
        float[] point = LiveAutoTap.tapPoint(1000, 2000, List.of(), List.of(), 20, 0, new Random(4));
        assertNotNull(point);
        assertTrue(point[0] >= 220 && point[0] <= 280);
        assertTrue(point[1] >= 700 && point[1] <= 820);
        assertEquals(0, (int) point[2]);

        // Covers every place the first spot can move to; the next one sits above it.
        List<Rect> firstSpotTaken = List.of(new Rect(210, 690, 290, 830));
        for (int seed = 0; seed < 50; seed++) {
            float[] moved = LiveAutoTap.tapPoint(1000, 2000, firstSpotTaken, List.of(), 20, 0, new Random(seed));
            assertNotNull("seed " + seed, moved);
            Rect clear = new Rect(190, 670, 310, 850);
            assertFalse("seed " + seed, clear.contains((int) moved[0], (int) moved[1]));
        }

        assertNull(LiveAutoTap.tapPoint(1000, 2000, List.of(new Rect(0, 0, 1000, 2000)), List.of(), 20, 0, new Random(4)));
        assertNull(LiveAutoTap.tapPoint(0, 2000, List.of(), List.of(), 20, 0, new Random(4)));
    }

    @Test public void aSeatCoveringMostOfTheRoomIsTheHostsOwnPicture() {
        // A room read off a 720x1600 screen (#335): the host fills the room and two guests sit in a
        // column down its right edge. Tapping the host's picture likes, the same as with no guests.
        List<Rect> seats = List.of(new Rect(6, 136, 714, 1552), new Rect(552, 972, 704, 1198),
                new Rect(552, 1201, 704, 1428));
        List<Rect> taken = List.of(new Rect(541, 472, 696, 568), new Rect(557, 360, 696, 456),
                new Rect(600, 584, 696, 680), new Rect(656, 164, 704, 212), new Rect(592, 168, 632, 208),
                new Rect(482, 164, 568, 212), new Rect(24, 152, 442, 224), new Rect(293, 160, 433, 216),
                new Rect(24, 236, 220, 284), new Rect(0, 296, 251, 344), new Rect(174, 296, 247, 344),
                new Rect(0, 302, 167, 339), new Rect(552, 972, 704, 1198), new Rect(552, 1201, 704, 1428),
                new Rect(0, 1040, 536, 1247), new Rect(0, 1247, 536, 1368), new Rect(0, 1368, 536, 1440),
                new Rect(92, 1040, 512, 1239), new Rect(112, 1440, 344, 1544), new Rect(16, 1440, 104, 1552),
                new Rect(352, 1440, 440, 1552), new Rect(448, 1456, 520, 1528), new Rect(616, 1440, 704, 1552));
        for (int seed = 0; seed < 100; seed++) {
            float[] point = LiveAutoTap.tapPoint(720, 1600, taken, seats, 32, 0, new Random(seed));
            assertNotNull("seed " + seed, point);
            assertTrue("the host's side " + point[2], point[2] < LiveAutoTap.ABOVE_SEATS);
            assertClear(point, taken, seats.subList(1, 3), 32);
            assertTrue(point[0] < 720 * 0.45f);
        }
    }

    @Test public void aGuestGridSendsTheTapsJustAboveTheSeats() {
        // A nine-seat room read off a 1080x2316 screen (#335): the host's tile on the left, eight
        // seats beside it, a banner across the room just above them, and under them chat lines
        // that run the room's width, each with its avatar, name and text on the left.
        List<Rect> seats = new ArrayList<>(List.of(new Rect(13, 441, 537, 1440)));
        for (int row = 0; row < 4; row++) {
            int top = 441 + row * 251;
            seats.add(new Rect(542, top, 801, top + 246));
            seats.add(new Rect(807, top, 1066, top + 246));
        }
        List<Rect> taken = new ArrayList<>(List.of(
                new Rect(831, 529, 1046, 664), new Rect(163, 338, 917, 414), new Rect(34, 216, 424, 284),
                new Rect(0, 2015, 1080, 2116), new Rect(130, 2039, 1046, 2091)));
        for (int line = 0; line < 5; line++) {
            int top = 1461 + line * 122;
            taken.add(new Rect(0, top, 1080, top + 122));
            taken.add(new Rect(34, top, 113, top + 79));
            taken.add(new Rect(130, top + 3, 221, top + 55));
            taken.add(new Rect(226, top + 55, 489 + line * 60, top + 103));
        }
        for (int seed = 0; seed < 200; seed++) {
            float[] point = LiveAutoTap.tapPoint(1080, 2316, taken, seats, 48, 0, new Random(seed));
            assertNotNull("seed " + seed, point);
            assertEquals(LiveAutoTap.ABOVE_SEATS, (int) point[2]);
            assertClear(point, taken, seats, 48);
            assertTrue("above the grid " + point[1], point[1] <= 441 - 48 && point[1] >= 284 + 48);
        }

        // The same room without its seats: the host's side, as before.
        float[] host = LiveAutoTap.tapPoint(1080, 2316, taken, List.of(), 48, 0, new Random(3));
        assertEquals(0, (int) host[2]);
    }

    @Test public void aTenSeatGridFindsTheOpenEdgesOfTheRowAbove() {
        // A ten-seat room read off a 720x1600 screen (#335). A banner fills the middle of the row
        // between the top chips and the seats, so only its two ends are open.
        List<Rect> seats = new ArrayList<>(List.of(new Rect(9, 396, 358, 735), new Rect(361, 396, 710, 735)));
        int[] lefts = {9, 185, 361, 538};
        for (int left : lefts) {
            seats.add(new Rect(left, 739, left + 172, 892));
            seats.add(new Rect(left, 896, left + 172, 1049));
        }
        List<Rect> taken = List.of(new Rect(541, 376, 696, 472), new Rect(600, 376, 696, 472),
                new Rect(557, 1065, 696, 1161), new Rect(656, 164, 704, 212), new Rect(592, 168, 632, 208),
                new Rect(468, 164, 568, 212), new Rect(24, 152, 442, 224), new Rect(293, 160, 433, 216),
                new Rect(24, 236, 230, 284), new Rect(116, 328, 604, 372), new Rect(17, 404, 116, 432),
                new Rect(0, 1345, 720, 1440), new Rect(24, 1353, 80, 1409), new Rect(92, 1353, 696, 1432),
                new Rect(112, 1440, 344, 1544), new Rect(16, 1440, 104, 1552), new Rect(448, 1456, 520, 1528));
        for (int seed = 0; seed < 200; seed++) {
            float[] point = LiveAutoTap.tapPoint(720, 1600, taken, seats, 32, 0, new Random(seed));
            assertNotNull("seed " + seed, point);
            assertEquals(LiveAutoTap.ABOVE_SEATS, (int) point[2]);
            assertClear(point, taken, seats, 32);
            assertTrue("an open end " + point[0], point[0] < 116 - 32 || point[0] > 604 + 32);
        }
    }

    @Test public void withNothingOpenAboveAGuestGridTheTapsGoJustUnderIt() {
        // The host and two guests split the room (#335), with a goal bar filling the row above them
        // and chat lines from a little way under them.
        List<Rect> seats = List.of(new Rect(0, 428, 358, 1080), new Rect(361, 428, 720, 752),
                new Rect(361, 755, 720, 1080));
        List<Rect> taken = new ArrayList<>(List.of(new Rect(0, 230, 720, 420)));
        for (int line = 0; line < 3; line++) taken.add(new Rect(0, 1169 + line * 90, 720, 1259 + line * 90));
        for (int seed = 0; seed < 200; seed++) {
            float[] point = LiveAutoTap.tapPoint(720, 1600, taken, seats, 32, 0, new Random(seed));
            assertNotNull("seed " + seed, point);
            assertEquals(LiveAutoTap.BELOW_SEATS, (int) point[2]);
            assertClear(point, taken, seats, 32);
            assertTrue("in the gap " + point[1], point[1] >= 1080 + 32 && point[1] <= 1169 - 32);
        }

        // Without that gap, nothing near the seats is open and no tap goes out.
        List<Rect> noGap = new ArrayList<>(taken);
        noGap.add(new Rect(0, 1080, 720, 1169));
        assertNull(LiveAutoTap.tapPoint(720, 1600, noGap, seats, 32, 0, new Random(5)));
        // A tap below the seats that opened something is skipped next time.
        assertNull(LiveAutoTap.tapPoint(720, 1600, taken, seats, 32, 1 << LiveAutoTap.BELOW_SEATS, new Random(5)));
    }

    private static void assertClear(float[] point, List<Rect> taken, List<Rect> seats, int clear) {
        for (List<Rect> rects : List.of(taken, seats)) {
            for (Rect rect : rects) {
                assertFalse(point[0] + "," + point[1] + " by " + rect.toShortString(),
                        point[0] > rect.left - clear && point[0] < rect.right + clear
                                && point[1] > rect.top - clear && point[1] < rect.bottom + clear);
            }
        }
    }

    @Test public void noTapEverReachesTheOtherCreatorsHalf() {
        // In a battle the right half is the other creator, and a tap there opens their card (#335).
        for (int skip = 0; skip < 31; skip++) {
            for (int seed = 0; seed < 40; seed++) {
                float[] point = LiveAutoTap.tapPoint(1080, 2316, List.of(), List.of(), 16, skip, new Random(seed));
                assertNotNull("skip " + skip, point);
                assertTrue("skip " + skip + " seed " + seed + " x " + point[0], point[0] < 1080 * 0.45f);
                assertTrue(point[1] > 2316 * 0.25f && point[1] < 2316 * 0.5f);
                assertEquals("a skipped spot is never used", 0, skip & (1 << (int) point[2]));
            }
        }
    }

    @Test public void aBattleTapsTheHostsOwnPaneAndNeverItsBars() {
        // A battle read off a 1080x2316 screen (#335). On 47.9.3 each creator's pane is a guest
        // seat view, the other creator's listed first. A tap on the host's pane opens nothing, but
        // above the panes sit the host's name and the score, and under them the top supporters.
        Rect host = new Rect(0, 441, 537, 1420);
        Rect other = new Rect(542, 441, 1080, 1420);
        List<Rect> panes = List.of(other, host);
        List<Rect> taken = List.of(new Rect(34, 98, 773, 199), new Rect(34, 216, 308, 284),
                new Rect(552, 109, 760, 188), new Rect(0, 1420, 321, 1549), new Rect(759, 1420, 1080, 1549),
                new Rect(207, 1441, 872, 1520), new Rect(996, 1335, 1035, 1397));
        for (int seed = 0; seed < 200; seed++) {
            float[] point = LiveAutoTap.tapPoint(1080, 2316, taken, panes, 45, 0, new Random(seed));
            assertNotNull("seed " + seed, point);
            assertTrue("a host-side spot " + point[2], point[2] < LiveAutoTap.ABOVE_SEATS);
            assertTrue("in the host's pane " + point[0] + "," + point[1], point[0] > host.left
                    && point[0] < host.right && point[1] > host.top && point[1] < host.bottom);
            assertClear(point, taken, List.of(other), 45);
        }

        // The same on a 720x1600 screen, panes listed host first.
        List<Rect> small = List.of(new Rect(0, 396, 358, 897), new Rect(361, 396, 720, 897));
        for (int seed = 0; seed < 200; seed++) {
            float[] point = LiveAutoTap.tapPoint(720, 1600, List.of(), small, 32, 0, new Random(seed));
            assertNotNull("seed " + seed, point);
            assertTrue("in the host's pane", point[0] < 358 - 32 && point[1] > 396 && point[1] < 897);
        }

        // With the five spots used up, the finer grid across the host's pane takes over.
        for (int seed = 0; seed < 100; seed++) {
            float[] point = LiveAutoTap.tapPoint(1080, 2316, taken, panes, 45, 0b11111, new Random(seed));
            assertNotNull("seed " + seed, point);
            assertEquals(LiveAutoTap.PANE_GRID, (int) point[2]);
            assertTrue("in the host's pane " + point[0] + "," + point[1], point[0] > host.left + 45
                    && point[0] < host.right - 45 && point[1] > host.top + 45 && point[1] < host.bottom - 45);
            assertClear(point, taken, List.of(other), 45);
        }

        // Once every spot in the host's pane has opened something, no tap goes out rather than
        // one on the bars.
        assertNull(LiveAutoTap.tapPoint(1080, 2316, taken, panes, 45, 0b11111 | 1 << LiveAutoTap.PANE_GRID,
                new Random(1)));
    }

    @Test public void aSpotThatOpenedACardIsSkippedUntilEveryOneHas() {
        assertEquals(1, LiveAutoTap.skipAfterCard(0, 0));
        assertEquals(0b101, LiveAutoTap.skipAfterCard(0b001, 2));
        assertEquals("the chat's end is still left", 0b11111, LiveAutoTap.skipAfterCard(0b01111, 4));
        assertEquals("all seven opened something: start over", 0, LiveAutoTap.skipAfterCard(0b0111111, 6));
        assertEquals("no tap yet", 0b10, LiveAutoTap.skipAfterCard(0b10, -1));
        // A battle tries the five spots and the grid across the host's pane.
        int grid = 1 << LiveAutoTap.PANE_GRID;
        assertEquals(0b1111 | grid, LiveAutoTap.skipAfterCard(0b1111, LiveAutoTap.PANE_GRID));
        assertEquals("all a battle tries opened something: start over", 0,
                LiveAutoTap.skipAfterCard(0b11111, LiveAutoTap.PANE_GRID));
        assertEquals(0, LiveAutoTap.skipAfterCard(0b01111 | grid, 4));
        assertEquals("past the last spot", 0b1, LiveAutoTap.skipAfterCard(0b1, LiveAutoTap.PANE_GRID + 1));
    }

    @Test public void nowhereToTapForThreeSecondsStopsTheTaps() {
        FakeHost host = new FakeHost();
        host.tapLands = false;
        LiveAutoTap.Loop loop = new LiveAutoTap.Loop(host, 4, new Random(2));
        assertEquals("three seconds of steps", 12, loop.missLimit());
        loop.start();
        host.run(11);
        assertTrue(loop.running());

        // One tap that lands starts the count again.
        host.tapLands = true;
        host.run(1);
        long landed = host.now;
        host.tapLands = false;
        host.run(11);
        assertTrue(loop.running());
        host.run(1);

        assertFalse(loop.running());
        assertEquals(LiveAutoTap.End.NO_SPOT, host.stoppedWhy);
        assertEquals(1, host.stoppedTaps);
        assertTrue("stopped " + (host.now - landed) + " ms after the last tap",
                host.now - landed >= 2000 && host.now - landed <= 4000);
        assertTrue("nothing left to run", host.queue.isEmpty());

        assertEquals(3, new LiveAutoTap.Loop(new FakeHost(), 1, new Random(1)).missLimit());
        assertEquals(24, new LiveAutoTap.Loop(new FakeHost(), 8, new Random(1)).missLimit());
    }

    // ---- in a room ----------------------------------------------------------------------------

    /** A room page as LiveRecordChip reads one: by its fragment methods' names. */
    public static final class FakePage {
        final Activity activity;
        final View view;
        boolean resumed = true;
        /** The room it shows; null reads as a room whose id can't be read. */
        Room live;

        FakePage(Activity activity, View view) {
            this.activity = activity;
            this.view = view;
        }

        public Activity getActivity() { return activity; }
        public boolean isResumed() { return resumed; }
        public boolean isRemoving() { return false; }
        public boolean isDetached() { return false; }
        public boolean isHidden() { return false; }
        public View getView() { return view; }
    }

    private ActivityController<Activity> controller;
    /**
     * The open room's page. LiveRecordChip holds pages weakly, as TikTok's fragment manager is
     * what keeps a real one alive; a page only the test made could be collected mid-run and read
     * as the room closing.
     */
    private FakePage page;
    private Activity activity;
    private FrameLayout room;
    private View avatar;
    private final List<int[]> touches = new ArrayList<>();

    @Before public void setUp() {
        SettingsStatus.liveControlsEnabled = true;
        Settings.LIVE_AUTO_TAP.save(true);
        Settings.LIVE_AUTO_TAP_RATE.save("8");
    }

    @After public void tearDown() {
        if (controller != null) {
            controller.pause().stop().destroy();
            shadowOf(Looper.getMainLooper()).idle();
        }
        Settings.LIVE_AUTO_TAP.save(Settings.LIVE_AUTO_TAP.defaultValue);
        Settings.LIVE_AUTO_TAP_RATE.save(Settings.LIVE_AUTO_TAP_RATE.defaultValue);
        SettingsStatus.liveControlsEnabled = false;
        LiveAutoTap.forgetSkippedSpotsForTests();
        LiveAutoTap.seatIdForTests(-1);
        LiveAutoTap.battleIdForTests(-1);
    }

    private FakePage openRoom() {
        controller = Robolectric.buildActivity(Activity.class).setup();
        activity = controller.get();
        room = new FrameLayout(activity);
        room.setOnTouchListener((view, event) -> {
            touches.add(new int[]{event.getActionMasked(), Math.round(event.getX()), Math.round(event.getY())});
            return true;
        });
        avatar = new View(activity);
        avatar.setOnClickListener(clicked -> { });
        room.addView(avatar, new FrameLayout.LayoutParams(60, 60));
        activity.setContentView(room, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        controller.windowFocusChanged(true);
        shadowOf(Looper.getMainLooper()).idle();
        page = new FakePage(activity, room);
        LiveRecordChip.noteRoomFragment(page);
        shadowOf(Looper.getMainLooper()).idle();
        return page;
    }

    private TextView chip() {
        ViewGroup content = activity.findViewById(android.R.id.content);
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            if (child instanceof TextView) return (TextView) child;
        }
        return null;
    }

    private int downs() {
        int count = 0;
        for (int[] touch : touches) if (touch[0] == MotionEvent.ACTION_DOWN) count++;
        return count;
    }

    @Test public void theChipTapsTheRoomThroughItsOwnTouchPathAndStopsOnASecondTap() {
        openRoom();
        TextView chip = chip();
        assertNotNull("the Auto tap chip is in the room", chip);
        assertEquals("Auto tap", chip.getText().toString());
        Window.Callback own = activity.getWindow().getCallback();

        chip.performClick();
        assertTrue("the finger watch is on while tapping",
                java.lang.reflect.Proxy.isProxyClass(activity.getWindow().getCallback().getClass()));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2300));

        int sent = downs();
        assertTrue("taps " + sent, sent >= 12 && sent <= 17);
        for (int i = 0; i + 1 < touches.size(); i += 2) {
            assertEquals(MotionEvent.ACTION_DOWN, touches.get(i)[0]);
            assertEquals(MotionEvent.ACTION_UP, touches.get(i + 1)[0]);
            assertEquals("the up lands where the down did", touches.get(i)[1], touches.get(i + 1)[1]);
            assertEquals(touches.get(i)[2], touches.get(i + 1)[2]);
            assertFalse("never on the avatar", touches.get(i)[1] < 80 && touches.get(i)[2] < 80);
        }
        assertFalse("its own taps don't hold it", LiveAutoTap.fingerHoldsForTests());
        assertTrue(chip().getText().toString().startsWith("● "));
        assertTrue(chip().getText().toString().endsWith("Stop"));

        chip().performClick();
        int afterStop = downs();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));

        assertEquals("no taps after Stop", afterStop, downs());
        assertSame("the window's own callback is back", own, activity.getWindow().getCallback());
        assertEquals("Auto tap", chip().getText().toString());
    }

    @Test public void aStopBetweenATapsDownAndUpCancelsThatPressSoItNeverBecomesALongPress() {
        openRoom();
        boolean[] longPress = {false};
        GestureDetector detector = new GestureDetector(activity, new GestureDetector.SimpleOnGestureListener() {
            @Override public void onLongPress(MotionEvent event) {
                longPress[0] = true;
            }
        });
        room.setOnTouchListener((view, event) -> {
            touches.add(new int[]{event.getActionMasked(), Math.round(event.getX()), Math.round(event.getY())});
            detector.onTouchEvent(event);
            return true;
        });
        chip().performClick();
        for (int waited = 0; waited < 3000; waited += 5) {
            if (!touches.isEmpty() && touches.get(touches.size() - 1)[0] == MotionEvent.ACTION_DOWN) break;
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5));
        }
        assertFalse("a tap went down", touches.isEmpty());
        int held = touches.size() - 1;
        assertEquals("caught a tap between its down and up", MotionEvent.ACTION_DOWN, touches.get(held)[0]);

        // The LIVE menu's row stops it from another window, so no touch in the room ends that press.
        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));

        // A cancel reaches the view unshifted (ViewGroup passes it on as is), so only its order is checked.
        assertEquals("one touch after the held down, and no tap after Stop", held + 2, touches.size());
        assertEquals("the stop cancels the press it left open", MotionEvent.ACTION_CANCEL, touches.get(held + 1)[0]);
        assertFalse("the room never sees a long press", longPress[0]);
        assertEquals("Auto tap", chip().getText().toString());
    }

    @Test public void inAGuestGridTheTapsStayOffEverySeat() {
        openRoom();
        int width = room.getWidth();
        int height = room.getHeight();
        int seat = View.generateViewId();
        LiveAutoTap.seatIdForTests(seat);
        // The host's tile and two guests beside it, none of them taking a tap themselves, from a
        // fifth of the way down to past the middle: tapping any of them opens a card (#335).
        int top = height / 5;
        int bottom = height * 62 / 100;
        List<Rect> placed = List.of(new Rect(0, top, width / 2, bottom),
                new Rect(width / 2, top, width, (top + bottom) / 2),
                new Rect(width / 2, (top + bottom) / 2, width, bottom));
        for (Rect rect : placed) {
            View view = new View(activity);
            view.setId(seat);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(rect.width(), rect.height());
            params.leftMargin = rect.left;
            params.topMargin = rect.top;
            room.addView(view, params);
        }
        shadowOf(Looper.getMainLooper()).idle();

        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1500));

        assertTrue("taps " + downs(), downs() >= 5);
        for (int[] touch : touches) {
            for (Rect rect : placed) {
                assertFalse("on a seat at " + touch[1] + "," + touch[2], rect.contains(touch[1], touch[2]));
            }
            assertTrue("just above the seats at " + touch[2], touch[2] < top && touch[2] > height * 0.15f);
        }
    }

    private View addAt(View view, Rect rect) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(rect.width(), rect.height());
        params.leftMargin = rect.left;
        params.topMargin = rect.top;
        room.addView(view, params);
        return view;
    }

    private void seatAt(int seat, Rect rect) {
        View view = new View(activity);
        view.setId(seat);
        addAt(view, rect);
    }

    /** A battle's countdown, hidden inside a shown holder, the way a battle room carries it. */
    private void countdownAt(int countdown, Rect rect) {
        FrameLayout holder = new FrameLayout(activity);
        TextView count = new TextView(activity);
        count.setId(countdown);
        count.setVisibility(View.GONE);
        holder.addView(count);
        addAt(holder, rect);
    }

    private void assertEveryTapIn(Rect pane, List<Rect> never) {
        assertTrue("taps " + downs(), downs() >= 5);
        for (int[] touch : touches) {
            assertTrue("in the host's pane " + pane.toShortString() + " at " + touch[1] + "," + touch[2],
                    pane.contains(touch[1], touch[2]));
            for (Rect rect : never) {
                assertFalse("on " + rect.toShortString() + " at " + touch[1] + "," + touch[2],
                        rect.contains(touch[1], touch[2]));
            }
        }
    }

    @Test public void aBattleWithAGuestOnOneTeamStillTapsTheHostsPane() {
        // A 1v1 battle where a third seat sits in the other creator's pane (#335). The panes no
        // longer read as a clean pair of two seats, so the taps went to the rows by the seats: the
        // host's name above (their profile) and the supporters under them (the ranking).
        openRoom();
        int width = room.getWidth();
        int height = room.getHeight();
        int seat = View.generateViewId();
        int countdown = View.generateViewId();
        LiveAutoTap.seatIdForTests(seat);
        LiveAutoTap.battleIdForTests(countdown);
        int top = height * 22 / 100;
        int bottom = height * 62 / 100;
        Rect host = new Rect(0, top, width / 2 - 2, bottom);
        Rect other = new Rect(width / 2 + 2, top, width, bottom);
        Rect guest = new Rect(width * 3 / 4, bottom - height / 8, width, bottom);
        // The other creator's pane comes first in the tree, as on 47.9.3.
        for (Rect rect : List.of(other, guest, host)) seatAt(seat, rect);
        Rect names = new Rect(0, height * 15 / 100, width, top - 2);
        Rect supporters = new Rect(0, bottom + 2, width, bottom + height / 10);
        addAt(new com.lynx.tasm.LynxView(activity), names);
        addAt(new com.lynx.tasm.LynxView(activity), supporters);
        countdownAt(countdown, new Rect(width / 2 - 30, top + 4, width / 2 + 30, top + 30));
        shadowOf(Looper.getMainLooper()).idle();

        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1500));

        assertEveryTapIn(host, List.of(other, guest, names, supporters));
    }

    @Test public void aBattleLowerDownTapsTheMiddleOfTheHostsPaneNotTheBarAboveIt() {
        // A battle whose panes sit lower and don't line up (#335): the other creator's runs taller.
        // The room's fixed spots then land on the bar above the host's pane, the host's name and
        // the score, drawn by a Lynx page that no tap target scan lists. The countdown says it's a
        // battle, and the taps go to the middle of the host's pane as measured.
        openRoom();
        int width = room.getWidth();
        int height = room.getHeight();
        int seat = View.generateViewId();
        int countdown = View.generateViewId();
        LiveAutoTap.seatIdForTests(seat);
        LiveAutoTap.battleIdForTests(countdown);
        Rect host = new Rect(0, height * 45 / 100, width / 2 - 2, height * 80 / 100);
        Rect other = new Rect(width / 2 + 2, height * 40 / 100, width, height * 85 / 100);
        seatAt(seat, other);
        seatAt(seat, host);
        Rect bar = new Rect(0, height * 33 / 100, width, height * 44 / 100);
        addAt(new com.lynx.tasm.LynxView(activity), bar);
        // The supporters row is one part of a Lynx page laid over the whole room.
        com.lynx.tasm.LynxView page = new com.lynx.tasm.LynxView(activity);
        Rect supporters = new Rect(0, height * 81 / 100, width, height * 88 / 100);
        View row = new View(activity);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(supporters.width(), supporters.height());
        params.topMargin = supporters.top;
        page.addView(row, params);
        addAt(page, new Rect(0, 0, width, height));
        countdownAt(countdown, new Rect(width / 2 - 30, height * 40 / 100, width / 2 + 30, height * 43 / 100));
        shadowOf(Looper.getMainLooper()).idle();

        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1500));

        assertEveryTapIn(host, List.of(other, bar, supporters));
    }

    /**
     * The 1v1 battle the S22 read on 48.0.2 (#335), 1080x2316: two panes under the score bar and
     * the timer, and a Lynx page over the room whose layer for the host's pane, 534x934 and
     * under a quarter of the room, holds the pane's win streak badge.
     */
    private static final Rect BATTLE_HOST = new Rect(0, 441, 537, 1420);
    private static final Rect BATTLE_OTHER = new Rect(542, 441, 1080, 1420);
    private static final Rect BATTLE_LAYER = new Rect(0, 486, 534, 1420);
    private static final Rect BATTLE_BAR = new Rect(0, 441, 1080, 486);
    private static final Rect BATTLE_TIMER = new Rect(0, 486, 1080, 554);
    private static final Rect BATTLE_BADGE = new Rect(23, 509, 124, 559);

    private static List<Rect> battleTaken() {
        // The host's pill, the Auto tap chip, the top supporters and the gift points notice.
        return List.of(new Rect(34, 98, 773, 199), new Rect(831, 529, 1046, 664),
                new Rect(0, 1420, 321, 1504), new Rect(759, 1420, 1080, 1504), new Rect(34, 1441, 1046, 1504));
    }

    @Test public void theBattlesOwnLayerOverTheHostsPaneLeavesItOpen() {
        // The layer counted as one Lynx part covering the whole pane, so every spot in it read as
        // taken and no tap ever went out: the chip sat at 0 for 90 s on the S22.
        List<Rect> seats = List.of(BATTLE_HOST, BATTLE_OTHER);
        List<Rect> drawn = List.of(BATTLE_LAYER, BATTLE_BAR, BATTLE_TIMER, BATTLE_BADGE);
        List<Rect> never = List.of(BATTLE_OTHER, BATTLE_BAR, BATTLE_TIMER, BATTLE_BADGE);
        for (int seed = 0; seed < 200; seed++) {
            float[] point = LiveAutoTap.pickPoint(1080, 2316, battleTaken(), seats, drawn, true, 45, 0,
                    new Random(seed));
            assertNotNull("seed " + seed, point);
            assertTrue("in the host's pane " + point[0] + "," + point[1], point[0] > 45 && point[0] < 537 - 45
                    && point[1] > 554 + 45 && point[1] < 1420 - 45);
            assertClear(point, battleTaken(), never, 45);
        }
    }

    /** The battle's Lynx page as the room's views hold it: a page over the room, its root, and its parts. */
    private void battlePage(Rect layer, List<Rect> inLayer, List<Rect> rows) {
        com.lynx.tasm.LynxView page = new com.lynx.tasm.LynxView(activity);
        FrameLayout root = new FrameLayout(activity);
        page.addView(root, new FrameLayout.LayoutParams(room.getWidth(), room.getHeight()));
        FrameLayout paneLayer = new FrameLayout(activity);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(layer.width(), layer.height());
        at.leftMargin = layer.left;
        at.topMargin = layer.top;
        root.addView(paneLayer, at);
        for (Rect part : inLayer) {
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(part.width(), part.height());
            params.leftMargin = part.left - layer.left;
            params.topMargin = part.top - layer.top;
            paneLayer.addView(new View(activity), params);
        }
        for (Rect row : rows) {
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(row.width(), row.height());
            params.leftMargin = row.left;
            params.topMargin = row.top;
            root.addView(new View(activity), params);
        }
        addAt(page, new Rect(0, 0, room.getWidth(), room.getHeight()));
    }

    /** {@code rect} of the 1080x2316 battle, scaled to the test room. */
    private Rect scaled(Rect rect) {
        float x = room.getWidth() / 1080f;
        float y = room.getHeight() / 2316f;
        return new Rect(Math.round(rect.left * x), Math.round(rect.top * y), Math.round(rect.right * x),
                Math.round(rect.bottom * y));
    }

    @Test public void aOneOnOneBattleTapsTheHostsPaneThroughTheBattlesLynxPage() {
        // The same battle through the views a room holds, chip to taps (#335).
        openRoom();
        int seat = View.generateViewId();
        int countdown = View.generateViewId();
        LiveAutoTap.seatIdForTests(seat);
        LiveAutoTap.battleIdForTests(countdown);
        Rect host = scaled(BATTLE_HOST);
        Rect other = scaled(BATTLE_OTHER);
        seatAt(seat, host);
        seatAt(seat, other);
        Rect bar = scaled(BATTLE_BAR);
        Rect timer = scaled(BATTLE_TIMER);
        Rect badge = scaled(BATTLE_BADGE);
        battlePage(scaled(BATTLE_LAYER), List.of(badge), List.of(bar, timer));
        countdownAt(countdown, new Rect(room.getWidth() / 2 - 20, timer.top, room.getWidth() / 2 + 20, timer.bottom));
        shadowOf(Looper.getMainLooper()).idle();

        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1500));

        assertEveryTapIn(host, List.of(other, bar, timer, badge));
    }

    @Test public void withTheMiddleOfTheHostsPaneCoveredTheTapsGoToTheGridAroundIt() {
        // Something the battle shows across the middle of the host's pane, over all five spots:
        // the grid's nearest open row is above it, still well under the timer.
        Rect middle = new Rect(134, 764, 403, 1097);
        List<Rect> seats = List.of(BATTLE_HOST, BATTLE_OTHER);
        List<Rect> drawn = List.of(BATTLE_LAYER, BATTLE_BAR, BATTLE_TIMER, BATTLE_BADGE, middle);
        List<Rect> never = List.of(BATTLE_OTHER, BATTLE_BAR, BATTLE_TIMER, BATTLE_BADGE, middle);
        for (int seed = 0; seed < 200; seed++) {
            float[] point = LiveAutoTap.pickPoint(1080, 2316, battleTaken(), seats, drawn, true, 45, 0,
                    new Random(seed));
            assertNotNull("seed " + seed, point);
            assertEquals(LiveAutoTap.PANE_GRID, (int) point[2]);
            assertTrue("in the host's pane " + point[0] + "," + point[1], point[0] > 45 && point[0] < 537 - 45
                    && point[1] > 554 + 45 && point[1] < 1420 - 45);
            assertClear(point, battleTaken(), never, 45);
        }
        int all = 0b11111 | 1 << LiveAutoTap.PANE_GRID;
        assertNull(LiveAutoTap.pickPoint(1080, 2316, battleTaken(), seats, drawn, true, 45, all, new Random(1)));

        // Covered from its top to its bottom by two parts, each under half the pane (one part over half of
        // it is the battle's own layer, which passes taps on), the pane has no safe spot left.
        List<Rect> covered = List.of(BATTLE_LAYER, BATTLE_BAR, BATTLE_TIMER, new Rect(0, 554, 537, 987),
                new Rect(0, 987, 537, 1420));
        assertNull(LiveAutoTap.pickPoint(1080, 2316, battleTaken(), seats, covered, true, 45, 0, new Random(1)));
    }

    @Test public void theLogSaysWhyNoSpotWasFreeAndWhereTheFirstTapWent() {
        List<Rect> seats = List.of(BATTLE_HOST, BATTLE_OTHER);
        Rect card = new Rect(0, 441, 537, 1420);
        List<Rect> taken = new ArrayList<>(battleTaken());
        taken.add(card);
        String[] why = LiveAutoTap.whyNoSpot(1080, 2316, taken, seats, List.of(BATTLE_LAYER, BATTLE_BAR), true, 45, 0);
        assertEquals("battle pane covered by tap targets and Lynx parts", why[0]);
        assertTrue(why[1], why[1].contains("host pane [0,441][537,1420]"));
        assertTrue(why[1], why[1].contains("tap target [0,441][537,1420]"));
        assertTrue(why[1], why[1].contains("Lynx part [0,441][1080,486]"));
        assertTrue(why[1], why[1].contains("pane layer (passes taps) [0,486][534,1420]"));
        assertFalse("the other creator's pane isn't over the host's", why[1].contains("seat [542"));

        assertEquals("battle pane, every spot skipped", LiveAutoTap.whyNoSpot(1080, 2316, battleTaken(), seats,
                List.of(), true, 45, 0b11111 | 1 << LiveAutoTap.PANE_GRID)[0]);
        assertEquals("battle with no host pane, host side covered by Lynx parts", LiveAutoTap.whyNoSpot(1080, 2316,
                List.of(), List.of(), List.of(new Rect(0, 500, 1080, 1200)), true, 45, 0)[0]);
        assertEquals("host side covered by nothing listed",
                LiveAutoTap.whyNoSpot(1080, 2316, List.of(), List.of(), List.of(), false, 45, 0)[0]);

        String[] spot = LiveAutoTap.tapPlace(1080, 2316, seats, true, 45, 1);
        assertEquals("battle pane spot", spot[0]);
        assertEquals("spot 1, host pane [0,441][537,1420], battle countdown", spot[1]);
        assertEquals("battle pane grid", LiveAutoTap.tapPlace(1080, 2316, seats, true, 45, LiveAutoTap.PANE_GRID)[0]);
        assertEquals("row above the seats", LiveAutoTap.tapPlace(1080, 2316, seats, false, 45, LiveAutoTap.ABOVE_SEATS)[0]);
        assertEquals("host side", LiveAutoTap.tapPlace(1080, 2316, List.of(), false, 45, 0)[0]);
    }

    @Test public void aBattleWithNoSafeSpotStopsWithAToastInsteadOfSittingAtZero() {
        // Something that takes a tap covers the whole host's pane: no tap may go out, and after a
        // few seconds of that the chip says Auto tap again and a toast says why.
        openRoom();
        int seat = View.generateViewId();
        int countdown = View.generateViewId();
        LiveAutoTap.seatIdForTests(seat);
        LiveAutoTap.battleIdForTests(countdown);
        Rect host = scaled(BATTLE_HOST);
        seatAt(seat, host);
        seatAt(seat, scaled(BATTLE_OTHER));
        View card = new View(activity);
        card.setOnClickListener(clicked -> { });
        addAt(card, host);
        countdownAt(countdown, scaled(BATTLE_TIMER));
        shadowOf(Looper.getMainLooper()).idle();
        org.robolectric.shadows.ShadowToast.reset();

        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2000));
        assertTrue("still trying", chip().getText().toString().startsWith("● 0"));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2500));

        assertEquals("no tap went out", 0, downs());
        assertEquals("Auto tap", chip().getText().toString());
        assertEquals("Auto tap stopped. No safe spot to tap.", org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        String why = LiveAutoTap.lastNoSpotForTests();
        assertNotNull(why);
        assertTrue(why, why.contains("tap target " + host.toShortString()));
    }

    @Test public void aRoomInABattleNeverTapsTheRowsWhateverShapeItsSeatsTake() {
        // The seats of a guest grid, but the room shows a battle's countdown: the taps stay in the
        // host's tile, the biggest seat on the left, and with every spot there used up none go out.
        List<Rect> seats = List.of(new Rect(361, 428, 720, 752), new Rect(0, 428, 358, 1080),
                new Rect(361, 755, 720, 1080));
        Rect tile = seats.get(1);
        List<Rect> drawn = List.of(new Rect(0, 300, 720, 420), new Rect(0, 1090, 720, 1160));
        for (int seed = 0; seed < 200; seed++) {
            float[] point = LiveAutoTap.pickPoint(720, 1600, List.of(), seats, drawn, true, 32, 0, new Random(seed));
            assertNotNull("seed " + seed, point);
            assertTrue("a pane spot " + point[2], point[2] < LiveAutoTap.ABOVE_SEATS);
            assertTrue("in the host's tile " + point[0] + "," + point[1], point[0] > tile.left + 32
                    && point[0] < tile.right - 32 && point[1] > tile.top + 32 && point[1] < tile.bottom - 32);
        }
        assertNull(LiveAutoTap.pickPoint(720, 1600, List.of(), seats, drawn, true, 32,
                0b11111 | 1 << LiveAutoTap.PANE_GRID, new Random(1)));

        // With no seats on screen at all, the host's side of the room, still off the Lynx parts.
        List<Rect> bars = List.of(new Rect(0, 760, 720, 830));
        for (int seed = 0; seed < 100; seed++) {
            float[] point = LiveAutoTap.pickPoint(720, 1600, List.of(), List.of(), bars, true, 32, 0, new Random(seed));
            assertNotNull("seed " + seed, point);
            assertTrue(point[0] < 720 * 0.45f);
            assertClear(point, bars, List.of(), 32);
        }
    }

    @Test public void aRealFingerHoldsTheTaps() {
        openRoom();
        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
        int before = downs();

        long now = SystemClock.uptimeMillis();
        MotionEvent finger = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 100, 300, 0);
        activity.getWindow().getCallback().dispatchTouchEvent(finger);
        assertTrue(LiveAutoTap.fingerHoldsForTests());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1500));
        int whileHeld = downs();

        assertEquals("only the finger's own down while it rests", before + 1, whileHeld);

        MotionEvent lift = MotionEvent.obtain(now, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, 100, 300, 0);
        activity.getWindow().getCallback().dispatchTouchEvent(lift);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1500));

        assertTrue("taps come back after the finger lifts", downs() > whileHeld + 3);
    }

    @Test public void aTapThatOpensACardStopsAndTheNextStartInThatRoomTapsElsewhere() {
        FakePage first = openRoom();
        first.live = new Room();
        first.live.idStr = "7";
        int height = room.getHeight();
        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350));
        assertEquals(1, downs());
        int openedAt = touches.get(0)[2];
        assertTrue("the first spot", openedAt > height * 0.34f);

        // The tap opened a card: the window loses focus right after it.
        controller.windowFocusChanged(false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
        assertEquals("Auto tap", chip().getText().toString());
        assertEquals(1, downs());

        controller.windowFocusChanged(true);
        touches.clear();
        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350));
        assertEquals(1, downs());
        assertTrue("the next spot, above the one that opened the card", touches.get(0)[2] < height * 0.34f);

        // Another room starts from the first spot again.
        chip().performClick();
        first.live.idStr = "8";
        touches.clear();
        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350));
        assertEquals(1, downs());
        assertTrue(touches.get(0)[2] > height * 0.34f);
    }

    @Test public void swipingToAnotherRoomStopsTheTaps() {
        FakePage first = openRoom();
        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600));
        assertTrue(downs() > 0);
        Window.Callback watched = activity.getWindow().getCallback();

        first.resumed = false;
        page = new FakePage(activity, room);
        LiveRecordChip.noteRoomFragment(page);
        shadowOf(Looper.getMainLooper()).idle();
        int stoppedAt = downs();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));

        assertEquals(stoppedAt, downs());
        assertFalse(java.lang.reflect.Proxy.isProxyClass(activity.getWindow().getCallback().getClass()));
        assertTrue(java.lang.reflect.Proxy.isProxyClass(watched.getClass()));
        assertEquals("the next room gets an idle chip", "Auto tap", chip().getText().toString());
    }

    @Test public void closingTheRoomStopsTheTapsAndTakesTheChip() {
        FakePage first = openRoom();
        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600));
        assertTrue(downs() > 0);

        first.resumed = false;
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1100));
        int stoppedAt = downs();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));

        assertEquals(stoppedAt, downs());
        assertNull(chip());
    }

    @Test public void leavingTikTokStopsTheTaps() {
        openRoom();
        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600));
        assertTrue(downs() > 0);

        controller.pause();
        int stoppedAt = downs();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));

        assertEquals(stoppedAt, downs());
        assertNull("the chip goes with the room", chip());
        controller.resume();
    }

    @Test public void lockingTheScreenStopsTheTaps() {
        openRoom();
        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600));
        assertTrue(downs() > 0);

        PowerManager power = (PowerManager) activity.getSystemService(Context.POWER_SERVICE);
        shadowOf(power).setIsInteractive(false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
        int stoppedAt = downs();
        shadowOf(power).setIsInteractive(true);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));

        assertEquals(stoppedAt, downs());
        assertEquals("Auto tap", chip().getText().toString());
    }

    @Test public void turningTheSwitchOffStopsTheTapsAndTakesTheChip() {
        openRoom();
        chip().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600));
        assertTrue(downs() > 0);

        Settings.LIVE_AUTO_TAP.save(false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1100));
        int stoppedAt = downs();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));

        assertEquals(stoppedAt, downs());
        assertNull(chip());
    }

    @Test public void theSwitchOffShowsNoChip() {
        Settings.LIVE_AUTO_TAP.save(false);
        openRoom();
        assertNull(chip());
    }
}
