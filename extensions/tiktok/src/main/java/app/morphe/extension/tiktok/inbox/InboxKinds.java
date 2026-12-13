/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.inbox;

import androidx.annotation.Nullable;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.inbox.NoticeKinds.Kind;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * #558: the kinds of notification picked under Inbox > Keep out of the Inbox. Their rows leave
 * the Inbox list (the New followers row for followers, the System notifications row for system
 * and other notices, a row filed under a LIVE group for LIVE), and the Activity page drops their
 * notices from every list but the kind's own tab, where you went to see them.
 *
 * <p>A notice on the Activity page is a MusNotice (BaseNotice). Its kind is read only where the
 * bean says it: the LIVE recommendation type ({@code BaseNotice.RECOMMEND_LIVE}, 50), the like
 * type the Likes list uses (41), or the one sub-notice the server filled ({@code digg},
 * {@code comment}, {@code at}, {@code follow}, {@code follow_request_approve} or
 * {@code announcement}). A template notice of any other type is no kind and stays; the debug log
 * lists the types each page held so a later build can name more.
 */
public final class InboxKinds {
    static final String FAMILY = "inbox kinds";

    /** {@code BaseNotice.RECOMMEND_LIVE}: someone you follow is LIVE. */
    static final int RECOMMEND_LIVE_TYPE = 50;

    /** The kinds the checklist offers. Chats have the Hide conversations switch. */
    public static final List<Kind> OFFERED = NoticeKinds.BADGE_KINDS;

    private static volatile String lastLine = "";

    private InboxKinds() { }

    /** The kinds kept out of the Inbox. Paused, the setting reads empty. */
    public static Set<Kind> hidden() {
        return NoticeKinds.parse(Settings.INBOX_HIDDEN_KINDS.get());
    }

    static boolean isHidden(@Nullable Kind kind) {
        return kind != null && hidden().contains(kind);
    }

    /** The kind a notice on the Activity page is, or null when the bean doesn't say. */
    @Nullable
    static Kind ofNotice(@Nullable Object notice) {
        if (notice == null) return null;
        Object type = Reflect.readField(notice, "type");
        if (type instanceof Integer) {
            if ((Integer) type == RECOMMEND_LIVE_TYPE) return Kind.LIVE;
            if ((Integer) type == ActivityLikeBundler.LIKE_TYPE) return Kind.LIKES;
        }
        if (Reflect.readField(notice, "diggNotice") != null) return Kind.LIKES;
        if (Reflect.readField(notice, "commentNotice") != null) return Kind.COMMENTS;
        if (Reflect.readField(notice, "atMe") != null) return Kind.MENTIONS;
        if (Reflect.readField(notice, "followNotice") != null
                || Reflect.readField(notice, "followApproveNotice") != null) return Kind.FOLLOWERS;
        if (Reflect.readField(notice, "announcement") != null) return Kind.OTHER;
        return null;
    }

    /**
     * Called first in NotificationResultViewModel's page handler with (view model, response,
     * load reason), before TikTok reads the page, the same place Group likes per comment folds
     * its likes.
     */
    public static void onPage(Object viewModel, Object response, Object reason) {
        try {
            HookStatus.bound(FAMILY, "activity page");
            Set<Kind> hidden = hidden();
            if (hidden.isEmpty() || response == null) return;
            Object group = Reflect.invoke(viewModel, "getGroupType");
            int own = group instanceof Integer ? (Integer) group : Integer.MIN_VALUE;
            Object lists = Reflect.readField(response, "notices");
            if (!(lists instanceof List)) return;
            Map<String, Integer> seen = new TreeMap<>();
            int dropped = 0;
            for (Object items : (List<?>) lists) {
                Object notices = Reflect.readField(items, "items");
                if (notices instanceof List) {
                    @SuppressWarnings("unchecked") List<Object> page = (List<Object>) notices;
                    dropped += drop(page, hidden, own, seen);
                }
            }
            String line = "group " + own + ", dropped " + dropped + ", types " + seen;
            if (!line.equals(lastLine)) {
                lastLine = line;
                Logger.printDebug(() -> "Keep out of the Inbox: " + line);
            }
        } catch (Throwable failure) {
            Logger.printException(() -> "Keep out of the Inbox: page skipped", failure);
        }
    }

    /**
     * Takes the notices of a hidden kind off [page], unless [ownGroup] is that kind's own list,
     * and returns how many went. [seen] gets one "type/kind" entry per notice for the log.
     */
    static int drop(List<Object> page, Set<Kind> hidden, int ownGroup, Map<String, Integer> seen) {
        int dropped = 0;
        for (Iterator<Object> it = page.iterator(); it.hasNext(); ) {
            Object notice = it.next();
            Kind kind = ofNotice(notice);
            Object type = Reflect.readField(notice, "type");
            String key = type + "/" + (kind == null ? "?" : kind.key);
            Integer count = seen.get(key);
            seen.put(key, count == null ? 1 : count + 1);
            if (kind != null && hidden.contains(kind) && !isOwnList(kind, ownGroup)) {
                it.remove();
                dropped++;
            }
        }
        return dropped;
    }

    /** Whether [group] is the Activity page's own tab for [kind]. System notices have none. */
    static boolean isOwnList(Kind kind, int group) {
        return kind != Kind.OTHER && NoticeKinds.ofGroup(group) == kind;
    }
}
