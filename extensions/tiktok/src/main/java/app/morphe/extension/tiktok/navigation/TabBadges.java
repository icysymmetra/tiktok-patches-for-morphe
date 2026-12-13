/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.navigation;

import android.view.View;

import androidx.annotation.Nullable;

import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.inbox.NoticeKinds;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * The unread badges on TikTok's bottom tabs: the red count on Inbox and the dot on Profile, and
 * the bubble over Inbox that counts new likes, followers, comments and who's LIVE (#170).
 *
 * <p>The count and the dot are drawn by the tab icon view, and every show or hide of either goes
 * through its own setter (the count through {@code setCountDotVisibility}, the dot through
 * {@code setTabDotVisibility}); the callers that fetch the views themselves animate them and
 * never write a visibility. So the answer is taken in the setter: hidden, it is GONE whatever
 * TikTok asked for, and a repeated native update cannot bring it back.
 *
 * <p>The bubble is no view of the tab icon. TikTok floats it up when it opens and again whenever
 * a count comes in, and every show starts in one method of its manager, which returns before
 * anything is built while the badges are hidden.
 */
public final class TabBadges {
    static final String FAMILY = "tab badges";
    /** The kinds left out of the Inbox badge and bubble (#558). */
    static final String KINDS_FAMILY = "badge kinds";

    /** The last count's before and after, and the last line logged, so a repeat logs nothing. */
    private static volatile String lastNum = "";
    private static volatile String lastLine = "";

    private TabBadges() { }

    public static int countDotVisibility(int visibility) {
        HookStatus.bound(FAMILY, "count badge");
        return hide(visibility);
    }

    public static int tabDotVisibility(int visibility) {
        HookStatus.bound(FAMILY, "dot badge");
        return hide(visibility);
    }

    /** Whether the bubble over Inbox stays down this time TikTok would show it. */
    public static boolean hideInboxBubble() {
        HookStatus.bound(FAMILY, "inbox bubble");
        return Settings.HIDE_TAB_BADGES.get();
    }

    /**
     * #558: the red count on Inbox, without the kinds picked under Inbox > Leave out of the Inbox
     * badge or Keep out of the Inbox. Called in the presenter's tab badge show, right after it has worked out the count,
     * the dot and the LIVE count, with TikTok's own map of counts by notice group and its map of
     * each group's attributes. Paused, the setting reads empty and the count stays TikTok's.
     */
    public static int badgeNum(Object counts, Object attrs, int num) {
        HookStatus.bound(KINDS_FAMILY, "tab badge");
        int shown = NoticeKinds.without(num, map(counts), map(attrs),
                badgeHidden(), NoticeKinds.SHOW_NUM);
        lastNum = num + " to " + shown;
        return shown;
    }

    /** The dot on Inbox, which TikTok shows when there's no count, without the hidden kinds. */
    public static int badgeDot(Object counts, Object attrs, int dot) {
        HookStatus.bound(KINDS_FAMILY, "tab badge");
        Map<?, ?> countMap = map(counts);
        Map<?, ?> attrMap = map(attrs);
        int shown = NoticeKinds.without(dot, countMap, attrMap,
                badgeHidden(), NoticeKinds.SHOW_DOT);
        String line = "count " + lastNum + ", dot " + dot + " to " + shown
                + ", groups " + NoticeKinds.describe(countMap, attrMap);
        if (!line.equals(lastLine)) {
            lastLine = line;
            Logger.printDebug(() -> "Inbox badge: " + line);
        }
        return shown;
    }

    /**
     * One slot of the bubble over Inbox: its count, or 0 for a hidden kind, which TikTok then
     * leaves out of the bubble. A bubble left with no slots isn't shown.
     */
    public static int bubbleCount(int group, int count) {
        HookStatus.bound(KINDS_FAMILY, "bubble slot");
        return count > 0 && hidden(group) ? 0 : count;
    }

    private static boolean hidden(int group) {
        NoticeKinds.Kind kind = NoticeKinds.ofGroup(group);
        return kind != null && badgeHidden().contains(kind);
    }

    /**
     * The kinds the badge leaves out: the ones picked for it, and the ones kept out of the Inbox
     * altogether, which have nothing left in the Inbox to count.
     */
    static Set<NoticeKinds.Kind> badgeHidden() {
        Set<NoticeKinds.Kind> kinds = NoticeKinds.parse(Settings.BADGE_HIDDEN_KINDS.get());
        kinds.addAll(NoticeKinds.parse(Settings.INBOX_HIDDEN_KINDS.get()));
        return kinds;
    }

    @Nullable
    private static Map<?, ?> map(Object value) {
        return value instanceof Map ? (Map<?, ?>) value : null;
    }

    private static int hide(int visibility) {
        return Settings.HIDE_TAB_BADGES.get() ? View.GONE : visibility;
    }
}
