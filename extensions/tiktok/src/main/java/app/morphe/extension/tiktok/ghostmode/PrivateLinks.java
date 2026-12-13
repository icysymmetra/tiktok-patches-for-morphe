/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.ghostmode;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.download.LinkResolver;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

/**
 * Open shared links privately (#613). A TikTok link someone shares carries who shared it: their
 * user id, the share's own id, the sending device and a checksum over them. TikTok's app reads
 * those off the link it opens and asks its servers who the sharer is ({@code
 * /tiktok/v1/sharer/info/}), which puts "shared by" over the video and tells the sharer, by
 * account, who opened what they sent. A short link (vm.tiktok.com, vt.tiktok.com, tiktok.com/t/)
 * names nothing itself, so TikTok sends it to its own link service ({@code
 * /tiktok/linker/target/get/v1/}) with the session and device it signs every request with, and
 * gets the full link, sharer and all, back.
 *
 * <p>With the switch on, a TikTok web link loses those parts before TikTok's code reads it: a
 * video, photo or profile page keeps only its address, since that's all it takes to open it, and
 * any other page loses the parts that name the sharer or track the share. A short link is taken
 * away from TikTok and opened here instead, through the media transport: one request to the short
 * link's own host, with no cookie, no TikTok header and no device id, whose redirect is read for
 * where it points and never followed. TikTok then gets that full link, cleaned the same way. A
 * short link that can't be opened here goes back to TikTok as it came, with a toast saying so.
 *
 * <p>The links reach TikTok in four places, each hooked first thing: the startup check that sends
 * a cold start's short link to the link service early, the main screen's onCreate (from {@link
 * app.morphe.extension.tiktok.navigation.HomeTabSettingsShortcut}, after the task guard) and
 * onNewIntent, and the onCreate and onNewIntent of the link screen TikTok keeps for some builds.
 * The log names how many parts went and of what kind, never the link.
 */
public final class PrivateLinks {
    /** On a link this hands to TikTok itself, cleaned or not: leave it as it is. */
    static final String HANDED_OVER = "app.morphe.hushfeed.private_link";
    static final String OPENED_USUAL_WAY = "Link opened the usual way";

    private static final Set<String> SHORT_HOSTS = new HashSet<>(Arrays.asList("vm.tiktok.com", "vt.tiktok.com"));
    /** A page a link opens by its address alone: a profile, a post, or the old video forms. */
    private static final Pattern WHOLE_PAGE = Pattern.compile(
            "/@[^/?#]+/?|/@[^/?#]+/(?:video|photo)/[0-9]+/?|/v/[0-9]+(?:\\.html)?/?|/share/video/[0-9]+/?");
    /** The short link on TikTok's own site, tiktok.com/t/ZT8abc/. */
    private static final Pattern SITE_SHORT_PATH = Pattern.compile("/t/[A-Za-z0-9]{4,20}/?");

    /** What a dropped part was, for the log. */
    enum Kind {
        SHARER("who shared it"),
        TRACKING("share tracking"),
        OTHER("other");

        final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    /** The parts of a share link that name the sharer, their device or the share itself. */
    private static final Set<String> SHARER = new HashSet<>(Arrays.asList(
            "u_code", "user_id", "sec_user_id", "from_uid", "sec_from_uid", "share_link_id",
            "link_id", "share_iid", "sender_device", "sender_web_id", "web_id", "sharer_language",
            "checksum", "_t", "_d", "share_item_id"));
    /** The parts that say how and where it was shared. */
    private static final Set<String> TRACKING = new HashSet<>(Arrays.asList(
            "_r", "share_app_id", "share_app_name", "share_type", "share_source", "social_share_type",
            "source", "tt_from", "is_from_webapp", "is_copy_url", "timestamp", "preview_pb",
            "ugbiz_name", "ug_btm", "enable_checksum", "refer", "referer", "referer_url",
            "referer_video_id", "share_scene", "share_way", "sharer_scene"));

    /** Where a short link's one redirect points. */
    interface Hop {
        String target(String shortLink) throws IOException;
    }

    /** Hands a link to TikTok. */
    interface Starter {
        void start(Intent intent);
    }

    static Hop hop = LinkResolver::redirectTarget;
    /** Where a short link is opened. Tests open it in place. Refuses when no thread starts. */
    static Executor opener = task -> {
        if (!Utils.runOnOwnThread("Metra private link", task)) throw new RejectedExecutionException("no thread");
    };
    static Starter starter = intent -> {
        Context context = Utils.getContext();
        if (context == null) throw new IllegalStateException("no context");
        context.startActivity(intent);
    };

    /** Short links being opened now, so a second sighting of one doesn't open it again. */
    private static final Set<String> OPENING = new HashSet<>();

    private PrivateLinks() {
    }

    /**
     * At the top of TikTok's startup check, which sends a cold start's short link to its link
     * service before the screen opens. True skips that check for a short link, which the screen
     * then opens here; a full link is cleaned where it lies and the check goes on.
     */
    public static boolean holdStartupLink(Intent intent) {
        try {
            String link = tiktokLink(intent);
            if (link == null) return false;
            HookStatus.bound(LiveUnseen.HOOK_FAMILY, "shared link at start");
            if (isShort(link)) return true;
            clean(intent, link, "at start");
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not check a shared link at start", failure);
        }
        return false;
    }

    /** First thing in the main screen's or the link screen's onCreate. */
    public static void onLinkScreenCreate(Activity activity) {
        try {
            if (activity != null) take(activity.getIntent());
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not check the link TikTok started with", failure);
        }
    }

    /** First thing in the main screen's or the link screen's onNewIntent. */
    public static void onNewLink(Intent intent) {
        try {
            take(intent);
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not check the link TikTok was handed", failure);
        }
    }

    static void take(Intent intent) {
        String link = tiktokLink(intent);
        if (link == null || !Intent.ACTION_VIEW.equals(intent.getAction())) return;
        if (isShort(link)) {
            HookStatus.bound(LiveUnseen.HOOK_FAMILY, "short link opened privately");
            Intent original = new Intent(intent);
            // TikTok gets nothing to look up; the full link follows once it's known.
            intent.setAction(Intent.ACTION_MAIN);
            intent.setData(null);
            open(link, original);
            return;
        }
        HookStatus.bound(LiveUnseen.HOOK_FAMILY, "shared link opened privately");
        clean(intent, link, "");
    }

    /** The intent's TikTok web link with the switch on, or null for anything to leave alone. */
    private static String tiktokLink(Intent intent) {
        if (intent == null || !isOn()) return null;
        Uri data = intent.getData();
        if (data == null || !isTikTokWeb(data)) return null;
        if (intent.getBooleanExtra(HANDED_OVER, false)) return null;
        return data.toString();
    }

    static boolean isOn() {
        return SettingsStatus.ghostModePrivateLinksEnabled && Utils.getContext() != null
                && Settings.GHOST_MODE.get() && Settings.GHOST_PRIVATE_LINKS.get();
    }

    private static void clean(Intent intent, String link, String where) {
        Cleaned cleaned = cleaned(link);
        if (cleaned.dropped.isEmpty()) return;
        intent.setData(Uri.parse(cleaned.link));
        Logger.printInfo(() -> "Open shared links privately: dropped " + cleaned.summary()
                + (where.isEmpty() ? "" : " " + where));
    }

    static boolean isTikTokWeb(Uri uri) {
        String scheme = uri.getScheme();
        if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) return false;
        String host = uri.getHost();
        if (host == null) return false;
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.equals("tiktok.com") || lower.endsWith(".tiktok.com");
    }

    static boolean isShort(String link) {
        Uri uri = Uri.parse(link);
        String host = uri.getHost();
        if (host == null) return false;
        if (SHORT_HOSTS.contains(host.toLowerCase(Locale.ROOT))) return true;
        String path = uri.getPath();
        return path != null && SITE_SHORT_PATH.matcher(path).matches();
    }

    /** A link with what it lost, by kind, in the order the kinds are declared. */
    static final class Cleaned {
        final String link;
        final Map<Kind, Integer> dropped;

        Cleaned(String link, Map<Kind, Integer> dropped) {
            this.link = link;
            this.dropped = dropped;
        }

        /** "3 who shared it, 2 share tracking": counts and kinds, never a name or a value. */
        String summary() {
            StringBuilder out = new StringBuilder();
            for (Kind kind : Kind.values()) {
                Integer count = dropped.get(kind);
                if (count == null) continue;
                if (out.length() > 0) out.append(", ");
                out.append(count).append(' ').append(kind.label);
            }
            return out.toString();
        }
    }

    /**
     * The link with the sharer's parts gone. A whole page keeps its address alone; any other page
     * keeps every part that isn't the sharer's or the share's, in the order and the encoding it
     * came in.
     */
    static Cleaned cleaned(String link) {
        Map<Kind, Integer> dropped = new LinkedHashMap<>();
        int hash = link.indexOf('#');
        String fragment = hash < 0 ? "" : link.substring(hash);
        String rest = hash < 0 ? link : link.substring(0, hash);
        int question = rest.indexOf('?');
        String base = question < 0 ? rest : rest.substring(0, question);
        String query = question < 0 ? "" : rest.substring(question + 1);
        String path = Uri.parse(base).getPath();
        boolean whole = path != null && WHOLE_PAGE.matcher(path).matches();
        StringBuilder kept = new StringBuilder();
        for (String part : query.split("&")) {
            if (part.isEmpty()) continue;
            int equals = part.indexOf('=');
            String name = Uri.decode(equals < 0 ? part : part.substring(0, equals)).toLowerCase(Locale.ROOT);
            Kind kind = kindOf(name);
            if (kind == null && !whole) {
                if (kept.length() > 0) kept.append('&');
                kept.append(part);
                continue;
            }
            Kind counted = kind == null ? Kind.OTHER : kind;
            Integer before = dropped.get(counted);
            dropped.put(counted, before == null ? 1 : before + 1);
        }
        if (dropped.isEmpty()) return new Cleaned(link, dropped);
        String out = base + (kept.length() > 0 ? "?" + kept : "") + (whole ? "" : fragment);
        return new Cleaned(out, dropped);
    }

    private static Kind kindOf(String name) {
        if (SHARER.contains(name)) return Kind.SHARER;
        if (TRACKING.contains(name) || name.startsWith("utm_")) return Kind.TRACKING;
        return null;
    }

    /** Opens a short link here, once at a time, and hands TikTok where it points. */
    static void open(String shortLink, Intent original) {
        synchronized (OPENING) {
            if (!OPENING.add(shortLink)) return;
        }
        Runnable task = () -> {
            String target = null;
            String failure = null;
            try {
                target = fullLink(hop.target(overHttps(shortLink)));
            } catch (Throwable error) {
                // The kind of failure only: a message can carry the host or the link.
                failure = error.getClass().getSimpleName();
            }
            String found = target;
            String why = failure;
            Utils.runOnMainThread(() -> handOver(shortLink, original, found, why));
        };
        try {
            opener.execute(task);
        } catch (RejectedExecutionException noThread) {
            handOver(shortLink, original, null, "no thread");
        }
    }

    /** The redirect's target if it's a full TikTok web link over HTTPS, else an IOException. */
    static String fullLink(String target) throws IOException {
        Uri uri = target == null ? null : Uri.parse(target);
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme()) || !isTikTokWeb(uri) || isShort(target)) {
            throw new IOException("The short link led somewhere else");
        }
        return target;
    }

    private static String overHttps(String link) {
        Uri uri = Uri.parse(link);
        return "https".equalsIgnoreCase(uri.getScheme()) ? link : uri.buildUpon().scheme("https").build().toString();
    }

    /**
     * Hands TikTok the full link, cleaned, or the short link as it came when it couldn't be
     * opened here, marked so neither is taken again. Main thread.
     */
    static void handOver(String shortLink, Intent original, String target, String failure) {
        try {
            Intent next = new Intent(original);
            next.putExtra(HANDED_OVER, true);
            next.setFlags((original.getFlags() & ~(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY
                    | Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT))
                    // The way the task guard hands a link on: to the screen already at the
                    // bottom of TikTok's task, as onNewIntent, with the pages above it gone.
                    | Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (next.getComponent() == null) {
                Context context = Utils.getContext();
                if (context != null) next.setPackage(context.getPackageName());
            }
            if (target != null) {
                Cleaned cleaned = cleaned(target);
                next.setData(Uri.parse(cleaned.link));
                Logger.printInfo(() -> "Open shared links privately: opened a short link on this phone"
                        + (cleaned.dropped.isEmpty() ? "" : ", dropped " + cleaned.summary()));
            } else {
                Logger.printInfo(() -> "Open shared links privately: a short link couldn't be opened on "
                        + "this phone (" + failure + "), so TikTok opens it");
                Utils.showToastShort(L10n.t(OPENED_USUAL_WAY));
            }
            starter.start(next);
        } catch (Throwable error) {
            Logger.printException(() -> "Could not hand a shared link to TikTok", error);
        } finally {
            synchronized (OPENING) {
                OPENING.remove(shortLink);
            }
        }
    }

    static void resetForTests() {
        synchronized (OPENING) {
            OPENING.clear();
        }
    }
}
