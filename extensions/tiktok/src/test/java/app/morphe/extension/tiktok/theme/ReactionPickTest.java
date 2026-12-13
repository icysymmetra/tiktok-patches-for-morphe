/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.theme;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.ColorPickPreference;
import app.morphe.extension.tiktok.settings.preference.categories.ExtensionPreferenceCategory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Like color, Save color and the Accent color pick's follow plus and unread badges (#591), picked
 * in Hushfeed settings without patching again. The patch says which colors it left each one in and
 * which files draw them; with a color picked, those files come out of TikTok's own loading in the
 * picked color, and everything else comes out as it went in.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ReactionPickTest {
    private static final int RED = 0xFE2C55;
    private static final int YELLOW = 0xFACE15;
    private static final int BLUE = 0x2D7FF9;

    /** What the patch writes for 48.1.3 with every color left as TikTok draws it, shortened. */
    private static final String FACTS = "like=#FE2C55;save=#FACE15;accent=#FE2C55"
            + ";likeIcons=drawable/c00;likeFiles=images/ic_home_like_after.png,icon_home_like_new.json"
            + ";saveIcons=raw/icon_color_bookmark_yellow_shadow;saveFiles=tt_feed_favorite_old_tux_lottie.json"
            + ";followIcons=drawable/btg;badges=drawable/bv1,drawable/bw7";

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before public void setUp() {
        ReactionPick.setFactsForTests(null);
        AccentPick.resetForTests();
        HookStatus.clear();
        Settings.LIKE_PICK.resetToDefault();
        Settings.SAVE_PICK.resetToDefault();
        Settings.ACCENT_PICK.resetToDefault();
        SettingsStatus.reactionPickEnabled = true;
    }

    @After public void tearDown() {
        ReactionPick.setFactsForTests(null);
        AccentPick.resetForTests();
        SettingsStatus.reactionPickEnabled = false;
        SettingsStatus.accentPickEnabled = false;
        SettingsStatus.lynxTextPickEnabled = false;
        PausedProcess.set(false);
        Settings.LIKE_PICK.resetToDefault();
        Settings.SAVE_PICK.resetToDefault();
        Settings.ACCENT_PICK.resetToDefault();
        Settings.LYNX_TEXT_PICK.resetToDefault();
        Utils.setContext(RuntimeEnvironment.getApplication());
        HookStatus.clear();
    }

    private static ReactionPick.Recolor redToBlue() {
        return new ReactionPick.Recolor(RED, BLUE);
    }

    /** A Lottie layer's fill in [rgb] at [alpha], the way TikTok's animations write a color. */
    private static String fill(int rgb, String alpha) {
        return "{\"ty\":\"fl\",\"c\":{\"a\":0,\"k\":[" + (rgb >> 16 & 0xFF) / 255.0 + ","
                + (rgb >> 8 & 0xFF) / 255.0 + "," + (rgb & 0xFF) / 255.0 + "," + alpha + "]}}";
    }

    private static Bitmap pixels(int... argb) {
        Bitmap bitmap = Bitmap.createBitmap(argb.length, 1, Bitmap.Config.ARGB_8888);
        bitmap.setPixels(argb, 0, argb.length, 0, 0, argb.length, 1);
        return bitmap;
    }

    private static byte[] png(Bitmap bitmap) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
        return out.toByteArray();
    }

    private static byte[] read(InputStream in) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = stream.read(buffer)) != -1) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }

    @Test public void thePatchedColorLandsOnThePickAndOnlyItsShadesMove() {
        assertEquals(BLUE, redToBlue().apply(RED));
        assertEquals(YELLOW, new ReactionPick.Recolor(BLUE, YELLOW).apply(BLUE));
        assertEquals("a white highlight stays", 0xFFFFFF, redToBlue().apply(0xFFFFFF));
        assertEquals("a gray shadow stays", 0x808080, redToBlue().apply(0x808080));
        assertEquals("black stays", 0x000000, redToBlue().apply(0x000000));
        int darker = redToBlue().apply(0xC81E45);
        assertTrue(Integer.toHexString(darker), darker != 0xC81E45 && (darker & 0xFF) > (darker >> 16 & 0xFF));
    }

    @Test public void saveColorReadsTikTokYellowAndTypedColors() {
        assertEquals(Integer.valueOf(YELLOW), ReactionPick.colorOf(ReactionPick.YELLOW));
        assertEquals(Integer.valueOf(BLUE), ReactionPick.colorOf("blue"));
        assertEquals(Integer.valueOf(0x123456), ReactionPick.colorOf("#123456"));
        assertNull(ReactionPick.colorOf("patched"));
        assertNull(ReactionPick.colorOf("not a color"));
        assertNull(ReactionPick.colorOf(null));
    }

    @Test public void anAnimationsColorsMoveWithTheirAlphaAndEverythingElseStays() {
        String white = fill(0xFFFFFF, "1");
        String json = "{\"layers\":[" + fill(RED, "0.5") + "," + white
                + ",{\"o\":{\"k\":[0.2,0.3]}},{\"s\" : [0.9961, 0.1725, 0.3333, 1]}]}";
        String moved = ReactionPick.recolorLottie(json, redToBlue());
        assertNotNull(moved);
        assertTrue(moved, moved.contains("\"k\":[0.1765,0.498,0.9765,0.5]"));
        assertTrue("the spacing round a color stays", moved.contains("\"s\" : [0.1765,0.498,0.9765,1]"));
        assertTrue(moved, moved.contains(white));
        assertTrue("a two-number array isn't a color", moved.contains("{\"o\":{\"k\":[0.2,0.3]}}"));
        assertNull("nothing red, nothing to change", ReactionPick.recolorLottie("{\"layers\":[" + white + "]}", redToBlue()));
    }

    @Test public void aPictureAssetComesBackInThePickedColorAndKeepsItsSeeThroughParts() throws IOException {
        byte[] stock = png(pixels(0xFF000000 | RED, 0x00000000, 0xFFFFFFFF, 0x80000000 | RED));
        InputStream out = ReactionPick.recolored("images/ic_home_like_after.png", redToBlue(), new ByteArrayInputStream(stock));
        Bitmap moved = BitmapFactory.decodeStream(out);
        assertNotNull(moved);
        assertEquals(0xFF000000 | BLUE, moved.getPixel(0, 0));
        assertEquals(0, moved.getPixel(1, 0) >>> 24);
        assertEquals(0xFFFFFFFF, moved.getPixel(2, 0));
        assertEquals("half see-through stays half", 0x80, moved.getPixel(3, 0) >>> 24);

        byte[] grey = png(pixels(0xFF808080));
        assertArrayEquals("a picture with nothing to move comes back byte for byte", grey,
                read(ReactionPick.recolored("images/other.png", redToBlue(), new ByteArrayInputStream(grey))));
        byte[] json = fill(RED, "1").getBytes(StandardCharsets.UTF_8);
        String animation = new String(read(ReactionPick.recolored("icon_home_like_new.json", redToBlue(),
                new ByteArrayInputStream(json))), StandardCharsets.UTF_8);
        assertTrue(animation, animation.contains("[0.1765,0.498,0.9765,1]"));
    }

    @Test public void aPickedLikeColorMovesOnlyTheFilesThePatchNamed() {
        ReactionPick.setFactsForTests(FACTS);
        Settings.LIKE_PICK.save("blue");
        ReactionPick.Recolor heart = ReactionPick.fileRecolor("icon_home_like_new.json");
        assertNotNull(heart);
        assertEquals(RED, heart.from);
        assertEquals(BLUE, heart.to);
        assertNotNull(ReactionPick.fileRecolor("images/ic_home_like_after.png"));
        assertNull("Save color is As patched", ReactionPick.fileRecolor("tt_feed_favorite_old_tux_lottie.json"));
        assertNull(ReactionPick.fileRecolor("some_other_lottie.json"));
        assertNull(ReactionPick.fileRecolor(null));
    }

    @Test public void tikTokYellowMovesTheBookmarkFromTheColorItWasPatchedIn() {
        ReactionPick.setFactsForTests(FACTS.replace("save=#FACE15", "save=#2D7FF9"));
        Settings.SAVE_PICK.save(ReactionPick.YELLOW);
        ReactionPick.Recolor bookmark = ReactionPick.fileRecolor("tt_feed_favorite_old_tux_lottie.json");
        assertNotNull(bookmark);
        assertEquals(BLUE, bookmark.from);
        assertEquals(YELLOW, bookmark.to);
        assertNull("Like color is As patched", ReactionPick.fileRecolor("icon_home_like_new.json"));
    }

    @Test public void asPatchedTheSameColorABuildWithoutTheRowsOrNoFactsChangeNothing() {
        ReactionPick.setFactsForTests(FACTS);
        assertNull("As patched", ReactionPick.plan());

        ReactionPick.setFactsForTests(FACTS);
        Settings.LIKE_PICK.save("tiktok");
        assertNull("TikTok red is the color the heart was patched in", ReactionPick.plan());

        ReactionPick.setFactsForTests(FACTS);
        Settings.LIKE_PICK.save("blue");
        SettingsStatus.reactionPickEnabled = false;
        assertNull("a build patched without the rows", ReactionPick.plan());

        SettingsStatus.reactionPickEnabled = true;
        ReactionPick.setFactsForTests("");
        assertNull("a build the patch never wrote facts into", ReactionPick.plan());
    }

    @Test public void thePickIsReadOncePerProcess() {
        ReactionPick.setFactsForTests(FACTS);
        Settings.LIKE_PICK.save("blue");
        assertNotNull(ReactionPick.fileRecolor("icon_home_like_new.json"));
        Settings.LIKE_PICK.save("patched");
        assertNotNull("a new pick waits for the next start", ReactionPick.fileRecolor("icon_home_like_new.json"));
    }

    @Test public void theFactsNamesResolveToThisBuildsIdsAndAMissingOneIsReported() {
        Map<String, Integer> build = new HashMap<>();
        build.put("drawable/c00", 11);
        build.put("raw/icon_color_bookmark_yellow_shadow", 12);
        build.put("drawable/btg", 13);
        build.put("drawable/bv1", 14);
        ReactionPick.Ids ids = (type, name) -> build.getOrDefault(type + "/" + name, 0);
        Map<String, List<String>> facts = ReactionPick.parseFacts(FACTS);
        assertEquals(List.of("drawable/bv1", "drawable/bw7"), facts.get("badges"));

        ReactionPick.Plan plan = ReactionPick.decide(facts, BLUE, YELLOW, 0x1DA153, ids);
        assertEquals(BLUE, plan.icons.get(11).to);
        assertNull("Save color is the color it was patched in", plan.icons.get(12));
        assertEquals(RED, plan.icons.get(13).from);
        assertEquals(0x1DA153, plan.icons.get(13).to);
        assertArrayEquals(new int[]{14}, plan.badges);
        assertEquals(0x1DA153, plan.badgeColor);
        assertTrue(HookStatus.missing(ReactionPick.HOOK_FAMILY).toString(),
                HookStatus.missing(ReactionPick.HOOK_FAMILY).toString().contains("drawable/bw7"));

        ReactionPick.Plan noAccent = ReactionPick.decide(facts, null, null, null, ids);
        assertTrue("nothing picked, nothing to do", noAccent.isEmpty());
        assertEquals(0, noAccent.badges.length);

        ReactionPick.Plan wallpaper = ReactionPick.decide(
                ReactionPick.parseFacts(FACTS.replace("accent=#FE2C55", "accent=")), null, null, BLUE, ids);
        assertNull("a follow plus that follows the wallpaper isn't recolored", wallpaper.icons.get(13));
        assertEquals("the badges still take the pick", BLUE, wallpaper.badgeColor);
    }

    @Test public void theIconDrawableKeepsACopyInThePickedColorOfOnlyThePicturesNamed() {
        ReactionPick.setPlanForTests(new ReactionPick.Plan(Collections.emptyMap(),
                Collections.singletonMap(7, redToBlue()), new int[0], ReactionPick.NO_COLOR));
        Resources resources = RuntimeEnvironment.getApplication().getResources();
        Bitmap heart = pixels(0xFF000000 | RED, 0x00000000);
        heart.setDensity(480);
        BitmapDrawable stock = new BitmapDrawable(resources, heart);

        Drawable kept = ReactionPick.icon(stock, 7);
        assertNotSame(stock, kept);
        Bitmap moved = ((BitmapDrawable) kept).getBitmap();
        assertEquals(0xFF000000 | BLUE, moved.getPixel(0, 0));
        assertEquals(0, moved.getPixel(1, 0) >>> 24);
        assertEquals("drawn at the stock picture's size", 480, moved.getDensity());
        assertSame("worked out once per picture", moved, ((BitmapDrawable) ReactionPick.icon(stock, 7)).getBitmap());
        assertEquals("TikTok's own picture is left alone", 0xFF000000 | RED, heart.getPixel(0, 0));

        assertSame("an icon the patch didn't name", stock, ReactionPick.icon(stock, 8));
        ColorDrawable shape = new ColorDrawable(0xFF000000 | RED);
        assertSame("only pictures are recolored here", shape, ReactionPick.icon(shape, 7));
        BitmapDrawable white = new BitmapDrawable(resources, pixels(0xFFFFFFFF));
        assertSame("nothing to move", white, ReactionPick.icon(white, 7));
    }

    @Test public void theBadgesEveryResourcesHandsOutTakeTheAccent() {
        GradientDrawable dot = new GradientDrawable();
        dot.setColor(0xFF000000 | RED);
        Drawable.ConstantState shared = dot.getConstantState();
        assertNotNull(shared);
        int[] asked = new int[1];
        Resources base = RuntimeEnvironment.getApplication().getResources();
        @SuppressWarnings("deprecation")
        Resources resources = new Resources(base.getAssets(), base.getDisplayMetrics(), base.getConfiguration()) {
            @Override public Drawable getDrawable(int id, Theme theme) {
                asked[0]++;
                if (id == 21) return shared.newDrawable();
                if (id == 22) return new ColorDrawable(0xFF000000 | RED);
                throw new NotFoundException(Integer.toHexString(id));
            }
        };
        ReactionPick.setPlanForTests(new ReactionPick.Plan(Collections.emptyMap(), Collections.emptyMap(),
                new int[]{21, 22}, BLUE));

        ReactionPick.tintBadges(resources);
        GradientDrawable later = (GradientDrawable) shared.newDrawable();
        assertNotNull(later.getColor());
        assertEquals("a badge made after the tint takes it", 0xFF000000 | BLUE, later.getColor().getDefaultColor());
        assertTrue("a badge that isn't a shape is reported", HookStatus.missing(ReactionPick.HOOK_FAMILY).toString()
                .contains("shape res#" + Integer.toHexString(22)));
        ReactionPick.tintBadges(resources);
        assertEquals("once per Resources", 2, asked[0]);
        ReactionPick.tintBadges(null);

        ReactionPick.setPlanForTests(new ReactionPick.Plan(Collections.emptyMap(), Collections.emptyMap(),
                new int[]{23}, BLUE));
        ReactionPick.tintBadges(resources);
        assertTrue("a badge the build lacks stays in Metra's report, not TikTok's crash",
                HookStatus.missing(ReactionPick.HOOK_FAMILY).toString().contains("'badges' hook"));
    }

    @Test public void aBadgeTheHomeScreenMadeBeforeTheTintTakesTheAccentWhenTheBarAsksForIt() {
        GradientDrawable made = new GradientDrawable();
        made.setColor(0xFF000000 | RED);
        Drawable.ConstantState shared = made.getConstantState();
        assertNotNull(shared);
        GradientDrawable madeAhead = (GradientDrawable) shared.newDrawable();
        Resources base = RuntimeEnvironment.getApplication().getResources();
        @SuppressWarnings("deprecation")
        Resources resources = new Resources(base.getAssets(), base.getDisplayMetrics(), base.getConfiguration()) {
            @Override public Drawable getDrawable(int id, Theme theme) {
                if (id == 21) return shared.newDrawable();
                throw new NotFoundException(Integer.toHexString(id));
            }
        };
        ReactionPick.setPlanForTests(new ReactionPick.Plan(Collections.emptyMap(), Collections.emptyMap(),
                new int[]{21, 22}, BLUE));
        ReactionPick.tintBadges(resources);
        assertEquals("the tint alone leaves a badge made before it in TikTok's red (the bar's Inbox count)",
                0xFF000000 | RED, painted(madeAhead));

        assertSame(madeAhead, ReactionPick.homeBadge(madeAhead, 21));
        assertEquals("handed to the bar, it takes the accent", 0xFF000000 | BLUE, painted(madeAhead));

        GradientDrawable notABadge = new GradientDrawable();
        notABadge.setColor(0xFF000000 | RED);
        assertSame(notABadge, ReactionPick.homeBadge(notABadge, 30));
        assertEquals("anything else the cache hands out stays as TikTok made it", 0xFF000000 | RED, painted(notABadge));
        assertNull(ReactionPick.homeBadge(null, 21));
        ColorDrawable flat = new ColorDrawable(0xFF000000 | RED);
        assertSame(flat, ReactionPick.homeBadge(flat, 22));
        assertTrue("a badge that isn't a shape is reported", HookStatus.missing(ReactionPick.HOOK_FAMILY).toString()
                .contains("shape home#" + Integer.toHexString(22)));

        ReactionPick.setPlanForTests(new ReactionPick.Plan(Collections.emptyMap(), Collections.emptyMap(),
                new int[0], -1));
        GradientDrawable asPatched = new GradientDrawable();
        asPatched.setColor(0xFF000000 | RED);
        ReactionPick.homeBadge(asPatched, 21);
        assertEquals("As patched changes nothing", 0xFF000000 | RED, painted(asPatched));
    }

    /** The color [badge] draws with: one pixel of it, drawn. */
    private static int painted(GradientDrawable badge) {
        Bitmap bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        badge.setBounds(0, 0, 4, 4);
        badge.draw(new Canvas(bitmap));
        return bitmap.getPixel(2, 2);
    }

    @Test public void openingAnAssetTheBuildLacksStillThrowsForLottieToCatch() {
        ReactionPick.setFactsForTests(FACTS);
        Settings.LIKE_PICK.save("blue");
        try {
            ReactionPick.open(RuntimeEnvironment.getApplication().getAssets(), "icon_home_like_new.json");
            fail("the test app has no such asset");
        } catch (IOException expected) {
            // Lottie's own catch turns this into its failed load, as with TikTok's stock open.
        }
    }

    /**
     * Like color and Save color sit right after Accent color and Lynx text color, only in a build
     * whose patch added them, and Save color offers TikTok's yellow.
     */
    @Test public void theAppPageShowsLikeAndSaveColorOnlyWhenThePatchPutThemIn() {
        try (var owner = Robolectric.buildActivity(
                app.morphe.extension.tiktok.interaction.GestureActionsTest.TestActivity.class).setup()) {
            var activity = owner.get();
            Utils.setContext(activity);
            SettingsStatus.reactionPickEnabled = false;
            var without = activity.getPreferenceManager().createPreferenceScreen(activity);
            new ExtensionPreferenceCategory(activity, without);
            assertNull(without.findPreference(Settings.LIKE_PICK.key));
            assertNull(without.findPreference(Settings.SAVE_PICK.key));

            SettingsStatus.reactionPickEnabled = true;
            assertTrue("the rows alone fill the App page", ExtensionPreferenceCategory.isAvailable());
            SettingsStatus.accentPickEnabled = true;
            SettingsStatus.lynxTextPickEnabled = true;
            Settings.SAVE_PICK.save(ReactionPick.YELLOW);
            Settings.LIKE_PICK.save("#2d7ff9");
            var with = activity.getPreferenceManager().createPreferenceScreen(activity);
            new ExtensionPreferenceCategory(activity, with);
            assertTrue(with.findPreference(Settings.LIKE_PICK.key) instanceof ColorPickPreference);
            assertTrue(with.findPreference(Settings.SAVE_PICK.key) instanceof ColorPickPreference);
            ColorPickPreference like = (ColorPickPreference) with.findPreference(Settings.LIKE_PICK.key);
            ColorPickPreference save = (ColorPickPreference) with.findPreference(Settings.SAVE_PICK.key);
            assertEquals("Like color", like.getTitle().toString());
            assertEquals("Save color", save.getTitle().toString());
            assertTrue(like.getSummary().toString(), like.getSummary().toString().contains("Restart TikTok"));
            assertTrue(like.getSummary().toString(), like.getSummary().toString().contains("Current: #2D7FF9"));
            assertTrue(save.getSummary().toString(), save.getSummary().toString().contains("Current: TikTok yellow"));
            int lynx = with.findPreference(Settings.LYNX_TEXT_PICK.key).getOrder();
            assertEquals("right after Lynx text color", lynx + 1, like.getOrder());
            assertEquals(lynx + 2, save.getOrder());
        }
    }
}
