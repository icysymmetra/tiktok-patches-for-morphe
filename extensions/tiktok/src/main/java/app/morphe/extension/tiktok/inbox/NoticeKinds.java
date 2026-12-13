/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.inbox;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import app.morphe.extension.tiktok.blockauthor.Reflect;

/**
 * The kinds of notification TikTok counts for the Inbox (#558), told apart by the notice group
 * the server files each count under.
 *
 * <p>The group ids are TikTok's own: the bubble over Inbox lists its slots as like 3, comment 44,
 * mention 26, Add Yours 84, follower 7, message 99, upvote 228 and LIVE 260
 * ({@code AwemeNoticeBuildConfigService} and the bubble's priority list), and the LIVE slot reads
 * group 275 along with 260. Under TikTok's newer count strategy messages count under 30004. The
 * ids from 19999 up that aren't a kind are TikTok's own totals (29999 the red count, 19999 the
 * dot, 30000 and 30001 their notice-only parts, 30003 unread chats), so they belong to no kind.
 */
public final class NoticeKinds {
    public enum Kind {
        LIKES("likes", "Likes"),
        COMMENTS("comments", "Comments"),
        MENTIONS("mentions", "Mentions"),
        FOLLOWERS("followers", "Followers"),
        MESSAGES("messages", "Direct messages"),
        LIVE("live", "LIVE"),
        OTHER("other", "System and other notices");

        /** What the setting stores. */
        public final String key;
        /** The checklist row's English label, translated through the l10n tables. */
        public final String label;

        Kind(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    static final int LIKES_GROUP = 3;
    static final int COMMENTS_GROUP = 44;
    static final int MENTIONS_GROUP = 26;
    static final int FOLLOWERS_GROUP = 7;
    static final int MESSAGES_GROUP = 99;
    static final int MESSAGES_ENTRANCE = 30004;
    static final int LIVE_GROUP = 260;
    static final int LIVE_ROOM_GROUP = 275;

    /** TikTok leaves these groups out of its own totals, so they are never taken off one. */
    private static final Set<Integer> UNCOUNTED = Set.of(210, 214, 342);
    /**
     * TikTok's totals, kept in the same map as the groups, and 602, its default notice group
     * (what an Activity list without a group filter asks for, {@code LX/0BG4.LIZJ} on 48.0.2),
     * which can hold every kind at once.
     */
    private static final Set<Integer> TOTALS = Set.of(19999, 29999, 30000, 30001, 30003, 602);

    /** NoticeGroupAttrs.showType for a group that adds to the red count, and to the dot. */
    public static final String SHOW_NUM = "ShowNum";
    public static final String SHOW_DOT = "ShowDot";

    /**
     * The kinds the badge checklist offers. Messages aren't among them: TikTok adds unread chats
     * to the red count from the chat service as well as from group 99, and only the group's part
     * could be taken off.
     */
    public static final List<Kind> BADGE_KINDS = Collections.unmodifiableList(java.util.Arrays.asList(
            Kind.LIKES, Kind.COMMENTS, Kind.MENTIONS, Kind.FOLLOWERS, Kind.LIVE, Kind.OTHER));

    private NoticeKinds() { }

    /** The kind of a notice group, or null for one of TikTok's totals or its default group. */
    @Nullable
    public static Kind ofGroup(int group) {
        switch (group) {
            case LIKES_GROUP: return Kind.LIKES;
            case COMMENTS_GROUP: return Kind.COMMENTS;
            case MENTIONS_GROUP: return Kind.MENTIONS;
            case FOLLOWERS_GROUP: return Kind.FOLLOWERS;
            case MESSAGES_GROUP:
            case MESSAGES_ENTRANCE: return Kind.MESSAGES;
            case LIVE_GROUP:
            case LIVE_ROOM_GROUP: return Kind.LIVE;
            default: return TOTALS.contains(group) ? null : Kind.OTHER;
        }
    }

    /** The kinds a saved pick list names. Unknown words are skipped, so a later kind can't break it. */
    public static Set<Kind> parse(@Nullable String stored) {
        Set<Kind> kinds = EnumSet.noneOf(Kind.class);
        if (stored == null || stored.isEmpty()) return kinds;
        for (String token : stored.split("[,\\n]")) {
            String key = token.trim();
            for (Kind kind : Kind.values()) {
                if (kind.key.equalsIgnoreCase(key)) kinds.add(kind);
            }
        }
        return kinds;
    }

    /**
     * {@code total} with the counts of every group of a hidden kind taken off, the way TikTok
     * builds the total: a group adds to it only when its attributes say {@code showType} (ShowNum
     * for the red count, ShowDot for the dot), it isn't muted, and it isn't one TikTok leaves out.
     * Never below zero.
     */
    public static int without(int total, @Nullable Map<?, ?> counts, @Nullable Map<?, ?> attrs,
                              Set<Kind> hidden, String showType) {
        if (total <= 0 || hidden.isEmpty() || counts == null) return total;
        int taken = 0;
        for (Map.Entry<?, ?> entry : snapshot(counts)) {
            if (!(entry.getKey() instanceof Integer) || !(entry.getValue() instanceof Integer)) continue;
            int group = (Integer) entry.getKey();
            int count = (Integer) entry.getValue();
            if (count <= 0 || UNCOUNTED.contains(group)) continue;
            Kind kind = ofGroup(group);
            if (kind == null || !hidden.contains(kind)) continue;
            Object groupAttrs = attrs == null ? null : attrs.get(group);
            if (groupAttrs == null || "MUTE".equals(enumName(Reflect.readField(groupAttrs, "muteType")))) continue;
            if (!showType.equals(enumName(Reflect.readField(groupAttrs, "showType")))) continue;
            taken += count;
        }
        return Math.max(0, total - taken);
    }

    /** "group=count/type" for every group with a count, in group order, for the debug log. */
    public static String describe(@Nullable Map<?, ?> counts, @Nullable Map<?, ?> attrs) {
        if (counts == null) return "";
        Map<Integer, String> lines = new TreeMap<>();
        for (Map.Entry<?, ?> entry : snapshot(counts)) {
            if (!(entry.getKey() instanceof Integer) || !(entry.getValue() instanceof Integer)) continue;
            int count = (Integer) entry.getValue();
            if (count <= 0) continue;
            Object groupAttrs = attrs == null ? null : attrs.get(entry.getKey());
            String type = groupAttrs == null ? "none" : String.valueOf(enumName(Reflect.readField(groupAttrs, "showType")));
            if (groupAttrs != null && "MUTE".equals(enumName(Reflect.readField(groupAttrs, "muteType")))) type += " muted";
            lines.put((Integer) entry.getKey(), entry.getKey() + "=" + count + "/" + type);
        }
        return String.join(", ", lines.values());
    }

    private static List<Map.Entry<?, ?>> snapshot(Map<?, ?> counts) {
        try {
            return new ArrayList<>(counts.entrySet());
        } catch (RuntimeException raced) {
            return Collections.emptyList();
        }
    }

    @Nullable
    private static String enumName(@Nullable Object value) {
        return value instanceof Enum<?> ? ((Enum<?>) value).name() : null;
    }
}
