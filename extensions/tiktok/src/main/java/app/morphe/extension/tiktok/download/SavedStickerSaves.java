/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.download;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.comment.StickerCreator;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import java.io.File;
import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The stickers on the Saved page of TikTok's sticker panel, saved to the sticker folder (#597).
 * Save all saved stickers reads the whole list from TikTok's own favorites call and saves each one
 * the way Save media saves a single sticker, as one run with a progress row and a toast at the
 * end. With Save stickers as you save them on, a sticker added to Saved is saved as it's added:
 * found on Saved by the id the add started with, or handed over by the repository's add.
 *
 * <p>Every sticker saved here is remembered by its id with where it landed, so a second run skips
 * the ones still there and saves again any whose file was deleted. The bridges at the bottom are
 * stubs the Downloads patch fills in from TikTok's sticker API; an unpatched build reads nothing.
 */
@SuppressWarnings("unused")
public final class SavedStickerSaves {
    /** Which stickers were saved here, by key, with where each one landed. */
    public static final String PREFS_NAME = "hushfeed_saved_stickers";
    /** The queue label: a sticker save, so a run left unfinished is named as one. */
    static final String LABEL = "sticker";
    /** Stickers asked for per read. The panel's own first read asks for up to 500. */
    static final long PAGE = 200;
    /** Reads before a list that keeps saying it has more is taken as all there is. */
    static final int MAX_PAGES = 50;
    /**
     * The waits before each look on Saved for a sticker whose add just started, 20 seconds in all:
     * the add goes to the server first and the sticker shows up on Saved once it went through.
     */
    static final long[] LOOKUP_DELAYS_MS = {2_000, 3_000, 5_000, 10_000};
    static volatile long[] lookupDelaysForTests;

    /** The hook status row the two add hooks report under. */
    public static final String HOOK_FAMILY = "saved sticker saves";

    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    /** Added stickers queued or saving now, by key, so one add is one save. */
    private static final Set<String> PENDING = Collections.newSetFromMap(new ConcurrentHashMap<>());

    /** One read of the saved stickers from {@code cursor}: TikTok's answer, or null. */
    interface Reader {
        Object read(long cursor, long count) throws InterruptedException;
    }

    /** Saves one sticker. The tests put a fake in its place. */
    interface Saver {
        StickerGallerySaver.SaveResult save(Context app, StickerGallerySaver.StickerAsset asset);
    }

    static volatile Reader readerForTests;
    static volatile Saver saverForTests;

    /** One saved sticker: the key it's remembered by, and what to download. */
    static final class Item {
        final String key;
        final StickerGallerySaver.StickerAsset asset;

        Item(String key, StickerGallerySaver.StickerAsset asset) {
            this.key = key;
            this.asset = asset;
        }
    }

    private SavedStickerSaves() {
    }

    /** Whether the patch put the read in, so the rows can do what they say. */
    public static boolean available() {
        return SettingsStatus.savedStickerSavesEnabled;
    }

    /** The Downloads row: reads every saved sticker, then saves the ones not saved here yet. */
    public static void saveAll(Context context) {
        if (context == null) return;
        if (!RUNNING.compareAndSet(false, true)) {
            Utils.showToastShort(L10n.t("Already saving your stickers"));
            return;
        }
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        Utils.showToastShort(L10n.t("Reading your saved stickers"));
        boolean accepted = Utils.runOnBackgroundThread(() -> {
            boolean queued = false;
            try {
                List<Object> stickers = readAll(reader());
                if (stickers == null) {
                    Utils.showToastLong(L10n.t("Couldn't read your saved stickers. Try again."));
                } else if (stickers.isEmpty()) {
                    Utils.showToastShort(L10n.t("You have no saved stickers"));
                } else {
                    queued = start(app, items(stickers));
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException failure) {
                Logger.printException(() -> "Could not read the saved stickers", failure);
                Utils.showToastLong(L10n.t("Couldn't read your saved stickers. Try again."));
            } finally {
                if (!queued) RUNNING.set(false);
            }
        });
        if (!accepted) {
            RUNNING.set(false);
            Utils.showToastLong(L10n.t("Couldn't read your saved stickers. Try again."));
        }
    }

    /**
     * Every saved sticker, page by page, or null when the first read got no answer. A later read
     * that fails ends the list where it got to, and so does a cursor that stops moving.
     */
    static List<Object> readAll(Reader reader) throws InterruptedException {
        List<Object> all = new ArrayList<>();
        boolean answered = readPages(reader, MAX_PAGES, stickers -> {
            for (Object sticker : stickers) if (sticker != null) all.add(sticker);
            return true;
        });
        return answered ? all : null;
    }

    /** What a read of the saved stickers does with each page. */
    private interface Pages {
        /** Takes one page's stickers; false when nothing more needs reading. */
        boolean take(List<?> stickers);
    }

    /**
     * Reads the saved stickers page by page as {@link #readAll} does, up to {@code maxPages}.
     * False when the first read got no answer.
     */
    private static boolean readPages(Reader reader, int maxPages, Pages pages) throws InterruptedException {
        long cursor = 0;
        for (int page = 0; page < maxPages; page++) {
            Object answer = reader.read(cursor, PAGE);
            if (answer == null) {
                if (page == 0) return false;
                int read = page;
                Logger.printInfo(() -> "Saved stickers: read " + read + " pages, then got no answer");
                break;
            }
            Object stickers = Reflect.property(answer, "getStickers", "stickers");
            if (stickers instanceof List && !pages.take((List<?>) stickers)) break;
            if (!Boolean.TRUE.equals(Reflect.property(answer, "getHasMore", "hasMore"))) break;
            Object next = Reflect.property(answer, "getCursor", "cursor");
            if (!(next instanceof Long) || (Long) next == cursor) break;
            cursor = (Long) next;
        }
        return true;
    }

    /** The stickers a run saves, in TikTok's order, each once, leaving out any with no address. */
    static List<Item> items(List<Object> stickers) {
        Map<String, Item> items = new LinkedHashMap<>();
        for (Object sticker : stickers) {
            Item item = item(sticker);
            if (item != null && !items.containsKey(item.key)) items.put(item.key, item);
        }
        return new ArrayList<>(items.values());
    }

    static Item item(Object sticker) {
        StickerGallerySaver.StickerAsset asset = StickerGallerySaver.findSourceStickerAsset(sticker);
        if (asset == null || asset.urls.isEmpty()) return null;
        return new Item(keyOf(sticker, asset), asset);
    }

    /** The sticker's id, else its GIPHY or Tenor id, else its address. */
    static String keyOf(Object sticker, StickerGallerySaver.StickerAsset asset) {
        Object base = Reflect.readField(sticker, "stickerBase");
        Object id = base == null ? null : Reflect.readField(base, "id");
        if (id != null && !"0".equals(id.toString())) return "id " + id;
        Object third = base == null ? null : Reflect.readField(base, "thirdPartyStickerId");
        if (third != null && !third.toString().isEmpty()) return "third " + third;
        return "url " + asset.url;
    }

    /** Queues the run. False when it couldn't start, and the reader has been told. */
    static boolean start(Context app, List<Item> items) {
        if (items.isEmpty()) {
            Utils.showToastLong(L10n.t("No sticker could be saved. Try again."));
            return false;
        }
        Saver saver = saver();
        SaveProgress progress = SaveProgress.queuedFiles(items.size());
        MediaJobScheduler.Job job = progress.submit(LABEL, null, items.size(),
                () -> run(app, items, saver, progress), () -> RUNNING.set(false));
        if (job == null) {
            Utils.showToastLong(L10n.t("No sticker could be saved. Try again."));
            return false;
        }
        return true;
    }

    /**
     * The run itself, on a media worker. A sticker saved here before whose file is still there is
     * counted and left alone. One that fails is skipped and the rest still save. Answers what the
     * toast said.
     */
    static String run(Context app, List<Item> items, Saver saver, SaveProgress progress) {
        SharedPreferences record = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        int[] already = {0};
        String message;
        try {
            SaveProgress.Outcome outcome = progress.run(index -> {
                Item item = items.get(index);
                if (stillThere(app, record.getString(item.key, null))) {
                    already[0]++;
                    SaveRecords.countedWithoutFile();
                    return;
                }
                StickerGallerySaver.SaveResult result = saver.save(app, item.asset);
                if (result == null || !result.success) {
                    throw new IOException(result == null ? "No answer" : result.message);
                }
                record.edit().putString(item.key, result.location).apply();
            });
            message = message(app, outcome, already[0]);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "The saved stickers run failed", failure);
            message = L10n.t("No sticker could be saved. Try again.");
        }
        SaveNotice.saved(message, null);
        return message;
    }

    /**
     * How many this run saved, and on a line of its own how many were saved here before. A run
     * cut short says what's in the folder and why the rest aren't.
     */
    static String message(Context context, SaveProgress.Outcome outcome, int already) {
        if (outcome.saved == 0 && outcome.cancelled == 0 && outcome.stop == SaveProgress.Stop.NONE) {
            return L10n.t("No sticker could be saved. Try again.");
        }
        String before = already <= 0 ? null : L10n.quantity(context, already, "One was already saved",
                "%1$s were already saved", String.valueOf(already));
        if (!outcome.complete()) {
            String said = SaveProgress.message(outcome, "");
            return before == null ? said : said + "\n" + before;
        }
        int fresh = outcome.saved - Math.max(0, already);
        if (fresh <= 0) return before;
        String saved = L10n.quantity(context, fresh, "Saved one sticker", "Saved %1$s stickers",
                String.valueOf(fresh));
        return before == null ? saved : saved + "\n" + before;
    }

    /** Whether a file saved here is still where it landed. */
    static boolean stillThere(Context context, String location) {
        if (location == null || location.isEmpty()) return false;
        if (!location.startsWith("content:")) return new File(location).isFile();
        try (Cursor cursor = context.getContentResolver().query(Uri.parse(location),
                new String[]{MediaStore.MediaColumns._ID}, null, null, null)) {
            return cursor != null && cursor.moveToFirst();
        } catch (RuntimeException unreadable) {
            // A file another install of TikTok saved isn't this one's to read, so it saves again.
            return false;
        }
    }

    /** True while Save stickers as you save them is on and the patch put its hook in. */
    static boolean savesAsAdded() {
        return available() && Settings.SAVE_NEW_SAVED_STICKERS.get();
    }

    /**
     * Called as TikTok's sticker repository adds a sticker to the Saved list, with the
     * StickerItem: the end of an add that read its sticker back, or one made with Create or Photo
     * to sticker, which goes straight to the list. With Save stickers as you save them on, the
     * sticker is saved to the sticker folder unless it was saved here already.
     */
    public static void onAdded(Object sticker) {
        try {
            HookStatus.bound(HOOK_FAMILY, "Saved list add");
            if (sticker == null || !savesAsAdded()) return;
            queue(sticker);
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not save the added sticker", failure);
        }
    }

    /**
     * Called as the sticker store's front in TikTok's own code hands a sticker on to the Saved
     * list, with the StickerItem. Once TikTok has loaded its chat module (a dex it ships packed
     * as a native library and loads itself, which the patch can't reach), the module's sticker
     * store and repository do the add, and a comment's Save sticker reaches neither of the hooks
     * above: it sends the add,
     * reads the sticker back and hands it here (#597). With Save stickers as you save them on, the
     * sticker is saved the way {@link #onAdded} saves one, and an add that also reaches the
     * repository's add is still one save.
     */
    public static void onStoreAdded(Object sticker) {
        try {
            HookStatus.bound(HOOK_FAMILY, "sticker store add");
            Logger.printDebug(() -> "Saved stickers: the sticker store added a sticker to Saved");
            if (sticker == null || !savesAsAdded()) return;
            queue(sticker);
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not save the sticker the store added", failure);
        }
    }

    /** The words a request's path has to name for {@link #onApiCall} to log it. */
    private static final String[] STICKER_WORDS = {"sticker", "emoji", "emoticon", "favorite", "favourite"};
    /** Frames logged with each sticker request. */
    static final int REQUEST_FRAMES = 12;
    /** Service methods seen, with the path each one's annotation names ("" for none). */
    private static final Map<Method, String> DECLARED_PATHS = new ConcurrentHashMap<>();
    private static final int MAX_DECLARED_PATHS = 4_096;

    /**
     * Called first thing for each call TikTok makes through a Retrofit service, with the service
     * method and its arguments. With Log diagnostics on, a request whose path names a sticker, an
     * emoji, an emoticon or a favourite is logged with the Java frames that sent it, so a report
     * shows which code sends a Save sticker (#597). The path only: no host, query or fragment, and
     * no segment with a number in it, so no id and nothing the reader typed. With Log diagnostics
     * off it returns before anything else.
     */
    public static void onApiCall(Method method, Object[] arguments) {
        try {
            if (method == null || !Utils.hasContext() || !BaseSettings.DEBUG.get()) return;
            String path = requestPath(method, arguments);
            if (path == null || !namesSticker(path)) return;
            HookStatus.bound(HOOK_FAMILY, "sticker requests");
            String frames = callerFrames(new Throwable().getStackTrace(), REQUEST_FRAMES);
            Logger.printDebug(() -> "Saved stickers: a request to " + path + ", sent from\n" + frames);
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not log a sticker request", failure);
        }
    }

    /** The path a service method sends to: its annotation's, else a full address passed to it. */
    static String requestPath(Method method, Object[] arguments) {
        String declared = DECLARED_PATHS.get(method);
        if (declared == null) {
            declared = declaredPath(method);
            if (DECLARED_PATHS.size() < MAX_DECLARED_PATHS) DECLARED_PATHS.put(method, declared);
        }
        if (!declared.isEmpty()) return pathOnly(declared);
        if (arguments == null) return null;
        for (Object argument : arguments) {
            if (!(argument instanceof String)) continue;
            String address = (String) argument;
            if (address.startsWith("https://") || address.startsWith("http://") || address.startsWith("/")) {
                return pathOnly(address);
            }
        }
        return null;
    }

    /** The first method annotation whose value() is a path, as Retrofit's GET and POST hold one. */
    private static String declaredPath(Method method) {
        for (Annotation annotation : method.getDeclaredAnnotations()) {
            try {
                Method value = annotation.annotationType().getDeclaredMethod("value");
                if (value.getReturnType() != String.class) continue;
                Object path = value.invoke(annotation);
                if (path instanceof String && ((String) path).indexOf('/') >= 0) return (String) path;
            } catch (ReflectiveOperationException | RuntimeException notAPath) {
                // An annotation with no value(), or one that won't give it, names no path.
            }
        }
        return "";
    }

    /**
     * The path alone: no scheme, host, query or fragment, and a segment that holds a digit and is
     * longer than three characters, or starts with @, as "*", so an id or a handle never shows.
     */
    static String pathOnly(String address) {
        String path = address;
        int scheme = path.indexOf("://");
        if (scheme >= 0) {
            int slash = path.indexOf('/', scheme + 3);
            path = slash >= 0 ? path.substring(slash) : "/";
        }
        for (char end : new char[]{'?', '#', ';'}) {
            int cut = path.indexOf(end);
            if (cut >= 0) path = path.substring(0, cut);
        }
        StringBuilder out = new StringBuilder();
        String[] segments = path.split("/", -1);
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) out.append('/');
            String segment = segments[i];
            boolean digit = false;
            for (int c = 0; c < segment.length() && !digit; c++) digit = Character.isDigit(segment.charAt(c));
            out.append(segment.startsWith("@") || (digit && segment.length() > 3) ? "*" : segment);
        }
        return out.length() > 200 ? out.substring(0, 200) : out.toString();
    }

    /** True for a path that names a sticker, an emoji, an emoticon or a favourite. */
    static boolean namesSticker(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        for (String word : STICKER_WORDS) {
            if (lower.contains(word)) return true;
        }
        return false;
    }

    /**
     * Up to {@code count} frames, one per line, past this class's own, the proxy's and the
     * thread's, so the first is TikTok's service handler and the rest the code that called it.
     */
    static String callerFrames(StackTraceElement[] stack, int count) {
        StringBuilder out = new StringBuilder();
        String self = SavedStickerSaves.class.getName();
        int kept = 0;
        for (StackTraceElement frame : stack) {
            if (kept == count) break;
            String owner = frame.getClassName();
            if (owner.equals(self) || owner.startsWith(self + "$") || owner.contains("$Proxy") || owner.equals("java.lang.reflect.Proxy")
                    || owner.equals("java.lang.Thread") || owner.equals("dalvik.system.VMStack")) continue;
            out.append("  at ").append(frame).append('\n');
            kept++;
        }
        return out.toString();
    }

    /**
     * Called first thing as TikTok's add to Saved starts, every way it's made: a comment's Save
     * sticker (the sticker menu and the long-press sheet), a chat sticker's or GIF's favourite, the
     * sticker panel's own add. It has the sticker's id, that id as text (a GIPHY or Tenor id for
     * theirs) and its type, and the server hasn't had the add yet. A comment's add never reaches
     * the repository, so with Save stickers as you save them on the sticker is looked up on Saved
     * once the add has had time to land, and saved from there (#597). With Log diagnostics on, it
     * says it ran before anything else, and why when nothing gets saved.
     */
    public static void onAddStarted(long id, String textId, int type) {
        try {
            String named = named(id, textId);
            Logger.printDebug(() -> "Saved stickers: add to Saved started for sticker " + named + " (type " + type + ")");
            HookStatus.bound(HOOK_FAMILY, "add to Saved started");
            if (!available()) {
                Logger.printDebug(() -> "Saved stickers: sticker " + named + " not saved, the Saved list read isn't patched in");
                return;
            }
            if (!Settings.SAVE_NEW_SAVED_STICKERS.get()) {
                Logger.printDebug(() -> "Saved stickers: sticker " + named
                        + " not saved, Save stickers as you save them is off");
                return;
            }
            if (id == 0 && (textId == null || textId.isEmpty())) {
                Logger.printInfo(() -> "Saved stickers: an add to Saved named no sticker, nothing saved");
                return;
            }
            lookUp(id, textId, named, 0, 0);
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not save the sticker added to Saved", failure);
        }
    }

    /** The sticker's id, else its id as text. */
    private static String named(long id, String textId) {
        return id != 0 || textId == null || textId.isEmpty() ? String.valueOf(id) : textId;
    }

    private static ScheduledExecutorService lookups;

    /** One thread of its own, so the looks wait on neither the shared pool nor the media workers. */
    private static synchronized ScheduledExecutorService lookups() {
        if (lookups == null) {
            lookups = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "hushfeed-saved-sticker-lookup");
                thread.setDaemon(true);
                return thread;
            });
        }
        return lookups;
    }

    private static long[] lookupDelays() {
        long[] fake = lookupDelaysForTests;
        return fake != null ? fake : LOOKUP_DELAYS_MS;
    }

    /** Looks for the added sticker on Saved after the {@code look}th wait. */
    private static void lookUp(long id, String textId, String named, int look, int unanswered) {
        lookups().schedule(() -> look(id, textId, named, look, unanswered),
                lookupDelays()[look], TimeUnit.MILLISECONDS);
    }

    /**
     * One look on Saved for the added sticker. The add puts it at the top, so each look but the
     * last reads the first page, and the last reads every page in case it landed further down. A
     * sticker already queued, saving or in the sticker folder is left alone.
     */
    private static void look(long id, String textId, String named, int look, int unanswered) {
        try {
            Context context = Utils.getContext();
            if (context != null && handled(context, id, textId)) {
                Logger.printInfo(() -> "Saved stickers: sticker " + named + " is saving or saved already");
                return;
            }
            int looks = lookupDelays().length;
            boolean last = look == looks - 1;
            Object[] found = {null};
            boolean answered = readPages(reader(), last ? MAX_PAGES : 1, stickers -> {
                for (Object sticker : stickers) {
                    if (sticker != null && isSticker(sticker, id, textId)) {
                        found[0] = sticker;
                        return false;
                    }
                }
                return true;
            });
            if (found[0] != null) {
                queue(found[0]);
                return;
            }
            int silent = answered ? unanswered : unanswered + 1;
            if (!last) {
                lookUp(id, textId, named, look + 1, silent);
            } else if (silent == looks) {
                Logger.printInfo(() -> "Saved stickers: sticker " + named + " not saved, Saved gave no answer in "
                        + looks + " reads");
            } else {
                Logger.printInfo(() -> "Saved stickers: sticker " + named + " wasn't on Saved after "
                        + looks + " reads, nothing saved");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not find the sticker " + named + " on Saved", failure);
        }
    }

    /** Whether the sticker with this id or id as text is queued, saving, or in the sticker folder. */
    private static boolean handled(Context context, long id, String textId) {
        SharedPreferences record = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        List<String> keys = new ArrayList<>();
        if (id != 0) keys.add("id " + id);
        if (textId != null && !textId.isEmpty()) {
            keys.add("id " + textId);
            keys.add("third " + textId);
            keys.add("third " + bare(textId));
        }
        for (String key : keys) {
            if (PENDING.contains(key) || stillThere(context, record.getString(key, null))) return true;
        }
        return false;
    }

    /**
     * Whether a saved sticker is the one with this id, or this id as text, or this GIPHY or Tenor
     * id, which TikTok's add may name with its g: or t: in front.
     */
    static boolean isSticker(Object sticker, long id, String textId) {
        Object base = Reflect.readField(sticker, "stickerBase");
        if (base == null) return false;
        Object own = Reflect.readField(base, "id");
        String ownId = own == null ? null : own.toString();
        if (id != 0 && String.valueOf(id).equals(ownId)) return true;
        if (textId == null || textId.isEmpty()) return false;
        Object third = Reflect.readField(base, "thirdPartyStickerId");
        return textId.equals(ownId) || (third != null && bare(textId).equals(bare(third.toString())));
    }

    /** A GIPHY or Tenor id without TikTok's g: or t: in front. */
    private static String bare(String textId) {
        return textId.startsWith("g:") || textId.startsWith("t:") ? textId.substring(2) : textId;
    }

    /**
     * Queues one added sticker's save, unless the same sticker is queued or saving already: the
     * look on Saved and the repository's add can both find one sticker.
     */
    private static void queue(Object sticker) {
        Item item = item(sticker);
        Context context = Utils.getContext();
        if (item == null || context == null) {
            Logger.printInfo(() -> "Saved stickers: an added sticker had no address to save");
            return;
        }
        if (!PENDING.add(item.key)) return;
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        Saver saver = saver();
        MediaJobScheduler.submit(LABEL, StickerGallerySaver.stickerJobKey(item.asset),
                () -> saveAdded(app, item, saver), () -> PENDING.remove(item.key));
    }

    /** One added sticker's save, on a media worker. Answers what the toast said, or null. */
    static String saveAdded(Context app, Item item, Saver saver) {
        SharedPreferences record = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (stillThere(app, record.getString(item.key, null))) {
            Logger.printInfo(() -> "Saved stickers: " + item.key + " not saved again, it's in the sticker folder already");
            return null;
        }
        StickerGallerySaver.SaveResult result = saver.save(app, item.asset);
        if (result == null) {
            Logger.printInfo(() -> "Saved stickers: " + item.key + " not saved, the save got no answer");
            return null;
        }
        if (result.success) record.edit().putString(item.key, result.location).apply();
        Logger.printInfo(() -> "Saved stickers: " + item.key + (result.success
                ? " saved as it was added to Saved" : " not saved, the download or save failed: " + result.message));
        MediaJobScheduler.said(result.message);
        Utils.showToastShort(result.message);
        return result.message;
    }

    /** Forgets which stickers were saved here, for the tests. */
    static void forgetForTests(Context context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit();
        RUNNING.set(false);
        PENDING.clear();
    }

    private static Saver saver() {
        Saver fake = saverForTests;
        return fake != null ? fake : StickerGallerySaver::saveSticker;
    }

    private static Reader reader() {
        Reader fake = readerForTests;
        if (fake != null) return fake;
        return (cursor, count) -> StickerCreator.unbox(
                StickerCreator.awaitWith(continuationType(), continuation -> readSaved(cursor, count, continuation)),
                value -> Reflect.field(value.getClass(), "stickers") != null);
    }

    // The bridges below are stubs. The Downloads patch writes each body from TikTok's sticker
    // API, and an unpatched build answers with nothing.

    /** StickerApiV2's im/sticker/favorites read, from {@code cursor}, through the app's own getter. */
    static Object readSaved(long cursor, long count, Object continuation) {
        return null;
    }

    /** The Continuation interface that read takes. */
    static Class<?> continuationType() {
        return null;
    }
}
