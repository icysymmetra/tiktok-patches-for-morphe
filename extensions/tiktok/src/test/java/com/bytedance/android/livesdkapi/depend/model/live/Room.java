package com.bytedance.android.livesdkapi.depend.model.live;

/** Test fixture for TikTok's LIVE room, the type a room page holds, not part of the extension. */
public class Room {
    public Object owner;
    public String idStr;
    /** The host's user ID, which a room from a list can carry without the host. */
    public long ownerUserId;
    /** Seconds since the epoch, as TikTok's own room keeps them. */
    public long createTime;
    public long startTime;
    /** How many are watching, as the room loaded with the feed says. */
    public int userCount;
}
