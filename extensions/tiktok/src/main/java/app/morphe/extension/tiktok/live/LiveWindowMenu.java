/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.live;

import android.content.Context;
import android.os.SystemClock;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.blockauthor.CurrentVideoAuthor;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.download.ExternalDownloader;
import app.morphe.extension.tiktok.download.OriginalPhotos;
import app.morphe.extension.tiktok.playback.PictureInPicture;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.share.ShareUrlSanitizer;
import app.morphe.extension.tiktok.wellbeing.SessionPlaybackHold;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the menu a LIVE's small window opens holds, and what each of its rows does (#413). The
 * window plays on while it's open, so it saves going back to full screen for the things TikTok's
 * own share sheet there holds: the room's stream qualities (a tap switches the playing stream,
 * the way TikTok's picker ends up doing), Record or Stop, the host's username, Share, and the
 * quality recordings are saved at. Nothing goes to TikTok: the switch is the player's own, and
 * the rest stays on the phone. A video's small window opens the same menu with its own rows
 * ({@link #feedRows}), and so does a full-screen LIVE Ghost mode watches unseen
 * ({@link #screenRows}). Main thread only.
 */
final class LiveWindowMenu {
    private LiveWindowMenu() {
    }

    static final int HEADER = 0;
    static final int QUALITY = 1;
    static final int RECORD = 2;
    static final int COPY = 3;
    static final int SHARE = 4;
    static final int RECORD_QUALITY = 5;
    /** A video's small window's rows, each on the video playing there when it's tapped. */
    static final int SAVE = 6;
    static final int COPY_POST = 7;
    static final int SHARE_POST = 8;
    static final int PREVIOUS = 9;
    static final int NEXT = 10;
    /** The stream on TikTok's own pick of quality: marked while it plays, and a tap goes back to it. */
    static final int AUTO = 11;
    /** The LIVE above, in a window too narrow for its own Previous button (#413). */
    static final int LIVE_PREVIOUS = 12;

    /** The quality key TikTok's player names while it picks the quality itself. */
    static final String AUTO_KEY = "auto";

    /** How a quality tap ended (#413): the stream plays the pick, the player said no, or it stayed. */
    static final int SWITCHED = 0;
    static final int REFUSED = 1;
    static final int STAYED = 2;

    /** How long a quality tap waits for the player to read back the new quality. */
    static final long CONFIRM_MS = 4000;
    private static final long CHECK_EVERY_MS = 250;

    /** TikTok's own quality keys, best first, for a room whose quality list can't be read. */
    private static final String[] KEYS = {"origin", "uhd", "hd", "sd", "ld"};

    /** The player the tests hand in, in place of TikTok's. */
    static Object playerForTests;

    /** How many rooms {@link #AUTO_ROOMS} keeps. */
    private static final int AUTO_ROOMS_KEPT = 32;
    /**
     * The rooms whose player was seen on Auto, by room key, so Auto stays a choice there once
     * another quality is picked (#554). Newest last.
     */
    private static final Set<String> AUTO_ROOMS = Collections.newSetFromMap(
            new LinkedHashMap<String, Boolean>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    return size() > AUTO_ROOMS_KEPT;
                }
            });

    /** One line of the menu: a section's heading, or a row a tap acts on. */
    static final class Row {
        final int kind;
        final String label;
        /** Shown after the label in grey, or null. */
        final String detail;
        /** The quality key, the setting's value, the username or the link the row acts on. */
        final String value;
        final boolean current;
        final boolean enabled;

        Row(int kind, String label, String detail, String value, boolean current, boolean enabled) {
            this.kind = kind;
            this.label = label;
            this.detail = detail;
            this.value = value;
            this.current = current;
            this.enabled = enabled;
        }

        /** The row as the tests read it: its label, its detail, and a mark on the current one. */
        @Override public String toString() {
            return (kind == HEADER ? "# " : "") + label + (detail == null ? "" : " " + detail) + (current ? " *" : "");
        }
    }

    /**
     * The menu for {@code room} with the recording in {@code state}. Stream quality first, while
     * the room has a player to switch: the qualities its stream offers, the one {@code playing}
     * marked, after an Auto row marked while the player picks the quality itself (#413). Auto
     * stays there once another quality is picked, in a room that played on Auto or whose quality
     * list offers it, and a tap goes back to it (#554). Then Record or Stop (only while the room
     * can be recorded from its stream), Copy username and Share (only when the room's host is
     * known), Previous LIVE while the window's buttons left it to the menu, and last the
     * recording quality, the setting's own choices with the saved one marked.
     */
    static List<Row> rows(Object room, int state, boolean canSwitch, String playing) {
        List<Row> rows = new ArrayList<>();
        if (room == null) return rows;
        List<String[]> qualities = canSwitch ? qualities(room) : new ArrayList<>();
        if (!qualities.isEmpty()) {
            rows.add(new Row(HEADER, L10n.t("Stream quality"), null, null, false, false));
            boolean onAuto = isAuto(playing);
            String roomKey = LiveRecordChip.roomKey(room);
            if (onAuto && roomKey != null) AUTO_ROOMS.add(roomKey);
            String[] listed = listedAuto(room);
            if (!offers(qualities, AUTO_KEY)
                    && (onAuto || listed != null || roomKey != null && AUTO_ROOMS.contains(roomKey))) {
                rows.add(new Row(AUTO, listed != null ? listed[1] : L10n.t("Auto"), null,
                        listed != null ? listed[0] : AUTO_KEY, onAuto, true));
            }
            for (String[] quality : qualities) {
                rows.add(new Row(QUALITY, quality[1], null, quality[0], sameQuality(quality[0], playing), true));
            }
        }
        boolean records = state != LivePipRecord.HIDDEN;
        if (records) rows.add(recordRow(state));
        String username = LivePipRecord.hostUsername(room);
        if (username != null && !username.isEmpty()) {
            rows.add(new Row(COPY, L10n.t("Copy username"), "@" + username, username, false, true));
        }
        String link = LivePipRecord.liveLink(room);
        if (link != null) rows.add(new Row(SHARE, L10n.t("Share"), null, link, false, true));
        if (LivePipRecord.menuHasPrevious()) {
            rows.add(new Row(LIVE_PREVIOUS, L10n.t("Previous LIVE"), null, null, false,
                    LivePipRecord.previousEnabled()));
        }
        if (records) {
            rows.add(new Row(HEADER, L10n.t("Recording quality"), null, null, false, false));
            int saved = LiveRecordQuality.indexOf(Settings.LIVE_RECORD_QUALITY.get());
            for (int i = 0; i < LiveRecordQuality.VALUES.length; i++) {
                rows.add(new Row(RECORD_QUALITY, L10n.t(LiveRecordQuality.LABELS[i]), null,
                        LiveRecordQuality.VALUES[i], i == saved, true));
            }
        }
        return rows;
    }

    /**
     * The menu over a full-screen LIVE Ghost mode watches unseen (#554): the small window's rows
     * but Previous LIVE, which moves the window's own room.
     */
    static List<Row> screenRows(Object room, int state, boolean canSwitch, String playing) {
        List<Row> rows = new ArrayList<>();
        for (Row row : rows(room, state, canSwitch, playing)) {
            if (row.kind != LIVE_PREVIOUS) rows.add(row);
        }
        return rows;
    }

    /**
     * The menu for a video's small window: Save video (with Hushfeed's downloads in the build),
     * Copy username, Share, then Previous and Next when the window's buttons left them to the
     * menu. The rows name no video, since the window can move on while the menu is up; each acts
     * on the video playing there when it's tapped.
     */
    static List<Row> feedRows(boolean canSave, boolean previous, boolean next) {
        List<Row> rows = new ArrayList<>();
        if (canSave) rows.add(new Row(SAVE, L10n.t("Save video"), null, null, false, true));
        rows.add(new Row(COPY_POST, L10n.t("Copy username"), null, null, false, true));
        rows.add(new Row(SHARE_POST, L10n.t("Share"), null, null, false, true));
        if (previous) rows.add(new Row(PREVIOUS, L10n.t("Previous video"), null, null, false, true));
        if (next) rows.add(new Row(NEXT, L10n.t("Next video"), null, null, false, true));
        return rows;
    }

    /**
     * The video playing in a video's small window now: the one its player has, else the one the
     * player last named. Read as a row is tapped rather than as the menu opens, so a window that
     * moved on in between gets the video it shows.
     */
    static Object windowPost() {
        Object post = SessionPlaybackHold.currentPlayingAweme();
        return post != null ? post : CurrentVideoAuthor.getAweme();
    }

    private static boolean offers(List<String[]> qualities, String key) {
        for (String[] quality : qualities) {
            if (quality[0].equalsIgnoreCase(key)) return true;
        }
        return false;
    }

    /** Whether {@code key} is TikTok's Auto, in whichever case the player or the list spells it. */
    static boolean isAuto(String key) {
        return AUTO_KEY.equalsIgnoreCase(key);
    }

    /** Whether two quality keys are the same quality: equal, or both Auto. */
    static boolean sameQuality(String key, String other) {
        return key != null && (key.equals(other) || isAuto(key) && isAuto(other));
    }

    /**
     * The Auto entry of {@code room}'s quality list as {key, name}, or null when it has none.
     * TikTok's picker lists it from there, but the stream's data never carries an "auto" key, so
     * {@link #qualities} leaves it out (#554).
     */
    private static String[] listedAuto(Object room) {
        Object streamUrl = Reflect.readField(room, "streamUrl");
        Object[] lists = {
                Reflect.readField(read(streamUrl, "liveCoreSDKData", "pullData", "options"), "qualityList"),
                Reflect.readField(streamUrl, "qualityList")};
        for (Object list : lists) {
            if (!(list instanceof List)) continue;
            for (Object quality : (List<?>) list) {
                Object key = Reflect.readField(quality, "sdkKey");
                if (!(key instanceof String) || !isAuto((String) key)) continue;
                Object name = Reflect.readField(quality, "name");
                boolean named = name instanceof String && !((String) name).trim().isEmpty();
                return new String[]{(String) key, named ? ((String) name).trim() : L10n.t("Auto")};
            }
        }
        return null;
    }

    /** Forgets the rooms seen on Auto, between tests. */
    static void resetForTests() {
        AUTO_ROOMS.clear();
    }

    private static Row recordRow(int state) {
        if (state == LivePipRecord.STOP) return new Row(RECORD, L10n.t("Stop"), null, null, false, true);
        if (state == LivePipRecord.SAVING) {
            return new Row(RECORD, L10n.t("Saving the recording"), null, null, false, false);
        }
        return new Row(RECORD, L10n.t("Record"), null, null, false, true);
    }

    /**
     * The qualities {@code room}'s stream offers as {key, name}, in the order TikTok's picker
     * lists them, with TikTok's own names: the room's quality list, kept to the keys its stream
     * data carries, or those keys alone when the list can't be read. Audio only comes last while
     * that switch is on and the stream has it, as in TikTok's picker.
     */
    static List<String[]> qualities(Object room) {
        List<String[]> qualities = new ArrayList<>();
        String data = LiveRoomStream.streamData(room);
        Set<String> seen = new HashSet<>();
        Object options = read(room, "streamUrl", "liveCoreSDKData", "pullData", "options");
        Object list = Reflect.readField(options, "qualityList");
        if (list instanceof List) {
            for (Object quality : (List<?>) list) {
                Object key = Reflect.readField(quality, "sdkKey");
                if (!(key instanceof String) || ((String) key).isEmpty() || LiveAudioOnly.KEY.equals(key)) continue;
                if (data != null && !LiveControls.streamHas(data, (String) key)) continue;
                if (!seen.add((String) key)) continue;
                Object name = Reflect.readField(quality, "name");
                qualities.add(new String[]{(String) key, label((String) key, name instanceof String ? (String) name : null)});
            }
        }
        if (qualities.isEmpty()) {
            for (String key : KEYS) {
                if (LiveControls.streamHas(data, key)) qualities.add(new String[]{key, label(key, null)});
            }
        }
        if (!qualities.isEmpty() && LiveAudioOnly.enabled() && LiveControls.streamHas(data, LiveAudioOnly.KEY)) {
            qualities.add(new String[]{LiveAudioOnly.KEY, L10n.t("Audio only")});
        }
        return qualities;
    }

    /** TikTok's name for a quality, else Hushfeed's for its key, else the key. */
    static String label(String key, String tiktokName) {
        if (tiktokName != null && !tiktokName.trim().isEmpty()) return tiktokName.trim();
        for (int i = 1; i < LiveControls.START_QUALITY_VALUES.length; i++) {
            if (LiveControls.START_QUALITY_VALUES[i].equals(key)) return L10n.t(LiveControls.START_QUALITY_LABELS[i]);
        }
        return key;
    }

    private static Object read(Object from, String... fields) {
        Object value = from;
        for (String field : fields) value = Reflect.readField(value, field);
        return value;
    }

    /** TikTok's current LIVE player, or null when there's none or the patch couldn't reach it. */
    static Object player() {
        if (playerForTests != null) return playerForTests;
        try {
            return LiveRoomInfo.nativePlayer();
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not reach the LIVE player", failure);
            return null;
        }
    }

    /** The quality key {@code player} plays now, or null. */
    static String playing(Object player) {
        Object current = Reflect.invoke(player, "getCurrentResolution");
        return current instanceof String ? (String) current : null;
    }

    /**
     * How a switch to {@code key} ended, from the player's own answer ({@code null} while it has
     * given none) and the quality it reads back now. Only the read-back counts as switched: a
     * player that answered yes but still plays the old quality hasn't switched, and one that
     * answered no has refused without waiting any longer.
     */
    static int verdict(String key, Boolean answer, String playingNow) {
        if (sameQuality(key, playingNow)) return SWITCHED;
        return Boolean.FALSE.equals(answer) ? REFUSED : STAYED;
    }

    /**
     * Switches the playing stream to {@code key} by the call TikTok's quality picker ends on, the
     * player's switchResolution that reports back whether it worked, then says how it went once
     * the player reads back the new quality, answers no, or {@link #CONFIRM_MS} pass. Only a
     * switch the read-back confirms counts as a pick in {@code room}, so a kept quality and the
     * recording at the quality being watched follow what plays, never a tap that didn't take.
     */
    static void switchQuality(Object room, String key, String label) {
        Object player = player();
        if (player == null || key == null) {
            Utils.showToastShort(L10n.t("Couldn't change the quality. Reopen the LIVE."));
            return;
        }
        new QualitySwitch(room, player, key, label).start();
    }

    /** The player's switchResolution(String, callback), the one TikTok's picker calls, or null. */
    private static Method answeringSwitch(Object player) {
        for (Method method : player.getClass().getMethods()) {
            Class<?>[] types = method.getParameterTypes();
            if (method.getName().equals("switchResolution") && types.length == 2
                    && types[0] == String.class && types[1].isInterface()) {
                return method;
            }
        }
        return null;
    }

    /** One quality tap, from the call to the toast that says how it went. Main thread only. */
    private static final class QualitySwitch implements Runnable {
        private final Object room;
        private final Object player;
        private final String key;
        private final String label;
        private final String before;
        private final long deadline;
        private volatile Boolean answer;
        private boolean done;

        QualitySwitch(Object room, Object player, String key, String label) {
            this.room = room;
            this.player = player;
            this.key = key;
            this.label = label;
            this.before = playing(player);
            this.deadline = SystemClock.uptimeMillis() + CONFIRM_MS;
        }

        void start() {
            try {
                Method answering = answeringSwitch(player);
                if (answering != null) {
                    answering.setAccessible(true);
                    answering.invoke(player, key, callback(answering.getParameterTypes()[1]));
                } else {
                    Method change = player.getClass().getMethod("switchResolution", String.class);
                    change.setAccessible(true);
                    change.invoke(player, key);
                }
            } catch (Throwable failure) {
                Logger.printException(() -> "Could not switch the LIVE to " + key, failure);
                Utils.showToastShort(L10n.t("Couldn't change the quality. Reopen the LIVE."));
                return;
            }
            run();
        }

        /** The player's callback: its one method takes whether the switch worked. */
        private Object callback(Class<?> type) {
            return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    switch (method.getName()) {
                        case "equals": return proxy == args[0];
                        case "hashCode": return System.identityHashCode(proxy);
                        default: return "LIVE window menu quality callback";
                    }
                }
                if (args != null && args.length == 1 && args[0] instanceof Boolean) {
                    answer = (Boolean) args[0];
                    Utils.runOnMainThread(this);
                }
                return null;
            });
        }

        /** Reads the player back; says how it went, or looks again shortly until the time is up. */
        @Override public void run() {
            if (done) return;
            String now = playing(player);
            int verdict = verdict(key, answer, now);
            if (verdict == STAYED && SystemClock.uptimeMillis() < deadline) {
                Utils.runOnMainThreadDelayed(this, CHECK_EVERY_MS);
                return;
            }
            done = true;
            Boolean said = answer;
            String answered = said == null ? "no answer" : said ? "yes" : "no";
            if (verdict == SWITCHED) {
                Logger.printDebug(() -> "LIVE window menu: switched the stream from " + before + " to " + key
                        + ", the player answered " + answered + " and reads back " + now);
                LiveAudioOnly.pickingIn(room);
                LiveControls.noteLiveQualityPick(key);
                Utils.showToastShort(L10n.f("Switched to %1$s", label));
                return;
            }
            Logger.printInfo(() -> "LIVE window menu: asked for " + key + " while it played " + before
                    + ", the player answered " + answered + " and still reads back " + now
                    + (verdict == STAYED ? " after " + CONFIRM_MS + " ms" : ""));
            if (now == null || now.isEmpty()) {
                Utils.showToastShort(L10n.t("Couldn't change the quality. Reopen the LIVE."));
            } else {
                Utils.showToastShort(L10n.f("The LIVE stayed at %1$s", nameOf(room, now)));
            }
        }
    }

    /** What the menu calls {@code key} in {@code room}: TikTok's name for it, else Hushfeed's. */
    private static String nameOf(Object room, String key) {
        if (isAuto(key)) return L10n.t("Auto");
        for (String[] quality : qualities(room)) {
            if (quality[0].equals(key)) return quality[1];
        }
        return label(key, null);
    }

    /** What a tap on {@code row} does. Headings and a dimmed row do nothing. */
    static void act(Context context, Object room, Row row) {
        if (row == null || !row.enabled) return;
        switch (row.kind) {
            case QUALITY:
                switchQuality(room, row.value, row.label);
                break;
            case RECORD:
                LiveRecordChip.onPipButton();
                break;
            case COPY:
                copy(context, row.value);
                break;
            case SHARE:
                share(context, row.value);
                break;
            case RECORD_QUALITY:
                Settings.LIVE_RECORD_QUALITY.save(row.value);
                Utils.showToastShort(L10n.f("Recording quality: %1$s", row.label));
                break;
            case SAVE:
                // The save button's own save, so a tap is never one that did nothing: it says
                // where the video goes, or why it can't.
                OriginalPhotos.startFromWindow(windowPost(), context);
                break;
            case COPY_POST: {
                Object author = Reflect.property(windowPost(), "getAuthor", "author");
                String username = Reflect.string(author, "getUniqueId", "uniqueId");
                if (username == null || username.isEmpty()) {
                    noVideo("copy");
                    break;
                }
                copy(context, username);
                break;
            }
            case SHARE_POST: {
                Object post = windowPost();
                String link = post == null ? null : ExternalDownloader.shareUrl(post);
                if (link == null) {
                    noVideo("share");
                    break;
                }
                // The way a shared link goes everywhere else: Clean up shared links and the
                // chosen website apply here too.
                share(context, ShareUrlSanitizer.rewriteShareUrl(link));
                break;
            }
            case PREVIOUS:
                PictureInPicture.previousFromMenu();
                break;
            case LIVE_PREVIOUS:
                LivePipRecord.onMove(-1);
                break;
            case AUTO:
                // On it already, TikTok's player keeps picking; otherwise it goes back to that (#554).
                if (!row.current) switchQuality(room, row.value, row.label);
                break;
            case NEXT:
                PictureInPicture.nextFromMenu();
                break;
            default:
                break;
        }
    }

    private static void copy(Context context, String username) {
        try {
            Utils.setClipboard(context, "Username", username);
            Utils.showToastShort(L10n.t("Username copied"));
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Could not copy the username from the small window", failure);
        }
    }

    private static void share(Context context, String link) {
        try {
            context.startActivity(LivePipRecord.shareSheet(context, link, LivePipRecord.HIDDEN));
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Could not open the share sheet for the small window", failure);
        }
    }

    private static void noVideo(String action) {
        Logger.printInfo(() -> "Video window menu: no video in the window to " + action);
        Utils.showToastShort(L10n.t("No video selected. Open a video first."));
    }
}
