/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.ghostmode;

import android.os.Looper;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.SignedInUser;
import app.morphe.extension.tiktok.download.DramaEpisodes;
import app.morphe.extension.tiktok.seen.LocalWatchHistory;

import com.ss.android.ugc.aweme.feed.model.Aweme;
import com.ss.android.ugc.aweme.feed.model.FeedItemList;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Likes kept on this phone, on your own Liked videos tab (#615). TikTok's server never gets a
 * kept like, so the Liked list it sends never has those videos. TikTok's Liked list request hands
 * over what it was asked for at its start ({@link #likedListAsked}) and the list it got at its end
 * ({@link #likedList}), and the first page of the signed-in account's own list gets the kept
 * videos at the top, newest like first, ahead of what TikTok sent. A video TikTok's list already
 * has stays where TikTok put it.
 *
 * <p>The videos go into TikTok's own list, the one the tab's grid draws and its video page plays,
 * so opening one plays it and swiping goes on through the grid. Nothing is sent as a like: a video
 * liked in this process is the one TikTok already has, and any other is read by its id from
 * TikTok's one-post reply ({@link DramaEpisodes#post}), the read its player opens a shared link
 * with. That read goes off the request's thread, a few at a time, and the list waits a few seconds
 * at most; a video still loading turns up on the next load, and one TikTok has no post for (the
 * creator deleted it or made it private) is left out.
 *
 * <p>Other people's Liked tabs, a date jump's list and every later page come back as TikTok sent
 * them, except that a later page doesn't show a video again that's already at the top. With the
 * switch off or Hushfeed paused the list is TikTok's.
 */
public final class KeptLikesTab {
    /** The newest kept likes that go on the tab. Older ones past it stay on the phone's list only. */
    static final int MERGE_CAP = 200;
    /** How many kept videos one load reads from TikTok, newest first. The rest come with later loads. */
    static final int FETCH_CAP = 30;
    /** How long a load waits for those reads before the list goes on without the slow ones. */
    static long waitMs = 4_000L;
    private static final String HOOK_FAMILY = LiveUnseen.HOOK_FAMILY;
    private static final String HOOK = "kept likes on the Liked tab";

    /** One Liked list request: whose list, from where, and whether TikTok says it's your own page. */
    static final class Ask {
        final String userId;
        final String secUserId;
        final long maxCursor;
        final boolean myProfile;

        Ask(String userId, String secUserId, long maxCursor, boolean myProfile) {
            this.userId = userId;
            this.secUserId = secUserId;
            this.maxCursor = maxCursor;
            this.myProfile = myProfile;
        }
    }

    /** Reads one video by its id: the post, null when TikTok has none, or a throw when the read failed. */
    interface Fetcher {
        Object post(String id) throws Exception;
    }

    static volatile Fetcher fetcherForTests;
    static volatile Boolean mainThreadForTests;

    /** What the request on this thread was asked for, until its answer is in. */
    private static final ThreadLocal<Ask> ASKED = new ThreadLocal<>();
    /** Kept videos by id, least recently used first. */
    private static final Map<String, Object> POSTS = new LinkedHashMap<String, Object>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Object> eldest) {
            return size() > MERGE_CAP + 50;
        }
    };
    /** Kept videos TikTok sent no post for in this process. */
    private static final Set<String> GONE = Collections.newSetFromMap(new ConcurrentHashMap<>());
    /** Reads under way, by id. */
    private static final ConcurrentMap<String, Future<?>> LOADING = new ConcurrentHashMap<>();
    /** The videos the latest first page put at the top, which later pages don't repeat. */
    private static final Set<String> ON_TOP = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final ExecutorService READERS = Executors.newFixedThreadPool(3, task -> {
        Thread thread = new Thread(task, "hushfeed-kept-likes");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    private KeptLikesTab() {
    }

    /**
     * Called first thing in TikTok's Liked list request, with its user ids, the type it asks for,
     * the cursor it goes out with (after a date jump's), its page size and invalid-item counts, and
     * whether TikTok calls the page your own (non-zero for yes). Never throws.
     */
    public static void likedListAsked(String userId, String secUserId, int type, long maxCursor, int count,
                                      int invalidItemCount, int hidingInvalid, int myProfile) {
        try {
            ASKED.set(new Ask(userId, secUserId, maxCursor, myProfile != 0));
        } catch (Throwable unreadable) {
            HookStatus.threw(HOOK_FAMILY, HOOK, unreadable);
        }
    }

    /**
     * Called with the list TikTok's Liked list request is about to return, which it returns once
     * this is done: your own first page gets the kept videos at the top. Never throws.
     */
    public static void likedList(FeedItemList feed) {
        Ask ask = ASKED.get();
        ASKED.remove();
        try {
            if (ask == null || feed == null || !LocalLikes.enabled()) return;
            HookStatus.bound(HOOK_FAMILY, HOOK);
            if (!ownList(ask, SignedInUser.id(), SignedInUser.secId())) return;
            if (ask.maxCursor != 0) {
                dropRepeats(feed);
            } else {
                putFirst(feed, LocalLikes.entries());
            }
        } catch (Throwable unreadable) {
            HookStatus.threw(HOOK_FAMILY, HOOK, unreadable);
        }
    }

    /**
     * A video liked here in this process, from TikTok's own model, so its tab needs no read for it.
     * Called as TikTok sets the like, while the switch is on.
     */
    static void remember(String aid, Object aweme) {
        if (aid == null || aid.isEmpty() || !(aweme instanceof Aweme)) return;
        synchronized (POSTS) {
            POSTS.put(aid, aweme);
        }
        GONE.remove(aid);
    }

    /**
     * Whether the list is the signed-in account's own. The ids TikTok asks with decide it where
     * there's one to compare, else TikTok's own word that it's your profile page.
     */
    static boolean ownList(Ask ask, String me, String meSec) {
        if (me == null && meSec == null) return false;
        if (notEmpty(ask.userId) && me != null) return ask.userId.equals(me);
        if (notEmpty(ask.secUserId) && meSec != null) return ask.secUserId.equals(meSec);
        return ask.myProfile;
    }

    /** Puts the kept videos, newest like first, ahead of TikTok's first page. */
    static void putFirst(FeedItemList feed, List<LocalWatchHistory.Entry> kept) {
        List<?> items = feed.items;
        Set<String> has = new HashSet<>();
        if (items != null) {
            for (Object item : items) {
                String aid = aidOf(item);
                if (aid != null) has.add(aid);
            }
        }
        List<String> wanted = new ArrayList<>();
        int already = 0;
        int gone = 0;
        for (LocalWatchHistory.Entry row : kept) {
            if (wanted.size() >= MERGE_CAP) break;
            if (row.aid == null || row.aid.isEmpty()) continue;
            if (has.contains(row.aid)) {
                already++;
            } else if (GONE.contains(row.aid)) {
                gone++;
            } else if (!wanted.contains(row.aid)) {
                wanted.add(row.aid);
            }
        }
        int cached = 0;
        for (String aid : wanted) {
            synchronized (POSTS) {
                if (POSTS.containsKey(aid)) cached++;
            }
        }
        load(wanted);
        List<Object> top = new ArrayList<>();
        Set<String> shown = new HashSet<>();
        int waiting = 0;
        for (String aid : wanted) {
            Object post;
            synchronized (POSTS) {
                post = POSTS.get(aid);
            }
            if (post != null) {
                top.add(post);
                shown.add(aid);
            } else if (GONE.contains(aid)) {
                gone++;
            } else {
                waiting++;
            }
        }
        ON_TOP.clear();
        ON_TOP.addAll(shown);
        if (!top.isEmpty()) {
            List<Object> merged = new ArrayList<>(top.size() + (items == null ? 0 : items.size()));
            merged.addAll(top);
            if (items != null) merged.addAll(items);
            feed.items = merged;
        }
        int first = top.size();
        int fetched = Math.max(0, first - cached);
        int there = already;
        int missing = gone;
        int loading = waiting;
        Logger.printDebug(() -> "Kept likes on your Liked tab: " + first + " put first (" + fetched
                + " read from TikTok now), " + there + " already in TikTok's list, " + missing
                + " with no post, " + loading + " still loading");
    }

    /** A later page leaves out what the first page put at the top. */
    private static void dropRepeats(FeedItemList feed) {
        List<?> items = feed.items;
        if (items == null || ON_TOP.isEmpty()) return;
        List<Object> kept = new ArrayList<>(items.size());
        for (Object item : items) {
            String aid = aidOf(item);
            if (aid == null || !ON_TOP.contains(aid)) kept.add(item);
        }
        if (kept.size() == items.size()) return;
        int dropped = items.size() - kept.size();
        feed.items = kept;
        Logger.printDebug(() -> "Kept likes on your Liked tab: " + dropped + " left off a later page, already at the top");
    }

    /**
     * Reads the newest {@link #FETCH_CAP} wanted videos this process doesn't have yet, a few at a
     * time, and waits for them up to {@link #waitMs}; never on the main thread. A read is listed
     * as under way before it starts, so it's never started twice and always taken off the list.
     */
    private static void load(List<String> wanted) {
        List<Future<?>> reads = new ArrayList<>();
        int asked = 0;
        for (String aid : wanted) {
            if (asked >= FETCH_CAP) break;
            boolean have;
            synchronized (POSTS) {
                have = POSTS.containsKey(aid);
            }
            if (have) continue;
            asked++;
            FutureTask<Void> task = new FutureTask<>(() -> read(aid), null);
            Future<?> running = LOADING.putIfAbsent(aid, task);
            if (running == null) {
                running = task;
                READERS.execute(task);
            }
            reads.add(running);
        }
        if (reads.isEmpty() || onMainThread()) return;
        long until = System.currentTimeMillis() + waitMs;
        for (Future<?> future : reads) {
            long left = until - System.currentTimeMillis();
            if (left <= 0) break;
            try {
                future.get(left, TimeUnit.MILLISECONDS);
            } catch (TimeoutException late) {
                break;
            } catch (Exception failed) {
                // The read logs its own failure; the video waits for the next load.
            }
        }
    }

    private static void read(String aid) {
        try {
            Fetcher forTests = fetcherForTests;
            Object post = forTests != null ? forTests.post(aid) : DramaEpisodes.post(aid);
            if (post == null) {
                GONE.add(aid);
                return;
            }
            if (!aid.equals(aidOf(post))) {
                Logger.printDebug(() -> "Kept likes on your Liked tab: TikTok answered another post for a kept like");
                return;
            }
            synchronized (POSTS) {
                POSTS.put(aid, post);
            }
        } catch (Throwable failed) {
            Logger.printDebug(() -> "Kept likes on your Liked tab: a kept video couldn't be read, trying again next load");
        } finally {
            LOADING.remove(aid);
        }
    }

    private static boolean onMainThread() {
        Boolean forTests = mainThreadForTests;
        if (forTests != null) return forTests;
        return Looper.myLooper() == Looper.getMainLooper();
    }

    private static String aidOf(Object item) {
        if (!(item instanceof Aweme)) return null;
        try {
            String aid = ((Aweme) item).getAid();
            return aid == null || aid.isEmpty() ? null : aid;
        } catch (Throwable unreadable) {
            return null;
        }
    }

    private static boolean notEmpty(String value) {
        return value != null && !value.isEmpty();
    }

    /** Forgets every video read and every list seen, as a restart does. For tests. */
    static void resetForTests() {
        synchronized (POSTS) {
            POSTS.clear();
        }
        GONE.clear();
        LOADING.clear();
        ON_TOP.clear();
        ASKED.remove();
        fetcherForTests = null;
        mainThreadForTests = null;
        waitMs = 4_000L;
    }
}
