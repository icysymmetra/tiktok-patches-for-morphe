package com.bytedance.android.livesdkapi.session;

import com.bytedance.android.livesdkapi.depend.model.live.Room;

import java.util.List;

/**
 * Test fixture for TikTok's LIVE enter config, the one a room page is opened with, not part of
 * the extension. TikTok keeps these member names, and their types, on 48.1.3.
 */
public class EnterRoomConfig {
    public StreamData mStreamData = new StreamData();
    public RoomsData mRoomsData = new RoomsData();

    public static class StreamData {
        public String pullStreamData;
        public long streamRoomId;
    }

    public static class RoomsData {
        public long roomId;
        public long enterRoomId;
        public String userId;
        public long enterUserId;
        public Room enterRoomCache;
        /** The room as TikTok's server sends it, JSON, which the room page reads before its enter. */
        public String preLoadRoomInfo;
        public ConfigRoomExtraInfo configRoomExtraInfo;
    }

    /** The host details a room's opener passes along. */
    public static class ConfigRoomExtraInfo {
        public String nickName;
        public String username;
        public String avatarThumbUri;
        public List<String> avatarThumbUrls;
    }
}
