/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.privacy;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Removes every item of one of the account's lists, one at a time, the way a person tapping
 * through them would: a page is read, each item on it is removed with a pause before every
 * request, and the page is read again until nothing new comes back.
 *
 * <p>Nothing here knows TikTok. A {@link Source} reads pages and removes items, a {@link Pacer}
 * waits, and the first refusal, captcha, rate limit or network error ends the run with the count
 * so far. The one exception is a refusal the source marks as about that item alone, such as a
 * comment on a video that's gone (#557): the source's second way to remove it is tried after the
 * usual pause, when it has one, and only then is the item skipped and counted. The run goes on
 * unless {@link #SKIPS_IN_A_ROW} of them come back to back.</p>
 *
 * <p>With a {@link Range}, only the items whose time it covers are removed (#598). The rest stay
 * where they are and the run reads on past them, and an item the list gives no time for is left
 * too and counted apart, since there's no telling which side of the range it falls on.</p>
 */
public final class CleanupRunner {
    /** Shortest pause before a request, so a run reads like a person and not a script. */
    static final long PAUSE_MS = 1_500L;
    /** The most the pause adds on top of {@link #PAUSE_MS}, picked afresh each time. */
    static final long JITTER_MS = 1_500L;
    /**
     * Pages in a row that bring nothing new before a run calls it done. A list whose items
     * keep coming back after they were removed would otherwise be walked forever.
     */
    static final int STALE_PAGES = 20;
    /**
     * Items in a row TikTok refused one by one before the run takes it as TikTok refusing them
     * all. A refusal that only looks like it's about one item mustn't keep a run sending request
     * after refused request down the whole list.
     */
    static final int SKIPS_IN_A_ROW = 10;

    /** How a run ended. */
    public enum End {
        /** The list ran out. */
        DONE,
        /** Someone pressed Stop, or the account changed. */
        STOPPED,
        /** TikTok said no: a status code, a captcha or verify check, or a rate limit. */
        REFUSED,
        /** The request didn't get an answer. */
        NETWORK,
        /** This TikTok build doesn't have the call. */
        UNSUPPORTED
    }

    /**
     * One page of a list: the ids on it, when each was made if the list says, where the next page
     * starts and whether there is one.
     */
    public static final class Page {
        final List<String> ids;
        /** Seconds since 1970 by id, for the ids the list gave a time. */
        final Map<String, Long> times;
        final long next;
        final boolean more;

        public Page(List<String> ids, long next, boolean more) {
            this(ids, null, next, more);
        }

        public Page(List<String> ids, Map<String, Long> times, long next, boolean more) {
            this.ids = ids == null ? Collections.<String>emptyList() : ids;
            this.times = times == null ? Collections.<String, Long>emptyMap() : times;
            this.next = next;
            this.more = more;
        }

        /** When the item was made, in seconds, or 0 when the list didn't say. */
        long timeOf(String id) {
            Long time = times.get(id);
            return time == null ? 0L : time;
        }
    }

    /** The items a run removes, by when each was made. */
    public interface Range {
        boolean covers(long seconds);
    }

    /** A request that ended the run, or with {@link #onlyThisItem()} one the run skips. */
    public static final class Failure extends Exception {
        final End end;
        /** The code TikTok's server answered with, or 0 when it named none. */
        final int code;
        final boolean onlyThisItem;

        public Failure(End end, String detail) {
            this(end, detail, 0, false);
        }

        public Failure(End end, String detail, int code) {
            this(end, detail, code, false);
        }

        private Failure(End end, String detail, int code, boolean onlyThisItem) {
            super(detail);
            this.end = end;
            this.code = code;
            this.onlyThisItem = onlyThisItem;
        }

        public End end() {
            return end;
        }

        public int code() {
            return code;
        }

        /** Whether the refusal was about the one item asked for, so the run can skip it. */
        public boolean onlyThisItem() {
            return onlyThisItem;
        }

        /** The same refusal, marked as about the one item asked for. */
        public Failure forThisItemOnly() {
            Failure item = new Failure(end, getMessage(), code, true);
            item.setStackTrace(getStackTrace());
            return item;
        }
    }

    /** A request with nothing to read back but whether it worked. */
    public interface Request {
        void send() throws Failure;
    }

    /** Where the list comes from and how an item leaves it. */
    public interface Source {
        Page fetch(long cursor) throws Failure;

        void remove(String id) throws Failure;

        /**
         * A second way to remove an item TikTok refused on its own, sent after the same pause as
         * the rest before the item is skipped. Null when there's no other way.
         */
        default Request again(String id) {
            return null;
        }

        /**
         * One more request once the list has run out, for what the list never shows, sent after
         * the same pause as the rest. Null when there's nothing more.
         */
        default Request last() {
            return null;
        }
    }

    /** Waits between requests. {@link #wake()} ends a wait early, for Stop. */
    public interface Pacer {
        void pause(long ms) throws InterruptedException;

        void wake();
    }

    /** Hears each removal and the end, on the run's own thread. */
    public interface Listener {
        void removed(int count);
    }

    private final Source source;
    private final Pacer pacer;
    private final Random random;
    private final Listener listener;
    /** The items to remove, or null for every one. */
    private final Range range;
    private final Set<String> tried = new HashSet<>();
    private volatile boolean stopRequested;
    private volatile int removed;
    private volatile int skipped;
    private volatile int undated;
    /** What TikTok said about the last refusal, skipped or not, for the log. Null when none came. */
    private volatile String lastRefusal;

    public CleanupRunner(Source source, Pacer pacer, Random random, Listener listener) {
        this(source, pacer, random, listener, null);
    }

    public CleanupRunner(Source source, Pacer pacer, Random random, Listener listener, Range range) {
        this.source = source;
        this.pacer = pacer;
        this.random = random;
        this.listener = listener;
        this.range = range;
    }

    /** Asks the run to end before its next request. Safe from any thread. */
    public void stop() {
        stopRequested = true;
        pacer.wake();
    }

    public boolean stopRequested() {
        return stopRequested;
    }

    /** Items removed so far. */
    public int removed() {
        return removed;
    }

    /** Items TikTok wouldn't remove one by one, which the run went past. */
    public int skipped() {
        return skipped;
    }

    /** Items a range left because the list gave no time for them. */
    public int undated() {
        return undated;
    }

    /** What TikTok said about the last refusal, or null when none came. */
    public String lastRefusal() {
        return lastRefusal;
    }

    /**
     * Works through the list and answers how it ended. Each page is read again from the same
     * place after it gave up items, since an offset list moves up the ones behind them and a
     * cursor list leaves the rest where they were, so the same read serves both.
     */
    public End run() {
        long cursor = 0;
        boolean first = true;
        int stale = 0;
        int skipsInARow = 0;
        try {
            while (true) {
                if (!first && !pause()) return End.STOPPED;
                first = false;
                if (stopRequested) return End.STOPPED;
                Page page = source.fetch(cursor);
                boolean removedAny = false;
                boolean leftAny = false;
                for (String id : page.ids) {
                    if (id == null || id.isEmpty() || !tried.add(id)) continue;
                    if (range != null) {
                        long time = page.timeOf(id);
                        if (time <= 0) undated++;
                        if (time <= 0 || !range.covers(time)) {
                            leftAny = true;
                            continue;
                        }
                    }
                    if (!pause() || stopRequested) return End.STOPPED;
                    Failure refusedAlone = refusalOfThisItemOnly(() -> source.remove(id));
                    Request again = refusedAlone == null ? null : source.again(id);
                    if (again != null) {
                        if (!pause() || stopRequested) return End.STOPPED;
                        refusedAlone = refusalOfThisItemOnly(again);
                    }
                    if (refusedAlone != null) {
                        // A skipped item stays listed, so the same page read again brings
                        // nothing new from it and the run moves past it like a sticky one.
                        lastRefusal = refusedAlone.getMessage();
                        skipped++;
                        if (++skipsInARow >= SKIPS_IN_A_ROW) return End.REFUSED;
                        continue;
                    }
                    skipsInARow = 0;
                    removedAny = true;
                    removed++;
                    if (listener != null) listener.removed(removed);
                }
                if (removedAny) {
                    stale = 0;
                    continue;
                }
                // Items a range leaves are new all the same: pages of them aren't a list stuck
                // on items it keeps bringing back.
                if (leftAny) stale = 0;
                if (!page.more || page.next == cursor || ++stale >= STALE_PAGES) return finish();
                cursor = page.next;
            }
        } catch (Failure failure) {
            lastRefusal = failure.getMessage();
            return stopRequested ? End.STOPPED : failure.end;
        } catch (RuntimeException unexpected) {
            return stopRequested ? End.STOPPED : End.UNSUPPORTED;
        }
    }

    /**
     * Sends a removal and answers TikTok's refusal of that item alone, or null when it went. Any
     * other refusal, or one that comes after Stop, ends the run.
     */
    private Failure refusalOfThisItemOnly(Request removal) throws Failure {
        try {
            removal.send();
            return null;
        } catch (Failure refused) {
            if (stopRequested || !refused.onlyThisItem) throw refused;
            return refused;
        }
    }

    /**
     * Sends the source's last request, if it has one, and answers how the run ended. That request
     * is for what the list never shows, which has no time a range could go by, so a run with a
     * range doesn't send it.
     */
    private End finish() throws Failure {
        Request last = range == null ? source.last() : null;
        if (last == null) return End.DONE;
        if (!pause() || stopRequested) return End.STOPPED;
        last.send();
        return End.DONE;
    }

    /** Waits before a request. False when Stop came during the wait. */
    private boolean pause() {
        if (stopRequested) return false;
        long ms = PAUSE_MS + (long) (random.nextDouble() * JITTER_MS);
        try {
            pacer.pause(ms);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            stopRequested = true;
            return false;
        }
        return !stopRequested;
    }

    /** A pacer that sleeps on a lock, so {@link CleanupRunner#stop()} cuts a wait short. */
    public static final class LockPacer implements Pacer {
        private final Object lock = new Object();
        private boolean woken;

        @Override
        public void pause(long ms) throws InterruptedException {
            long until = System.currentTimeMillis() + ms;
            synchronized (lock) {
                while (!woken) {
                    long left = until - System.currentTimeMillis();
                    if (left <= 0) return;
                    lock.wait(left);
                }
            }
        }

        @Override
        public void wake() {
            synchronized (lock) {
                woken = true;
                lock.notifyAll();
            }
        }
    }
}
