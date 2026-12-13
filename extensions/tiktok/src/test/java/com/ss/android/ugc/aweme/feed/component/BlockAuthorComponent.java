package com.ss.android.ugc.aweme.feed.component;

import com.ss.android.ugc.aweme.profile.model.User;

import java.util.ArrayList;
import java.util.List;

/**
 * TikTok's feed block component, as far as its block and unblock events go: each handler names
 * its event's class, which TikTok obfuscates. The events here record each post instead of
 * reaching a bus.
 */
public class BlockAuthorComponent {
    public void onBlockUserEvent(BlockUserEvent event) {
    }

    public void onUnBlockUserEvent(UnblockUserEvent event) {
    }

    /** TikTok's block event: one public account field among two counts, and a post that sends it. */
    public static final class BlockUserEvent {
        public static final List<BlockUserEvent> POSTED = new ArrayList<>();
        /** A static account field, which the extension must never write through. */
        public static User LAST;
        public User LIZ;
        public Integer LIZIZ;
        public Integer LIZJ;

        public BlockUserEvent() {
        }

        public Object post() {
            POSTED.add(this);
            return this;
        }
    }

    /** TikTok's unblock event: the account alone. */
    public static final class UnblockUserEvent {
        public static final List<UnblockUserEvent> POSTED = new ArrayList<>();
        public User LIZ;

        public UnblockUserEvent() {
        }

        public Object post() {
            POSTED.add(this);
            return this;
        }
    }
}
