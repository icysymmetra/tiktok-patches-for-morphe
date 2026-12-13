/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.settings.preference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.preference.Preference;
import android.preference.PreferenceActivity;
import android.preference.PreferenceScreen;
import android.view.View;
import android.widget.CheckBox;

import java.util.EnumSet;
import java.util.List;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.inbox.NoticeKinds;
import app.morphe.extension.tiktok.inbox.NoticeKinds.Kind;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.categories.InboxPreferenceCategory;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** #558: the notification kind checklist shows its kinds, saves the ticked ones and keeps a word it doesn't offer. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class NoticeKindChecklistTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    public static class Host extends Activity {}

    @After public void reset() {
        Settings.BADGE_HIDDEN_KINDS.resetToDefault();
        Settings.INBOX_HIDDEN_KINDS.resetToDefault();
    }

    @Test public void theTickedKindsSaveInTheListsOrderAfterAWordItDoesNotOffer() {
        List<Kind> offered = NoticeKinds.BADGE_KINDS;
        assertEquals("", NoticeKindChecklistPreference.buildPicks("", offered, EnumSet.noneOf(Kind.class)));
        assertEquals("likes, live", NoticeKindChecklistPreference.buildPicks("", offered, EnumSet.of(Kind.LIVE, Kind.LIKES)));
        assertEquals("a pick the list doesn't offer stays", "messages, other",
                NoticeKindChecklistPreference.buildPicks("messages, live", offered, EnumSet.of(Kind.OTHER)));
        assertEquals("an unknown word stays once", "Shop, comments",
                NoticeKindChecklistPreference.buildPicks("Shop,shop\nLIKES", offered, EnumSet.of(Kind.COMMENTS)));
    }

    public static final class PageHost extends PreferenceActivity {
        @Override public void onCreate(android.os.Bundle state) {
            setTheme(android.R.style.Theme_Material_NoActionBar);
            super.onCreate(state);
        }
    }

    /** The row is on the Inbox page only when both hooks landed, and it alone opens the page. */
    @Test public void theInboxPageCarriesTheRowOnlyWhenTheHooksLanded() {
        boolean before = SettingsStatus.badgeKindsEnabled;
        try (var controller = Robolectric.buildActivity(PageHost.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            SettingsStatus.badgeKindsEnabled = false;
            PreferenceScreen without = activity.getPreferenceManager().createPreferenceScreen(activity);
            new InboxPreferenceCategory(activity, without);
            assertNull(without.findPreference("badge_kind_checklist"));

            SettingsStatus.badgeKindsEnabled = true;
            assertTrue(InboxPreferenceCategory.isAvailable());
            PreferenceScreen with = activity.getPreferenceManager().createPreferenceScreen(activity);
            new InboxPreferenceCategory(activity, with);
            Preference row = with.findPreference("badge_kind_checklist");
            assertTrue(row instanceof NoticeKindChecklistPreference);
            assertEquals("Leave out of the Inbox badge", row.getTitle().toString());
        } finally {
            SettingsStatus.badgeKindsEnabled = before;
        }
    }

    /** #558: Keep out of the Inbox sits with the row switches, so only the row hooks bring it. */
    @Test public void theInboxPageCarriesKeepOutOfTheInboxWithTheRowHooks() {
        boolean before = SettingsStatus.inboxFilterEnabled;
        try (var controller = Robolectric.buildActivity(PageHost.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            SettingsStatus.inboxFilterEnabled = false;
            PreferenceScreen without = activity.getPreferenceManager().createPreferenceScreen(activity);
            new InboxPreferenceCategory(activity, without);
            assertNull(without.findPreference("inbox_kind_checklist"));

            SettingsStatus.inboxFilterEnabled = true;
            PreferenceScreen with = activity.getPreferenceManager().createPreferenceScreen(activity);
            new InboxPreferenceCategory(activity, with);
            Preference row = with.findPreference("inbox_kind_checklist");
            assertTrue(row instanceof NoticeKindChecklistPreference);
            assertEquals("Keep out of the Inbox", row.getTitle().toString());

            Settings.INBOX_HIDDEN_KINDS.save("live");
            View root = ((NoticeKindChecklistPreference) row).onCreateDialogView();
            assertTrue(((CheckBox) root.findViewWithTag("notice_kind_live")).isChecked());
            assertFalse(((CheckBox) root.findViewWithTag("notice_kind_other")).isChecked());
            assertNull("chats have Hide conversations", root.findViewWithTag("notice_kind_messages"));
        } finally {
            SettingsStatus.inboxFilterEnabled = before;
        }
    }

    @Test public void theDialogTicksTheSavedKindsAndOffersNoMessages() {
        Settings.BADGE_HIDDEN_KINDS.save("live, other");
        try (var owner = Robolectric.buildActivity(Host.class).setup()) {
            Utils.setContext(owner.get());
            NoticeKindChecklistPreference checklist = new NoticeKindChecklistPreference(owner.get(),
                    "badge_kind_checklist", "Leave out of the Inbox badge", "Summary",
                    Settings.BADGE_HIDDEN_KINDS, NoticeKinds.BADGE_KINDS);
            View root = checklist.onCreateDialogView();

            CheckBox live = root.findViewWithTag("notice_kind_live");
            CheckBox likes = root.findViewWithTag("notice_kind_likes");
            assertTrue(live.isChecked());
            assertTrue(((CheckBox) root.findViewWithTag("notice_kind_other")).isChecked());
            assertFalse(likes.isChecked());
            assertEquals("Likes", likes.getText().toString());
            assertEquals("System and other notices", ((CheckBox) root.findViewWithTag("notice_kind_other")).getText().toString());
            assertNull("messages aren't offered for the badge", root.findViewWithTag("notice_kind_messages"));
        }
    }
}
