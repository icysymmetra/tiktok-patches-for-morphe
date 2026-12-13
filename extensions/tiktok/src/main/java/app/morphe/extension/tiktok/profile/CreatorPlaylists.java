/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.profile;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * The switch in front of TikTok's creator playlist permission (#593).
 *
 * <p>TikTok ships playlists whole: the playlist row and Create playlist on your own profile, Add
 * to playlist on the post page and in a video's menu, and Playlists in Creator tools. Each of
 * them asks one server setting, can_exp_playlist, and shows only when it's 1, which TikTok sets
 * for some accounts (usually from 10,000 followers). With the switch on that read answers 1, so
 * the screens TikTok already has show up. Creating, naming and filling a playlist still goes
 * through TikTok's own screens and requests, and the server may refuse them for an account it
 * didn't give playlists to. With the switch off, and while Hushfeed is paused, TikTok's value
 * stands.
 */
@SuppressWarnings("unused")
public final class CreatorPlaylists {
    private static final String HOOK_FAMILY = "creator playlists";
    /** The value TikTok's server sets for an account it gives playlists to. */
    static final int GRANTED = 1;

    private CreatorPlaylists() {
    }

    /** The can_exp_playlist value TikTok read, or 1 while the switch is on. */
    public static int permission(int original) {
        HookStatus.bound(HOOK_FAMILY, "playlist permission");
        // TikTok reads this from Creator tools and the profile as they open, but loading Settings
        // without the application context throws inside TikTok, so this never assumes it.
        if (original == GRANTED || Utils.getContext() == null) return original;
        return Settings.CREATOR_PLAYLISTS.get() ? GRANTED : original;
    }
}
