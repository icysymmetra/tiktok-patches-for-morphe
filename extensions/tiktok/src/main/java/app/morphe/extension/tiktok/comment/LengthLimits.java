/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.comment;

import app.morphe.extension.tiktok.settings.Settings;

/**
 * Raises the length TikTok's app stops typing at in the comment box, the repost note boxes and
 * the bio editor.
 *
 * <p>Each box reads its limit once, as an int: the comment keyboard's limit getter, the max its
 * emoji-aware length filter is built with in the repost note boxes, and the constant the bio
 * editor compares the bio with (160 on 47.x) for its overflow state, its counter and its mention
 * check. The patch hands each of those ints here. With the switch on, the limit goes up to
 * {@link #LIFTED}, never down. What the server accepts is up to the server: a comment it turns
 * down comes back through TikTok's own error path, which this leaves alone.
 *
 * <p>The post editor's hashtag cap goes through {@link #hashtagLimit} the same way. TikTok reads
 * it from a server setting (5 on accounts in its hashtag limit test) in one getter, and the
 * caption box (which erases a "#" typed at the cap and strips pasted hashtags past it), the
 * hashtag button, the hashtags it adds to a post itself and the check that stops a post before
 * it's sent all ask that getter. The app carries no count for TikTok's web upload, so the switch
 * raises the cap to {@link #LIFTED}, more hashtags than a caption has room for. Nothing here adds
 * to or takes from what the caption says.
 */
public final class LengthLimits {
    /** The limit with the switch on. Far past what anyone types, small enough for TikTok's arithmetic. */
    static final int LIFTED = 10_000;

    /** TikTok's own hashtag cap as the editor last read it, or -1 before the first read. */
    private static volatile int tiktokHashtagCap = -1;

    private LengthLimits() {}

    /** The limit TikTok uses for a box whose own limit is {@code original}. */
    public static int limit(int original) {
        return Settings.LIFT_LENGTH_LIMITS.get() ? Math.max(original, LIFTED) : original;
    }

    /** The hashtag cap the post editor uses when TikTok's own is {@code original}. */
    public static int hashtagLimit(int original) {
        tiktokHashtagCap = original;
        return limit(original);
    }

    /**
     * TikTok's own hashtag cap, for the upload failure banner that names it when TikTok's server
     * turns a post down for having too many hashtags. {@code read} is what the getter answered.
     */
    public static int tiktokHashtagLimit(int read) {
        int own = tiktokHashtagCap;
        return own >= 0 ? own : read;
    }
}
