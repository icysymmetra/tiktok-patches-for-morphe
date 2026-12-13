/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.inbox;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.preference.Preference;
import android.preference.PreferenceActivity;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.categories.InboxPreferenceCategory;
import app.morphe.extension.tiktok.theme.AccentColors;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Story ring color (#449). TikTok's story colors are theme attributes in a gradient, and its
 * resolver reads each one; a picked ring is the same kind of gradient holding an opaque color the
 * resolver hands back as it is.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class StoryRingColorTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** TikTok's ShaderParam: the gradient's colors and, when it has them, their stops. */
    public static final class ShaderParam {
        public final List<?> colorList;
        public final List<?> positionList;

        public ShaderParam(List<?> colorList, List<?> positionList) {
            this.colorList = colorList;
            this.positionList = positionList;
        }
    }

    /** TikTok's ColorConfig, with the same four public final fields and constructors. */
    public static final class ColorConfig {
        public final float alpha;
        public final boolean isShader;
        public final ShaderParam shaderParam;
        public final Integer singleColor;

        public ColorConfig() {
            this(false, null, null, 0f);
        }

        public ColorConfig(boolean isShader, Integer singleColor, ShaderParam shaderParam, float alpha) {
            this.isShader = isShader;
            this.singleColor = singleColor;
            this.shaderParam = shaderParam;
            this.alpha = alpha;
        }
    }

    public static final class TestActivity extends PreferenceActivity {
        @Override public void onCreate(android.os.Bundle state) {
            setTheme(android.R.style.Theme_Material_NoActionBar);
            super.onCreate(state);
        }
    }

    /** TikTok's own ring: three theme attributes from its app package. */
    private static ColorConfig stockRing(float alpha) {
        List<Integer> attributes = new ArrayList<>();
        Collections.addAll(attributes, 0x7f0602bf, 0x7f0602c0, 0x7f0602c1);
        return new ColorConfig(true, null, new ShaderParam(attributes, null), alpha);
    }

    @After public void tearDown() {
        Settings.STORY_RING_COLOR.resetToDefault();
        HookStatus.clear();
    }

    @Test public void tiktoksColorKeepsTikToksRing() {
        ColorConfig stock = stockRing(0f);
        assertSame(stock, StoryRingColor.ringColor(stock));
        assertTrue(HookStatus.report().isEmpty());
    }

    @Test public void aPickedColorComesBackAsAGradientOfThatColorAlone() {
        Settings.STORY_RING_COLOR.save("blue");
        ColorConfig stock = stockRing(0.5f);
        Object picked = StoryRingColor.ringColor(stock);

        assertTrue(picked instanceof ColorConfig);
        ColorConfig ring = (ColorConfig) picked;
        assertTrue("the ring stays a gradient, the only kind TikTok's ring painter reads", ring.isShader);
        assertNull(ring.singleColor);
        int blue = 0xFF000000 | AccentColors.PRESETS.get("blue");
        assertEquals(List.of(blue, blue, blue), ring.shaderParam.colorList);
        assertNull("TikTok spreads the stops itself", ring.shaderParam.positionList);
        assertEquals("TikTok's own alpha carries over", 0.5f, ring.alpha, 0f);
        assertTrue(HookStatus.report().contains("story ring: 1 found, 0 missing"));
    }

    @Test public void theResolverTakesOnlyOurColorsAsTheyAre() {
        assertFalse("an app theme attribute", StoryRingColor.ownColor(0x7f0602bf));
        assertFalse("an Android theme attribute", StoryRingColor.ownColor(0x01010036));
        assertFalse(StoryRingColor.ownColor(null));
        assertFalse("a see-through color is never one of ours", StoryRingColor.ownColor(0x002D7FF9));
        for (Map.Entry<String, Integer> preset : AccentColors.PRESETS.entrySet()) {
            Settings.STORY_RING_COLOR.save(preset.getKey());
            Integer picked = StoryRingColor.picked();
            assertNotNull(preset.getKey(), picked);
            assertTrue(preset.getKey(), StoryRingColor.ownColor(picked));
        }
    }

    @Test public void aRingTheExtensionCantRebuildIsLeftAsItIs() {
        Settings.STORY_RING_COLOR.save("green");
        Object odd = new Object();
        assertSame(odd, StoryRingColor.ringColor(odd));
        assertEquals(1, HookStatus.missing("story ring").size());
        assertNull(StoryRingColor.ringColor(null));
    }

    @Test public void theRowShowsOnlyWhereTheRingWasHooked() {
        boolean ring = SettingsStatus.storyRingColorEnabled;
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            SettingsStatus.storyRingColorEnabled = false;
            PreferenceScreen without = activity.getPreferenceManager().createPreferenceScreen(activity);
            new InboxPreferenceCategory(activity, without);
            assertNull(byTitle(without, "Story ring color"));

            SettingsStatus.storyRingColorEnabled = true;
            assertTrue(InboxPreferenceCategory.isAvailable());
            PreferenceScreen with = activity.getPreferenceManager().createPreferenceScreen(activity);
            new InboxPreferenceCategory(activity, with);
            Preference row = byTitle(with, "Story ring color");
            assertNotNull(row);
            assertEquals(Settings.STORY_RING_COLOR.key, row.getKey());
        } finally {
            SettingsStatus.storyRingColorEnabled = ring;
        }
    }

    private static Preference byTitle(PreferenceGroup group, String title) {
        List<Preference> found = new ArrayList<>();
        collect(group, title, found);
        assertTrue("rows titled " + title + ": " + found.size(), found.size() <= 1);
        return found.isEmpty() ? null : found.get(0);
    }

    private static void collect(PreferenceGroup group, String title, List<Preference> found) {
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference child = group.getPreference(i);
            if (child.getTitle() != null && title.contentEquals(child.getTitle())) found.add(child);
            if (child instanceof PreferenceGroup) collect((PreferenceGroup) child, title, found);
        }
    }
}
