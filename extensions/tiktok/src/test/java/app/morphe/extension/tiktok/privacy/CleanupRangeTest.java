package app.morphe.extension.tiktok.privacy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.TimeZone;

import org.junit.Test;

/**
 * Where a cleanup date range starts and ends (#598): days begin at midnight where the phone is,
 * "older" and "newer" leave the day itself out, and "between" takes both of its days whole.
 * The instants come from Python's zoneinfo, not from the code under test.
 */
public class CleanupRangeTest {
    private static final TimeZone NEW_YORK = TimeZone.getTimeZone("America/New_York");
    private static final TimeZone TOKYO = TimeZone.getTimeZone("Asia/Tokyo");
    private static final long NY_JUN_5 = 1_749_096_000L;
    private static final long NY_JUN_6 = 1_749_182_400L;
    private static final long NY_JUN_8 = 1_749_355_200L;
    private static final long NY_MAR_9 = 1_741_496_400L;
    private static final long NY_MAR_10 = 1_741_579_200L;
    private static final long TOKYO_JUN_5 = 1_749_049_200L;

    @Test public void olderThanADayIsEverythingBeforeThatDayBegan() {
        CleanupRange range = CleanupRange.older("2025-06-05");
        assertTrue(range.covers(NY_JUN_5 - 1, NEW_YORK));
        assertFalse(range.covers(NY_JUN_5, NEW_YORK));
        assertFalse(range.covers(NY_JUN_6 - 1, NEW_YORK));
    }

    @Test public void newerThanADayIsEverythingFromTheNextDayOn() {
        CleanupRange range = CleanupRange.newer("2025-06-05");
        assertFalse(range.covers(NY_JUN_5, NEW_YORK));
        assertFalse(range.covers(NY_JUN_6 - 1, NEW_YORK));
        assertTrue(range.covers(NY_JUN_6, NEW_YORK));
    }

    @Test public void betweenTakesBothDaysWholeInEitherOrder() {
        for (CleanupRange range : new CleanupRange[]{
                CleanupRange.between("2025-06-05", "2025-06-07"),
                CleanupRange.between("2025-06-07", "2025-06-05")}) {
            assertEquals("between 2025-06-05 2025-06-07", range.saveText());
            assertFalse(range.covers(NY_JUN_5 - 1, NEW_YORK));
            assertTrue(range.covers(NY_JUN_5, NEW_YORK));
            assertTrue(range.covers(NY_JUN_8 - 1, NEW_YORK));
            assertFalse(range.covers(NY_JUN_8, NEW_YORK));
        }
    }

    @Test public void aDayBeginsWhereThePhoneIs() {
        CleanupRange range = CleanupRange.older("2025-06-05");
        // Tokyo's June 5 began 13 hours before New York's.
        assertFalse(range.covers(TOKYO_JUN_5, TOKYO));
        assertTrue(range.covers(TOKYO_JUN_5, NEW_YORK));
        // The day the clocks went forward is 23 hours long.
        CleanupRange day = CleanupRange.between("2025-03-09", "2025-03-09");
        assertTrue(day.covers(NY_MAR_10 - 1, NEW_YORK));
        assertFalse(day.covers(NY_MAR_10, NEW_YORK));
        assertEquals(23 * 3600, NY_MAR_10 - NY_MAR_9);
    }

    @Test public void aTimeInMillisecondsReadsTheSame() {
        CleanupRange range = CleanupRange.older("2025-06-05");
        assertTrue(range.covers((NY_JUN_5 - 1) * 1000, NEW_YORK));
        assertFalse(range.covers(NY_JUN_5 * 1000, NEW_YORK));
    }

    @Test public void noTimeIsNeverInARangeAndEverythingTakesAll() {
        assertFalse(CleanupRange.older("2025-06-05").covers(0, NEW_YORK));
        assertFalse(CleanupRange.newer("2025-06-05").covers(-5, NEW_YORK));
        assertTrue(CleanupRange.EVERYTHING.covers(0, NEW_YORK));
        assertTrue(CleanupRange.EVERYTHING.covers(NY_JUN_5, NEW_YORK));
    }

    @Test public void theSavedTextReadsBackAndAnythingElseIsEverything() {
        for (String saved : new String[]{"older 2025-06-05", "newer 2024-12-31", "between 2025-01-01 2025-02-28"}) {
            assertEquals(saved, CleanupRange.parse(saved).saveText());
        }
        for (String junk : new String[]{null, "", "older", "older 2025-02-30", "newer 2025-6-5",
                "between 2025-06-05", "since 2025-06-05", "older 2025-06-05 2025-06-07"}) {
            assertSame(junk, CleanupRange.EVERYTHING, CleanupRange.parse(junk));
        }
        assertEquals("", CleanupRange.EVERYTHING.saveText());
    }
}
