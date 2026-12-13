/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.settings.preference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Looper;
import android.preference.Preference;
import android.preference.PreferenceActivity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.TextView;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.theme.AccentColors;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/**
 * A color row in Hushfeed settings (#591): the list of ready colors, then Custom, whose editor
 * takes any color code, shows it in a swatch, and moves hue and brightness sliders with it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@SuppressWarnings("deprecation")
public class ColorPickPreferenceTest {
    public static final class TestActivity extends PreferenceActivity {}

    private static final String[] LABELS = {"As patched", "TikTok red", "Blue", "Green", "Purple", "Orange", "Teal"};
    private static final String[] VALUES = {"patched", "tiktok", "blue", "green", "purple", "orange", "teal"};

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @After public void tearDown() throws Exception {
        setEveryStatus(false);
        Settings.LYNX_TEXT_PICK.resetToDefault();
    }

    private static void setEveryStatus(boolean on) throws Exception {
        for (Field field : SettingsStatus.class.getDeclaredFields()) {
            if (field.getType() == boolean.class && Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                field.setBoolean(null, on);
            }
        }
    }

    /** The Lynx text color row as the App page builds it, so a save goes where the setting reads it. */
    private static void onPage(WithRow body) throws Exception {
        try (var owner = Robolectric.buildActivity(
                app.morphe.extension.tiktok.captions.CaptionToolsTest.CaptionActivity.class).setup().visible()) {
            var activity = owner.get();
            Utils.setContext(activity);
            setEveryStatus(true);
            var fragment = new TikTokPreferenceFragment();
            Bundle arguments = new Bundle();
            arguments.putString("morphe_settings_section", "BEHAVIOR");
            fragment.setArguments(arguments);
            activity.getFragmentManager().beginTransaction()
                    .replace(android.R.id.content, fragment).commit();
            activity.getFragmentManager().executePendingTransactions();
            idle();
            Preference found = fragment.findPreference(Settings.LYNX_TEXT_PICK.key);
            assertTrue("Lynx text color is a " + found, found instanceof ColorPickPreference);
            body.check((ColorPickPreference) found);
        }
    }

    private interface WithRow {
        void check(ColorPickPreference row) throws Exception;
    }

    private static void onRow(ColorPickPreference.LandsOn landsOn, WithRow body) throws Exception {
        try (ActivityController<TestActivity> owner = Robolectric.buildActivity(TestActivity.class).setup().visible()) {
            TestActivity activity = owner.get();
            Utils.setContext(activity);
            var screen = activity.getPreferenceManager().createPreferenceScreen(activity);
            ColorPickPreference row = new ColorPickPreference(activity, "Lynx text color",
                    "The red words on TikTok's Lynx pages, like the suggested searches. As patched keeps the color picked while patching.",
                    Settings.LYNX_TEXT_PICK, LABELS, VALUES, landsOn);
            screen.addPreference(row);
            body.check(row);
        }
    }

    private static void tapRow(Preference row) throws Exception {
        java.lang.reflect.Method click = Preference.class.getDeclaredMethod("onClick");
        click.setAccessible(true);
        click.invoke(row);
        idle();
    }

    private static void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private static ListView openList(ColorPickPreference row) throws Exception {
        tapRow(row);
        AlertDialog list = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull("tapping the row opened nothing", list);
        assertTrue(list.isShowing());
        return list.getListView();
    }

    private static AlertDialog openEditor(ColorPickPreference row) throws Exception {
        ListView rows = openList(row);
        int custom = rows.getAdapter().getCount() - 1;
        rows.performItemClick(null, custom, custom);
        idle();
        AlertDialog editor = (AlertDialog) row.getDialog();
        assertNotNull("Custom did not open the editor", editor);
        assertTrue(editor.isShowing());
        return editor;
    }

    private static void type(ColorPickPreference row, String text) {
        row.getEditText().setText(text);
        idle();
    }

    private static TextView textStartingWith(View view, String start) {
        if (view instanceof TextView && !(view instanceof android.widget.EditText)
                && ((TextView) view).getText().toString().startsWith(start)) {
            return (TextView) view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                TextView found = textStartingWith(group.getChildAt(index), start);
                if (found != null) return found;
            }
        }
        return null;
    }

    @Test public void theListOffersAsPatchedThePresetsThenCustomAndAPickSaves() throws Exception {
        onPage(row -> {
            assertTrue(row.getSummary().toString(), row.getSummary().toString().contains("Current: As patched"));
            assertTrue(row.getSummary().toString(), row.getSummary().toString().contains("Restart TikTok"));
            ListView rows = openList(row);
            assertEquals(LABELS.length + 1, rows.getAdapter().getCount());
            for (int at = 0; at < LABELS.length; at++) {
                assertEquals(LABELS[at], String.valueOf(rows.getAdapter().getItem(at)));
            }
            assertEquals("Custom", String.valueOf(rows.getAdapter().getItem(LABELS.length)));
            assertEquals("As patched is marked", 0, rows.getCheckedItemPosition());

            rows.performItemClick(null, 2, 2);
            idle();
            assertNull("a pick opened the editor", row.getDialog());
            assertEquals("blue", Settings.LYNX_TEXT_PICK.get());
            assertTrue(row.getSummary().toString(), row.getSummary().toString().contains("Current: Blue"));
            assertEquals("the pick is marked next time", 2, openList(row).getCheckedItemPosition());
        });
    }

    @Test public void customOpensOnThePickedColorAndTheSlidersFollowWhatIsTyped() throws Exception {
        Settings.LYNX_TEXT_PICK.save("blue");
        onRow(null, row -> {
            openEditor(row);
            assertEquals("a preset opens on its own code", "#2D7FF9", row.getEditText().getText().toString());
            assertNotNull(row.swatch);
            assertEquals("#2D7FF9", String.valueOf(row.swatch.getContentDescription()));
            float[] hsv = new float[3];
            android.graphics.Color.colorToHSV(0xFF2D7FF9, hsv);
            assertEquals(Math.round(hsv[0]), row.hue.getProgress());
            assertEquals(98, row.brightness.getProgress());

            type(row, "#FF0000");
            assertEquals("#FF0000", String.valueOf(row.swatch.getContentDescription()));
            assertEquals(0, row.hue.getProgress());
            assertEquals(100, row.brightness.getProgress());

            type(row, "#123");
            assertNull("no color, no swatch name", row.swatch.getContentDescription());
            assertEquals("the sliders stay where they were", 100, row.brightness.getProgress());
        });
    }

    @Test public void movingASliderTypesItsColor() throws Exception {
        onRow(null, row -> {
            openEditor(row);
            type(row, "#FF0000");
            row.hue.setProgress(120);
            row.slid(true);
            assertEquals("#00FF00", row.getEditText().getText().toString());
            assertEquals("#00FF00", String.valueOf(row.swatch.getContentDescription()));
            assertEquals("the hue stays where it was moved", 120, row.hue.getProgress());

            row.brightness.setProgress(50);
            row.slid(false);
            assertEquals("#008000", row.getEditText().getText().toString());

            // A gray has no hue to move, so moving the hue gives it some color.
            type(row, "#808080");
            row.hue.setProgress(240);
            row.slid(true);
            Integer moved = AccentColors.parse(row.getEditText().getText().toString());
            assertNotNull(moved);
            int red = moved >> 16 & 0xFF;
            int green = moved >> 8 & 0xFF;
            int blue = moved & 0xFF;
            assertEquals(red, green);
            assertTrue(row.getEditText().getText().toString(), blue > red + 60);
        });
    }

    @Test public void aTypedCodeSavesAndAnythingElseIsRefusedWithTheEditorOpen() throws Exception {
        Settings.LYNX_TEXT_PICK.save("blue");
        onPage(row -> {
            AlertDialog editor = openEditor(row);
            type(row, "bluish");
            editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            idle();
            assertTrue("a refused code closed the editor", editor.isShowing());
            assertEquals("blue", Settings.LYNX_TEXT_PICK.get());
            assertNotNull("the reason isn't under the field",
                    textStartingWith(editor.getWindow().getDecorView(), "Type a color code of six hex digits"));

            type(row, "#00a0b0");
            editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            idle();
            assertFalse(editor.isShowing());
            assertEquals("#00a0b0", Settings.LYNX_TEXT_PICK.get());
            assertTrue(row.getSummary().toString(), row.getSummary().toString().contains("Current: #00A0B0"));
            assertEquals("a typed color marks Custom", LABELS.length, openList(row).getCheckedItemPosition());
        });
    }

    /** Accent color can only take the colors the build carries, so the editor says which one a code lands on. */
    @Test public void aRowThatCanOnlyComeCloseSaysWhereATypedColorLands() throws Exception {
        onRow(typed -> 0x1E3CC8, row -> {
            AlertDialog editor = openEditor(row);
            type(row, "#1020F0");
            assertEquals("the swatch shows what TikTok will", "#1E3CC8", String.valueOf(row.swatch.getContentDescription()));
            TextView note = textStartingWith(editor.getWindow().getDecorView(), "TikTok shows");
            assertNotNull(note);
            assertEquals("TikTok shows #1E3CC8, the closest color this build carries.", note.getText().toString());
            assertEquals(View.VISIBLE, note.getVisibility());

            type(row, "#1E3CC8");
            assertEquals("a color the build carries needs no note", View.GONE, note.getVisibility());
        });
    }
}
