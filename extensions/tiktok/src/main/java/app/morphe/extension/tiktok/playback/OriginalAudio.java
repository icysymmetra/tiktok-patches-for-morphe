/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.playback;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.follow.FollowDiagnostics;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

/**
 * Whether TikTok sees a post's AI dubs. A dub reaches a post three ways (mini dramas and other
 * videos TikTok dubs automatically): a track in the app's language, read through
 * Audio.getTtsInfos, a whole dubbed copy of the video, read through Aweme.getTranslatedVideo, or
 * an extra audio stream in the post's own video that the player switches to. With the switch on
 * the first two answer null, the state of a post TikTok never dubbed, so the post's own video and
 * sound play, a save keeps them too, and no dub label shows, and the third switches to the
 * original stream instead. Read as each video is prepared, so the switch needs no restart.
 * Paused, the switch answers off. A dub TikTok's server puts in place of the sound is a fourth
 * way, and the switch sets TikTok's own auto dubbing preference off for it ({@link TikTokDubbing}).
 * With diagnostic logging on, {@link #onCurrentVideo} names which sound the video on screen plays
 * and why.
 */
@SuppressWarnings({"unused", "rawtypes"})
public final class OriginalAudio {
    private OriginalAudio() {
    }

    /** Whether dubs are hidden right now; public so the audit probe can call it. */
    public static boolean on() {
        return SettingsStatus.originalAudioEnabled && Settings.ORIGINAL_AUDIO.get();
    }

    /** TikTok reads a post's AI dub tracks here; null is a post with none. */
    public static List dubTracks(List tracks) {
        if (tracks == null || tracks.isEmpty() || !on()) return tracks;
        Logger.printDebug(() -> "Play original audio: left out " + tracks.size() + " dub tracks");
        return null;
    }

    /** TikTok reads a post's dubbed copy here; null is a post with none (#463). */
    public static Object translatedVideo(Object translated) {
        if (translated == null || !on()) return translated;
        Logger.printDebug(() -> "Play original audio: left out a dubbed copy of the video");
        return null;
    }

    /**
     * The language a playing video's sound switches to. A dub TikTok makes on its servers is an
     * extra audio stream in the post's own video, and TikTok asks for the stream in the app's
     * language; on, the answer is the language of the stream that isn't a dub, which switches a
     * dubbed video back. A null original is one the player doesn't know, and then nothing
     * switches (#463).
     */
    public static String audioLanguage(String requested, String original) {
        if (requested == null || requested.equals(original) || !on()) return requested;
        Logger.printDebug(() -> "Play original audio: kept " + original + " over the " + requested + " dub");
        return original;
    }

    /**
     * TikTok's own auto dubbing preference, the one its "auto dubbing" toggle sets (#463). Some
     * dubs are none of the three above: for a mini drama TikTok's server sends a whole second
     * encode with the dub as its only sound, picked by the app's language, so nothing on the phone
     * can switch it back (the reporter's episode came in Chinese with the app in English and in
     * Indonesian with the app in Bahasa Indonesia). The toggle keeps its state on the phone and
     * sends it to TikTok with the account's caption and translation settings as
     * show_auto_dubbing, the account's own word on whether it gets auto dubbed videos. With the
     * switch on, the preference is set off the way that toggle sets it, once per change; turning
     * the switch off turns it back on, unless it was off before the switch touched it. Paused,
     * the account's preference is left as it is.
     */
    interface TikTokDubbing {
        /** The preference's state by TikTok's own name for it, or null when it can't be read. */
        String state();

        /** Sets it the way TikTok's toggle does. False when the patch put no call here. */
        boolean set(boolean on);
    }

    /** The state TikTok's toggle leaves when it's turned off. */
    static final String DUBBING_TURNED_OFF = "MANUALLY_OFF";

    static TikTokDubbing tiktokDubbing = new TikTokDubbing() {
        @Override public String state() {
            return tiktokDubbingState();
        }

        @Override public boolean set(boolean on) {
            Object service = tiktokCaptionService();
            if (service == null) return false;
            setTikTokDubbing(service, on);
            return true;
        }
    };

    /** Lines the preference up with the switch, as each video comes on screen. */
    static void followTikTokDubbing() {
        if (Setting.isPaused()) return;
        boolean wanted = on();
        boolean turnedOff = Settings.ORIGINAL_AUDIO_TURNED_DUBBING_OFF.get();
        if (!wanted && !turnedOff) return;
        try {
            String before = tiktokDubbing.state();
            if (before == null) return;
            if (wanted) {
                if (DUBBING_TURNED_OFF.equals(before) || !tiktokDubbing.set(false)) return;
                Settings.ORIGINAL_AUDIO_TURNED_DUBBING_OFF.save(true);
            } else {
                if (!tiktokDubbing.set(true)) return;
                Settings.ORIGINAL_AUDIO_TURNED_DUBBING_OFF.save(false);
            }
            String after = tiktokDubbing.state();
            Logger.printDebug(() -> "Play original audio: TikTok's own auto dubbing preference was " + before
                    + " and is now " + after + ", set " + (wanted ? "off" : "back on")
                    + " the way TikTok's auto dubbing toggle sets it, which also sends it with the account's"
                    + " settings when signed in");
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Play original audio: couldn't set TikTok's auto dubbing preference", failure);
        }
    }

    /** The patch puts TikTok's read of the preference's state here, as the name of its state. */
    static String tiktokDubbingState() {
        return null;
    }

    /** The patch puts TikTok's caption service here, the one its auto dubbing toggle calls. */
    static Object tiktokCaptionService() {
        return null;
    }

    /**
     * The patch puts the toggle's own call on [service] here. It works on its two parameters
     * alone: the compiled stub has no register past them, and a hook that used one for the
     * service wrote over [on], so TikTok got a pointer for an answer and turned dubbing on
     * whichever way the switch went (#463).
     */
    static void setTikTokDubbing(Object service, boolean on) {
    }

    /** The video model key TikTok's player reads a stream's extra dubbed audio from. */
    private static final String STREAM_DUBS = "dynamic_dubbed_audios";

    /**
     * When the video on screen is judged: this long after it came on screen, and once more at
     * {@link #SETTLED_MS} when its captions hadn't named an original language yet. TikTok
     * prepares a post before it shows and again as it plays, and the captions can come with the
     * second (#463: the reporter's episode named zh-Hans eleven seconds after a first look found
     * none).
     */
    static final long EARLY_MS = 3000;
    static final long SETTLED_MS = 15000;

    /** Posts TikTok prepared lately, by id: what each preparation showed of their sound. */
    private static final Map<String, Sound> HEARD = new LinkedHashMap<String, Sound>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Sound> eldest) {
            return size() > 64;
        }
    };

    /** Counts the videos that came on screen, so a judgement left from one before is dropped. */
    private static final AtomicInteger PLAYS = new AtomicInteger();
    private static volatile String onScreen;

    /**
     * Counts TikTok's pages coming to the front, each time one other than the last is resumed. A
     * page opened over the video (a drama's deep link over the feed, #463: its own page resumed
     * and then handed the drama to the main one) leaves the video current until the new page's
     * video comes up, so a later look compares this with {@link #pagesAtPlay} before it calls the
     * video the one on screen. Leaving TikTok and coming back to the same page counts nothing.
     */
    private static final AtomicInteger PAGES = new AtomicInteger();
    private static volatile int pagesAtPlay;
    private static volatile WeakReference<Activity> front = new WeakReference<>(null);
    private static WeakReference<Application> followed = new WeakReference<>(null);

    private static synchronized void followPages() {
        Activity visible = Utils.getVisibleActivity();
        Application application = visible == null ? null : visible.getApplication();
        if (application == null || followed.get() == application) return;
        followed = new WeakReference<>(application);
        front = new WeakReference<>(visible);
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity resumed) {
                if (front.get() == resumed) return;
                front = new WeakReference<>(resumed);
                PAGES.incrementAndGet();
            }

            @Override public void onActivityCreated(Activity created, Bundle state) { }
            @Override public void onActivityStarted(Activity started) { }
            @Override public void onActivityPaused(Activity paused) { }
            @Override public void onActivityStopped(Activity stopped) { }
            @Override public void onActivitySaveInstanceState(Activity saved, Bundle state) { }
            @Override public void onActivityDestroyed(Activity destroyed) { }
        });
    }

    /** What a post's fields list for its sound. */
    static final class Sound {
        final List<String> tracks = new ArrayList<>();
        String copy;
        boolean streamDubs;
        String original;

        /** Adds what {@code other} saw, keeping what this one saw. */
        void add(Sound other) {
            if (other == null) return;
            for (String track : other.tracks) {
                if (!tracks.contains(track)) tracks.add(track);
            }
            if (other.copy != null) copy = other.copy;
            streamDubs |= other.streamDubs;
            if (other.original != null) original = other.original;
        }
    }

    /**
     * Notes what a post's fields say of its sound, as TikTok turns the post into the model that
     * playing and preloading both start from (#463). Nothing is logged here: most of these posts
     * are loaded ahead and never shown, and the log names only the one on screen. With the switch
     * and diagnostic logging on.
     */
    public static void notePost(Object aweme) {
        if (aweme == null || !BaseSettings.DEBUG.get() || !on()) return;
        try {
            String aid = text(Reflect.readField(aweme, "aid"));
            if (aid == null) return;
            Sound sound = read(aweme);
            synchronized (HEARD) {
                Sound heard = HEARD.get(aid);
                if (heard == null) {
                    HEARD.put(aid, sound);
                } else {
                    heard.add(sound);
                }
            }
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Play original audio: couldn't read a post's sound", failure);
        }
    }

    /**
     * A video came on screen (#463). With the switch and diagnostic logging on, the log names its
     * sound once {@link #EARLY_MS} in, and again at {@link #SETTLED_MS} when its captions hadn't
     * named an original language by then, so each play gets one settled line and an early one
     * says it's early. A video that goes before then gets none. The line names the video by its
     * length and a pseudonym, since the report leaves out every video's id.
     */
    public static void onCurrentVideo(Object aweme) {
        try {
            String aid = aweme == null ? null : text(Reflect.readField(aweme, "aid"));
            if (aid != null && aid.equals(onScreen)) return;
            onScreen = aid;
            int play = PLAYS.incrementAndGet();
            if (aid != null) followTikTokDubbing();
            if (aid == null || !BaseSettings.DEBUG.get() || !on()) return;
            followPages();
            pagesAtPlay = PAGES.get();
            Utils.runOnMainThreadDelayed(() -> judge(aweme, play, false), EARLY_MS);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Play original audio: couldn't follow the video on screen", failure);
        }
    }

    private static void judge(Object aweme, int play, boolean last) {
        if (play != PLAYS.get() || !BaseSettings.DEBUG.get() || !on()) return;
        try {
            long seconds = (last ? SETTLED_MS : EARLY_MS) / 1000;
            Sound sound = soundOf(aweme);
            boolean early = !last && sound.original == null;
            boolean covered = PAGES.get() != pagesAtPlay;
            String line = describe(who(aweme), sound, seconds, early, covered);
            Logger.printDebug(() -> line);
            if (early) Utils.runOnMainThreadDelayed(() -> judge(aweme, play, true), SETTLED_MS - EARLY_MS);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Play original audio: couldn't read the sound on screen", failure);
        }
    }

    /**
     * The line for the video on screen {@code seconds} after it came on, from its own fields and
     * what TikTok's preparations of it showed. For the tests.
     */
    static String screenLine(Object aweme, long seconds, boolean last) {
        Sound sound = soundOf(aweme);
        return describe(who(aweme), sound, seconds, !last && sound.original == null, false);
    }

    private static Sound soundOf(Object aweme) {
        Sound sound = new Sound();
        String aid = text(Reflect.readField(aweme, "aid"));
        if (aid != null) {
            synchronized (HEARD) {
                sound.add(HEARD.get(aid));
            }
        }
        sound.add(read(aweme));
        return sound;
    }

    /**
     * What a post's own fields list for its sound, read past the getters above so nothing is left
     * out first: the languages of its dub tracks, the language of its dubbed copy, whether the
     * stream model TikTok sent carries dubs, and the language its captions call original.
     */
    private static Sound read(Object aweme) {
        Sound sound = new Sound();
        Object listed = Reflect.readField(Reflect.readField(aweme, "audio"), "TtsInfos");
        if (listed instanceof List) {
            for (Object track : new ArrayList<>((List<?>) listed)) {
                String language = orUnknown(text(Reflect.readField(track, "languageCode")));
                if (!sound.tracks.contains(language)) sound.tracks.add(language);
            }
        }
        Object copy = Reflect.readField(aweme, "translatedVideo");
        if (copy != null) {
            String code = text(Reflect.readField(copy, "languageCode"));
            sound.copy = orUnknown(code != null ? code : text(Reflect.readField(copy, "lang")));
        }
        Object video = Reflect.readField(aweme, "_video");
        Object model = Reflect.readField(video, "dVideoModel");
        sound.streamDubs = model instanceof String && ((String) model).contains(STREAM_DUBS);
        sound.original = originalLanguage(video);
        return sound;
    }

    /**
     * How the line names the video: a pseudonym of its id, the one the follow and block lines
     * use for an account, and its length, which the reader can match to the video they watched.
     */
    private static String who(Object aweme) {
        String aid = text(Reflect.readField(aweme, "aid"));
        String name;
        if (aid == null) {
            name = "video with no id";
        } else {
            String pseudonym = FollowDiagnostics.pseudonym(aid);
            name = "video " + (pseudonym.length() > 12 ? pseudonym.substring(0, 12) : pseudonym);
        }
        Object length = Reflect.readField(Reflect.readField(aweme, "_video"), "videoLength");
        if (length instanceof Number && ((Number) length).longValue() > 0) {
            long seconds = Math.round(((Number) length).longValue() / 1000.0);
            name += " (" + (seconds >= 60 ? seconds / 60 + "m " + seconds % 60 + "s" : seconds + "s") + " long)";
        }
        return name;
    }

    /**
     * The language a video's captions call original, the one TikTok's own dub switch treats as
     * the video's: the original caption language's code, or the caption with its id.
     */
    private static String originalLanguage(Object video) {
        Object captions = Reflect.readField(video, "captionModel");
        Object original = Reflect.readField(captions, "originalCaptionLanguage");
        String code = text(Reflect.readField(original, "languageCode"));
        Object id = Reflect.readField(original, "languageId");
        Object list = Reflect.readField(captions, "captionList");
        if (code != null || id == null || !(list instanceof List)) return code;
        for (Object caption : new ArrayList<>((List<?>) list)) {
            if (id.equals(Reflect.readField(caption, "languageId"))) {
                return text(Reflect.readField(caption, "languageCode"));
            }
        }
        return null;
    }

    /**
     * The diagnostics line for the sound of the video on screen with the switch on, or of the one
     * shown before another of TikTok's pages came to the front ({@code covered}), which may no
     * longer be on screen.
     */
    static String describe(String who, Sound sound, long seconds, boolean early, boolean covered) {
        StringBuilder line = new StringBuilder("Play original audio: ")
                .append(covered ? "the video shown before another page opened, " : "the video on screen, ")
                .append(who).append(",");
        List<String> leftOut = new ArrayList<>();
        if (!sound.tracks.isEmpty()) leftOut.add("dub tracks in " + joined(sound.tracks, ", "));
        if (sound.copy != null) leftOut.add("a dubbed copy in " + sound.copy);
        if (leftOut.isEmpty() && !sound.streamDubs) {
            line.append(" plays the only sound TikTok sent, with no dub track, dubbed copy or dub in its stream listed");
        } else {
            line.append(" plays its own sound");
            if (!leftOut.isEmpty()) line.append(", left out ").append(joined(leftOut, " and "));
            if (sound.streamDubs) line.append(", and its stream carries dubs, so a switch to one goes back to the original");
        }
        if (sound.original != null) {
            line.append("; its captions name ").append(sound.original).append(" as the original language");
        } else {
            line.append("; its captions name no original language").append(early ? " yet" : "");
        }
        line.append(" (").append(seconds).append(" seconds after it came on screen");
        if (early) line.append(", looked at again at ").append(SETTLED_MS / 1000).append(" seconds");
        return line.append(")").toString();
    }

    private static String joined(List<String> parts, String separator) {
        StringBuilder joined = new StringBuilder();
        for (String part : parts) {
            if (joined.length() > 0) joined.append(separator);
            joined.append(part);
        }
        return joined.toString();
    }

    private static String text(Object value) {
        if (value == null) return null;
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    private static String orUnknown(String language) {
        return language != null ? language : "an unnamed language";
    }
}
