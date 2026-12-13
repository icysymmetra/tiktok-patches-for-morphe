/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.inbox;

import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.settings.Settings;

/** Reads category identity from the verified model fields, independently of visible titles. */
public final class InboxModelFilter {
    private InboxModelFilter() {}

    /**
     * The id of the Contacts row asking you to find your contacts (#578), TikTok's
     * ContactPermissionPod. It answers this id and has none of the other rows' fields.
     */
    static final String CONTACTS_ROW_ID = "contact_permission";

    static BooleanSetting settingFor(Object row) {
        Object id = Reflect.invoke(row, "itemUniqueId");
        if ("archive_entrance".equals(id)) return Settings.HIDE_INBOX_ARCHIVE;
        if (CONTACTS_ROW_ID.equals(id)) return Settings.HIDE_INBOX_CONTACTS;
        // ActivityPod.dataType is FOLLOWER, ACTIVITY or SHOP, including cached pods.
        Object dataType = Reflect.readField(row, "dataType");
        if (dataType instanceof Enum<?>) {
            switch (((Enum<?>) dataType).name()) {
                case "FOLLOWER": return Settings.HIDE_INBOX_NEW_FOLLOWERS;
                case "ACTIVITY": return Settings.HIDE_INBOX_ACTIVITY;
                case "SHOP": return Settings.HIDE_INBOX_SHOP;
                default: break;
            }
        }
        // InboxEntrancePod wraps InboxEntranceCell. The cell's named predicates use
        // stable server ids: Activity=1, Follower=2, Tako=9. Conversations aren't cells.
        Object cell = Reflect.readField(row, "entranceCell");
        if (Boolean.TRUE.equals(Reflect.invoke(cell, "isFollower"))) return Settings.HIDE_INBOX_NEW_FOLLOWERS;
        if (Boolean.TRUE.equals(Reflect.invoke(cell, "isActivity"))) return Settings.HIDE_INBOX_ACTIVITY;
        if (Boolean.TRUE.equals(Reflect.invoke(cell, "isTako"))) return Settings.HIDE_INBOX_TAKO;
        if (isBulletinBoard(cell)) return Settings.HIDE_INBOX_BULLETIN_BOARDS;
        return null;
    }

    /**
     * #558: the kind of notification an Inbox row stands for, for Keep out of the Inbox, or null
     * for a row of several kinds (Activity) or none (chats, Tako, Bulletin board, Shop). New
     * followers is followers and the System notifications cell (id 3, {@code isSystemNoticeBox})
     * is system notices. Any other cell counts only when its notice group is a LIVE one or a
     * single kind's own group, never as "other" for a group nothing names.
     */
    @androidx.annotation.Nullable
    static NoticeKinds.Kind kindFor(Object row) {
        Object id = Reflect.invoke(row, "itemUniqueId");
        if ("archive_entrance".equals(id) || CONTACTS_ROW_ID.equals(id)) return null;
        Object dataType = Reflect.readField(row, "dataType");
        if (dataType instanceof Enum<?>) {
            return "FOLLOWER".equals(((Enum<?>) dataType).name()) ? NoticeKinds.Kind.FOLLOWERS : null;
        }
        Object cell = Reflect.readField(row, "entranceCell");
        if (cell == null) return null;
        if (Boolean.TRUE.equals(Reflect.invoke(cell, "isFollower"))) return NoticeKinds.Kind.FOLLOWERS;
        if (Boolean.TRUE.equals(Reflect.invoke(cell, "isSystemNoticeBox"))) return NoticeKinds.Kind.OTHER;
        if (Boolean.TRUE.equals(Reflect.invoke(cell, "isActivity"))
                || Boolean.TRUE.equals(Reflect.invoke(cell, "isTako")) || isBulletinBoard(cell)) return null;
        Object group = Reflect.readField(cell, "group");
        if (!(group instanceof Integer)) return null;
        NoticeKinds.Kind kind = NoticeKinds.ofGroup((Integer) group);
        return kind == NoticeKinds.Kind.OTHER || kind == NoticeKinds.Kind.MESSAGES ? null : kind;
    }

    /**
     * The server id of a Bulletin board cell. InboxEntrancePod hands the archive screen its
     * target only for this id and returns nothing for every other cell, on 47.0.3, 47.1.3 and
     * 47.1.4 alike, and the cell has no named predicate the way the others do.
     */
    static final int BULLETIN_BOARD_CELL_ID = 15;

    static boolean isBulletinBoard(Object cell) {
        Object id = Reflect.readField(cell, "cellId");
        return id instanceof Integer && (Integer) id == BULLETIN_BOARD_CELL_ID;
    }
}
