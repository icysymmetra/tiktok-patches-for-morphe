package app.morphe.extension.tiktok.adskip;

import org.junit.Test;

import static org.junit.Assert.*;

public class AdSkipWatchSessionTest {
    @Test public void watchAppliesToChosenOccurrenceOnlyOnCurrentVisit() {
        Object player = new Object();
        AdSkipWatchSession a = new AdSkipWatchSession("a", player);
        assertTrue(a.replay(a, 4, 1000, 4000, 100, () -> {
            a.onProgress(1100, 101);
            assertTrue(a.allows(4, 1000, 4000)); // Even in a synchronous seek callback.
            return true;
        }));
        assertSame(a, a.visit("a", player));
        assertTrue(a.allows(4, 1050, 4010));
        assertFalse(a.allows(4, 7000, 9000));
        assertFalse(a.allows(5, 1000, 4000));
    }

    @Test public void quickSwipeAwayAndBackCannotCarryExceptionOrAcceptOldNotice() {
        Object player = new Object();
        AdSkipWatchSession a = new AdSkipWatchSession("a", player);
        assertTrue(a.replay(a, 4, 1000, 4000, 100, () -> true));
        AdSkipWatchSession b = a.visit("b", player);
        AdSkipWatchSession back = b.visit("a", player);
        assertNotSame(a, back);
        for (AdSkipWatchSession current : new AdSkipWatchSession[]{b, back, a.visit("a", new Object())}) {
            assertFalse(current.allows(4, 1000, 4000));
            assertFalse(current.replay(a, 4, 1000, 4000, 100, () -> {
                fail("An expired notice must not seek the active player");
                return true;
            }));
            assertFalse(current.allows(4, 1000, 4000));
        }
    }

    @Test public void failedSeekDoesNotSuppressSkipping() {
        Object player = new Object();
        AdSkipWatchSession a = new AdSkipWatchSession("a", player);
        assertFalse(a.replay(a, 4, 1000, 4000, 100, () -> false));
        assertFalse(a.allows(4, 1000, 4000));
    }

    @Test public void completedReplayIsConsumedBeforeTheNextManualReentry() {
        Object player = new Object();
        AdSkipWatchSession a = new AdSkipWatchSession("a", player);
        assertTrue(a.replay(a, 4, 1000, 4000, 100, () -> true));
        a.onProgress(4300, 150); // Old position while the seek is in flight.
        a.onProgress(1200, 300);
        a.onProgress(3950, 3050);
        assertTrue(a.allows(4, 1000, 4000));
        a.onProgress(4000, 3100);
        a.onProgress(2800, 3200);
        assertFalse(a.allows(4, 1000, 4000));
        assertEquals(4000, AdSkipPlayback.target(2800, 12000, 1000, 4000));
    }

    @Test public void loopOrRewindDuringReplayConsumesTheException() {
        AdSkipWatchSession a = new AdSkipWatchSession("a", new Object());
        assertTrue(a.replay(a, 4, 0, 4000, 100, () -> true));
        a.onProgress(90, 150);
        a.onProgress(3850, 3910);
        a.onProgress(3800, 3915); // Minor timestamp jitter is not another pass.
        assertTrue(a.allows(4, 0, 4000));
        a.onProgress(30, 4000); // The player never reports position == duration on a loop.
        assertFalse(a.allows(4, 0, 4000));
    }

    @Test public void acceptedButUnconfirmedSeekNeverBecomesAnExceptionLater() {
        AdSkipWatchSession a = new AdSkipWatchSession("a", new Object());
        assertTrue(a.replay(a, 4, 1000, 4000, 100, () -> true));
        a.onProgress(4500, 300);
        a.onProgress(4800, 1700);
        a.onProgress(1500, 1800);
        assertFalse(a.allows(4, 1000, 4000));
    }
}
