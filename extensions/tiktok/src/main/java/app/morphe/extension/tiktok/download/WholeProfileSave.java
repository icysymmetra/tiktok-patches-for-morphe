/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.download;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.view.KeyEvent;
import android.view.View;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.profile.FollowLists;
import app.morphe.extension.tiktok.profile.ProfileBackground;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

/**
 * Save whole profile in a profile's share sheet (#549): the profile picture, the cover, the
 * banner when the account set one, a details file and the first posts of the grid, in one folder
 * named for the account.
 *
 * <p>The posts are the ones TikTok's grid loads. When it holds fewer than asked for, the grid is
 * scrolled by {@link ScrollLoader}, so TikTok's own load-more asks for the rest at a person's
 * pace. A private grid shows no posts and none are asked for. Anything that opens over the
 * profile while it loads (a CAPTCHA among them) stops it before anything is saved, and so does
 * leaving the profile. The files then go out as one run in the media queue, with a count and
 * Cancel, the posts at the quality the settings choose.
 *
 * <p>Everything goes in Download, under the folder the video path names: Android 10 and later
 * only take the details file there, and one folder was asked for.
 */
public final class WholeProfileSave {
    /** The queue label, which is also the kind the start after a closed TikTok names. */
    static final String LABEL = "whole profile";
    /** How long the share sheet gets to close before the save gives up. */
    public static final long SHEET_WAIT_MS = 15_000L;
    /** The "same" choice of Whole profile video quality. */
    static final String SAME_QUALITY = "same";

    private static final AtomicBoolean BUSY = new AtomicBoolean();

    private WholeProfileSave() {
    }

    public static boolean enabled() {
        return SettingsStatus.advancedDownloadsEnabled && Settings.SAVE_WHOLE_PROFILE.get();
    }

    /** From Save whole profile in the share sheet, with the button that was tapped. */
    public static void start(@Nullable Object user, @Nullable View button) {
        try {
            Activity activity = Utils.getVisibleActivity();
            if (user == null || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            if (Build.VERSION.SDK_INT < 29
                    && activity.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                Utils.showToastLong(L10n.t("Allow storage for TikTok to save profile pictures"));
                return;
            }
            if (!BUSY.compareAndSet(false, true)) {
                Utils.showToastShort(L10n.t("A profile is already being saved"));
                return;
            }
            View sheet = button == null ? null : button.getRootView();
            if (sheet != null && sheet != activity.getWindow().getDecorView()) closeSheet(sheet);
            Logger.printInfo(() -> "Whole profile save asked for, " + Settings.WHOLE_PROFILE_POSTS.get() + " posts");
            ScrollLoader.whenFocused(activity, SHEET_WAIT_MS, () -> load(activity, user), () -> {
                BUSY.set(false);
                Utils.showToastLong(L10n.t("Close the share sheet and try again"));
            });
        } catch (Throwable failure) {
            BUSY.set(false);
            Logger.printException(() -> "Could not start the whole profile save", failure);
            Utils.showToastLong(L10n.t("The profile couldn't be saved. Try again."));
        }
    }

    /**
     * Back to the sheet's own window, which closes a dialog or a popup the way the Back button
     * does. The profile's window is never sent one, so the profile stays open. Edit on this phone
     * in the same sheet closes it this way too (#599).
     */
    public static void closeSheet(View sheet) {
        sheet.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK));
        sheet.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK));
    }

    /** Main thread, with the profile in front: loads the posts asked for, then queues the save. */
    static void load(Activity activity, Object user) {
        try {
            int wanted = Math.max(0, Settings.WHOLE_PROFILE_POSTS.get());
            String uid = Reflect.string(user, "getUid", "uid");
            View grid = wanted > 0 && uid != null ? gridOf(activity.getWindow().getDecorView(), uid) : null;
            if (grid == null) {
                Logger.printInfo(() -> "Whole profile save found no grid of the account's posts");
                queue(activity, user, Collections.emptyList(), wanted > 0 && postCount(user) > 0
                        ? L10n.t("TikTok showed no posts to save") : null);
                return;
            }
            if (ownPosts(grid, uid).size() < wanted) Utils.showToastShort(L10n.t("Loading the profile's posts"));
            ScrollLoader.start(activity, grid, wanted, () -> ownPosts(grid, uid).size(), (end, count) -> {
                switch (end) {
                    case COVERED:
                        BUSY.set(false);
                        Utils.showToastLong(L10n.t("Stopped. Something opened over the profile."));
                        return;
                    case LEFT:
                    case STOPPED:
                        BUSY.set(false);
                        Utils.showToastLong(L10n.t("Stopped because you left the profile"));
                        return;
                    default:
                        List<Object> posts = ownPosts(grid, uid);
                        if (posts.size() > wanted) posts = new ArrayList<>(posts.subList(0, wanted));
                        String note = stoppedShort(end, posts.size(), wanted, postCount(user))
                                ? L10n.t("TikTok stopped loading more posts") : null;
                        queue(activity, user, posts, note);
                }
            });
        } catch (Throwable failure) {
            BUSY.set(false);
            Logger.printException(() -> "Could not load the profile's posts", failure);
            Utils.showToastLong(L10n.t("The profile couldn't be saved. Try again."));
        }
    }

    /**
     * A load that hit the bottom short of both the count asked for and the posts the profile
     * says it has: TikTok stopped answering, or limited the account.
     */
    static boolean stoppedShort(ScrollLoader.End end, int loaded, int wanted, int posts) {
        return end == ScrollLoader.End.BOTTOM && loaded < wanted && loaded < posts;
    }

    private static int postCount(Object user) {
        Object count = Reflect.property(user, "getAwemeCount", "awemeCount");
        return count instanceof Number ? ((Number) count).intValue() : 0;
    }

    /** The list on screen holding the most of the account's own posts, or null when none holds any. */
    @Nullable
    static View gridOf(View root, String uid) {
        View best = null;
        int most = 0;
        for (View list : ScrollLoader.listsShown(root)) {
            int count = ownPosts(list, uid).size();
            if (count > most) {
                most = count;
                best = list;
            }
        }
        return best;
    }

    /** The account's own posts in a grid, in its order, each once; ads and stories aren't posts here. */
    static List<Object> ownPosts(View grid, String uid) {
        Object data = Reflect.invoke(Reflect.invoke(grid, "getAdapter"), "getData");
        if (!(data instanceof List)) return new ArrayList<>();
        Map<String, Object> posts = new LinkedHashMap<>();
        for (Object row : new ArrayList<>((List<?>) data)) {
            Object post = GridPicker.postIn(row);
            String id = post == null ? null : GridPicker.pickableId(post);
            if (id == null || posts.containsKey(id) || !uid.equals(authorUid(post))) continue;
            posts.put(id, post);
        }
        return new ArrayList<>(posts.values());
    }

    @Nullable
    private static String authorUid(Object post) {
        String uid = Reflect.string(Reflect.property(post, "getAuthor", "author"), "getUid", "uid");
        return uid != null ? uid : Reflect.string(post, "getAuthorUid", "authorUid");
    }

    /** A picture of the profile, fetched as an image and named before its extension is known. */
    static final class Picture {
        final List<String> urls;
        final String base;

        Picture(List<String> urls, String base) {
            this.urls = urls;
            this.base = base;
        }
    }

    /** The details file. */
    static final class Details {
        final String text;
        final String name;

        Details(String text, String name) {
            this.text = text;
            this.name = name;
        }
    }

    /** The folder the account's files go in: the video path's folder in Download, then the account's own. */
    static String folder(String videoPath, String account) {
        return DownloadDetails.pairedPath(videoPath) + "/" + DownloadFilenameFormatter.creatorFolder(account);
    }

    /** The account's name for its folder and files: the username, else the display name, else the user ID. */
    static String accountName(Object user) {
        return Reflect.firstNonBlank(Reflect.string(user, "getUniqueId", "uniqueId"),
                Reflect.string(user, "getNickname", "nickname"), Reflect.string(user, "getUid", "uid"), "profile");
    }

    /** The run's files in order: the picture, the cover, the banner, the details, then each post. */
    static List<Object> items(Object user, List<Object> posts, long savedAt) {
        List<Object> items = new ArrayList<>();
        String name = DownloadFilenameFormatter.creatorFolder(accountName(user));
        List<String> avatar = ProfileAvatarSaver.avatarUrls(user);
        if (!avatar.isEmpty()) items.add(new Picture(new ArrayList<>(avatar), name + "_profile"));
        String cover = coverUrl(user);
        if (cover != null) items.add(new Picture(Collections.singletonList(cover), name + "_cover"));
        // The banner some accounts set, TikTok's profile background picture (#549).
        String banner = ProfileBackground.bannerUrl(user);
        if (banner != null) items.add(new Picture(Collections.singletonList(banner), name + "_banner"));
        items.add(new Details(details(user, savedAt), name + "_details.json"));
        items.addAll(posts);
        return items;
    }

    private static void queue(Context context, Object user, List<Object> posts, @Nullable String note) {
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        List<Object> items = Collections.unmodifiableList(items(user, posts, System.currentTimeMillis()));
        String folder = folder(DownloadsPatch.getVideoDownloadPath(), accountName(user));
        String quality = quality();
        int count = posts.size();
        Logger.printInfo(() -> "Whole profile save queued: " + items.size() + " files, " + count
                + " posts at " + quality + " into " + folder);
        SaveProgress progress = SaveProgress.queuedFiles(items.size());
        MediaJobScheduler.Job job = progress.submit(LABEL, null, items.size(),
                () -> run(app, items, folder, quality, note, progress), () -> BUSY.set(false));
        if (job == null) {
            BUSY.set(false);
            Utils.showToastLong(L10n.t("The profile couldn't be saved. Try again."));
        }
    }

    /** The posts' quality: Whole profile video quality, or Video download quality on Same. */
    static String quality() {
        String chosen = Settings.WHOLE_PROFILE_QUALITY.get();
        return chosen == null || SAME_QUALITY.equals(chosen) ? Settings.DOWNLOAD_VIDEO_QUALITY.get() : chosen;
    }

    /** The run itself, on a media worker. */
    static void run(Context app, List<Object> items, String folder, String quality, @Nullable String note,
                    SaveProgress progress) {
        MediaFileWriter.Saved[] last = {null};
        try {
            SaveProgress.Outcome outcome = progress.run(index -> save(app, items.get(index), last, folder, quality));
            if (outcome.saved == 0 && outcome.cancelled == 0 && outcome.stop == SaveProgress.Stop.NONE) {
                Utils.showToastLong(L10n.t("The profile couldn't be saved. Try again."));
                return;
            }
            Logger.printInfo(() -> "Whole profile save ended: " + outcome.saved + " of " + outcome.total
                    + " files saved in " + folder);
            SaveNotice.saved(message(outcome, folder, note), last[0]);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "The whole profile save failed", failure);
            Utils.showToastLong(L10n.t("The profile couldn't be saved. Try again."));
        }
    }

    /** What the banner says: where it all went, or what did and didn't land, and why the posts stopped short. */
    static String message(SaveProgress.Outcome outcome, String folder, @Nullable String note) {
        String said = outcome.complete()
                ? L10n.f("Saved the profile to %1$s", folder)
                : SaveProgress.message(outcome, "");
        return note == null ? said : said + "\n" + note;
    }

    private static void save(Context app, Object item, MediaFileWriter.Saved[] last, String folder, String quality)
            throws IOException {
        if (item instanceof Picture) {
            savePicture(app, (Picture) item, last, folder);
        } else if (item instanceof Details) {
            saveDetails(app, (Details) item, last, folder);
        } else {
            BatchSave.saveInto(app, item, last, quality, folder);
        }
    }

    private static void savePicture(Context app, Picture picture, MediaFileWriter.Saved[] last, String folder)
            throws IOException {
        MediaBudget.checkDiskSpace(app.getCacheDir(), -1L);
        File temp = MediaCache.createTempFile(app, "profile-picture-", ".tmp");
        try {
            String extension = RemoteMedia.fetch(picture.urls, temp, RemoteMedia.Kind.IMAGE);
            String mime = "jpg".equals(extension) ? "image/jpeg" : "image/" + extension;
            last[0] = MediaFileWriter.publishForResult(app, temp, picture.base + "." + extension, mime, folder, false);
        } finally {
            if (!MediaCache.delete(temp)) Logger.printInfo(() -> "Could not remove a profile picture temporary file");
        }
    }

    private static void saveDetails(Context app, Details details, MediaFileWriter.Saved[] last, String folder)
            throws IOException {
        File temp = MediaCache.createTempFile(app, "profile-details-", ".json");
        try {
            try (FileOutputStream output = new FileOutputStream(temp)) {
                output.write(details.text.getBytes(StandardCharsets.UTF_8));
            }
            MediaFileWriter.Saved saved = MediaFileWriter.publishForResult(app, temp, details.name,
                    "application/json", folder, false);
            if (last[0] == null) last[0] = saved;
        } finally {
            if (!MediaCache.delete(temp)) Logger.printInfo(() -> "Could not remove a profile details temporary file");
        }
    }

    /** The first web address of the profile's cover, the picture behind its header, or null for none. */
    @Nullable
    static String coverUrl(Object user) {
        Object covers = Reflect.property(user, "getCoverUrls", "coverUrls");
        if (!(covers instanceof List)) return null;
        for (Object cover : new ArrayList<>((List<?>) covers)) {
            List<String> urls = VideoDownloads.urls(cover);
            if (!urls.isEmpty()) return urls.get(0);
        }
        return null;
    }

    /**
     * The details file: what TikTok's model of the account carries, keys in a fixed order and
     * null for a value it doesn't hold. Only fields any viewer of the profile sees are read.
     */
    static String details(Object user, long savedAt) {
        StringBuilder out = new StringBuilder("{");
        boolean[] first = {true};
        String handle = Reflect.string(user, "getUniqueId", "uniqueId");
        List<String> avatar = ProfileAvatarSaver.avatarUrls(user);
        field(out, first, "username", handle);
        field(out, first, "display_name", Reflect.string(user, "getNickname", "nickname"));
        field(out, first, "user_id", Reflect.string(user, "getUid", "uid"));
        field(out, first, "sec_uid", Reflect.string(user, "getSecUid", "secUid"));
        field(out, first, "profile_url", handle == null ? null : FollowLists.profileUrl(handle));
        field(out, first, "bio", Reflect.string(user, "getSignature", "signature"));
        field(out, first, "bio_url", blankless(Reflect.string(user, "getBioUrl", "bioUrl")));
        field(out, first, "bio_email", blankless(Reflect.string(user, "getBioEmail", "bioEmail")));
        field(out, first, "avatar_url", avatar.isEmpty() ? null : avatar.get(0));
        field(out, first, "cover_url", coverUrl(user));
        field(out, first, "banner_url", ProfileBackground.bannerUrl(user));
        field(out, first, "followers", number(Reflect.property(user, "getFollowerCount", "followerCount")));
        field(out, first, "following", number(Reflect.property(user, "getFollowingCount", "followingCount")));
        field(out, first, "friends", number(Reflect.property(user, "getFriendCount", "friendCount")));
        field(out, first, "posts", number(Reflect.property(user, "getAwemeCount", "awemeCount")));
        field(out, first, "likes", number(Reflect.property(user, "getTotalFavorited", "totalFavorited")));
        Object secret = Reflect.readField(user, "isSecret");
        if (secret == null) secret = Reflect.readField(user, "secret");
        field(out, first, "private_account", secret instanceof Boolean ? secret : null);
        field(out, first, "verified", blankless(Reflect.firstNonBlank(
                Reflect.string(user, "getCustomVerify", "customVerify"),
                Reflect.string(user, "getEnterpriseVerifyReason", "enterpriseVerifyReason"))));
        field(out, first, "region", blankless(Reflect.string(user, "getRegion", "region")));
        Long created = seconds(Reflect.readField(user, "_createTime"));
        if (created == null) created = seconds(Reflect.readField(user, "createTime"));
        field(out, first, "created_at", created == null ? null : utc(created * 1000L));
        field(out, first, "saved_at", utc(savedAt));
        return out.append("\n}\n").toString();
    }

    private static void field(StringBuilder out, boolean[] first, String key, @Nullable Object value) {
        out.append(first[0] ? "\n  " : ",\n  ");
        first[0] = false;
        FollowLists.appendJsonString(out, key).append(": ");
        if (value == null) {
            out.append("null");
        } else if (value instanceof Number || value instanceof Boolean) {
            out.append(value);
        } else {
            FollowLists.appendJsonString(out, value.toString());
        }
    }

    @Nullable
    private static Number number(@Nullable Object value) {
        return value instanceof Number ? (Number) value : null;
    }

    @Nullable
    private static String blankless(@Nullable String value) {
        return value == null || value.trim().isEmpty() ? null : value;
    }

    /** Unix seconds from a time TikTok sends in seconds or milliseconds, or null for none. */
    @Nullable
    static Long seconds(@Nullable Object value) {
        if (!(value instanceof Number)) return null;
        long raw = ((Number) value).longValue();
        if (raw <= 0) return null;
        return raw > 100_000_000_000L ? raw / 1000L : raw;
    }

    static String utc(long millis) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date(millis));
    }

    static void resetForTests() {
        BUSY.set(false);
    }
}
