/*
 * Forked from:
 * https://github.com/ReVanced/revanced-patches/blob/377d4e15016296b45d809697f7f69bce74badd3a/extensions/tiktok/src/main/java/app/revanced/extension/tiktok/settings/preference/categories/DownloadsPreferenceCategory.java
 * Mirror, since GitHub blocks the original: https://gitlab.com/ReVanced/revanced-patches/-/blob/main/extensions/tiktok/src/main/java/app/revanced/extension/tiktok/settings/preference/categories/DownloadsPreferenceCategory.java
 */

package app.morphe.extension.tiktok.settings.preference.categories;

import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceScreen;
import android.text.format.Formatter;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.offline.CustomOfflineVideosLimitPatch;
import app.morphe.extension.tiktok.offline.OfflineWatchedDelete;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.DownloadPathPreference;
import app.morphe.extension.tiktok.settings.preference.ChoicePreference;
import app.morphe.extension.tiktok.settings.preference.ForgetSavedVideosPreference;
import app.morphe.extension.tiktok.settings.preference.InputTextPreference;
import app.morphe.extension.tiktok.settings.preference.LikesExportPreference;
import app.morphe.extension.tiktok.settings.preference.NumberInputPreference;
import app.morphe.extension.tiktok.settings.preference.SaveSavedStickersPreference;
import app.morphe.extension.tiktok.settings.preference.SavesNowPreference;
import app.morphe.extension.tiktok.settings.preference.SectionHeadingPreference;
import app.morphe.extension.tiktok.settings.preference.TikTokPreferenceFragment;
import app.morphe.extension.tiktok.settings.preference.TogglePreference;
import app.morphe.extension.tiktok.download.DownloadDestination;
import app.morphe.extension.tiktok.download.DownloadNamePreview;
import app.morphe.extension.tiktok.download.ExternalDownloader;
import app.morphe.extension.tiktok.download.GridPicker;
import app.morphe.extension.tiktok.download.SaveQueue;
import app.morphe.extension.tiktok.download.SavedVideoArchive;
import app.morphe.extension.tiktok.download.SoundFormat;

/**
 * The saves under way and how many run at once, where files go and what goes in them, then
 * video, photos and stickers, the long presses, the
 * story share sheet, subtitles, the hand-off to another app, and the offline limit. Each block
 * belongs to its own patch and any of them can be in the bundle alone, so every block is a plain
 * if and never a return: a return for one of them took every later block with it once.
 */
@SuppressWarnings("deprecation")
public class DownloadsPreferenceCategory extends ConditionalPreferenceCategory {
    public DownloadsPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen);
        setTitle("Downloads");
    }

    /** Whether this page has anything on it. The row into it asks the same question. */
    public static boolean isAvailable() {
        return SettingsStatus.downloadEnabled || SettingsStatus.advancedDownloadsEnabled
                || SettingsStatus.customOfflineVideosEnabled
                || SettingsStatus.subtitleToolsEnabled
                || SettingsStatus.liteDownloadsEnabled;
    }

    @Override
    public boolean getSettingsStatus() {
        return isAvailable();
    }

    @Override
    public void addPreferences(Context context) {
        // TikTok Lite (#588) saves with its own downloader, which keeps its own folders and names,
        // so the watermark is the one choice of this page that reaches it. The setting is read as
        // Lite loads each video's permissions. TikTok's rows below carry the same switch.
        if (SettingsStatus.liteDownloadsEnabled && !SettingsStatus.downloadEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Remove watermark",
                    "Videos you save in TikTok Lite come without the watermark. A change applies to "
                            + "videos Lite loads after it.",
                    Settings.REMOVE_DOWNLOAD_WATERMARK
            ));
        }
        // The downloader is what reads the destinations and names. With only the offline
        // videos limit selected they were rows on a reachable page that changed nothing.
        if (SettingsStatus.downloadEnabled || SettingsStatus.advancedDownloadsEnabled) {
            // What is saving now and how many saves run at once, above the rest (#27).
            addPreference(new SavesNowPreference(context));
            ChoicePreference atOnce = new ChoicePreference(context, "Saves at once", Settings.DOWNLOAD_SAVES_AT_ONCE,
                    new String[]{"One at a time", "Two at once", "Three at once"}, new String[]{"1", "2", "3"})
                    .withNote("How many saves run at the same time. The others wait in line and "
                            + "start as each one ends.");
            // Applied as it's picked, so a save already waiting starts if the new number has room.
            // Posted, since the choice is saved only after this returns, and the pool reads the
            // saved one: a save submitted meanwhile would otherwise put the old number back.
            atOnce.setOnPreferenceChangeListener((preference, value) -> {
                Utils.runOnMainThread(SaveQueue::applyLimit);
                return true;
            });
            addPreference(atOnce);
            TogglePreference wifiOnly = new TogglePreference(context, "Save only on Wi-Fi",
                    "Saves wait for Wi-Fi or another network that isn't metered, for up to 30 minutes, "
                            + "and stop if you leave it. Saving a frame still works anywhere.",
                    Settings.DOWNLOAD_UNMETERED_ONLY);
            // Posted for the same reason: a save waiting for Wi-Fi goes once the switch is off.
            wifiOnly.setOnPreferenceChangeListener((preference, value) -> {
                Utils.runOnMainThread(SaveQueue::networkSettingChanged);
                return true;
            });
            addPreference(wifiOnly);
            addPreference(new SectionHeadingPreference(context, "Files"));
            addPreference(new DownloadPathPreference(
                    context,
                    "Video destination",
                    Settings.DOWNLOAD_VIDEO_PATH,
                    DownloadDestination.Kind.VIDEO
            ));
            addPreference(new DownloadPathPreference(
                    context,
                    "Photo destination",
                    Settings.DOWNLOAD_PHOTO_PATH,
                    DownloadDestination.Kind.PHOTO
            ));
            if (SettingsStatus.downloadEnabled) {
                addPreference(new DownloadPathPreference(
                        context,
                        "Sticker destination",
                        Settings.DOWNLOAD_STICKER_PATH,
                        DownloadDestination.Kind.STICKER
                ));
            }
            addPreference(new InputTextPreference(
                    context,
                    "Video filename",
                    "Use {creator}, {date} and {video_id} to build the name. Start with "
                            + "{creator}/ to put each creator in a folder. The file ending is "
                            + "added for you.",
                    Settings.DOWNLOAD_VIDEO_FILENAME_TEMPLATE
            ).withNameKeyboard().withPreview(DownloadNamePreview::video));
            addPreference(new InputTextPreference(
                    context,
                    "Photo filename",
                    "Use {creator}, {date}, {video_id} and {index} to build the name. {index} "
                            + "numbers the photos of a slideshow saved with Download original "
                            + "photos. TikTok's own save button numbers files by folder "
                            + "instead. The file ending is added for you.",
                    Settings.DOWNLOAD_PHOTO_FILENAME_TEMPLATE
            ).withNameKeyboard().withPreview(DownloadNamePreview::photo));
            if (SettingsStatus.downloadEnabled) {
                addPreference(new InputTextPreference(
                        context,
                        "Comment media filename",
                        "Use {date} and {media_id} to build the name. Works for image and video "
                                + "stickers.",
                        Settings.DOWNLOAD_COMMENT_MEDIA_FILENAME_TEMPLATE
                ).withNameKeyboard().withPreview(DownloadNamePreview::commentMedia));
                addPreference(new TogglePreference(
                        context,
                        "Remove watermark",
                        "Applies to both video and photo downloads.",
                        Settings.REMOVE_DOWNLOAD_WATERMARK
                ));
            }
            if (SettingsStatus.postDownloadShareSheetEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Skip the Share to sheet after a save",
                        "TikTok opens a Share to sheet a few seconds after it saves a video. This stops "
                                + "it. The share button and the saved notice stay as they are.",
                        Settings.SKIP_POST_DOWNLOAD_SHARE_SHEET
                ));
            }
        }
        if (SettingsStatus.advancedDownloadsEnabled) {
            addPreference(new SectionHeadingPreference(context, "Video"));
            addPreference(saveButtonPointer(context));
            addPreference(new ChoicePreference(context, "Video download quality", Settings.DOWNLOAD_VIDEO_QUALITY,
                    new String[]{"Automatic", "Highest", "Balanced", "Lowest", "1080p", "720p", "540p", "480p", "360p"},
                    new String[]{"auto", "highest", "medium", "lowest", "1080", "720", "540", "480", "360"}));
            addPreference(new ChoicePreference(context, "Video download codec", Settings.DOWNLOAD_VIDEO_CODEC,
                    new String[]{"Automatic", "HEVC first", "H.264 only"},
                    new String[]{"auto", "hevc", "h264"})
                    .withNote("At the same quality, Automatic saves H.264, which nearly every player opens. "
                            + "HEVC is often sharper, but some older players and TVs can't play it."));
            addPreference(new TogglePreference(context, "Ask for the quality on each save",
                    "Download lists the qualities this video comes in, with the size TikTok gives for each, and saves the one you pick. The quality above stays as it is for the next save.",
                    Settings.DOWNLOAD_ASK_QUALITY));
            addPreference(new TogglePreference(context, "Fall back to the watermarked copy",
                    "When the video without the watermark can't be fetched, save TikTok's own watermarked copy instead and say so. It's the size TikTok's own save uses, so it may be smaller than the quality you picked.",
                    Settings.DOWNLOAD_WATERMARK_FALLBACK));
            addPreference(new TogglePreference(context, "Save videos without sound",
                    "Leave the sound out of the saved video. Save the sound as well still writes "
                            + "the sound file beside it if you want both.", Settings.DOWNLOAD_WITHOUT_SOUND));
            addPreference(new TogglePreference(context, "Save the sound as well",
                    "Write the video's sound beside it, in the format picked under Sound format. Android 10 and later file audio separately, so it lands in Music under the same folder name as your videos.", Settings.DOWNLOAD_AUDIO_TRACK));
            addPreference(new ChoicePreference(context, "Sound format", Settings.DOWNLOAD_SOUND_FORMAT,
                    new String[]{"As TikTok sent it (M4A or MP3)", "Opus (.ogg), a smaller file", "MP3 (.mp3), plays anywhere"},
                    new String[]{SoundFormat.ORIGINAL, SoundFormat.OPUS, SoundFormat.MP3})
                    .withNote(SoundFormat.opusPossible()
                            ? "Applies to Save the sound as well and to Save the original sound on a long press. Opus makes a smaller file. Opus and MP3 are encoded again from TikTok's copy, unless it's an MP3 already."
                            : "Opus needs Android 10 or later, so it saves sounds as TikTok sent them. MP3 works on any phone."));
            addPreference(new TogglePreference(context, "Save the cover as well",
                    "Save the video's cover picture at the largest size TikTok has, each time you tap Download. It goes to your photo folder, named after the video.",
                    Settings.DOWNLOAD_COVER));
            addPreference(new TogglePreference(context, "Save cover button in the share sheet",
                    "Adds Save cover next to Download when you share a video, so you save the cover only when you want it. While this is on, Download saves just the video, even with Save the cover as well on.",
                    Settings.SAVE_COVER_BUTTON));
            addPreference(new TogglePreference(context, "Save sound button in the share sheet",
                    "Adds Save sound next to Download when you share a video, so you can save just its sound. It uses the format picked under Sound format, and on Android 10 and later it lands in Music under the same folder name as your videos.",
                    Settings.SAVE_SOUND_BUTTON));
            addPreference(new TogglePreference(context, "Save episodes button in the share sheet",
                    "Adds Save episodes when you share an episode of a mini drama. It lists the drama's episodes so you can pick several and save them in one go. An episode you haven't unlocked saves only its preview.",
                    Settings.SAVE_EPISODES_BUTTON));
            addPreference(new TogglePreference(context, "Show download progress",
                    "Show a progress bar while a video saves.", Settings.DOWNLOAD_PROGRESS));
            addPreference(new TogglePreference(context, "Share the video after a save",
                    "Opens Android's share sheet with the file as soon as a video is saved, video stories included, "
                            + "so you can send it straight to WhatsApp, Telegram or any other app. "
                            + "Picked videos saved together get the usual notice.",
                    Settings.SHARE_AFTER_SAVE));
            addPreference(new TogglePreference(context, "Pick videos to save from profile grids",
                    L10n.f(context, "Puts a circle on each video in a profile, Liked or Favorites "
                            + "grid. Pick up to %1$s, then tap Save to save them one after another, "
                            + "with a count and Cancel.", String.valueOf(GridPicker.MAX_PICKED)),
                    Settings.PICK_GRID_VIDEOS));
            addPreference(new TogglePreference(context, "Delete your picked posts",
                    "Adds a trash button to the picking bar while every picked post is your own. It counts "
                            + "down from 5 so you can stop it, then deletes them from your account "
                            + "one at a time. A deleted post can't be brought back.",
                    Settings.DELETE_PICKED_POSTS));
            // The button sits in the share sheet's row of copy buttons, which Copy bio and IDs adds.
            if (SettingsStatus.copyIdsEnabled) {
                addPreference(new TogglePreference(context, "Save whole profile in the share sheet",
                        "Adds Save whole profile when you share someone's profile. It scrolls their grid at a "
                                + "person's pace to load posts, then saves the profile picture, the cover, a "
                                + "details file and the posts in one folder named for the account, in Download. "
                                + "Anything that opens over the profile, like a CAPTCHA, stops it.",
                        Settings.SAVE_WHOLE_PROFILE));
                addPreference(new NumberInputPreference(context, "Posts in a whole profile save",
                        L10n.f(context, "How many posts to save, counted from the top of the profile grid, up to "
                                        + "%1$s. With 0 it saves only the picture, the cover and the details file.",
                                String.valueOf(Settings.WHOLE_PROFILE_POSTS.maximum())),
                        Settings.WHOLE_PROFILE_POSTS, "%1$s post", "%1$s posts"));
                addPreference(new ChoicePreference(context, "Whole profile video quality", Settings.WHOLE_PROFILE_QUALITY,
                        new String[]{"Same as Video download quality", "Automatic", "Highest", "Lowest", "1080p",
                                "720p", "540p", "480p", "360p"},
                        new String[]{"same", "auto", "highest", "lowest", "1080", "720", "540", "480", "360"}));
            }
            addPreference(new TogglePreference(context, "Export button on Followers and Following",
                    "Adds an Export button to anyone's Followers and Following lists. It scrolls the list at a "
                            + "person's pace to load more accounts, then saves each one's username, name, user ID "
                            + "and follow status in Download/Metra. A private list stays private, and anything "
                            + "that opens over the list, like a CAPTCHA, stops it.",
                    Settings.FOLLOW_LIST_EXPORT_BUTTON));
            addPreference(new NumberInputPreference(context, "Accounts in a list export",
                    L10n.f(context, "How many accounts to save, counted from the top of the list, up to %1$s. "
                                    + "With 0 it saves only the accounts already loaded.",
                            String.valueOf(Settings.FOLLOW_LIST_EXPORT_COUNT.maximum())),
                    Settings.FOLLOW_LIST_EXPORT_COUNT, "%1$s account", "%1$s accounts"));
            addPreference(new ChoicePreference(context, "List export file type", Settings.FOLLOW_LIST_EXPORT_FORMAT,
                    new String[]{"CSV", "JSON"}, new String[]{"csv", "json"}));
            addPreference(new LikesExportPreference(context));
            addPreference(new TogglePreference(context, "Save details beside the video",
                    "Saves the caption, creator, link and post date in a text file next to the "
                            + "video, or one file for a photo post's original photos. On Android 10 "
                            + "and later, they go in Download or Documents under the same folder "
                            + "name. Applies to saves made by Metra.",
                    Settings.DOWNLOAD_DETAILS));
            addPreference(new TogglePreference(context, "Save details as JSON",
                    "Saves the details file in JSON format instead of plain text. Useful if "
                            + "another tool will read it.",
                    Settings.DOWNLOAD_DETAILS_JSON));
            addPreference(new TogglePreference(context, "Tag saved videos with their details",
                    "Stores the caption, creator, post date and link inside the video file, "
                            + "where media players can read them. Applies to saves made by "
                            + "Metra.",
                    Settings.DOWNLOAD_TAGS));
            addPreference(new TogglePreference(context, "Write the username and caption on the video",
                    "Saved videos show the @username and the first line of the caption in the "
                            + "bottom left corner. The phone encodes the whole video again to do "
                            + "it, so saving takes longer. Applies to saves made by Metra.",
                    Settings.DOWNLOAD_BURN_CAPTION));
            addPreference(new TogglePreference(context, "Check for already-saved videos",
                    L10n.f(context, "Remembers up to %1$s videos and sounds you saved here. If the file is "
                            + "still there, you get Open or Save again instead of a second "
                            + "copy.",
                            java.text.NumberFormat.getIntegerInstance().format(SavedVideoArchive.LIMIT)),
                    Settings.CHECK_SAVED_VIDEOS));
            addPreference(new TogglePreference(context, "Mark saved videos",
                    "Puts a ✓ by videos and photo posts you saved with Metra, on profile "
                            + "grids and next to the time in the feed. Works only while Check "
                            + "for already-saved videos is on.",
                    Settings.MARK_SAVED_VIDEOS));
            addPreference(new ForgetSavedVideosPreference(context));
        }
        if (SettingsStatus.advancedDownloadsEnabled || SettingsStatus.downloadEnabled) {
            addPreference(new SectionHeadingPreference(context, "Photos and stickers"));
            addPreference(new TogglePreference(context, "Keep photos as TikTok sent them",
                    "Saved photos, covers, story photos and stickers that don't move are the exact "
                            + "files TikTok sent, not a new JPEG or PNG. Some galleries and computers "
                            + "can't open HEIF or WebP.", Settings.KEEP_PHOTOS_AS_SENT));
        }
        if (SettingsStatus.advancedDownloadsEnabled) {
            addPreference(new TogglePreference(context, "Download original photos",
                    "Save every photo in the post at full size, not as the screen shows it. Each "
                            + "one is a JPEG unless Keep photos as TikTok sent them is on.",
                    Settings.DOWNLOAD_ORIGINAL_PHOTOS));
            addPreference(new TogglePreference(context, "Save photo posts as a video",
                    "On a one-photo post, Download video makes an MP4 with the post's sound and "
                            + "no TikTok logo or end card. On a post with several photos, "
                            + "Download asks if you want the originals or one video. A photo story "
                            + "saves as a video too.", Settings.DOWNLOAD_PHOTOS_AS_VIDEO));
            addPreference(new NumberInputPreference(context, "Seconds per photo",
                    "How long each photo stays on screen in a video made from a photo post. A "
                            + "post with just one photo runs as long as its sound. A story's video "
                            + "runs as long as the story does.",
                    Settings.PHOTO_VIDEO_SECONDS, "%1$s second", "%1$s seconds"));
        }
        if (SettingsStatus.downloadEnabled) {
            addPreference(new ChoicePreference(context, "Animated sticker format", Settings.DOWNLOAD_STICKER_FORMAT,
                    new String[]{"Video (MP4)", "GIF", "WebP, exactly as TikTok sent it"},
                    new String[]{"mp4", "gif", "webp"}));
            addPreference(new TogglePreference(context, "Save box for chat stickers",
                    "Tapping a sticker someone sent you in a chat opens a box with Save media. "
                            + "Holding one of TikTok's own stickers in a chat puts Save media in its menu too. Turn "
                            + "this off to skip both.", Settings.DM_STICKER_SAVE_BOX));
            if (SettingsStatus.savedStickerSavesEnabled) {
                addPreference(new SaveSavedStickersPreference(context));
                addPreference(new TogglePreference(context, "Save stickers as you save them",
                        "A sticker you add to Saved stickers is saved to the sticker folder too, "
                                + "like Save media does.", Settings.SAVE_NEW_SAVED_STICKERS));
            }
        }
        if (SettingsStatus.advancedDownloadsEnabled) {
            addPreference(new SectionHeadingPreference(context, "Long press"));
            addPreference(new TogglePreference(context, "Save a profile picture on a long press",
                    "Press and hold a profile picture to save the full size original to your photo destination.",
                    Settings.SAVE_PROFILE_PICTURE));
            addPreference(new TogglePreference(context, "Show the picture before saving",
                    "With the long press save on, holding a profile picture opens it full screen at full size, "
                            + "with a Save button under it.",
                    Settings.PROFILE_PICTURE_VIEWER));
            addPreference(new TogglePreference(context, "Save a story on a long press",
                    "Press and hold a story to save it. Stories have no save button of their own, "
                            + "and holding one is how TikTok pauses it, so this takes that gesture over.",
                    Settings.SAVE_STORY));
            addPreference(new SectionHeadingPreference(context, "Stories"));
            addPreference(new TogglePreference(context, "Save a story from its share sheet",
                    "Puts a save button in the sheet a story's Share button opens. It saves the story "
                            + "you're watching, and holding a story still pauses it.",
                    Settings.SAVE_STORY_FROM_SHARE));
            addPreference(new TogglePreference(context, "Pick which stories to save",
                    "When someone has more than one story, saving asks which ones to keep. The story "
                            + "you're watching is already checked.", Settings.SAVE_STORY_PICK));
        }
        if (SettingsStatus.subtitleToolsEnabled) {
            addPreference(new SectionHeadingPreference(context, "Subtitles"));
            addPreference(new TogglePreference(context, "Save subtitles beside videos",
                    "Saves subtitle (SRT) files with the video. They go to Movies on Android 11 "
                            + "and newer, Download on Android 10, and your video folder on "
                            + "older versions. On Android 11 and newer with Save details on, "
                            + "the video moves to Download or Documents and the subtitles stay "
                            + "in Movies.", Settings.DOWNLOAD_SUBTITLES));
            addPreference(new ChoicePreference(context, "Subtitle language", Settings.SUBTITLE_LANGUAGE,
                    new String[]{"Original language", "Device language, then original", "All available languages"},
                    new String[]{"original", "device", "all"}));
        }
        if (SettingsStatus.advancedDownloadsEnabled) {
            addPreference(new SectionHeadingPreference(context, "Hand-off"));
            addPreference(new InputTextPreference(
                    context,
                    "Send links to another app",
                    "Type the other app's ID, like com.dv.adm. The save button sends the "
                            + "video's link there instead of saving. Leave empty to save here.",
                    Settings.EXTERNAL_DOWNLOADER_PACKAGE)
                    .withCheck(value -> ExternalDownloader.packageNameProblem(value.trim()))
                    .withNameKeyboard());
            ChoicePreference ytdlnisType = new ChoicePreference(context, "YTDLnis download type",
                    Settings.YTDLNIS_DOWNLOAD_TYPE, new String[]{"Video", "Audio"},
                    new String[]{"video", "audio"});
            ytdlnisType.setSummary("Works only with YTDLnis (com.deniscerri.ytdl). Picks audio "
                    + "or video when the save button sends it a link.");
            addPreference(ytdlnisType);
            addPreference(new TogglePreference(context, "YTDLnis background mode",
                    "Works only with YTDLnis (com.deniscerri.ytdl). Starts the download in the "
                            + "background without showing its download card.", Settings.YTDLNIS_BACKGROUND));
        }
        if (SettingsStatus.customOfflineVideosEnabled) {
            addPreference(new SectionHeadingPreference(context, "Offline videos"));
            addPreference(new TogglePreference(
                    context,
                    "Use your own offline videos limit",
                    "Let the Offline videos menu use your own limit instead of TikTok's fixed one. Restart TikTok to apply this.",
                    Settings.CUSTOM_OFFLINE_VIDEOS
            ));
            addPreference(new NumberInputPreference(
                    context,
                    "Offline videos limit",
                    L10n.f(context, "Choose %1$d to %2$d videos. Values outside this range use the nearest valid limit. Restart TikTok to apply this.",
                            CustomOfflineVideosLimitPatch.MIN_LIMIT, CustomOfflineVideosLimitPatch.MAX_LIMIT),
                    Settings.CUSTOM_OFFLINE_VIDEO_LIMIT
            ) {
                @Override protected String extraSummaryLine() {
                    return L10n.f(getContext(), "About %1$s of storage at this limit", Formatter.formatShortFileSize(
                            getContext(), CustomOfflineVideosLimitPatch.storageBytes(Settings.CUSTOM_OFFLINE_VIDEO_LIMIT.get())));
                }
            });
            if (SettingsStatus.keepOfflineVideosEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Keep offline videos until you delete them",
                        "TikTok removes videos saved for offline viewing after a set time, "
                                + "sometimes only two days, watched or not. With this on they "
                                + "stay until you delete them in TikTok's Offline videos "
                                + "settings. TikTok can still clear watched ones when your "
                                + "phone is low on space.",
                        Settings.KEEP_OFFLINE_VIDEOS
                ));
            }
            if (SettingsStatus.offlineWatchedDeleteEnabled) {
                TogglePreference deleteWatched = new TogglePreference(
                        context,
                        "Delete watched offline videos",
                        "Each time TikTok starts, deletes the offline videos you've already "
                                + "watched, so the next download fills their places with new ones. "
                                + "A video counts as watched once it's been on screen.",
                        Settings.DELETE_WATCHED_OFFLINE_VIDEOS
                );
                addPreference(deleteWatched);
                // The count is a query on TikTok's database, which refuses the main thread.
                Utils.runOnBackgroundThread(() -> {
                    Integer left = OfflineWatchedDelete.unwatchedCountOrNull();
                    if (left == null) return;
                    Utils.runOnMainThread(() -> deleteWatched.showExtraLine(L10n.quantity(context, left,
                            "1 unwatched offline video left", "%1$d unwatched offline videos left")));
                });
            }
            if (SettingsStatus.offlineBestQualityEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Best quality for Offline videos",
                        "Saves offline videos in the sharpest quality TikTok has instead of the "
                                + "lighter one it usually picks. Each video takes more storage. "
                                + "Videos you already saved stay as they are.",
                        Settings.OFFLINE_BEST_QUALITY
                ));
            }
        }
    }

    /**
     * The save button's switch is on Feed screen with every other button drawn on the video, and
     * Downloads is where people look for it (#299). This row takes them there. It has no key, so
     * the settings search lists the real row only.
     */
    static Preference saveButtonPointer(Context context) {
        Preference pointer = new Preference(context);
        pointer.setTitle(L10n.t(context, "Show the save button on videos"));
        pointer.setSummary(L10n.f(context, "It's in %1$s, under %2$s. Tap to go there.",
                L10n.t(context, "Feed screen"), L10n.t(context, "Buttons on videos")));
        pointer.setOnPreferenceClickListener(row -> {
            TikTokPreferenceFragment.openFeedScreenRow(Settings.DOWNLOAD_BUTTON.key);
            return true;
        });
        return pointer;
    }
}
