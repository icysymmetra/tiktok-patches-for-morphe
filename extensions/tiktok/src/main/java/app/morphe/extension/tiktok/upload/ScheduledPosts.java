/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.upload;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * The switch in front of TikTok's own post scheduling (D#364).
 *
 * <p>The post page builds a Schedule row and shows it only when one check says yes. For a shop
 * creator that check reads the server setting ec_sv_should_enable_schedule_post; for everyone
 * else it reads non_ec_creator_sv_should_enable_schedule_post, which TikTok's server leaves at
 * its default, no, for most accounts. The patch hands the second read here, so with the switch on
 * the post page offers TikTok's own Schedule row, date picker and all. The shop read is never
 * touched. Whether a scheduled post goes up is still TikTok's servers' call, through TikTok's own
 * publish request. With the switch off, and while Hushfeed is paused, TikTok's answer stands.
 */
@SuppressWarnings("unused")
public final class ScheduledPosts {
    private static final String HOOK_FAMILY = "scheduled posts";

    private ScheduledPosts() {
    }

    /**
     * The non-shop schedule check TikTok read, or yes while the switch is on. TikTok's boolean
     * comes in as an int (non-zero is yes), and the answer goes back as the boolean the check
     * returns.
     */
    public static boolean offer(int original) {
        HookStatus.bound(HOOK_FAMILY, "schedule offer");
        if (original != 0) return true;
        return isOn();
    }

    static boolean isOn() {
        // The post page can ask before the extension has a context, and loading Settings without
        // one throws inside TikTok. Paused, the setting reads as its default, off.
        return Utils.getContext() != null && Settings.SCHEDULE_POSTS.get();
    }
}
