/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.download;

import android.content.Context;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Saves a video's sound as its own .m4a, copied out of a container rather than re-encoded, or
 * as an .ogg encoded to Opus or an .mp3 when {@link SoundFormat} says so.
 *
 * The bytes come from whatever has already been fetched wherever possible: when
 * {@link VideoDownloads} handles the download it hands its own temporary file over, which is
 * the separate audio stream for a video with DASH and the video file itself otherwise. Only
 * when TikTok's own downloader takes the video does this fetch anything of its own.
 *
 * Save sound in the share sheet (#562) saves the sound alone through the same path, with or
 * without Save the sound as well.
 */
public final class AudioDownloads {
    private static final Set<String> ACTIVE = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    private AudioDownloads() {}

    static boolean enabled() {
        return SettingsStatus.advancedDownloadsEnabled && Settings.DOWNLOAD_AUDIO_TRACK.get();
    }

    /** Whether the share sheet shows Save sound beside Download (#562). */
    public static boolean buttonEnabled() {
        return SettingsStatus.advancedDownloadsEnabled && Settings.SAVE_SOUND_BUTTON.get();
    }

    /** Whether this post has a sound to save, its own or its sound entry's, so Save sound has something to do. */
    public static boolean hasSound(Object aweme) {
        return aweme != null && (!ownSources(aweme).isEmpty() || !OriginalSoundDownloads.sourceUrls(aweme).isEmpty());
    }

    /**
     * Saves just the sound of this post, as Save sound in the share sheet does, or says why it
     * can't. A video's own sound comes out of its audio stream or its video file, the way Save the
     * sound as well gets it. A photo post, or a video with nothing of its own to fetch, saves its
     * sound entry instead, the way the Original sound action does.
     */
    public static void saveAlone(Context context, Object aweme) {
        if (context == null) return;
        if (!storageAllowed(context)) {
            Utils.showToastLong(L10n.t("Allow storage for TikTok to save sounds"));
            return;
        }
        List<String> own = ownSources(aweme);
        if (own.isEmpty()) {
            if (aweme != null && !OriginalSoundDownloads.sourceUrls(aweme).isEmpty()) {
                OriginalSoundDownloads.start(aweme, context);
            } else {
                Utils.showToastShort(L10n.t("This video has no sound to save"));
            }
            return;
        }
        queue(context, aweme, own, true);
    }

    /**
     * Where a video's own sound comes from: the separate audio stream when there is one, otherwise
     * the video, which carries it. Empty for a photo post, whose sound is its sound entry.
     */
    static List<String> ownSources(Object aweme) {
        if (aweme == null || Reflect.property(aweme, "getPhotoModeImageInfo", "photoModeImageInfo") != null) {
            return List.of();
        }
        return videoSources(aweme);
    }

    private static List<String> videoSources(Object aweme) {
        Object video = Reflect.property(aweme, "getVideo", "video");
        if (video == null) return List.of();
        List<String> sound = VideoDownloads.audioUrls(video, null);
        return List.copyOf(sound.isEmpty() ? VideoDownloads.sourceUrls(video) : sound);
    }

    private static boolean storageAllowed(Context context) {
        return android.os.Build.VERSION.SDK_INT >= 29
                || context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** Fetches the sound itself, for the downloads this extension does not handle. */
    static void start(Object aweme, Context context) {
        if (context == null || !enabled()) return;
        if (!storageAllowed(context)) return;
        List<String> source = videoSources(aweme);
        if (source.isEmpty()) return;
        queue(context, aweme, source, false);
    }

    /**
     * Fetches the sound from {@code sourceUrls} and saves it. {@code asked} is Save sound, which
     * saves whatever Save the sound as well is set to.
     */
    private static void queue(Context context, Object aweme, List<String> sourceUrls, boolean asked) {
        String id = Reflect.string(aweme, "getAid", "aid");
        if (id == null) return;
        Context app = context.getApplicationContext();
        String audioName, videoPath;
        try {
            audioName = DownloadFilenameFormatter.formatSelectedAudioName(aweme);
            // TikTok's own save of the video goes to the creator's folder when the name asks
            // for one, so the sound follows it there.
            videoPath = DownloadFilenameFormatter.destinationPath(aweme, false);
        } catch (RuntimeException exception) {
            Logger.printException(() -> "Could not work out the sound download name", exception);
            if (asked) Utils.showToastLong(L10n.t("The sound couldn't be saved. Try again."));
            return;
        }
        String key = "sound " + id;
        if (!ACTIVE.add(id)) {
            Utils.showToastShort(MediaJobScheduler.busyMessage(key));
            return;
        }
        MediaJobScheduler.Job job = MediaJobScheduler.submit("sound", key, () -> {
            File fetched = null;
            try {
                fetched = MediaCache.createTempFile(app, "sound-source-", ".mp4");
                RemoteMedia.fetch(sourceUrls, fetched, RemoteMedia.Kind.VIDEO);
                announced(app, audioName, fetched, videoPath, asked);
            } catch (IOException | RuntimeException exception) {
                Logger.printException(() -> "Sound download failed", exception);
                Utils.showToastLong(L10n.t("The sound couldn't be saved. Try again."));
            } finally {
                if (fetched != null && !MediaCache.delete(fetched)) {
                    Logger.printInfo(() -> "Could not remove sound temporary file");
                }
            }
        }, () -> ACTIVE.remove(id));
        String saying = L10n.t("Saving the sound");
        MediaJobScheduler.acknowledge(job, saying, saying);
    }

    /**
     * Copies the sound out of a file that is already on disk. Runs on the caller's thread, so
     * the file has to outlive the call, and reports its own failures rather than taking the
     * video download down with it.
     */
    static void write(Context app, Object aweme, File source) {
        if (aweme == null) return;
        String name, videoPath;
        try {
            name = DownloadFilenameFormatter.formatSelectedAudioName(aweme);
            videoPath = DownloadFilenameFormatter.destinationPath(aweme, false);
        } catch (RuntimeException exception) {
            Logger.printException(() -> "Could not work out the sound download name", exception);
            return;
        }
        write(app, name, source, videoPath);
    }

    static void write(Context app, String name, File source, String videoPath) {
        announced(app, name, source, videoPath, false);
    }

    private static void announced(Context app, String name, File source, String videoPath, boolean asked) {
        try {
            publish(app, name, source, videoPath, true, asked);
        } catch (MediaBudget.StopException refusal) {
            Logger.printException(() -> "Sound save stopped", refusal);
            Utils.showToastLong(L10n.t("The sound couldn't be saved. Try again."));
        }
    }

    /**
     * {@code announce} false leaves the word to the caller: a video or story save that carries
     * the sound shows one banner, its own, which says where the sound went or that it didn't
     * land. A second banner a tick later took the first one down before anyone saw it, and a
     * toast queued up over the banner or went down with it (#299).
     */
    /**
     * True when the sound landed; false when the switch is off or the save failed (said by toast
     * when {@code announce} is true). {@code videoPath} is the folder the video itself went to,
     * creator folder included, so the pair stays together.
     */
    static boolean write(Context app, String name, File source, String videoPath, boolean announce)
            throws MediaBudget.StopException {
        return publish(app, name, source, videoPath, announce, false);
    }

    /** {@code asked} is Save sound (#562), which saves whatever Save the sound as well is set to. */
    static boolean publish(Context app, String name, File source, String videoPath, boolean announce,
            boolean asked) throws MediaBudget.StopException {
        if (!asked && !enabled()) return false;
        File output = null;
        // Read once, so the temporary file, the name and the type all agree.
        boolean opus = SoundFormat.opus();
        boolean mp3 = SoundFormat.mp3();
        try {
            // Sound that is an MP3 already is published as it is. That file is the caller's, so
            // it never becomes the temporary one the finally block deletes.
            File publish;
            if (mp3 && Mp3Transcoder.isMp3(source)) {
                publish = source;
            } else {
                output = MediaCache.createTempFile(app, "sound-", opus ? ".ogg" : mp3 ? ".mp3" : ".m4a");
                boolean encoded = opus ? OpusTranscoder.transcodeOrKeep(source, output)
                        : mp3 && Mp3Transcoder.transcodeOrKeep(source, output);
                if ((opus || mp3) && !encoded) {
                    // A fresh file for the M4A: the muxer needn't cut off what the encoder left.
                    opus = false;
                    mp3 = false;
                    File failed = output;
                    output = null;
                    if (!MediaCache.delete(failed)) Logger.printInfo(() -> "Could not remove sound temporary file");
                    output = MediaCache.createTempFile(app, "sound-", ".m4a");
                }
                if (!opus && !mp3) TrackMuxer.audioOnly(source, output);
                publish = output;
            }
            String path = audioPath(videoPath);
            String fileName = opus ? SoundFormat.withExtension(name, "ogg")
                    : mp3 ? SoundFormat.withExtension(name, Mp3Transcoder.EXTENSION) : name;
            MediaFileWriter.Saved saved = MediaFileWriter.publishForResult(app, publish, fileName,
                    opus ? "audio/ogg" : mp3 ? Mp3Transcoder.MIME_TYPE : "audio/mp4", path, true);
            if (announce) SaveNotice.saved(savedLine(videoPath), saved);
            return true;
        } catch (MediaBudget.StopException refusal) {
            throw refusal;
        } catch (IOException | RuntimeException exception) {
            Logger.printException(() -> "Sound save failed", exception);
            if (announce) Utils.showToastLong(L10n.t("The sound couldn't be saved. Try again."));
            return false;
        } finally {
            if (output != null && !MediaCache.delete(output)) {
                Logger.printInfo(() -> "Could not remove sound temporary file");
            }
        }
    }

    /** What a save says about the sound that landed beside its video or story in {@code videoPath}. */
    static String savedLine(String videoPath) {
        return L10n.f("Sound saved to %1$s", audioPath(videoPath));
    }

    /**
     * Where the sound file goes. Android 10 and later file media by type, and an audio file does not
     * belong to the video collection, so the sound mirrors the video's own folder under Music.
     * Older versions write real files and keep the two together.
     */
    static String audioPath(String videoPath) {
        if (android.os.Build.VERSION.SDK_INT < 29) return videoPath;
        int slash = videoPath == null ? -1 : videoPath.indexOf('/');
        return "Music" + (slash < 0 ? "/TikTok" : videoPath.substring(slash));
    }
}
