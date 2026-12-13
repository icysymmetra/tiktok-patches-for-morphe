/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.follow;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.tiktok.network.NetworkProxy;
import app.morphe.extension.tiktok.privacy.DeviceIdentity;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * TikTok's puzzle check as Hushfeed's other features meet it (#612).
 *
 * <p>The puzzle is a page in TikTok's browser: www.tiktok.com/verifycenter/ttcaptcha/, or the
 * captcha frontend's index.html under an {@code oec-captcha-ttweb} folder on TikTok's CDNs. It
 * talks to TikTok's verify hosts (verification-, verify-, rc-verification-) at /captcha/, and
 * TikTok's security SDK talks to its own (mssdk-) at /ms/get_seed, /ms/dyn/, /ri/report,
 * /sdi/get_token and /vc/setting. Those are the names in 48.1.3. With Hide CAPTCHA popups off
 * they should reach TikTok as it sent them, so a feature that would change one lets it through
 * and says so here, once per kind. One that can't (a proxy carries every request or none) says
 * what it changed instead. Each goes in the log and in the export's WHAT TIKTOK ANSWERED section,
 * by name only: never a token, an id, a host or a value.
 */
public final class VerifyTraffic {
    /** The paths of the puzzle's requests and the security SDK's, without their leading slash. */
    private static final String[] VERIFY_PATHS = {
            "captcha/", "verifycenter/", "vc/", "ms/get_seed", "ms/dyn/", "ri/report", "sdi/get_token",
    };
    /** How the first label of a verify or security host starts. */
    private static final String[] VERIFY_HOST_STARTS = {"rc-verification", "verification", "verify-", "mssdk"};
    private static final String[] VERIFY_DOMAINS = {"tiktokv.com", "tiktokv.us", "tiktokv.eu", "byteoversea.com"};
    /** The folder every build of the puzzle's frontend sits in, on whichever CDN serves it. */
    private static final String CAPTCHA_FRONTEND = "/oec-captcha-ttweb/";
    private static final String VERIFY_CENTER = "/verifycenter/";
    /** Lines kept of each kind. Each is one feature's, so this is far more than ever comes up. */
    static final int MOST_LINES = 16;

    private static final Set<String> LET_THROUGH = new LinkedHashSet<>();
    private static final Set<String> CHANGED = new LinkedHashSet<>();
    private static final AtomicInteger requests = new AtomicInteger();
    private static volatile boolean featuresNoted;

    private VerifyTraffic() {
    }

    /** Whether a request path is the puzzle's or the security SDK's, with or without its leading slash. */
    public static boolean isVerifyPath(@Nullable String path) {
        if (path == null) return false;
        int start = 0;
        while (start < path.length() && path.charAt(start) == '/') start++;
        for (String prefix : VERIFY_PATHS) {
            if (path.regionMatches(start, prefix, 0, prefix.length())) return true;
        }
        return false;
    }

    /** Whether a host is one of TikTok's verify or security hosts. */
    public static boolean isVerifyHost(@Nullable String host) {
        if (host == null) return false;
        String lower = host.trim().toLowerCase(Locale.ROOT);
        while (lower.endsWith(".")) lower = lower.substring(0, lower.length() - 1);
        boolean ours = false;
        for (String domain : VERIFY_DOMAINS) {
            if (lower.endsWith('.' + domain)) {
                ours = true;
                break;
            }
        }
        if (!ours) return false;
        for (String start : VERIFY_HOST_STARTS) {
            if (lower.startsWith(start)) return true;
        }
        return false;
    }

    /** Whether a web address is the puzzle's page, or a page on a verify host. */
    public static boolean isVerifyPage(@Nullable String url) {
        if (url == null) return false;
        int scheme = url.indexOf("://");
        if (scheme <= 0) return false;
        int hostStart = scheme + 3;
        int hostEnd = hostStart;
        while (hostEnd < url.length() && "/?#".indexOf(url.charAt(hostEnd)) < 0) hostEnd++;
        if (isVerifyHost(url.substring(hostStart, hostEnd))) return true;
        int pathEnd = hostEnd;
        while (pathEnd < url.length() && "?#".indexOf(url.charAt(pathEnd)) < 0) pathEnd++;
        String path = url.substring(hostEnd, pathEnd);
        return path.startsWith(VERIFY_CENTER) || path.contains(CAPTCHA_FRONTEND);
    }

    /** A feature that would have changed a puzzle request or page let it through, in a sentence. */
    public static void letThrough(String line) {
        note(LET_THROUGH, line);
    }

    /** A feature changed something the puzzle check sees, in a sentence. */
    public static void changed(String line) {
        note(CHANGED, line);
    }

    private static void note(Set<String> lines, String line) {
        synchronized (lines) {
            if (lines.contains(line) || lines.size() >= MOST_LINES) return;
            lines.add(line);
        }
        TikTokAnswers.register();
        Logger.printInfo(() -> "Puzzle check: " + line);
    }

    /** From the API request count, for each request to a verify or security host. */
    public static void seenRequest() {
        requests.incrementAndGet();
        if (featuresNoted) return;
        featuresNoted = true;
        noteFeatures();
    }

    /**
     * The features that change what TikTok's security check sees and can't step aside for a
     * single request, named once, the first time a puzzle or security request goes out.
     */
    static void noteFeatures() {
        if (NetworkProxy.routes()) {
            changed("Send TikTok through a proxy sends the puzzle's requests through the proxy, "
                    + "while the puzzle page in TikTok's browser connects directly");
        }
        if (DeviceIdentity.androidId() != null) {
            changed("New device identity gives TikTok's security check the new Android ID");
        }
        if (SettingsStatus.storeIdentityEnabled && Settings.STORE_IDENTITY.get()) {
            changed("Pass TikTok's install checks tells TikTok's security check it came from the store");
        }
        if (SettingsStatus.devicePrivacyGuardEnabled && Settings.HIDE_ROOT.get()) {
            changed("Hide root answers TikTok's security check's root reads");
        }
        if (SettingsStatus.resourceGovernorEnabled && Settings.BLOCK_MOTION_SENSORS.get()) {
            changed("Block motion sensors keeps the motion sensors from TikTok's security check "
                    + "while no puzzle is open");
        }
    }

    /** The lines for the export's WHAT TIKTOK ANSWERED section. Empty until a puzzle request is seen. */
    public static List<String> reportLines() {
        List<String> lines = new ArrayList<>();
        int seen = requests.get();
        if (seen > 0) lines.add("puzzle and security requests since TikTok started: " + seen);
        synchronized (LET_THROUGH) {
            for (String line : LET_THROUGH) lines.add("puzzle check, let through: " + line);
        }
        synchronized (CHANGED) {
            for (String line : CHANGED) lines.add("puzzle check, changed: " + line);
        }
        return lines;
    }

    public static void resetForTests() {
        synchronized (LET_THROUGH) {
            LET_THROUGH.clear();
        }
        synchronized (CHANGED) {
            CHANGED.clear();
        }
        requests.set(0);
        featuresNoted = false;
    }
}
