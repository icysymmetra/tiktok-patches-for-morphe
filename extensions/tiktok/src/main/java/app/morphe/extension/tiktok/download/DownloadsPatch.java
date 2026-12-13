/*
 * Forked from:
 * https://github.com/ReVanced/revanced-patches/blob/377d4e15016296b45d809697f7f69bce74badd3a/extensions/tiktok/src/main/java/app/revanced/extension/tiktok/download/DownloadsPatch.java
 * Mirror, since GitHub blocks the original: https://gitlab.com/ReVanced/revanced-patches/-/blob/main/extensions/tiktok/src/main/java/app/revanced/extension/tiktok/download/DownloadsPatch.java
 */

package app.morphe.extension.tiktok.download;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.settings.Settings;
import com.ss.android.ugc.aweme.base.model.UrlModel;
import com.ss.android.ugc.aweme.feed.model.ACLCommonShare;
import com.ss.android.ugc.aweme.feed.model.AwemeACLShare;
import com.ss.android.ugc.aweme.feed.model.Video;

import java.lang.reflect.Field;
import java.util.List;

@SuppressWarnings("unused")
public class DownloadsPatch {
    private static volatile String lastLoggedPath;
    private static volatile Boolean lastLoggedRemoveWatermark;
    private static volatile String lastLoggedCleanSourceSignature;
    private static volatile String lastLoggedLiteSaveSignature;

    public static String getVideoDownloadPath() {
        return getDownloadPath(Settings.DOWNLOAD_VIDEO_PATH.get(), DownloadDestination.Kind.VIDEO);
    }

    public static String getPhotoDownloadPath() {
        return getDownloadPath(Settings.DOWNLOAD_PHOTO_PATH.get(), DownloadDestination.Kind.PHOTO);
    }

    public static String getMediaDownloadPath(boolean video) {
        return video ? getVideoDownloadPath() : getPhotoDownloadPath();
    }

    private static String getDownloadPath(String configuredPath, DownloadDestination.Kind kind) {
        String path = DownloadDestination.resolve(configuredPath, kind);
        if (BaseSettings.DEBUG.get() && (lastLoggedPath == null || !lastLoggedPath.equals(path))) {
            lastLoggedPath = path;
            Logger.printInfo(() -> "[Morphe Downloads] " + kind.name().toLowerCase(java.util.Locale.ROOT)
                    + "_path=\"" + path + "\"");
        }
        return path;
    }

    private static final String TIKTOK_CAMERA_FOLDER = "/DCIM/Camera/";

    /**
     * The folder TikTok's photo post video (Download as video) looks in for the copy it just put
     * in the gallery (#605). TikTok looks in DCIM/Camera, the copy goes to the video folder set
     * here, so the look found nothing and TikTok said the download failed with the video saved.
     * Any other folder TikTok names is left alone.
     */
    public static String galleryVideoFolder(String tiktokFolder) {
        if (tiktokFolder == null || !tiktokFolder.endsWith(TIKTOK_CAMERA_FOLDER)) return tiktokFolder;
        String root = tiktokFolder.substring(0, tiktokFolder.length() - TIKTOK_CAMERA_FOLDER.length());
        return root + "/" + getVideoDownloadPath() + "/";
    }

    public static android.net.Uri getVideoCollectionUri() {
        String path = getVideoDownloadPath();
        return DownloadDestination.collectionUri(path, true);
    }

    public static android.net.Uri getPhotoCollectionUri() {
        String path = getPhotoDownloadPath();
        return DownloadDestination.collectionUri(path, false);
    }

    public static boolean shouldRemoveWatermark() {
        boolean removeWatermark = Settings.REMOVE_DOWNLOAD_WATERMARK.get();
        if (BaseSettings.DEBUG.get() && (lastLoggedRemoveWatermark == null || lastLoggedRemoveWatermark != removeWatermark)) {
            lastLoggedRemoveWatermark = removeWatermark;
            Logger.printInfo(() -> "[Morphe Downloads] remove_watermark=" + removeWatermark);
        }
        return removeWatermark;
    }

    /**
     * TikTok Lite (#588): a video's permissions as Lite's reader is about to keep them. Lite reads
     * the entries' fields itself, where TikTok asks getters the patch answers, so each download
     * entry is set here: allowed (code 0), offered (show type 2), and asked for without the
     * watermark (transcode 1) while Remove watermark is on. Sharing stays as TikTok sent it, and
     * an entry TikTok left out stays out.
     */
    public static void openLiteDownloads(AwemeACLShare permissions) {
        if (permissions == null) return;
        boolean clean = shouldRemoveWatermark();
        allowLiteEntry(permissions.downloadGeneral, clean);
        allowLiteEntry(permissions.downloadMaskPanel, clean);
        allowLiteEntry(permissions.downloadSharePanel, clean);
    }

    private static void allowLiteEntry(ACLCommonShare entry, boolean clean) {
        if (entry == null) return;
        entry.code = 0;
        entry.showType = 2;
        if (clean) entry.transcode = 1;
    }

    /**
     * TikTok Lite's Save video (#588): Lite's answer to whether it takes its newer save route,
     * the one that reads the transcode above and saves the play address for transcode 1. With
     * that route off, which is what servers send today, Lite saves the download address, and that
     * copy carries the watermark and the end card whatever the transcode says. Remove watermark
     * turns the route on; with it off Lite keeps its own answer.
     */
    public static boolean saveLiteVideoClean(boolean liteRoute) {
        return liteRoute || shouldRemoveWatermark();
    }

    /**
     * TikTok Lite's video download (#588), where every Save video route meets: the share sheet's,
     * the Lynx and web pages' download button and download-then-share. Each hands it an address
     * it picked earlier, and a route that read the download address, or a video whose permissions
     * were read before Remove watermark was on, saved the copy with the watermark and the end
     * card. While Remove watermark is on, the download takes the video's own clean address here:
     * the H.264 play address first, which carries the whole video and its sound in one file, then
     * the plain play address, then the HEVC one, the one Lite's own play address getter prefers.
     * A photo post, a video with no clean address or the switch off keeps Lite's pick.
     */
    public static String liteSaveUrl(Object aweme, String from, String litePick, List<?> liteBackups) {
        try {
            Candidate clean = liteCleanAddress(aweme);
            if (clean == null) return litePick;
            String url = firstUsableUrl(getUrlListSafe(clean.model));
            if (BaseSettings.DEBUG.get()) {
                String signature = from + '|' + clean.name + '|' + redactUrl(url) + '|' + redactUrl(litePick);
                if (!signature.equals(lastLoggedLiteSaveSignature)) {
                    lastLoggedLiteSaveSignature = signature;
                    Logger.printInfo(() -> "[Morphe Downloads] Lite Save video from " + from + " takes " + clean.name
                            + " " + describeUrlModel(clean.model) + " in place of Lite's pick " + redactUrl(litePick));
                }
            }
            return url;
        } catch (Throwable ex) {
            Logger.printException(() -> "[Morphe Downloads] Lite Save video address failure", ex);
            return litePick;
        }
    }

    /** The other addresses the same download falls back on, the clean address's own while it takes it. */
    public static List<?> liteSaveUrls(Object aweme, String from, String litePick, List<?> liteBackups) {
        try {
            Candidate clean = liteCleanAddress(aweme);
            return clean == null ? liteBackups : getUrlListSafe(clean.model);
        } catch (Throwable ex) {
            Logger.printException(() -> "[Morphe Downloads] Lite Save video addresses failure", ex);
            return liteBackups;
        }
    }

    private static final String[] BYTEVC1_PLAY_ADDR_FIELDS = {"playAddrBytevc1Value", "playAddrBytevc1"};

    private static Candidate liteCleanAddress(Object aweme) {
        if (aweme == null || !shouldRemoveWatermark()) return null;
        if (Boolean.TRUE.equals(Reflect.invoke(aweme, "isImage"))
                || Boolean.TRUE.equals(Reflect.invoke(aweme, "isPhotoMode"))) return null;
        Object video = Reflect.readField(aweme, "video");
        if (video == null) video = Reflect.invoke(aweme, "getVideo");
        if (!(video instanceof Video)) return null;
        Video lite = (Video) video;
        Candidate[] candidates = {
                new Candidate("h264PlayAddr", playAddress(lite, H264_PLAY_ADDR_FIELDS)),
                new Candidate("playAddr", playAddress(lite, PLAY_ADDR_FIELDS)),
                new Candidate("playAddrBytevc1", playAddress(lite, BYTEVC1_PLAY_ADDR_FIELDS)),
        };
        for (Candidate candidate : candidates) {
            if (candidate.usable) return candidate;
        }
        return null;
    }

    private static String firstUsableUrl(List<String> urls) {
        for (String url : urls) {
            if (url != null && !url.trim().isEmpty() && !"null".equalsIgnoreCase(url.trim())) return url;
        }
        return null;
    }

    /** True to leave TikTok's post-save Share to sheet unbuilt; the save and its notice are untouched. */
    public static boolean skipPostDownloadShareSheet() {
        return Settings.SKIP_POST_DOWNLOAD_SHARE_SHEET.get();
    }

    public static void patchVideoObject(Video video) {
        if (video == null) return;

        try {
            UrlModel original = video.downloadNoWatermarkAddr;
            if (hasUsableUrl(original)) {
                return;
            }

            Candidate fallback = selectCleanFallback(video);
            if (fallback == null) {
                return;
            }

            video.downloadNoWatermarkAddr = fallback.model;

            if (BaseSettings.DEBUG.get()) {
                String originalSummary = describeUrlModel(original);
                String selectedSummary = describeUrlModel(fallback.model);
                String source = fallback.name;
                String signature = source + '|' + originalSummary + '|' + selectedSummary;
                if (!signature.equals(lastLoggedCleanSourceSignature)) {
                    lastLoggedCleanSourceSignature = signature;
                    Logger.printInfo(() -> "[Morphe Downloads] selected missing-address fallback"
                            + " original=" + originalSummary
                            + " source=" + source
                            + " replacement=" + selectedSummary);
                }
            }
        } catch (Throwable ex) {
            if (BaseSettings.DEBUG.get()) {
                Logger.printException(() -> "[Morphe Downloads] patchVideoObject failure", ex);
            }
        }
    }

    /**
     * The two play addresses, by field. 46.9.3 renamed both to ...Value, so reading the old names
     * threw NoSuchFieldError there and this fallback silently never ran. The getters exist on every
     * build but rewrite the models' codec type, ratio and expiry as a side effect, so the fields
     * are read, the newer name first because older builds never declare it.
     */
    private static final String[] H264_PLAY_ADDR_FIELDS = {"h264PlayAddrValue", "h264PlayAddr"};
    private static final String[] PLAY_ADDR_FIELDS = {"playAddrValue", "playAddr"};

    private static UrlModel playAddress(Video video, String[] names) {
        Field field = Reflect.firstField(video.getClass(), names);
        if (field == null) return null;
        try {
            Object value = field.get(video);
            return value instanceof UrlModel ? (UrlModel) value : null;
        } catch (IllegalAccessException ex) {
            return null;
        }
    }

    private static Candidate selectCleanFallback(Video video) {
        Candidate[] candidates = {
                new Candidate("h264PlayAddr", playAddress(video, H264_PLAY_ADDR_FIELDS)),
                new Candidate("playAddr", playAddress(video, PLAY_ADDR_FIELDS)),
        };

        for (Candidate candidate : candidates) {
            if (candidate.usable) {
                return candidate;
            }
        }

        return null;
    }

    private static boolean hasUsableUrl(UrlModel model) {
        List<String> urls = getUrlListSafe(model);
        if (urls == null || urls.isEmpty()) {
            return false;
        }

        for (String url : urls) {
            if (url != null && !url.trim().isEmpty() && !"null".equalsIgnoreCase(url.trim())) {
                return true;
            }
        }

        return false;
    }

    private static String describeUrlModel(UrlModel model) {
        if (model == null) {
            return "null";
        }

        List<String> urls = getUrlListSafe(model);
        int urlCount = urls == null ? -1 : urls.size();
        return "{class=" + model.getClass().getName()
                + ",uri=" + getUriSafe(model)
                + ",urlKey=" + getUrlKeySafe(model)
                + ",size=" + getSizeSafe(model)
                + ",urlCount=" + urlCount
                + ",firstUrl=" + redactUrl(firstUrl(urls)) + "}";
    }

    private static List<String> getUrlListSafe(UrlModel model) {
        try {
            return model.getUrlList();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String getUriSafe(UrlModel model) {
        try {
            return model.getUri();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String getUrlKeySafe(UrlModel model) {
        try {
            return model.getUrlKey();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long getSizeSafe(UrlModel model) {
        try {
            return model.getSize();
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static String firstUrl(List<String> urls) {
        if (urls == null || urls.isEmpty()) {
            return null;
        }

        return urls.get(0);
    }

    private static String redactUrl(String url) {
        if (url == null) {
            return null;
        }

        int queryIndex = url.indexOf('?');
        String withoutQuery = queryIndex >= 0 ? url.substring(0, queryIndex) : url;
        return withoutQuery.length() <= 96 ? withoutQuery : withoutQuery.substring(0, 96) + "...";
    }

    private static final class Candidate {
        final String name;
        final UrlModel model;
        final boolean usable;

        Candidate(String name, UrlModel model) {
            this.name = name;
            this.model = model;
            this.usable = hasUsableUrl(model);
        }
    }
}
