package app.morphe.extension.tiktok.settings;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Looper;
import android.preference.Preference;
import android.preference.PreferenceScreen;
import android.preference.TwoStatePreference;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.preference.SectionHeadingPreference;
import app.morphe.extension.tiktok.settings.preference.TikTokPreferenceFragment;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * The settings screen in the look every Hush package shares (HushGram's SettingsDialog): the
 * grouped main page with its risk notice and tools, categories that open as pages of their own
 * with chips and Reset to defaults, the red mark on what TikTok can see, and the green restart
 * button. Everything is found by key and shown text, the way a reader finds it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "w480dp-h960dp-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SuppressWarnings("deprecation")
public class SettingsRedesignTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();
    private static final String RISK_NOTICE = "hushfeed_risk_notice";
    private static final String RISK_AGAIN = "hushfeed_risk_notice_again";
    private static final String RISK_LINE = "TikTok can see this.";
    private static final String RISK_TITLE = "About your TikTok account";
    private final Map<Field, Boolean> statuses = new LinkedHashMap<>();

    public static class ThemeActivity extends Activity {
        @Override public void onCreate(Bundle state) {
            setTheme(android.R.style.Theme_Material_NoActionBar);
            super.onCreate(state);
            // Where the settings screen's Undo bar goes, as TikTokActivityHook marks it.
            findViewById(android.R.id.content).setTag(
                    app.morphe.extension.tiktok.settings.preference.SettingsActionBanner.CONTENT_ROOT_TAG);
        }
    }

    @Before public void installEveryPatch() throws Exception {
        for (Field field : SettingsStatus.class.getDeclaredFields()) {
            if (field.getType() == boolean.class && Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                statuses.put(field, field.getBoolean(null));
                field.setBoolean(null, true);
            }
        }
    }

    @After public void restoreStatuses() throws Exception {
        for (var entry : statuses.entrySet()) entry.getKey().setBoolean(null, entry.getValue());
        Setting<?> dismissed = Setting.getSettingFromPath("hushfeed_risk_notice_dismissed");
        if (dismissed != null) dismissed.resetToDefault();
    }

    @Test public void theMainPageGroupsItsCategoriesAndEndsWithItsTools() throws Exception {
        try (var owner = Robolectric.buildActivity(ThemeActivity.class).setup().visible()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            TikTokPreferenceFragment home = attach(activity, null);
            PreferenceScreen screen = home.getPreferenceScreen();
            List<String> groups = new ArrayList<>();
            for (int index = 0; index < screen.getPreferenceCount(); index++) {
                Preference row = screen.getPreference(index);
                if (row instanceof SectionHeadingPreference) groups.add(String.valueOf(row.getTitle()));
            }
            assertEquals(Arrays.asList("Privacy", "Content", "Media and storage", "Look", "App"), groups);
            // Colors and language and Pause and diagnostics are categories of their own now.
            assertEquals("Colors and language", String.valueOf(home.findPreference("section_look").getTitle()));
            assertEquals("Pause and diagnostics",
                    String.valueOf(home.findPreference("section_diagnostics").getTitle()));
            ListView list = list(home);
            int report = positionOf(list, "action_report_problem");
            int export = positionOf(list, "action_export_settings");
            int restore = positionOf(list, "action_import_settings");
            int suspended = positionOf(list, "hushfeed_suspended");
            int support = positionOf(list, "action_support_hushfeed");
            assertTrue("Export settings isn't on the main page", export >= 0);
            assertEquals("Export settings", String.valueOf(home.findPreference("action_export_settings").getTitle()));
            assertEquals("Import settings", String.valueOf(home.findPreference("action_import_settings").getTitle()));
            assertTrue("the tools aren't in their order: report " + report + ", export " + export
                            + ", import " + restore + ", suspended " + suspended + ", support " + support,
                    report < export && export < restore && restore < suspended && suspended < support);
        }
    }

    @Test public void theRiskNoticeLeadsTheMainPageUntilGotIt() throws Exception {
        try (var owner = Robolectric.buildActivity(ThemeActivity.class).setup().visible()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            TikTokPreferenceFragment home = attach(activity, null);
            ListView list = list(home);
            int notice = positionOf(list, RISK_NOTICE);
            assertTrue("the risk notice isn't on the main page", notice >= 0);
            assertTrue("the risk notice sits under the search", notice < positionOf(list, "action_search_settings"));
            View card = rendered(list, notice);
            assertNotNull(findText(card, RISK_TITLE));
            View gotIt = card.findViewWithTag("hushfeed_risk_notice_got_it");
            assertNotNull("the notice has no Got it", gotIt);
            assertEquals("Got it", String.valueOf(((TextView) gotIt).getText()));
            assertTrue(gotIt.performClick());
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertNull("Got it left the notice up", home.findPreference(RISK_NOTICE));
            assertEquals(-1, positionOf(list, RISK_NOTICE));

            TikTokPreferenceFragment again = attach(activity, null);
            assertNull("the notice came back after Got it", again.findPreference(RISK_NOTICE));
        }
    }

    /**
     * After Got it, About Hushfeed still has the notice: its last row shows the same words in a
     * dialog and turns nothing back on. While the notice still shows, About has the row too.
     */
    @Test public void aboutReadsTheNoticeAgainAfterGotIt() throws Exception {
        try (var owner = Robolectric.buildActivity(ThemeActivity.class).setup().visible()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            Settings.RISK_NOTICE_DISMISSED.save(true);
            TikTokPreferenceFragment home = attach(activity, null);
            assertNull("the notice stays off the top", home.findPreference(RISK_NOTICE));
            Preference about = home.findPreference("hub_about");
            assertTrue(about.getOnPreferenceClickListener().onPreferenceClick(about));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Preference again = home.findPreference(RISK_AGAIN);
            assertNotNull("About has no row for the notice", again);
            assertSame("the row isn't in About", about, again.getParent());
            assertEquals(RISK_TITLE, String.valueOf(again.getTitle()));
            assertEquals("Read the warning from the top of these settings again", String.valueOf(again.getSummary()));
            assertFalse(again.isPersistent());
            assertTrue("the row isn't on screen in About", positionOf(list(home), RISK_AGAIN) >= 0);

            assertTrue(again.getOnPreferenceClickListener().onPreferenceClick(again));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            android.app.AlertDialog shown = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            assertNotNull("a tap showed nothing", shown);
            assertTrue(shown.isShowing());
            assertEquals(RISK_TITLE, String.valueOf(Shadows.shadowOf(shown).getTitle()));
            String message = String.valueOf(Shadows.shadowOf(shown).getMessage());
            assertTrue("not the notice's words: " + message,
                    message.startsWith("TikTok's terms don't allow changed versions of its app like this one")
                            && message.contains("so far nobody has reported an account banned for using Metra.")
                            && message.endsWith("Leave those off if you'd rather play it safe."));
            assertTrue("reading it again turned the notice back on", Settings.RISK_NOTICE_DISMISSED.get());
            assertNull(home.findPreference(RISK_NOTICE));
            shown.dismiss();

            Settings.RISK_NOTICE_DISMISSED.save(false);
            TikTokPreferenceFragment fresh = attach(activity, null);
            assertNotNull("the notice on top", fresh.findPreference(RISK_NOTICE));
            Preference freshAbout = fresh.findPreference("hub_about");
            assertTrue(freshAbout.getOnPreferenceClickListener().onPreferenceClick(freshAbout));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertNotNull("and About has it too", fresh.findPreference(RISK_AGAIN));
        } finally {
            Settings.RISK_NOTICE_DISMISSED.save(false);
        }
    }

    @Test public void whatTikTokCanSeeIsMarkedRedAndSaysSo() throws Exception {
        try (var owner = Robolectric.buildActivity(ThemeActivity.class).setup().visible()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            TikTokPreferenceFragment page = attach(activity, "PRIVACY");
            ListView list = list(page);
            View marked = rendered(list, positionOf(list, Settings.STOP_WATCH_HISTORY.key));
            TextView summary = marked.findViewById(android.R.id.summary);
            assertNotNull(summary);
            assertEquals(View.VISIBLE, summary.getVisibility());
            assertTrue("Keep videos out of Watch history doesn't say TikTok sees it: " + summary.getText(),
                    String.valueOf(summary.getText()).contains(RISK_LINE));
            ImageView icon = marked.findViewById(android.R.id.icon);
            assertNotNull("the marked switch has no mark", icon == null ? null : icon.getDrawable());
            assertEquals(View.VISIBLE, icon.getVisibility());

            View plain = rendered(list, positionOf(list, Settings.HIDE_VPN.key));
            TextView plainSummary = plain.findViewById(android.R.id.summary);
            assertFalse("Hide a VPN connection got the line TikTok-visible switches carry",
                    plainSummary != null && String.valueOf(plainSummary.getText()).contains(RISK_LINE));
        }
    }

    @Test public void aCategoryOpensAsAPageWithChipsAndBackReturnsToTheMainPage() throws Exception {
        try (var owner = Robolectric.buildActivity(ThemeActivity.class).setup().visible()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            TikTokPreferenceFragment home = attach(activity, null);
            ListView list = list(home);
            assertNull("chips show on the main page", home.getView().findViewWithTag("hushfeed_category_strip"));
            Preference playback = home.findPreference("section_playback");
            assertTrue(playback.getOnPreferenceClickListener().onPreferenceClick(playback));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertSame("the page replaced the settings fragment", home,
                    activity.getFragmentManager().findFragmentById(android.R.id.content));
            assertTrue("Playback's rows aren't on its page", positionOf(list, Settings.AUTO_ADVANCE.key) >= 0);
            assertEquals("the other categories stayed under Playback's page", -1, positionOf(list, "section_downloads"));
            assertEquals(-1, positionOf(list, "action_report_problem"));
            // The page is a filter over the whole list, so each row it draws has to be its own
            // and not the one at the same place on the main page.
            Preference autoAdvance = home.findPreference(Settings.AUTO_ADVANCE.key);
            TextView drawn = rendered(list, positionOf(list, Settings.AUTO_ADVANCE.key))
                    .findViewById(android.R.id.title);
            assertNotNull("Auto scroll's row has no title", drawn);
            assertEquals("the page drew another row in Auto scroll's place",
                    String.valueOf(autoAdvance.getTitle()), String.valueOf(drawn.getText()));

            View strip = home.getView().findViewWithTag("hushfeed_category_strip");
            assertNotNull("an open page has no chips", strip);
            View downloads = strip.findViewWithTag("section_downloads");
            assertNotNull("there's no Downloads chip", downloads);
            assertTrue(strip.findViewWithTag("section_playback").isSelected());
            assertTrue(downloads.performClick());
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertTrue("the chip didn't open Downloads", positionOf(list, "download_video_quality") >= 0);
            assertEquals("Playback's rows stayed on the Downloads page", -1, positionOf(list, Settings.AUTO_ADVANCE.key));

            ViewGroup toolbar = home.getView().findViewWithTag("hushfeed_toolbar");
            assertTrue(toolbar.getChildAt(0).performClick());
            activity.getFragmentManager().executePendingTransactions();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertFalse("Back on a page left settings", activity.isFinishing());
            assertTrue("Back didn't bring the categories back", positionOf(list, "section_playback") >= 0
                    && positionOf(list, "section_downloads") >= 0);
            assertEquals(-1, positionOf(list, "download_video_quality"));
            assertNull("chips stayed on the main page", home.getView().findViewWithTag("hushfeed_category_strip"));
        }
    }

    @Test public void resetToDefaultsPutsThePageBackAndUndoRestoresIt() throws Exception {
        try (var owner = Robolectric.buildActivity(ThemeActivity.class).setup().visible()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            Settings.AUTO_ADVANCE.save(true);
            Settings.FIT_VIDEO_TO_SCREEN.save(!Settings.FIT_VIDEO_TO_SCREEN.defaultValue);
            TikTokPreferenceFragment page = attach(activity, "PLAYBACK");
            Preference reset = page.findPreference("action_reset_page");
            assertNotNull("the page has no Reset to defaults", reset);
            assertEquals("Reset to defaults", String.valueOf(reset.getTitle()));
            ListView list = list(page);
            int last = -1;
            for (int position = 0; position < list.getAdapter().getCount(); position++) {
                if (list.getAdapter().getItem(position) instanceof Preference) last = position;
            }
            assertSame("Reset to defaults isn't the page's last row", reset, list.getAdapter().getItem(last));

            assertTrue(reset.getOnPreferenceClickListener().onPreferenceClick(reset));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(Settings.AUTO_ADVANCE.defaultValue, Settings.AUTO_ADVANCE.get());
            assertEquals(Settings.FIT_VIDEO_TO_SCREEN.defaultValue, Settings.FIT_VIDEO_TO_SCREEN.get());
            assertTrue(((TwoStatePreference) page.findPreference(Settings.AUTO_ADVANCE.key)).isChecked()
                    == Settings.AUTO_ADVANCE.defaultValue);
            View decor = activity.getWindow().getDecorView();
            TextView message = decor.findViewWithTag("hushfeed_settings_action_message");
            assertNotNull("the reset said nothing", message);
            assertEquals("Page reset to defaults", String.valueOf(message.getText()));
            TextView undo = decor.findViewWithTag("hushfeed_settings_action_button");
            assertEquals("Undo", String.valueOf(undo.getText()));
            assertTrue(undo.performClick());
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertTrue("Undo didn't put Auto scroll back", Settings.AUTO_ADVANCE.get());
            assertEquals(!Settings.FIT_VIDEO_TO_SCREEN.defaultValue, Settings.FIT_VIDEO_TO_SCREEN.get());

            // Undo also brought back anything an earlier test left off its default on this page,
            // so reset it once more; a reset right after a reset has nothing left to change.
            assertTrue(reset.getOnPreferenceClickListener().onPreferenceClick(reset));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertTrue(reset.getOnPreferenceClickListener().onPreferenceClick(reset));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            message = decor.findViewWithTag("hushfeed_settings_action_message");
            assertEquals("a reset left these off their defaults: " + offDefaults(list),
                    "This page is already at its defaults", String.valueOf(message.getText()));
        } finally {
            Settings.AUTO_ADVANCE.resetToDefault();
            Settings.FIT_VIDEO_TO_SCREEN.resetToDefault();
        }
    }

    @Test public void aPendingRestartIsAGreenTapToApplyButton() throws Exception {
        try (var owner = Robolectric.buildActivity(ThemeActivity.class).setup().visible()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            Settings.FOLDABLE_SPLIT_VIEW.save(false);
            TikTokPreferenceFragment page = attach(activity, "BEHAVIOR");
            ((TwoStatePreference) page.findPreference(Settings.FOLDABLE_SPLIT_VIEW.key)).setChecked(true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            ListView list = list(page);
            int position = positionOf(list, "hushfeed_restart_pending");
            assertTrue("a restart-gated switch owes no restart", position >= 0);
            TextView button = rendered(list, position).findViewWithTag("hushfeed_restart_pending_row");
            assertNotNull(button);
            assertEquals("Tap to apply changes", String.valueOf(button.getText()));
            Drawable background = button.getBackground();
            assertTrue("the button has no ripple", background instanceof RippleDrawable);
            Drawable surface = ((RippleDrawable) background).getDrawable(0);
            assertTrue(surface instanceof GradientDrawable);
            assertEquals("the button isn't green", 0xFF2E7D32,
                    ((GradientDrawable) surface).getColor().getDefaultColor());
            Drawable[] ends = button.getCompoundDrawablesRelative();
            assertNotNull("the button has no restart glyph", ends[0]);
            assertNotNull("the button has no chevron", ends[2]);
            assertTrue(String.valueOf(button.getContentDescription()).startsWith("Tap to apply changes"));
        } finally {
            Settings.FOLDABLE_SPLIT_VIEW.resetToDefault();
        }
    }

    @Test public void theSuspendedStepsOpenInPlaceAndLinkToTikToksHelp() throws Exception {
        try (var owner = Robolectric.buildActivity(ThemeActivity.class).setup().visible()) {
            Activity activity = owner.get();
            Utils.setContext(activity);
            TikTokPreferenceFragment home = attach(activity, null);
            ListView list = list(home);
            Preference suspended = home.findPreference("hushfeed_suspended");
            assertNotNull("there's no If your account gets suspended row", suspended);
            assertEquals("If your account gets suspended", String.valueOf(suspended.getTitle()));
            assertEquals(-1, positionOf(list, "hushfeed_suspended_steps"));
            assertTrue(suspended.getOnPreferenceClickListener().onPreferenceClick(suspended));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertSame(home, activity.getFragmentManager().findFragmentById(android.R.id.content));
            int steps = positionOf(list, "hushfeed_suspended_steps");
            assertEquals("the steps don't open right under the row", positionOf(list, "hushfeed_suspended") + 1, steps);
            Preference help = home.findPreference("hushfeed_suspended_help");
            assertEquals("TikTok's help page for banned accounts", String.valueOf(help.getTitle()));
            assertTrue(help.getOnPreferenceClickListener().onPreferenceClick(help));
            Intent opened = Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull("the help link opened nothing", opened);
            assertEquals(Intent.ACTION_VIEW, opened.getAction());
            assertEquals("https://support.tiktok.com/en/safety-hc/account-and-user-safety/content-violations-and-bans",
                    String.valueOf(opened.getData()));
        }
    }

    private static TikTokPreferenceFragment attach(Activity activity, String section) {
        TikTokPreferenceFragment fragment = new TikTokPreferenceFragment();
        if (section != null) {
            Bundle arguments = new Bundle();
            arguments.putString("morphe_settings_section", section);
            fragment.setArguments(arguments);
        }
        activity.getFragmentManager().beginTransaction().replace(android.R.id.content, fragment).commit();
        activity.getFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return fragment;
    }

    private static ListView list(TikTokPreferenceFragment fragment) {
        return fragment.getView().findViewById(android.R.id.list);
    }

    /** The settings behind the list's rows that aren't at their defaults, for a failure message. */
    private static List<String> offDefaults(ListView list) {
        List<String> off = new ArrayList<>();
        for (int position = 0; position < list.getAdapter().getCount(); position++) {
            Object item = list.getAdapter().getItem(position);
            if (!(item instanceof Preference) || ((Preference) item).getKey() == null) continue;
            Setting<?> setting = Setting.getSettingFromPath(((Preference) item).getKey());
            if (setting != null && !java.util.Objects.equals(setting.savedValue(), setting.defaultValue)) {
                off.add(setting.key + "=" + setting.savedValue());
            }
        }
        return off;
    }

    private static int positionOf(ListView list, String key) {
        for (int position = 0; position < list.getAdapter().getCount(); position++) {
            Object item = list.getAdapter().getItem(position);
            if (item instanceof Preference && key.equals(((Preference) item).getKey())) return position;
        }
        return -1;
    }

    private static View rendered(ListView list, int position) {
        assertTrue("the row isn't in the list", position >= 0);
        list.setSelectionFromTop(position, 0);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        View row = list.getChildAt(position - list.getFirstVisiblePosition());
        assertNotNull("the row didn't render", row);
        return row;
    }

    private static TextView findText(View view, String text) {
        if (view instanceof TextView && text.equals(String.valueOf(((TextView) view).getText()))) {
            return (TextView) view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findText(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }
}
