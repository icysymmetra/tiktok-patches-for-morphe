/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.download;

import android.content.Context;
import android.os.SystemClock;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.SignedInUser;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.L10n;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class OriginalPhotos {
    private static final Set<String> ACTIVE = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private OriginalPhotos() {}

    public static boolean start(Object aweme, Context context) {
        // A post TikTok marks subscriber-only or DRM-sourced would come down as a file that
        // doesn't play (#544), here, in another app or in TikTok's own save, so none of them runs.
        if (PlayableVideo.refusedUpFront(aweme)) return true;
        // Handing the link to another app replaces the save, so it comes before all of it.
        if (ExternalDownloader.handOff(aweme, context)) return true;
        // With Ask for the quality on each save on, the choice comes before any of the save, the
        // cover included, so Cancel leaves nothing behind.
        if (QualityChoice.offer(aweme, context)) return true;
        // Its own small save, beside whichever save the video gets. A photo post has none. With
        // the already-saved check on, the video's save makes it once it knows the video is new
        // or the choice says Save again, so Open doesn't leave a second cover behind.
        if (!VideoDownloads.savesTheCover()) CoverSaver.beside(context, aweme);
        if (VideoDownloads.start(aweme, context)) return true;
        // Nothing here is handling the video, so the sound has to fetch its own bytes. When
        // the quality download above took it, it saved the sound from what it already had.
        AudioDownloads.start(aweme, context);
        return savePhotos(aweme, context, null);
    }

    /**
     * The save button on the video. It runs the same steps as {@link #start}, but no TikTok save
     * stands behind it: where that one hands the post back to TikTok, this one saves it here, so
     * a tap is never a tap that did nothing.
     */
    public static void startFromButton(Object aweme, Context context) {
        startFromButton(aweme, context, false, true);
    }

    /**
     * A hold on TikTok's save button, the same save as {@link #startFromButton} with the hold's
     * own say over the app in Send links to another app (#570).
     */
    public static void startFromHold(Object aweme, Context context) {
        startFromButton(aweme, context, true, true);
    }

    /**
     * Save video in the menu a video's small window opens (#413): the save button's, less the
     * quality choice, since the window has no screen to ask on and the menu shows no dialog. The
     * Downloads quality setting picks the rendition.
     */
    public static void startFromWindow(Object aweme, Context context) {
        startFromButton(aweme, context, false, false);
    }

    private static void startFromButton(Object aweme, Context context, boolean hold, boolean ask) {
        if (aweme == null || context == null) {
            Utils.showToastShort(L10n.t("No video selected. Open a video first."));
            return;
        }
        if (PlayableVideo.refusedUpFront(aweme)) return;
        if (hold ? ExternalDownloader.handOffHold(aweme, context) : ExternalDownloader.handOff(aweme, context)) return;
        if (ask && QualityChoice.offer(aweme, context)) return;
        if (!VideoDownloads.savesTheCover()) CoverSaver.beside(context, aweme);
        if (VideoDownloads.start(aweme, context)) return;
        boolean started;
        if (Reflect.property(aweme, "getPhotoModeImageInfo", "photoModeImageInfo") != null) {
            AudioDownloads.start(aweme, context);
            started = savePhotos(aweme, context, null, false, true, StoryShareSave.isStory(aweme));
        } else {
            // TikTok's file by name, which saves the sound itself when that's wanted.
            started = VideoDownloads.startPicked(aweme, context, VideoDownloads.AUTOMATIC);
        }
        if (!started) Utils.showToastShort(L10n.t("Couldn't save this one. Try again."));
    }

    /**
     * TikTok's own photo save job, which every photo save on 47.0.3 runs and the start above
     * never sees: "Download image" in the sheet a single photo asks with, a single photo saved
     * without asking, the photos picked in TikTok's selection sheet, and a TikTok Now save.
     * {@code indices} are the photos it was asked for, counted from 0.
     *
     * <p>{@code video} is not "this is a video save": inside the job it picks the live-photo
     * video over the still for the items that have one ({@code livePhotoStruct.videoModel}),
     * and the picker's Download sets it for every save, plain stills included, which is how
     * two picked stills came out as TikTok's own files with the switch on (S22, 2026-09-23).
     * So it only stands aside where it matters: a chosen photo that really is a live photo
     * would come down as a video, and that save stays TikTok's whole.
     *
     * @return true when Hushfeed took the save, so TikTok's own must not run.
     */
    public static boolean startPhotos(Object aweme, Set<?> indices, boolean video) {
        if (video && anyChosenIsLive(aweme, indices)) return false;
        // With Save photo posts as a video on, a post with several photos asks first.
        if (SlideshowVideo.offer(aweme, indices)) return true;
        return savePhotos(aweme, Utils.getContext(), indices);
    }

    /**
     * TikTok's photo save job with all it was handed, {@code job} its own instance and
     * {@code defaults} its default-arguments mask: {@link #startPhotos} first, then, for a save
     * that stays TikTok's, the already-saved check and record ({@link NativePhotoSaves}, #197).
     * {@code video} is the job's live-photo flag, handed over as an int (0 or 1).
     *
     * @return true when TikTok's own job must not run now.
     */
    public static boolean startPhotoJob(Object job, String from, String key, Object extra, Object aweme,
            Set<?> indices, Object share, int video, Object callback, int defaults) {
        // The job held for the check, started again: it was TikTok's the first time too.
        if (NativePhotoSaves.rerunning()) return false;
        boolean live = video != 0;
        Object[] arguments = {job, from, key, extra, aweme, indices, share, live, callback, defaults};
        if (live && anyChosenIsLive(aweme, indices)) {
            // Photos and videos picked together can still be one video (#465). Save photos
            // starts TikTok's own job, the only save that keeps each video a video.
            boolean onMain = android.os.Looper.myLooper() == android.os.Looper.getMainLooper();
            if (SlideshowVideo.offerMixed(aweme, indices,
                    () -> NativePhotoSaves.resume(job, aweme, arguments, onMain))) return true;
            return NativePhotoSaves.hold(job, aweme, arguments);
        }
        if (startPhotos(aweme, indices, live)) return true;
        return NativePhotoSaves.hold(job, aweme, arguments);
    }

    /**
     * The separate "Download video" choice that compiles a still photo and its sound into an
     * MP4. This runs before TikTok starts that job. Its callback expects a video path and opens
     * video sharing, so the image job never calls it, including on failure or cancellation.
     * Live Photo video choices stay native. This entry carries no selected-photo indices.
     *
     * <p>With Save photo posts as a video on, Hushfeed makes that video itself, without the
     * logo and end card TikTok's render adds. Otherwise Download original photos saves the image.
     * With neither on, Remove watermark still has Hushfeed make the video (#605): TikTok's render
     * is the watermarked copy, the one Share, Download, Download as video saved.
     */
    public static boolean startImageAsVideo(Object aweme) {
        boolean asVideo = SlideshowVideo.enabled() || cleanImageVideo();
        if (!asVideo && !Settings.DOWNLOAD_ORIGINAL_PHOTOS.get()) return false;
        Object info = Reflect.property(aweme, "getPhotoModeImageInfo", "photoModeImageInfo");
        // Keep the null-info video path outside this Photo Mode conversion hook.
        if (info == null) return false;
        Object raw = Reflect.property(info, "getImageList", "imageList");
        if (raw instanceof List<?> && anyChosenIsLive(aweme, null)) return false;
        if (asVideo) return SlideshowVideo.start(aweme, null);
        return savePhotos(aweme, Utils.getContext(), null, true);
    }

    /**
     * Remove watermark's video for TikTok's Download as video, unless Download original photos
     * already takes that save. TikTok's own render also checked DCIM/Camera for its copy after
     * Downloads put it in the video folder, so it said the download failed with the video saved.
     */
    private static boolean cleanImageVideo() {
        return SettingsStatus.advancedDownloadsEnabled && !Settings.DOWNLOAD_ORIGINAL_PHOTOS.get()
                && DownloadsPatch.shouldRemoveWatermark();
    }

    /**
     * "Save photos" in the photos-or-video question. The question already took the save from
     * TikTok, so the picked photos go out as originals whatever Download original photos says.
     * {@code story} is a question a story asked, not a photo post.
     */
    static void savePicked(Object aweme, Set<?> indices, boolean story) {
        savePhotos(aweme, Utils.getContext(), indices, false, true, story);
    }

    /**
     * Whether any photo the save was asked for carries a live-photo video. An unreadable post
     * answers yes: with the flag set, guessing "all stills" could swallow a video save.
     */
    static boolean anyChosenIsLive(Object aweme, Set<?> indices) {
        Object info = Reflect.property(aweme, "getPhotoModeImageInfo", "photoModeImageInfo");
        Object raw = Reflect.property(info, "getImageList", "imageList");
        if (!(raw instanceof List<?>)) return true;
        List<?> photos = (List<?>) raw;
        for (int position : positions(indices, photos.size())) {
            Object live = Reflect.property(photos.get(position), "getLivePhotoStruct", "livePhotoStruct");
            if (live != null && Reflect.property(live, "getVideoModel", "videoModel") != null) return true;
        }
        return false;
    }

    /** The positions to save, in the post's order: all of them for null, else the ones asked for. */
    static List<Integer> positions(Set<?> indices, int count) {
        List<Integer> result = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            if (indices == null || asked(indices, i)) result.add(i);
        }
        return result;
    }

    private static boolean asked(Set<?> indices, int position) {
        for (Object index : indices) {
            if (index instanceof Number && ((Number) index).longValue() == position) return true;
        }
        return false;
    }

    private static boolean savePhotos(Object aweme, Context context, Set<?> indices) {
        return savePhotos(aweme, context, indices, false);
    }

    private static boolean savePhotos(Object aweme, Context context, Set<?> indices, boolean conversion) {
        return savePhotos(aweme, context, indices, conversion, false, StoryShareSave.isStory(aweme));
    }

    /**
     * {@code asked} is a save the photos-or-video question already took from TikTok: it runs
     * whatever the switch says, and a failure says so, since there's no native save behind it.
     * {@code story} titles the already-saved choice for a story.
     */
    private static boolean savePhotos(Object aweme, Context context, Set<?> indices, boolean conversion,
            boolean asked, boolean story) {
        if (!asked && !Settings.DOWNLOAD_ORIGINAL_PHOTOS.get()) return false;
        boolean owned = conversion || asked;
        if (context == null) return failedConversion(owned);
        if (Reflect.property(aweme, "getPhotoModeImageInfo", "photoModeImageInfo") == null) return failedConversion(asked);
        if (android.os.Build.VERSION.SDK_INT < 29
                && context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return failedConversion(owned);
        List<List<String>> photos = sources(aweme);
        if (photos.isEmpty()) {
            if (conversion) {
                Utils.showToastShort(L10n.t("No video saved. The original photos are missing."));
            } else if (asked) {
                Utils.showToastLong(L10n.t("None of the photos could be saved. Try again."));
            } else {
                Utils.showToastShort(L10n.t(
                        "No original photos, so TikTok saves it instead"));
            }
            return owned;
        }
        List<Integer> chosen = positions(indices, photos.size());
        // Asked for photos this post doesn't have: TikTok's own save says what it makes of that.
        if (chosen.isEmpty()) return failedConversion(owned);
        String id = Reflect.string(aweme, "getAid", "aid");
        if (id == null) return failedConversion(owned);
        List<List<String>> photoSnapshot = snapshot(photos);
        // With Save details beside the video on, the photos go where Android lets a text file
        // sit beside them, as a video does.
        boolean withDetails = Settings.DOWNLOAD_DETAILS.get();
        String destination = DownloadFilenameFormatter.destinationPath(aweme, true);
        String path = withDetails ? DownloadDetails.pairedPath(destination) : destination;
        List<String> names = new ArrayList<>();
        for (int i = 0; i < photos.size(); i++) {
            names.add(DownloadFilenameFormatter.formatOriginalPhotoName(aweme, i + 1, "tmp"));
        }
        Sidecar details = withDetails ? Sidecar.of(aweme, Settings.DOWNLOAD_DETAILS_JSON.get(), chosen, path) : null;
        Retry run = new Retry(id, SignedInUser.id(), photoSnapshot, List.copyOf(names), path, chosen,
                SystemClock.elapsedRealtime(), details);
        // The scheduler already reports a refusal. A requested image save must not become a
        // native converted video merely because the image queue is full.
        return queue(context.getApplicationContext(), run, SavedVideoArchive.photoTitle(story)) || owned;
    }

    /**
     * Queues the save of {@code run}'s photos, in the post's order. False only when the media
     * queue refused it, which the queue has already said; a save of the same post still running
     * says so and counts as taken. With Check for already-saved videos on, a post saved here
     * before is offered Open or Save again first under {@code checkTitle} (null for Save again
     * and Retry, which don't ask), and the first photo that lands is recorded under the post's id.
     */
    private static boolean queue(Context app, Retry run, String checkTitle) {
        String key = jobKey(run.id);
        if (!ACTIVE.add(run.id)) {
            Utils.showToastShort(MediaJobScheduler.busyMessage(key));
            return true;
        }
        List<Integer> chosen = run.positions;
        // Every original-photo save has a file count and Cancel, including one chosen still.
        SaveProgress progress = SaveProgress.queuedFiles(chosen.size());
        boolean checkSaved = Settings.CHECK_SAVED_VIDEOS.get();
        // Read as the save is accepted: a forget in settings while it runs leaves it unrecorded.
        long archiveGeneration = SavedVideoArchive.generation();
        AtomicBoolean asking = new AtomicBoolean();
        // With the check on, "Saving" waits for its answer, so it never shows just before an
        // already-saved choice for photos that are never fetched (#356).
        boolean checking = checkSaved && checkTitle != null;
        String saying = L10n.quantity(app, chosen.size(), "Saving one original photo", "Saving %1$s original photos");
        MediaJobScheduler.Job job = progress.submit("original photos", key, () -> {
            // The banner's Open lands on the newest photo, which is where the gallery puts the rest.
            MediaFileWriter.Saved[] last = {null};
            // The record's Open goes to the first photo that landed.
            MediaFileWriter.Saved[] first = {null};
            try {
                if (checking) {
                    Runnable saveAgain = () -> {
                        ACTIVE.remove(run.id);
                        if (!queue(app, run, null)) Utils.showToastLong(L10n.t("None of the photos could be saved. Try again."));
                    };
                    asking.set(true);
                    SavedVideoArchive.Check found = SavedVideoArchive.check(app, run.id, checkTitle, saveAgain,
                            () -> ACTIVE.remove(run.id));
                    if (found == SavedVideoArchive.Check.OFFERED) {
                        progress.dismiss();
                        return;
                    }
                    asking.set(false);
                    if (found == SavedVideoArchive.Check.FAILED) return;
                    Utils.showToastShort(saying);
                }
                // A photo that fails is skipped and the rest still land, and the result says what did.
                List<Integer> landed = new ArrayList<>();
                SaveProgress.Outcome outcome = progress.run(index -> {
                    MediaBudget.checkDiskSpace(app.getCacheDir(), -1L);
                    last[0] = savePhoto(app, run, chosen.get(index));
                    if (first[0] == null) first[0] = last[0];
                    landed.add(chosen.get(index));
                });
                if (checkSaved && first[0] != null) {
                    SavedVideoArchive.rememberQuietly(app, run.id, first[0], archiveGeneration);
                }
                if (outcome.saved == 0 && outcome.cancelled == 0) {
                    Utils.showToastLong(L10n.t("None of the photos could be saved. Try again."));
                } else {
                    // Written once photos landed, and said apart from them: the photos are saved
                    // whether or not their details file makes it.
                    boolean detailsWritten = run.details == null || run.details.write(app, landed);
                    Retry failed = run.failed(outcome);
                    SaveNotice.saved(SaveProgress.message(outcome, L10n.quantity(Utils.getContext(), outcome.saved,
                            "Saved one original photo", "Saved %1$s original photos")), last[0],
                            failed == null ? null : () -> retry(failed));
                    if (!detailsWritten) {
                        Utils.showToastLong(L10n.t("Couldn't write the details file. Save the post again."));
                    }
                }
            } catch (RuntimeException exception) {
                Logger.printException(() -> "Original photo download failed", exception);
                Utils.showToastLong(L10n.t("None of the photos could be saved. Try again."));
            }
        }, () -> {
            if (!asking.get()) ACTIVE.remove(run.id);
        });
        if (job == null) return false;
        progress.acknowledge(checking ? null : saying, saying);
        return true;
    }

    /** Fetches, converts and publishes the photo at {@code position} in the post, by its own name. */
    private static MediaFileWriter.Saved savePhoto(Context app, Retry run, int position) throws java.io.IOException {
        PhotoStep stand = photoStepForTests;
        if (stand != null) return stand.save(position, run.names.get(position));
        File temp = MediaCache.createTempFile(app, "original-photo-", ".tmp");
        try {
            String extension = PhotoToJpeg.convert(app, temp,
                    RemoteMedia.fetch(run.photos.get(position), temp, RemoteMedia.Kind.IMAGE));
            String mime = "jpg".equals(extension) ? "image/jpeg" : "image/" + extension;
            // Numbered by the photo's place in the post, also when only some are saved.
            String named = run.names.get(position);
            String name = named.substring(0, named.lastIndexOf('.') + 1) + extension;
            return MediaFileWriter.publishForResult(app, temp, name, mime, run.path, false);
        } finally {
            if (!MediaCache.delete(temp)) Logger.printInfo(() -> "Could not remove original photo temporary file");
        }
    }

    /**
     * Retry on a save's result: queues the photos that didn't land, and nothing else. Refused
     * with a word when the account changed since the save, the save is too old for TikTok's
     * addresses to still be good, or this Retry already ran. A tap that queues nothing, because
     * the same post is still saving or the media queue said no, leaves the Retry for later.
     */
    static void retry(Retry failed) {
        if (ACTIVE.contains(failed.id)) {
            String key = jobKey(failed.id);
            Utils.showToastShort(MediaJobScheduler.busyMessage(key));
            return;
        }
        if (!failed.stillUsable()) {
            Utils.showToastLong(L10n.t("Can't retry those photos. Save the post again."));
            return;
        }
        Context context = Utils.getContext();
        if (context == null || !queue(context.getApplicationContext(), failed, null)) failed.giveBack();
    }

    /** The media queue's key for a post's photo save. A key, never text the reader sees. */
    private static String jobKey(String id) {
        return "photos " + id;
    }

    /** For the tests: stands in for fetching, converting and publishing one photo. */
    interface PhotoStep {
        MediaFileWriter.Saved save(int position, String name) throws java.io.IOException;
    }

    static volatile PhotoStep photoStepForTests;

    /**
     * How long a save's failed photos can be tried again. TikTok's photo addresses are signed and
     * stop working after a while, and the Retry that holds them is only up for seconds anyway.
     */
    static final long RETRY_WINDOW_MS = 10 * 60_000L;

    /**
     * One run of a post's original photos, kept in memory only, for as long as its result's Retry
     * is: the post, the account it was saved under, every photo's addresses and name as the save
     * first read them, and the photos this run saves, in the post's order. Nothing here is written
     * anywhere.
     */
    static final class Retry {
        final String id;
        final String account;
        final List<List<String>> photos;
        final List<String> names;
        final String path;
        final List<Integer> positions;
        final long madeAt;
        /** The post's one details file, shared by the save and its Retry; null with the switch off. */
        final Sidecar details;
        private final AtomicBoolean used = new AtomicBoolean();

        Retry(String id, String account, List<List<String>> photos, List<String> names, String path,
                List<Integer> positions, long madeAt) {
            this(id, account, photos, names, path, positions, madeAt, null);
        }

        Retry(String id, String account, List<List<String>> photos, List<String> names, String path,
                List<Integer> positions, long madeAt, Sidecar details) {
            this.id = id;
            this.account = account;
            this.photos = photos;
            this.names = names;
            this.path = path;
            this.positions = Collections.unmodifiableList(new ArrayList<>(positions));
            this.madeAt = madeAt;
            this.details = details;
        }

        /**
         * The run of the photos {@code outcome} didn't land, or null when every one it tried did
         * or the rest were cancelled. Unselected photos never come into it, and the time the
         * addresses were read stays the first save's.
         */
        Retry failed(SaveProgress.Outcome outcome) {
            if (outcome.unsaved.isEmpty()) return null;
            List<Integer> left = new ArrayList<>();
            for (int index : outcome.unsaved) left.add(positions.get(index));
            return new Retry(id, account, photos, names, path, left, madeAt, details);
        }

        /** Whether it may run now, which it can do once: same account, inside the window. */
        boolean stillUsable() {
            if (SystemClock.elapsedRealtime() - madeAt > RETRY_WINDOW_MS) return false;
            if (!Objects.equals(account, SignedInUser.id())) return false;
            return used.compareAndSet(false, true);
        }

        /** Undoes {@link #stillUsable} when the run it allowed never started. */
        void giveBack() {
            used.set(false);
        }
    }

    /** For the tests: stands in for writing the details file, given the one the last run wrote. */
    interface DetailsStep {
        MediaFileWriter.Saved write(String name, String path, String content, MediaFileWriter.Saved previous)
                throws java.io.IOException;
    }

    static volatile DetailsStep detailsStepForTests;

    /**
     * One photo post's details file. The post's facts, the photos asked for and the file's name
     * and folder are read when the save is queued, so a swipe, an account change or another
     * post's save can't change what it says. A Retry carries the same one, adds the photos it
     * lands and writes over the file the first run made rather than adding a second.
     */
    static final class Sidecar {
        private final DownloadDetails facts;
        /** Numbered from 1, like the photos' own names. */
        private final List<Integer> requested;
        final String name;
        private final String path;
        private final java.util.TreeSet<Integer> saved = new java.util.TreeSet<>();
        private MediaFileWriter.Saved written;

        Sidecar(DownloadDetails facts, List<Integer> positions, String name, String path) {
            this.facts = facts;
            List<Integer> numbers = new ArrayList<>(positions.size());
            for (int position : positions) numbers.add(position + 1);
            this.requested = Collections.unmodifiableList(numbers);
            this.name = name;
            this.path = path;
        }

        static Sidecar of(Object aweme, boolean json, List<Integer> positions, String path) {
            DownloadDetails facts = new DownloadDetails(aweme, json, true);
            String name = DownloadFilenameFormatter.formatPhotoDetailsName(aweme, facts.extension().substring(1));
            return new Sidecar(facts, positions, name, path);
        }

        /**
         * Adds the photos this run landed, by their place in the post, and writes the file. Nothing
         * is written while no photo has landed. False when the file couldn't be written, which the
         * caller says apart from the photos.
         */
        synchronized boolean write(Context app, List<Integer> landed) {
            for (int position : landed) saved.add(position + 1);
            if (saved.isEmpty()) return true;
            String content = facts.content(requested, new ArrayList<>(saved));
            try {
                DetailsStep stand = detailsStepForTests;
                written = stand != null ? stand.write(name, path, content, written) : publish(app, content);
                return true;
            } catch (java.io.IOException | RuntimeException failure) {
                Logger.printException(() -> "Photo details file failed", failure);
                return false;
            }
        }

        private MediaFileWriter.Saved publish(Context app, String content) throws java.io.IOException {
            byte[] bytes = content.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if (written != null) {
                // A Retry rewrites the first run's file in place, so the name and the URI stay.
                try {
                    if (written.uri != null) {
                        try (java.io.OutputStream output = app.getContentResolver().openOutputStream(written.uri, "wt")) {
                            if (output == null) throw new java.io.IOException("Could not reopen the details file");
                            output.write(bytes);
                        }
                        return written;
                    }
                    if (written.file != null && written.file.isFile()) {
                        try (java.io.FileOutputStream output = new java.io.FileOutputStream(written.file)) {
                            output.write(bytes);
                        }
                        return written;
                    }
                } catch (java.io.IOException | RuntimeException gone) {
                    // Deleted between the runs: a fresh file still says what landed.
                    Logger.printInfo(() -> "The photo details file from the first run is gone, writing it again");
                }
            }
            File temporary = MediaCache.createTempFile(app, "photo-details-", facts.extension());
            try {
                try (java.io.FileOutputStream output = new java.io.FileOutputStream(temporary)) {
                    output.write(bytes);
                }
                return MediaFileWriter.publishForResult(app, temporary, name, facts.mime(), path, false);
            } finally {
                if (!MediaCache.delete(temporary)) Logger.printInfo(() -> "Could not remove the details temporary file");
            }
        }
    }

    private static boolean failedConversion(boolean conversion) {
        if (conversion) Utils.showToastLong(L10n.t("None of the photos could be saved. Try again."));
        return conversion;
    }

    private static List<List<String>> snapshot(List<List<String>> photos) {
        List<List<String>> copy = new ArrayList<>();
        for (List<String> photo : photos) copy.add(List.copyOf(photo));
        return List.copyOf(copy);
    }

    static List<List<String>> sources(Object aweme) {
        return sources(aweme, null);
    }

    /**
     * Each photo's addresses, best first. An item {@code clips} gives a video of its own (#465)
     * may have no still, and then its list is empty; a photo without one empties the whole answer.
     */
    static List<List<String>> sources(Object aweme, List<List<String>> clips) {
        Object info = Reflect.property(aweme, "getPhotoModeImageInfo", "photoModeImageInfo");
        Object raw = Reflect.property(info, "getImageList", "imageList");
        if (!(raw instanceof List<?>)) return Collections.emptyList();
        List<List<String>> result = new ArrayList<>();
        for (Object photo : (List<?>) raw) {
            List<String> candidates = addresses(photo, "getDisplayImageNoWatermark", "displayImageNoWatermark");
            int at = result.size();
            if (candidates.isEmpty() && clips != null && at < clips.size() && !clips.get(at).isEmpty()) {
                // The frame TikTok shows for it, which stands in if the video won't play.
                result.add(saveOrder(addresses(photo, "getDisplayImage", "displayImage")));
                continue;
            }
            // Never silently save just part of a post whose original sources are missing.
            if (candidates.isEmpty()) return Collections.emptyList();
            int position = result.size() + 1;
            Logger.printDebug(() -> listing(position, candidates));
            List<String> ordered = saveOrder(candidates);
            List<String> shown = addresses(photo, "getDisplayImage", "displayImage");
            shown.removeAll(ordered);
            if (!shown.isEmpty()) {
                Logger.printDebug(() -> "Original photo " + position + " falls back to the copy TikTok shows, "
                        + String.join(", ", encodings(shown)));
                ordered.addAll(saveOrder(shown));
            }
            result.add(ordered);
        }
        return result;
    }

    /**
     * The addresses of one of a photo's copies, {@code getter} and {@code field} naming it.
     *
     * <p>Every original is tried before the copy TikTok draws on screen ({@code displayImage}),
     * which carries no watermark either. One reporter's originals came back 403 from every mirror
     * while TikTok's own loads of the same photos went through, and the save ended with "None of
     * the photos could be saved" (#464). With the shown copy last in line, it lands instead.
     */
    private static List<String> addresses(Object photo, String getter, String field) {
        Object model = Reflect.property(photo, getter, field);
        Object urls = Reflect.property(model, "getUrlList", "urlList");
        List<String> found = new ArrayList<>();
        if (urls instanceof List<?>) {
            for (Object url : (List<?>) urls) {
                if (url instanceof String && MediaTransport.hasAllowedShape((String) url) && !found.contains(url)) {
                    found.add((String) url);
                }
            }
        }
        return found;
    }

    /**
     * The order a photo's addresses are tried in: JPEG copies, then the rest, then HEIF and AVIF
     * copies, each group in TikTok's order.
     *
     * <p>TikTok leads each photo's list with a HEIF copy, and that was what got saved: a .heif that
     * plenty of galleries can't open (#105). A JPEG copy, where TikTok's web lists one, is saved as
     * it is. Next comes the WebP copy TikTok lists beside the HEIF, which {@link PhotoToJpeg} turns
     * into a JPEG on any phone. It couldn't do that with the HEIF on a Samsung, whose decoder turns
     * TikTok's HEIF down, so the HEIF only stays behind the others in case they fail.
     *
     * <p>With Keep photos as TikTok sent them on (#229) nothing gets converted, so a JPEG copy has
     * no reason to jump the queue: the list stays in TikTok's own order, which leads with the copy
     * TikTok itself shows.
     */
    static List<String> saveOrder(List<String> urls) {
        if (Settings.KEEP_PHOTOS_AS_SENT.get()) return new ArrayList<>(urls);
        List<String> ordered = new ArrayList<>(urls.size());
        for (String url : urls) if (isJpeg(url)) ordered.add(url);
        for (String url : urls) if (!isJpeg(url) && !isHeifOrAvif(url)) ordered.add(url);
        for (String url : urls) if (isHeifOrAvif(url)) ordered.add(url);
        return ordered;
    }

    /** Whether the address names a HEIF or AVIF copy, the encodings plenty of phones can't decode. */
    private static boolean isHeifOrAvif(String url) {
        String path = path(url);
        return path.endsWith(".heic") || path.endsWith(".heif") || path.endsWith(".avif");
    }

    /** Whether the address names a JPEG, read from its path so a query can't pass for one. */
    private static boolean isJpeg(String url) {
        String path = path(url);
        return path.endsWith(".jpeg") || path.endsWith(".jpg");
    }

    /**
     * The debug line naming one photo's encodings. Worded without a "name: value" pair, since the
     * log's redactor reads "encodings:" as a field holding an ID ("odin" is in the name) and blanked
     * the first encoding, the one that mattered.
     */
    static String listing(int position, List<String> urls) {
        return "Original photo " + position + " is listed as " + String.join(", ", encodings(urls));
    }

    /** What each address's path ends in, which says the encoding without its signed query. */
    static List<String> encodings(List<String> urls) {
        List<String> encodings = new ArrayList<>(urls.size());
        for (String url : urls) {
            String path = path(url);
            int dot = path.lastIndexOf('.');
            encodings.add(dot < 0 || dot < path.lastIndexOf('/') ? "?" : path.substring(dot + 1));
        }
        return encodings;
    }

    private static String path(String url) {
        int end = url.length();
        int query = url.indexOf('?');
        if (query >= 0) end = query;
        int fragment = url.indexOf('#');
        if (fragment >= 0 && fragment < end) end = fragment;
        return url.substring(0, end).toLowerCase(java.util.Locale.ROOT);
    }

}
