/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.theme;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.app.Dialog;
import android.content.res.Resources;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.ColorPickPreference;
import app.morphe.extension.tiktok.settings.preference.categories.ExtensionPreferenceCategory;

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

/**
 * The Accent color picker in Hushfeed settings (#591). A picked color reaches every theme TikTok
 * builds through AMOLED dark mode's hooks, in a build with or without AMOLED dark theme; As
 * patched, an unknown value and a paused Hushfeed change nothing. Here the background stands in
 * for an accent token and Material's light theme for the picked color's styles, so a theme that
 * took the pick reads light where the stock one reads dark.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AccentPickTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before public void setUp() {
        AccentPick.resetForTests();
        // AMOLED dark theme isn't in this build, so only the pick can change a theme.
        AmoledTheme.resetForTests();
        HookStatus.clear();
        Settings.ACCENT_PICK.resetToDefault();
        SettingsStatus.accentPickEnabled = true;
    }

    @After public void tearDown() {
        AccentPick.resetForTests();
        AmoledTheme.resetForTests();
        SettingsStatus.accentPickEnabled = false;
        SettingsStatus.lynxTextPickEnabled = false;
        PausedProcess.set(false);
        Settings.ACCENT_PICK.resetToDefault();
        Settings.LYNX_TEXT_PICK.resetToDefault();
        Utils.setContext(RuntimeEnvironment.getApplication());
        HookStatus.clear();
    }

    private static Application app() {
        return RuntimeEnvironment.getApplication();
    }

    /** One value attribute, the background, and Material's light theme as the color's styles. */
    private static AmoledTheme.Ids lightPick() {
        return new AmoledTheme.Ids(
                new int[]{android.R.attr.colorBackground},
                new int[]{android.R.style.Theme_Material_Light},
                android.R.style.Theme_Material_Light);
    }

    private static Resources.Theme theme(int style) {
        Resources.Theme theme = app().getResources().newTheme();
        theme.applyStyle(style, true);
        return theme;
    }

    private static int background(Resources.Theme theme) {
        TypedValue value = new TypedValue();
        assertTrue("the theme has a background", theme.resolveAttribute(android.R.attr.colorBackground, value, true));
        return value.data;
    }

    private static void pick(String color) {
        Settings.ACCENT_PICK.save(color);
        AccentPick.setForTests(lightPick());
    }

    @Test public void thePickerStartsAsPatchedAndWaitsForARestart() {
        assertEquals(AccentPick.AS_PATCHED, Settings.ACCENT_PICK.defaultValue);
        assertTrue("TikTok reads it as it starts", Settings.ACCENT_PICK.rebootApp);
        AccentPick.setForTests(lightPick());
        assertNull(AccentPick.picked());
        Resources.Theme stock = theme(android.R.style.Theme_Material);
        int dark = background(stock);
        AmoledTheme.applyStyle(stock, android.R.style.Theme_Material, 1);
        assertEquals("As patched keeps the patched palette", dark, background(stock));
    }

    /** The regression: with AMOLED dark theme left out, its hooks used to stop before anything. */
    @Test public void aPickedColorReachesEveryThemeTikTokBuilds() {
        int dark = background(theme(android.R.style.Theme_Material));
        int light = background(theme(android.R.style.Theme_Material_Light));
        assertNotEquals(dark, light);
        pick("blue");
        assertFalse("AMOLED dark theme isn't in this build", AmoledTheme.restoring());

        Resources.Theme styled = app().getResources().newTheme();
        AmoledTheme.applyStyle(styled, android.R.style.Theme_Material, 1);
        assertEquals("applyStyle", light, background(styled));

        ContextThemeWrapper scene = new ContextThemeWrapper(app(), 0);
        AmoledTheme.setTheme(scene, android.R.style.Theme_Material);
        assertEquals("setTheme", light, background(scene.getTheme()));

        AmoledThemeWrapper wrapper = new AmoledThemeWrapper(app(), android.R.style.Theme_Material);
        assertEquals("a wrapper TikTok makes", light, background(wrapper.getTheme()));

        Dialog dialog = new Dialog(app(), android.R.style.Theme_Material);
        AmoledTheme.dialog(dialog);
        assertEquals("a sheet or dialog", light, background(dialog.getContext().getTheme()));

        ContextThemeWrapper screen = new ContextThemeWrapper(app(), android.R.style.Theme_Material);
        AmoledTheme.restore(screen);
        assertEquals("a screen's theme", light, background(screen.getTheme()));
        assertTrue(HookStatus.report().toString(), HookStatus.report().toString().contains(AccentPick.HOOK_FAMILY));
    }

    /** AMOLED's grays and the pick both go on: the pick after, so it has the last word on its tokens. */
    @Test public void withTheAmoledSwitchOffBothGoOn() {
        Settings.AMOLED_DARK_MODE.save(false);
        SettingsStatus.amoledDarkModeEnabled = true;
        try {
            int dark = background(theme(android.R.style.Theme_Material));
            AmoledTheme.setForTests(0xFF000000, new AmoledTheme.Ids(
                    new int[]{android.R.attr.colorBackground},
                    new int[]{android.R.style.Theme_Material},
                    android.R.style.Theme_Material));
            pick("green");
            assertTrue(AmoledTheme.restoring());
            Resources.Theme styled = app().getResources().newTheme();
            AmoledTheme.applyStyle(styled, android.R.style.Theme_Material_Light, 1);
            assertNotEquals("the pick went on after the grays", dark, background(styled));
        } finally {
            SettingsStatus.amoledDarkModeEnabled = false;
            Settings.AMOLED_DARK_MODE.resetToDefault();
        }
    }

    @Test public void aThemeWithoutTheTokensStaysWithoutThem() {
        pick("purple");
        Resources.Theme empty = app().getResources().newTheme();
        AccentPick.apply(empty);
        assertFalse("a token the theme never set stays unset",
                empty.resolveAttribute(android.R.attr.colorBackground, new TypedValue(), false));
    }

    @Test public void thePickHoldsUntilTheNextStart() {
        pick("orange");
        assertEquals("orange", AccentPick.picked());
        Settings.ACCENT_PICK.save("teal");
        assertEquals("a screen never mixes two colors", "orange", AccentPick.picked());
    }

    @Test public void everyOfferedColorIsAPick() {
        for (String color : AccentPick.COLORS) {
            pick(color);
            assertEquals(color, AccentPick.picked());
        }
    }

    @Test public void anUnknownValueChangesNothing() {
        pick("magenta");
        assertNull(AccentPick.picked());
        Resources.Theme stock = theme(android.R.style.Theme_Material);
        int dark = background(stock);
        AccentPick.apply(stock);
        assertEquals(dark, background(stock));
    }

    @Test public void withoutThePickerInTheBuildASavedColorIsIgnored() {
        SettingsStatus.accentPickEnabled = false;
        pick("blue");
        assertNull(AccentPick.picked());
    }

    @Test public void pausingHushfeedKeepsThePatchedColor() {
        pick("blue");
        PausedProcess.set(true);
        assertNull(AccentPick.picked());
    }

    @Test public void beforeTheAppHasAContextNothingIsDecided() {
        pick("blue");
        Utils.setContext(null);
        try {
            assertNull(AccentPick.picked());
        } finally {
            Utils.setContext(app());
        }
        assertEquals("decided once there's a context", "blue", AccentPick.picked());
    }

    @Test public void aMissingStyleIsReportedAndChangesNothing() {
        Settings.ACCENT_PICK.save("blue");
        AccentPick.setForTests(null);
        Resources.Theme stock = theme(android.R.style.Theme_Material);
        int dark = background(stock);
        AccentPick.apply(stock);
        assertEquals(dark, background(stock));
        assertTrue(HookStatus.missing(AccentPick.HOOK_FAMILY).toString(),
                HookStatus.missing(AccentPick.HOOK_FAMILY).toString().contains("hushfeed_accent_pick_blue"));
    }

    @Test
    @SuppressWarnings("deprecation")
    public void lookUpFindsThePatchedNamesOfThePickedColor() {
        Map<String, Integer> named = new HashMap<>();
        named.put("attr/hushfeed_accent_pick_blue_value_0", 0x7f010001);
        named.put("attr/hushfeed_accent_pick_blue_value_1", 0x7f010002);
        named.put("style/hushfeed_accent_pick_blue_token_0", 0x7f100001);
        named.put("style/hushfeed_accent_pick_blue_token_1", 0x7f100002);
        named.put("style/hushfeed_accent_pick_blue", 0x7f100009);
        named.put("attr/hushfeed_accent_pick_green_value_0", 0x7f010021);
        named.put("style/hushfeed_accent_pick_green_token_0", 0x7f100021);
        Resources base = app().getResources();
        Resources resources = new Resources(base.getAssets(), base.getDisplayMetrics(), base.getConfiguration()) {
            @Override
            public int getIdentifier(String name, String defType, String defPackage) {
                assertEquals("com.zhiliaoapp.musically", defPackage);
                Integer id = named.get(defType + "/" + name);
                return id == null ? 0 : id;
            }
        };

        AmoledTheme.Ids ids = AccentPick.lookUp(resources, "com.zhiliaoapp.musically", "blue");

        assertArrayEquals(new int[]{0x7f010001, 0x7f010002}, ids.stockAttributes);
        assertArrayEquals(new int[]{0x7f100001, 0x7f100002}, ids.restoreStyles);
        assertEquals(0x7f100009, ids.restoreAll);
        assertSame(AmoledTheme.Ids.NONE, AccentPick.lookUp(app().getResources(), app().getPackageName(), "blue"));
    }

    /** A typed color takes the styles of the Custom color nearest it, which is what the editor shows. */
    @Test public void aTypedColorTakesTheNearestCustomColor() {
        AccentPick.setCustomColorsForTests(List.of(0xC81E1E, 0x1EA01E, 0x1E3CC8, 0x6E6E6E));
        Settings.ACCENT_PICK.save("#1020F0");
        AccentPick.setForTests(lightPick());
        assertEquals("custom2", AccentPick.picked());
        assertEquals(Integer.valueOf(0x1E3CC8), AccentPick.landsOn(0x1020F0));

        AccentPick.setCustomColorsForTests(List.of(0xC81E1E, 0x1EA01E, 0x1E3CC8, 0x6E6E6E));
        Settings.ACCENT_PICK.save("7A7F85");
        assertEquals("a gray lands on the gray", "custom3", AccentPick.picked());

        // A preset is still its own style, never a Custom color.
        AccentPick.setCustomColorsForTests(List.of(0x2D7FF9));
        Settings.ACCENT_PICK.save("blue");
        assertEquals("blue", AccentPick.picked());
    }

    @Test public void aTypedColorInABuildWithoutCustomColorsChangesNothingAndSaysWhy() {
        AccentPick.setCustomColorsForTests(List.of());
        pick("#1020F0");
        assertNull(AccentPick.picked());
        assertNull(AccentPick.landsOn(0x1020F0));
        assertTrue(HookStatus.missing(AccentPick.HOOK_FAMILY).toString(),
                HookStatus.missing(AccentPick.HOOK_FAMILY).toString().contains("hushfeed_accent_pick_custom0"));
    }

    @Test
    @SuppressWarnings("deprecation")
    public void theCustomColorsAreReadInOrderUntilANameIsMissing() {
        Map<String, Integer> named = new HashMap<>();
        named.put("hushfeed_accent_pick_custom0", 0x7f060001);
        named.put("hushfeed_accent_pick_custom1", 0x7f060002);
        named.put("hushfeed_accent_pick_custom3", 0x7f060004);
        Map<Integer, Integer> colors = new HashMap<>();
        colors.put(0x7f060001, 0xFFC81E1E);
        colors.put(0x7f060002, 0xFF1E3CC8);
        Resources base = app().getResources();
        Resources resources = new Resources(base.getAssets(), base.getDisplayMetrics(), base.getConfiguration()) {
            @Override
            public int getIdentifier(String name, String defType, String defPackage) {
                assertEquals("color", defType);
                Integer id = named.get(name);
                return id == null ? 0 : id;
            }

            @Override
            public int getColor(int id) {
                return colors.get(id);
            }
        };

        assertEquals(List.of(0xC81E1E, 0x1E3CC8),
                AccentPick.lookUpCustomColors(resources, "com.zhiliaoapp.musically"));
        assertEquals(List.of(), AccentPick.lookUpCustomColors(app().getResources(), app().getPackageName()));
    }

    /**
     * The row is on App > Appearance only in a build with the picker: As patched and the six colors,
     * then Custom. Lynx text color follows it in a build whose patch added it.
     */
    @Test public void theAppPageShowsThePickerOnlyWhenThePatchPutItIn() {
        try (var owner = Robolectric.buildActivity(
                app.morphe.extension.tiktok.interaction.GestureActionsTest.TestActivity.class).setup()) {
            var activity = owner.get();
            Utils.setContext(activity);
            SettingsStatus.accentPickEnabled = false;
            var without = activity.getPreferenceManager().createPreferenceScreen(activity);
            new ExtensionPreferenceCategory(activity, without);
            assertNull(without.findPreference(Settings.ACCENT_PICK.key));
            assertNull(without.findPreference(Settings.LYNX_TEXT_PICK.key));

            SettingsStatus.accentPickEnabled = true;
            assertTrue("the App page has something on it", ExtensionPreferenceCategory.isAvailable());
            var with = activity.getPreferenceManager().createPreferenceScreen(activity);
            new ExtensionPreferenceCategory(activity, with);
            assertTrue(with.findPreference(Settings.ACCENT_PICK.key) instanceof ColorPickPreference);
            ColorPickPreference row = (ColorPickPreference) with.findPreference(Settings.ACCENT_PICK.key);
            assertEquals("Accent color", row.getTitle().toString());
            assertTrue(row.getSummary().toString(), row.getSummary().toString().contains("Restart TikTok"));
            assertTrue(row.getSummary().toString(), row.getSummary().toString().contains("Current: As patched"));
            assertNull("Lynx text color needs its own switch", with.findPreference(Settings.LYNX_TEXT_PICK.key));

            SettingsStatus.accentPickEnabled = false;
            SettingsStatus.lynxTextPickEnabled = true;
            assertTrue("Lynx text color alone fills the App page", ExtensionPreferenceCategory.isAvailable());
            SettingsStatus.accentPickEnabled = true;
            Settings.LYNX_TEXT_PICK.save("#2d7ff9");
            var both = activity.getPreferenceManager().createPreferenceScreen(activity);
            new ExtensionPreferenceCategory(activity, both);
            assertTrue(both.findPreference(Settings.LYNX_TEXT_PICK.key) instanceof ColorPickPreference);
            ColorPickPreference lynx = (ColorPickPreference) both.findPreference(Settings.LYNX_TEXT_PICK.key);
            assertEquals("Lynx text color", lynx.getTitle().toString());
            assertTrue(lynx.getSummary().toString(), lynx.getSummary().toString().contains("Restart TikTok"));
            assertTrue(lynx.getSummary().toString(), lynx.getSummary().toString().contains("Current: #2D7FF9"));
            assertEquals("right after Accent color",
                    both.findPreference(Settings.ACCENT_PICK.key).getOrder() + 1, lynx.getOrder());
        }
    }
}
