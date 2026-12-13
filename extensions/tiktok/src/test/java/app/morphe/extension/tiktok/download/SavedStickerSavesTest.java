/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.download;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Environment;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLog;
import org.robolectric.util.ReflectionHelpers;

/**
 * Save all saved stickers (#597): every sticker on the Saved page saved through the same download
 * and gallery path as a single sticker, a still one as a PNG and a moving one in the format the
 * sticker setting picks, each once, a sticker that fails left out while the rest still land, and
 * the next run skipping what's still in the folder. Save stickers as you save them: the add to
 * Saved's start found on Saved by its id and saved once, and a line for each reason it isn't.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "en")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class SavedStickerSavesTest {
    @Rule public final SettingsContextRule settings = new SettingsContextRule();

    private static final String STILL = "https://8.8.8.8/saved/still";
    private static final String MOVING = "https://8.8.8.8/saved/moving";
    private static final String OTHER = "https://8.8.8.8/saved/other";

    private Context context;
    private String oldPath, oldFormat;
    private File directory;
    private Https https;

    @Before public void setUp() throws Exception {
        context = RuntimeEnvironment.getApplication();
        Utils.setContext(context);
        SaveNotice.windowRootsForTests = List.of();
        oldPath = Settings.DOWNLOAD_STICKER_PATH.get();
        oldFormat = Settings.DOWNLOAD_STICKER_FORMAT.get();
        String path = "DCIM/saved-stickers-" + System.nanoTime();
        Settings.DOWNLOAD_STICKER_PATH.save(path);
        // A moving sticker kept as the WebP TikTok sent, so no codec runs under the test.
        Settings.DOWNLOAD_STICKER_FORMAT.save("webp");
        directory = new File(Environment.getExternalStorageDirectory(), path);
        SavedStickerSaves.forgetForTests(context);
        // Log diagnostics on, so the add's own lines are there to read.
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        https = new Https();
        https.serve(STILL, png(), "image/png");
        https.serve(MOVING, webp(), "image/webp");
        https.serve(OTHER, png(), "image/png");
    }

    @After public void tearDown() {
        https.close();
        SavedStickerSaves.saverForTests = null;
        SavedStickerSaves.readerForTests = null;
        SavedStickerSaves.lookupDelaysForTests = null;
        SavedStickerSaves.forgetForTests(context);
        Settings.SAVE_NEW_SAVED_STICKERS.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        ShadowLog.clear();
        SettingsStatus.savedStickerSavesEnabled = false;
        Settings.DOWNLOAD_STICKER_PATH.save(oldPath);
        Settings.DOWNLOAD_STICKER_FORMAT.save(oldFormat);
        SaveNotice.windowRootsForTests = null;
        File[] files = directory.listFiles();
        if (files != null) for (File file : files) file.delete();
        directory.delete();
    }

    /** TikTok's StickerItem with its id. */
    private static StickerItemFake sticker(long id, int type, String imageType, String url) {
        StickerItemFake sticker = StickerItemFake.of(type, imageType, url);
        sticker.stickerBase.id = id;
        return sticker;
    }

    private static StickerItemFake still(long id, String url) {
        return sticker(id, StickerGallerySaver.TYPE_STATIC, "png", url);
    }

    private static StickerItemFake moving(long id, String url) {
        return sticker(id, StickerGallerySaver.TYPE_ANIMATED, "webp", url);
    }

    private String runAll(Object... stickers) {
        List<SavedStickerSaves.Item> items = SavedStickerSaves.items(new ArrayList<>(Arrays.asList(stickers)));
        return SavedStickerSaves.run(context, items, StickerGallerySaver::saveSticker,
                SaveProgress.queuedFiles(items.size()));
    }

    private SharedPreferences ledger() {
        return context.getSharedPreferences(SavedStickerSaves.PREFS_NAME, Context.MODE_PRIVATE);
    }

    private File landed(String key) {
        String location = ledger().getString(key, null);
        assertNotNull("nothing remembered for " + key + ": " + ledger().getAll(), location);
        File file = new File(location);
        assertTrue("the ledger names a file that isn't there: " + location, file.isFile());
        return file;
    }

    private static byte[] head(File file, int length) throws Exception {
        return Arrays.copyOf(Files.readAllBytes(file.toPath()), length);
    }

    @Test public void a_still_sticker_lands_as_a_png_and_a_moving_one_as_its_webp() throws Exception {
        String said = runAll(still(11, STILL), moving(12, MOVING));
        assertEquals("Saved 2 stickers", said);

        File still = landed("id 11");
        assertTrue(still.getName(), still.getName().endsWith(".png"));
        assertArrayEquals("the still sticker isn't a PNG",
                new byte[]{(byte) 0x89, 'P', 'N', 'G'}, head(still, 4));

        File moving = landed("id 12");
        assertTrue(moving.getName(), moving.getName().endsWith(".webp"));
        assertArrayEquals("the moving sticker lost its frames", webp(), Files.readAllBytes(moving.toPath()));
        assertEquals("both in the sticker folder", directory.getCanonicalFile(),
                still.getParentFile().getCanonicalFile());
        assertEquals(directory.getCanonicalFile(), moving.getParentFile().getCanonicalFile());
    }

    @Test public void a_sticker_that_fails_is_left_out_and_the_rest_still_save() throws Exception {
        https.fail(MOVING);
        String said = runAll(still(21, STILL), moving(22, MOVING), still(23, OTHER));
        assertEquals("Saved 2 of 3, 1 skipped", said);
        landed("id 21");
        landed("id 23");
        assertNull("the failed sticker is remembered as saved", ledger().getString("id 22", null));
        assertEquals(2, directory.listFiles().length);

        // The next run saves the one that failed and leaves the two in the folder alone.
        https.serve(MOVING, webp(), "image/webp");
        https.requests.clear();
        said = runAll(still(21, STILL), moving(22, MOVING), still(23, OTHER));
        assertEquals("Saved one sticker\n2 were already saved", said);
        assertEquals("only the missing sticker was downloaded", List.of("/saved/moving"), https.requests);
        landed("id 22");
        assertEquals(3, directory.listFiles().length);
    }

    @Test public void a_second_run_saves_nothing_twice_and_a_deleted_file_saves_again() throws Exception {
        assertEquals("Saved 2 stickers", runAll(still(31, STILL), moving(32, MOVING)));
        https.requests.clear();
        assertEquals("2 were already saved", runAll(still(31, STILL), moving(32, MOVING)));
        assertTrue("a saved sticker was downloaded again: " + https.requests, https.requests.isEmpty());
        assertEquals(2, directory.listFiles().length);

        File gone = landed("id 31");
        assertTrue(gone.delete());
        assertEquals("Saved one sticker\nOne was already saved", runAll(still(31, STILL), moving(32, MOVING)));
        assertEquals(List.of("/saved/still"), https.requests);
        landed("id 31");
    }

    @Test public void the_same_sticker_twice_in_the_list_is_one_save() {
        StickerItemFake giphy = sticker(0, StickerGallerySaver.TYPE_THIRD_PARTY_GIPHY, "gif", MOVING);
        giphy.stickerBase.thirdPartyStickerId = "gph-1";
        StickerItemFake bare = StickerItemFake.of(StickerGallerySaver.TYPE_STATIC, "png", OTHER);
        List<SavedStickerSaves.Item> items = SavedStickerSaves.items(new ArrayList<>(Arrays.asList(
                still(41, STILL), still(41, STILL), giphy, giphy, bare, bare,
                StickerItemFake.of(StickerGallerySaver.TYPE_STATIC, "png"))));
        List<String> keys = new ArrayList<>();
        for (SavedStickerSaves.Item item : items) keys.add(item.key);
        assertEquals("by id, then the GIPHY or Tenor id, then the address; one with none is left out",
                List.of("id 41", "third gph-1", "url " + OTHER), keys);
    }

    @Test public void every_page_of_the_saved_list_is_read() throws Exception {
        List<Object[]> asked = new ArrayList<>();
        SavedStickerSaves.Reader reader = (cursor, count) -> {
            asked.add(new Object[]{cursor, count});
            if (cursor == 0) return new Page(List.of(still(1, STILL), still(2, OTHER)), true, 2L);
            if (cursor == 2) return new Page(List.of(moving(3, MOVING)), true, 3L);
            return new Page(List.of(), false, 3L);
        };
        List<Object> read = SavedStickerSaves.readAll(reader);
        assertEquals(3, read.size());
        assertEquals("one read per page, until TikTok says there are no more", 3, asked.size());
        assertEquals(SavedStickerSaves.PAGE, asked.get(0)[1]);

        assertNull("no answer at all is a failed read, not an empty list",
                SavedStickerSaves.readAll((cursor, count) -> null));
        List<Object> stuck = SavedStickerSaves.readAll((cursor, count) ->
                new Page(List.of(still(1, STILL)), true, cursor));
        assertEquals("a cursor that doesn't move ends the list", 1, stuck.size());
        List<Object> cut = SavedStickerSaves.readAll((cursor, count) ->
                cursor == 0 ? new Page(List.of(still(1, STILL)), true, 9L) : null);
        assertEquals("a later read that fails keeps what came before it", 1, cut.size());
    }

    @Test public void a_sticker_added_to_saved_is_saved_once_the_switch_is_on() throws Exception {
        SavedStickerSaves.Item item = SavedStickerSaves.item(still(51, STILL));
        String said = SavedStickerSaves.saveAdded(context, item, StickerGallerySaver::saveSticker);
        assertNotNull(said);
        landed("id 51");
        https.requests.clear();
        assertNull("saved again though it's still in the folder",
                SavedStickerSaves.saveAdded(context, item, StickerGallerySaver::saveSticker));
        assertTrue(https.requests.isEmpty());

        List<String> saves = new CopyOnWriteArrayList<>();
        CountDownLatch saved = new CountDownLatch(1);
        SavedStickerSaves.saverForTests = (app, asset) -> {
            saves.add(asset.url);
            saved.countDown();
            return StickerGallerySaver.SaveResult.failure("held");
        };
        SettingsStatus.savedStickerSavesEnabled = true;
        SavedStickerSaves.onAdded(still(52, OTHER));
        assertFalse("off by default", saved.await(300, TimeUnit.MILLISECONDS));

        Settings.SAVE_NEW_SAVED_STICKERS.save(true);
        SettingsStatus.savedStickerSavesEnabled = false;
        SavedStickerSaves.onAdded(still(52, OTHER));
        assertFalse("without the patch's hook the switch does nothing", saved.await(300, TimeUnit.MILLISECONDS));

        SettingsStatus.savedStickerSavesEnabled = true;
        SavedStickerSaves.onAdded(still(52, OTHER));
        assertTrue("the added sticker was never saved", saved.await(5, TimeUnit.SECONDS));
        assertEquals(List.of(OTHER), saves);
    }

    @Test public void a_comments_save_sticker_is_found_on_saved_once_the_add_lands_and_saved() throws Exception {
        // A comment's Save sticker runs TikTok's add to Saved, whose start hands over the
        // sticker's id before the server has the add. The first look at Saved comes too early,
        // a later one finds the sticker at the top and saves it (#597).
        SavedStickerSaves.lookupDelaysForTests = new long[]{40, 40, 40, 40};
        List<Long> asked = new CopyOnWriteArrayList<>();
        int[] reads = {0};
        SavedStickerSaves.readerForTests = (cursor, count) -> {
            asked.add(cursor);
            if (cursor != 0) return new Page(List.of(), false, cursor);
            return reads[0]++ == 0 ? new Page(List.of(still(61, STILL)), true, 2L)
                    : new Page(List.of(still(62, OTHER), still(61, STILL)), true, 2L);
        };
        List<String> saves = new CopyOnWriteArrayList<>();
        CountDownLatch[] saved = {new CountDownLatch(1)};
        SavedStickerSaves.saverForTests = (app, asset) -> {
            saves.add(asset.url);
            saved[0].countDown();
            return StickerGallerySaver.SaveResult.failure("held");
        };
        SettingsStatus.savedStickerSavesEnabled = true;
        Settings.SAVE_NEW_SAVED_STICKERS.save(true);

        SavedStickerSaves.onAddStarted(62, "62", StickerGallerySaver.TYPE_STATIC);
        assertTrue(logs(), logs().contains("Saved stickers: add to Saved started for sticker 62"));
        assertTrue("the sticker saved from a comment was never saved", saved[0].await(5, TimeUnit.SECONDS));
        assertEquals(List.of(OTHER), saves);
        assertEquals("one read before the add landed, one after, each of the first page only",
                List.of(0L, 0L), asked);

        // A GIPHY sticker's add names it by its GIPHY id with TikTok's g: in front. Here it sits
        // past the first page, which only the last look reads.
        StickerItemFake giphy = sticker(0, StickerGallerySaver.TYPE_THIRD_PARTY_GIPHY, "gif", MOVING);
        giphy.stickerBase.thirdPartyStickerId = "gph-7";
        asked.clear();
        SavedStickerSaves.readerForTests = (cursor, count) -> {
            asked.add(cursor);
            if (cursor == 0) return new Page(List.of(still(62, OTHER), still(61, STILL)), true, 2L);
            return new Page(List.of(giphy), false, 3L);
        };
        saved[0] = new CountDownLatch(1);
        SavedStickerSaves.onAddStarted(0, "g:gph-7", StickerGallerySaver.TYPE_THIRD_PARTY_GIPHY);
        assertTrue("a GIPHY sticker is found by its GIPHY id", saved[0].await(5, TimeUnit.SECONDS));
        assertEquals(List.of(OTHER, MOVING), saves);
        assertEquals(List.of(0L, 0L, 0L, 0L, 2L), asked);
    }

    @Test public void an_add_that_never_shows_up_or_runs_with_the_switch_off_says_why_nothing_saved() throws Exception {
        SavedStickerSaves.lookupDelaysForTests = new long[]{20, 20};
        List<Long> asked = new CopyOnWriteArrayList<>();
        SavedStickerSaves.readerForTests = (cursor, count) -> {
            asked.add(cursor);
            return new Page(List.of(still(61, STILL)), false, 1L);
        };
        List<String> saves = new CopyOnWriteArrayList<>();
        SavedStickerSaves.saverForTests = (app, asset) -> {
            saves.add(asset.url);
            return StickerGallerySaver.SaveResult.failure("held");
        };

        Settings.SAVE_NEW_SAVED_STICKERS.save(true);
        SavedStickerSaves.onAddStarted(60, "60", StickerGallerySaver.TYPE_STATIC);
        assertTrue(logs(), logs().contains("Saved stickers: sticker 60 not saved, the Saved list read isn't patched in"));
        Settings.SAVE_NEW_SAVED_STICKERS.save(false);
        SettingsStatus.savedStickerSavesEnabled = true;

        SavedStickerSaves.onAddStarted(61, "61", StickerGallerySaver.TYPE_STATIC);
        String off = logs();
        assertTrue(off, off.contains("Saved stickers: add to Saved started for sticker 61"));
        assertTrue(off, off.contains("Saved stickers: sticker 61 not saved, Save stickers as you save them is off"));
        Thread.sleep(200);
        assertTrue("with the switch off nothing is read", asked.isEmpty());

        Settings.SAVE_NEW_SAVED_STICKERS.save(true);
        SavedStickerSaves.onAddStarted(99, "99", StickerGallerySaver.TYPE_STATIC);
        awaitLog("Saved stickers: sticker 99 wasn't on Saved after 2 reads, nothing saved");
        assertEquals(List.of(0L, 0L), asked);
        assertTrue(saves.isEmpty());

        // The download fails: the real saver, an address that answers 404.
        String gone = "https://8.8.8.8/saved/gone";
        https.fail(gone);
        SavedStickerSaves.saverForTests = null;
        SavedStickerSaves.readerForTests = (cursor, count) -> new Page(List.of(still(64, gone)), false, 1L);
        SavedStickerSaves.onAddStarted(64, "64", StickerGallerySaver.TYPE_STATIC);
        awaitLog("Saved stickers: id 64 not saved, the download or save failed");
        assertNull(ledger().getString("id 64", null));
    }

    @Test public void an_add_the_repository_also_sees_saves_once() throws Exception {
        // The panel's own add reads its sticker back and hands it to the repository's add, which
        // saves it, so the look on Saved that the add's start asked for finds it saving already.
        SavedStickerSaves.lookupDelaysForTests = new long[]{40};
        List<Long> asked = new CopyOnWriteArrayList<>();
        SavedStickerSaves.readerForTests = (cursor, count) -> {
            asked.add(cursor);
            return new Page(List.of(still(71, STILL)), false, 1L);
        };
        CountDownLatch inSave = new CountDownLatch(1);
        CountDownLatch letGo = new CountDownLatch(1);
        List<String> saves = new CopyOnWriteArrayList<>();
        SavedStickerSaves.saverForTests = (app, asset) -> {
            saves.add(asset.url);
            inSave.countDown();
            try {
                letGo.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return StickerGallerySaver.SaveResult.failure("held");
        };
        SettingsStatus.savedStickerSavesEnabled = true;
        Settings.SAVE_NEW_SAVED_STICKERS.save(true);

        SavedStickerSaves.onAddStarted(71, "71", StickerGallerySaver.TYPE_STATIC);
        SavedStickerSaves.onAdded(still(71, STILL));
        assertTrue("the repository's add never saved the sticker it had", inSave.await(5, TimeUnit.SECONDS));
        awaitLog("Saved stickers: sticker 71 is saving or saved already");
        letGo.countDown();
        Thread.sleep(200);
        assertEquals("one sticker, one save", List.of(STILL), saves);
        assertTrue("nothing read for a sticker already saving", asked.isEmpty());
    }

    @Test public void a_sticker_the_store_front_hands_over_is_saved_once_with_the_switch_on() throws Exception {
        // Where TikTok's chat module does the add, the store front in the app's own code is the
        // only hook it reaches. Without the module the front hands the sticker on to the
        // repository's add, which is hooked too, and that is still one save.
        List<String> saves = new CopyOnWriteArrayList<>();
        CountDownLatch inSave = new CountDownLatch(1);
        CountDownLatch letGo = new CountDownLatch(1);
        SavedStickerSaves.saverForTests = (app, asset) -> {
            saves.add(asset.url);
            inSave.countDown();
            try {
                letGo.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return StickerGallerySaver.SaveResult.failure("held");
        };
        SettingsStatus.savedStickerSavesEnabled = true;
        SavedStickerSaves.onStoreAdded(still(81, STILL));
        assertFalse("saved with Save stickers as you save them off", inSave.await(300, TimeUnit.MILLISECONDS));
        assertTrue(logs(), logs().contains("Saved stickers: the sticker store added a sticker to Saved"));

        Settings.SAVE_NEW_SAVED_STICKERS.save(true);
        SavedStickerSaves.onStoreAdded(still(81, STILL));
        SavedStickerSaves.onAdded(still(81, STILL));
        assertTrue("the sticker the store added was never saved", inSave.await(5, TimeUnit.SECONDS));
        letGo.countDown();
        Thread.sleep(200);
        assertEquals("one sticker, one save", List.of(STILL), saves);
    }

    /** A Retrofit method annotation the way TikTok's carry a path: in value(). */
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD) @interface Post { String value(); }
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD) @interface Headers { String[] value(); }

    /** A service shaped like StickerApiV2, plus a feed call and one sent to a full address. */
    interface StickerService {
        @Headers({"x-tt-store: 1"}) @Post("im/sticker/favorites/update")
        Object update(long stickerId, int type, int action, String textId);

        @Post("aweme/v1/feed/") Object feed(int count);

        Object byAddress(String address);
    }

    /** TikTok's Retrofit handler: each call to a service runs its invoke, which the patch hooks first. */
    private static StickerService service() {
        return (StickerService) Proxy.newProxyInstance(StickerService.class.getClassLoader(),
                new Class<?>[]{StickerService.class}, (proxy, method, arguments) -> {
                    SavedStickerSaves.onApiCall(method, arguments);
                    return null;
                });
    }

    private static void saveStickerFromTheSheet(StickerService service) {
        service.update(7212345678L, 1, 1, "sticker-text");
    }

    private static List<String> requestLines() {
        List<String> lines = new ArrayList<>();
        for (ShadowLog.LogItem item : ShadowLog.getLogs()) {
            if ("morphe: SavedStickerSaves".equals(item.tag) && item.msg.contains("a request to")) lines.add(item.msg);
        }
        return lines;
    }

    @Test public void a_sticker_request_is_logged_by_its_path_with_the_code_that_sent_it_only_with_log_diagnostics_on() {
        StickerService service = service();
        saveStickerFromTheSheet(service);
        List<String> lines = requestLines();
        assertEquals(lines.toString(), 1, lines.size());
        String line = lines.get(0);
        assertTrue(line, line.startsWith("Saved stickers: a request to im/sticker/favorites/update, sent from\n"));
        assertTrue("the frames don't name the code that sent it: " + line, line.contains("saveStickerFromTheSheet"));
        assertFalse("the proxy's frame was kept: " + line, line.contains("$Proxy"));
        assertFalse("the handler's hook was kept: " + line, line.contains("SavedStickerSaves.onApiCall"));
        int frames = line.split("\n  at ", -1).length - 1;
        assertTrue(line, frames >= 2 && frames <= SavedStickerSaves.REQUEST_FRAMES);
        for (String argument : new String[]{"7212345678", "sticker-text", "x-tt-store"}) {
            assertFalse(argument + " was logged: " + line, line.contains(argument));
        }

        // A feed call names no sticker. A call sent to a full address is logged by its path alone.
        ShadowLog.clear();
        service.feed(20);
        service.byAddress("https://api16-normal-useast5.tiktokv.com/aweme/v1/emoji/7212345678/list?user_id=987654&token=abc#top");
        lines = requestLines();
        assertEquals(lines.toString(), 1, lines.size());
        line = lines.get(0);
        assertTrue(line, line.startsWith("Saved stickers: a request to /aweme/v1/emoji/*/list, sent from\n"));
        for (String gone : new String[]{"tiktokv", "7212345678", "987654", "token=", "#top"}) {
            assertFalse(gone + " was logged: " + line, line.contains(gone));
        }

        BaseSettings.DEBUG.save(false);
        ShadowLog.clear();
        saveStickerFromTheSheet(service);
        assertTrue("logged with Log diagnostics off", requestLines().isEmpty());
    }

    private static String logs() {
        StringBuilder all = new StringBuilder();
        for (ShadowLog.LogItem item : ShadowLog.getLogs()) all.append(item.msg).append('\n');
        return all.toString();
    }

    private static void awaitLog(String line) throws InterruptedException {
        long end = System.currentTimeMillis() + 5_000;
        while (!logs().contains(line)) {
            if (System.currentTimeMillis() > end) throw new AssertionError("never logged: " + line + "\n" + logs());
            Thread.sleep(20);
        }
    }

    /** One page of TikTok's favorites answer, as the reader finds it by name. */
    public static final class Page {
        public final List<Object> stickers;
        public final Boolean hasMore;
        public final Long cursor;

        Page(List<?> stickers, Boolean hasMore, Long cursor) {
            this.stickers = new ArrayList<>(stickers);
            this.hasMore = hasMore;
            this.cursor = cursor;
        }
    }

    private static byte[] png() {
        Bitmap bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(0xff3366ff);
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        try {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, encoded));
        } finally {
            bitmap.recycle();
        }
        return encoded.toByteArray();
    }

    private static byte[] webp() {
        return new AnimatedWebpGifConverterTest.Webp(8, 8)
                .frame(0, 0, 8, 8, 40, false, false, 0xffff0000)
                .frame(0, 0, 8, 8, 40, false, false, 0xff00ff00).build();
    }

    /** The tests' https handler: a body per address, a 404 for one that fails, no socket. */
    private static final class Https implements AutoCloseable {
        private final Hashtable<String, URLStreamHandler> handlers;
        private final URLStreamHandler previous;
        private final Map<String, byte[]> bodies = new ConcurrentHashMap<>();
        private final Map<String, String> types = new ConcurrentHashMap<>();
        final List<String> requests = new CopyOnWriteArrayList<>();

        Https() throws Exception {
            new URL("https://8.8.8.8/");
            handlers = ReflectionHelpers.getStaticField(URL.class, "handlers");
            previous = handlers.put("https", new URLStreamHandler() {
                // The pinned media connection opens with Proxy.NO_PROXY; the base overload throws.
                @Override protected URLConnection openConnection(URL url, java.net.Proxy proxy) {
                    return openConnection(url);
                }

                @Override protected URLConnection openConnection(URL url) {
                    String path = url.getPath();
                    requests.add(path);
                    byte[] body = bodies.get(path);
                    String type = types.get(path);
                    return new FakeHttpsConnection(url) {
                        @Override public int getResponseCode() { return body == null ? HTTP_NOT_FOUND : HTTP_OK; }
                        @Override public String getHeaderField(String name) {
                            return body != null && "Content-Length".equalsIgnoreCase(name)
                                    ? String.valueOf(body.length) : null;
                        }
                        @Override public String getContentType() { return type; }
                        @Override public InputStream getInputStream() throws java.io.IOException {
                            if (body == null) throw new java.io.FileNotFoundException(path);
                            return new ByteArrayInputStream(body);
                        }
                    };
                }
            });
        }

        void serve(String url, byte[] body, String type) throws Exception {
            String path = new URL(url).getPath();
            bodies.put(path, body);
            types.put(path, type);
        }

        void fail(String url) throws Exception {
            String path = new URL(url).getPath();
            bodies.remove(path);
            types.remove(path);
        }

        @Override public void close() {
            if (previous == null) handlers.remove("https");
            else handlers.put("https", previous);
        }
    }
}
