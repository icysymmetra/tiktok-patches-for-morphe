package app.morphe.extension.tiktok.adskip;

import java.lang.ref.WeakReference;

/** A single replay of one occurrence, owned by one visit to one video on one player. */
final class AdSkipWatchSession {
    private static final long CONFIRM_MS = 1500;
    private static final long REWIND_MS = 250;
    final String aid;
    private final WeakReference<Object> player;
    private Override watched;

    AdSkipWatchSession(String aid, Object player) {
        this.aid = aid;
        this.player = new WeakReference<>(player);
    }

    AdSkipWatchSession visit(String aid, Object player) {
        return isFor(aid, player) ? this : new AdSkipWatchSession(aid, player);
    }

    boolean isFor(String aid, Object player) {
        return this.aid.equals(aid) && this.player.get() == player;
    }

    interface ReplaySeek { boolean seek(); }

    boolean replay(AdSkipWatchSession notice, long id, long start, long end, long now,
            ReplaySeek seek) {
        if (notice != this || end <= start) return false;
        // Arm before seeking: the player may report progress synchronously.
        Override attempt = new Override(id, start, end, now + CONFIRM_MS);
        watched = attempt;
        boolean accepted = false;
        try {
            accepted = seek.seek();
            return accepted;
        } finally {
            if (!accepted && watched == attempt) clearReplay();
        }
    }

    void onProgress(long position, long now) {
        Override attempt = watched;
        if (attempt == null) return;
        boolean inside = position >= attempt.start && position < attempt.end;
        if (attempt.furthest < 0) {
            if (now >= attempt.confirmBy) clearReplay();
            else if (inside) attempt.furthest = position;
        } else if (!inside || attempt.furthest - position > REWIND_MS) {
            // A subsequent pass, including a loop within the marker, needs another tap.
            clearReplay();
        } else {
            attempt.furthest = Math.max(attempt.furthest, position);
        }
    }

    void clearReplay() {
        watched = null;
    }

    boolean allows(long id, long start, long end) {
        return watched != null && AdSkipPlayback.isWatchOverride(watched.id, watched.start, watched.end,
                id, start, end);
    }

    private static final class Override {
        final long id, start, end, confirmBy;
        long furthest = -1;

        Override(long id, long start, long end, long confirmBy) {
            this.id = id;
            this.start = start;
            this.end = end;
            this.confirmBy = confirmBy;
        }
    }
}
