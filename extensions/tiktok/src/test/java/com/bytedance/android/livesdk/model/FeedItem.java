package com.bytedance.android.livesdk.model;

import com.bytedance.android.livesdkapi.depend.model.live.Room;

/** Test stand-in for one item of the LIVE list a room opens from: its room, and the room's data as the server sent it. */
public class FeedItem {
    public Object item;
    public Room room;
    /** TikTok keeps a gson tree here; its text is the room's JSON. */
    public Object data;

    public Room getRoom() {
        return room;
    }
}
