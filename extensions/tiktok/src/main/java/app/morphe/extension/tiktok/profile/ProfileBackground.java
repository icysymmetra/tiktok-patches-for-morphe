/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.profile;

import android.net.Uri;
import androidx.annotation.Nullable;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.settings.Settings;
import java.util.ArrayList;
import java.util.List;

/**
 * The switch in front of TikTok's profile background gate (#80).
 *
 * <p>TikTok ships the whole profile background feature, the editor under Edit profile included,
 * and decides per account with one gate in its profile background experiment (31744). The editor
 * asks it with true and needs the account on the server's allow list; a profile asks it with
 * false to decide whether to show a background. With the switch on the gate skips the allow list
 * both ways and answers with TikTok's own left-aligned avatar layout check, which every
 * background is drawn into, so the editor TikTok already has opens wherever that layout is on.
 * Whether a background saved that way is kept is
 * the server's call: saving goes to TikTok's own commit endpoint, which may refuse an account
 * outside the rollout. With the switch off, and while Hushfeed is paused, the gate runs as TikTok
 * ships it.
 *
 * <p>The gate alone wasn't enough: TikTok's own profile and other profiles are fetched with the
 * account's allow-list value, snapshotted once per account and process, and the server leaves the
 * background out of a profile fetched with 0. So a saved background was there until the next
 * start (0.72.0). The switch answers that read with 1 as well, the value the server sets for an
 * account in the rollout and the one Feature Gate Lab's Profile banner preset forces.
 */
@SuppressWarnings("unused")
public final class ProfileBackground {
    private static final String HOOK_FAMILY = "profile background";

    private ProfileBackground() {
    }

    /**
     * True while the gate should answer yes. {@code editor} is the gate's own argument, true when
     * Edit profile asks. It only goes into the export, whose count then says whether the editor,
     * a profile or both reached the hook.
     */
    public static boolean openGate(boolean editor) {
        HookStatus.bound(HOOK_FAMILY, editor ? "editor" : "profile");
        // A profile can't be built before the application context exists, but loading Settings
        // without one throws inside TikTok, so this never assumes it.
        if (Utils.getContext() == null) return false;
        if (Settings.PROFILE_BACKGROUND.get()) return true;
        // A cover kept with Local edits on other profiles shows as that profile's banner, which
        // takes TikTok's profile layout with a background. The editor stays TikTok's call (#549).
        return !editor && LocalOtherProfiles.anyCoverKept();
    }

    /**
     * The first https address of the banner an account set, TikTok's profile background picture,
     * or null for none, the same rule as the cover's. Read from the model's field, so a cover kept
     * on this phone, which stands in for the getter, is never taken for the account's own (#549).
     */
    @Nullable
    public static String bannerUrl(@Nullable Object user) {
        Object urls = Reflect.readField(user, "profileBackgroundImageUrlList");
        if (!(urls instanceof List)) return null;
        for (Object url : new ArrayList<>((List<?>) urls)) {
            if (url instanceof String && "https".equalsIgnoreCase(Uri.parse((String) url).getScheme())) {
                return (String) url;
            }
        }
        return null;
    }

    /** The allow-list value TikTok read for the signed-in account, as the profile requests send it. */
    public static int allowList(int original) {
        HookStatus.bound(HOOK_FAMILY, "allow list");
        return original != 1 && Utils.getContext() != null && Settings.PROFILE_BACKGROUND.get() ? 1 : original;
    }
}
