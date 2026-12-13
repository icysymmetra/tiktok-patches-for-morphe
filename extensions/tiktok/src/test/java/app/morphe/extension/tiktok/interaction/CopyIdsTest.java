package app.morphe.extension.tiktok.interaction;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ss.android.ugc.aweme.profile.model.User;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowToast;

import java.util.List;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.SignedInUser;
import app.morphe.extension.tiktok.profile.LocalOtherProfileEditor;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 28, qualifiers = "en")
public class CopyIdsTest {
    private ActivityController<Activity> owner;
    private Activity activity;
    private boolean previousSetting, previousStatus;

    /** A video's share package, with the members the extension reads by name. */
    public static class VideoPackage {
        public String itemType = "aweme";
        public Video aweme;
    }

    public static final class Video {
        public String aid;

        public String getAid() { return aid; }
    }

    public static class ProfilePackage {
        public String itemType = "user";
        public User user;
    }

    @Before public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        previousSetting = Settings.COPY_IDS.get();
        previousStatus = SettingsStatus.copyIdsEnabled;
        Settings.COPY_IDS.save(true);
        SettingsStatus.copyIdsEnabled = true;
        owner = Robolectric.buildActivity(Activity.class).setup();
        activity = owner.get();
    }

    @After public void tearDown() {
        Settings.COPY_IDS.save(previousSetting);
        SettingsStatus.copyIdsEnabled = previousStatus;
        Settings.ACCOUNT_FACTS.resetToDefault();
        Settings.COUNTRY_ON_PROFILES.resetToDefault();
        Settings.COPY_SHEETS.resetToDefault();
        Utils.setActivity(null);
        CopyIds.onSharePackage(null);
        if (owner != null) owner.close();
    }

    @Test public void aProfileSheetCopiesTheUsernameAndUserIdAndAVideoSheetItsId() {
        List<CopyIds.Target> profile = CopyIds.targetsOf(profile("6812345678901234567", "nasa"));
        assertEquals(2, profile.size());
        assertEquals(CopyIds.COPY_USERNAME, profile.get(0).label);
        assertEquals("nasa", profile.get(0).text);
        assertEquals(CopyIds.COPY_USER_ID, profile.get(1).label);
        assertEquals("6812345678901234567", profile.get(1).text);

        List<CopyIds.Target> video = CopyIds.targetsOf(video("7312345678901234567"));
        assertEquals(1, video.size());
        assertEquals(CopyIds.COPY_VIDEO_ID, video.get(0).label);
        assertEquals("7312345678901234567", video.get(0).text);

        assertTrue("a profile without an account", CopyIds.targetsOf(new ProfilePackage()).isEmpty());
        assertTrue("a sheet for something else", CopyIds.targetsOf(new Object()).isEmpty());
        assertTrue(CopyIds.targetsOf(null).isEmpty());
    }

    @Test public void longPressingTheBioCopiesWhatItWasBoundWith() {
        TextView bio = new TextView(activity);
        bio.setText("Exploring the universe... more");
        activity.setContentView(bio);

        CopyIds.onBio(bio, "Exploring the universe and our home planet");
        assertTrue(bio.performLongClick());
        assertEquals("Exploring the universe and our home planet", clip());
        assertEquals("Bio copied", ShadowToast.getTextOfLatestToast());

        Settings.COPY_IDS.save(false);
        clipboard().setPrimaryClip(android.content.ClipData.newPlainText("before", "before"));
        assertFalse("the switch is read at the press", bio.performLongClick());
        assertEquals("before", clip());
    }

    @Test public void anOffSwitchLeavesTheBioAlone() {
        Settings.COPY_IDS.save(false);
        TextView bio = new TextView(activity);
        CopyIds.onBio(bio, "Hello");
        assertFalse(bio.isLongClickable());
    }

    @Test public void theSheetGetsAButtonRowThatMovesTheActionsUpAndGoesAwayAgain() {
        FrameLayout panel = panel();
        View actions = panel.getChildAt(0);

        CopyIds.onSharePackage(profile("6812345678901234567", "nasa"));
        CopyIds.onSharePanel(panel);
        idle();

        assertEquals(2, panel.getChildCount());
        LinearLayout row = (LinearLayout) panel.getChildAt(1);
        assertEquals(CopyIds.ROW_TAG, row.getTag());
        assertEquals(2, row.getChildCount());
        assertEquals("Copy username", ((TextView) row.getChildAt(0)).getText().toString());
        int moved = ((ViewGroup.MarginLayoutParams) actions.getLayoutParams()).bottomMargin;
        assertTrue("the action list makes room for the row", moved > 0);

        assertTrue(row.getChildAt(1).performClick());
        assertEquals("6812345678901234567", clip());
        assertEquals("User ID copied", ShadowToast.getTextOfLatestToast());

        // The same panel attached again for a video reuses the row.
        CopyIds.onSharePackage(video("7312345678901234567"));
        CopyIds.onSharePanel(panel);
        idle();
        assertEquals(2, panel.getChildCount());
        assertEquals(1, row.getChildCount());
        assertEquals("Copy video ID", ((TextView) row.getChildAt(0)).getText().toString());
        assertTrue(row.getChildAt(0).performClick());
        assertEquals("7312345678901234567", clip());
        assertEquals("Video ID copied", ShadowToast.getTextOfLatestToast());

        // A sheet with nothing to copy hides the row and gives the actions their margin back.
        CopyIds.onSharePackage(new Object());
        CopyIds.onSharePanel(panel);
        idle();
        assertEquals(View.GONE, row.getVisibility());
        assertEquals(0, ((ViewGroup.MarginLayoutParams) actions.getLayoutParams()).bottomMargin);
    }

    @Test public void aProfileSheetWithoutActionsGetsTheRowUnderItsApps() {
        LinearLayout sheet = new LinearLayout(activity);
        FrameLayout apps = frame("Copy link");
        sheet.addView(apps);
        activity.setContentView(sheet);

        CopyIds.onSharePackage(profile("6812345678901234567", "nasa"));
        CopyIds.onAppsPanel(apps);
        idle();

        assertEquals(2, apps.getChildCount());
        LinearLayout row = (LinearLayout) apps.getChildAt(1);
        assertEquals(View.VISIBLE, row.getVisibility());
        assertEquals("Copy username", ((TextView) row.getChildAt(0)).getText().toString());
        assertEquals("Copy user ID", ((TextView) row.getChildAt(1)).getText().toString());
        assertTrue("the apps make room for the row",
                ((ViewGroup.MarginLayoutParams) apps.getChildAt(0).getLayoutParams()).bottomMargin > 0);
    }

    @Test public void aSheetWithActionsKeepsTheRowThereEvenWhenTheAppsCameFirst() {
        LinearLayout sheet = new LinearLayout(activity);
        FrameLayout apps = frame("Copy link");
        sheet.addView(apps);
        activity.setContentView(sheet);
        CopyIds.onSharePackage(video("7312345678901234567"));
        CopyIds.onAppsPanel(apps);
        idle();
        assertEquals("no action panel yet, so the apps show it", View.VISIBLE, apps.getChildAt(1).getVisibility());

        FrameLayout actions = frame("Report");
        sheet.addView(actions);
        CopyIds.onSharePanel(actions);
        idle();
        assertEquals(View.GONE, apps.getChildAt(1).getVisibility());
        assertEquals(0, ((ViewGroup.MarginLayoutParams) apps.getChildAt(0).getLayoutParams()).bottomMargin);
        assertEquals(2, actions.getChildCount());
        assertEquals("Copy video ID", ((TextView) ((LinearLayout) actions.getChildAt(1)).getChildAt(0)).getText().toString());

        // The apps panel attached again in the same sheet leaves the row to the actions.
        CopyIds.onAppsPanel(apps);
        idle();
        assertEquals(View.GONE, apps.getChildAt(1).getVisibility());
        assertEquals(View.VISIBLE, actions.getChildAt(1).getVisibility());
    }

    @Test public void anOffSwitchAddsNoRow() {
        Settings.COPY_IDS.save(false);
        FrameLayout panel = panel();
        CopyIds.onSharePackage(video("7312345678901234567"));
        CopyIds.onSharePanel(panel);
        idle();
        assertEquals(1, panel.getChildCount());
        assertEquals(0, ((ViewGroup.MarginLayoutParams) panel.getChildAt(0).getLayoutParams()).bottomMargin);
    }

    @Test public void accountFactsAddsItsOwnButtonToProfileSheetsOnly() {
        Settings.ACCOUNT_FACTS.save(true);
        List<CopyIds.Target> profile = CopyIds.targetsOf(profile("6812345678901234567", "nasa"));
        assertEquals(3, profile.size());
        assertEquals(AccountFacts.SHOW_FACTS, profile.get(2).label);
        assertNotNull(profile.get(2).action);
        assertTrue("a video sheet has no account facts",
                CopyIds.targetsOf(video("7312345678901234567")).size() == 1);

        Settings.COPY_IDS.save(false);
        profile = CopyIds.targetsOf(profile("6812345678901234567", "nasa"));
        assertEquals("the facts stand without the copy buttons", 1, profile.size());
        assertEquals(AccountFacts.SHOW_FACTS, profile.get(0).label);
        assertTrue(CopyIds.targetsOf(video("7312345678901234567")).isEmpty());

        Settings.ACCOUNT_FACTS.save(false);
        assertTrue(CopyIds.targetsOf(profile("6812345678901234567", "nasa")).isEmpty());
    }

    @Test public void accountCountryAddsItsButtonAfterTheFactsOnProfileSheetsOnly() {
        assertEquals("off by default", 2, CopyIds.targetsOf(profile("6812345678901234567", "nasa")).size());
        Settings.COUNTRY_ON_PROFILES.save(true);
        Settings.ACCOUNT_FACTS.save(true);
        List<CopyIds.Target> profile = CopyIds.targetsOf(profile("6812345678901234567", "nasa"));
        assertEquals(4, profile.size());
        assertEquals(AccountFacts.SHOW_FACTS, profile.get(2).label);
        assertEquals(CopyIds.SHOW_COUNTRY, profile.get(3).label);
        assertNotNull(profile.get(3).action);
        assertEquals(1, CopyIds.targetsOf(video("7312345678901234567")).size());

        Settings.ACCOUNT_FACTS.save(false);
        Settings.COPY_IDS.save(false);
        profile = CopyIds.targetsOf(profile("6812345678901234567", "nasa"));
        assertEquals("the button stands without the copy buttons", 1, profile.size());
        assertEquals(CopyIds.SHOW_COUNTRY, profile.get(0).label);
        assertTrue("a profile without an account id", CopyIds.targetsOf(profile(null, "nasa")).isEmpty());

        FrameLayout panel = panel();
        CopyIds.onSharePackage(profile("6812345678901234567", "nasa"));
        CopyIds.onSharePanel(panel);
        idle();
        LinearLayout row = (LinearLayout) panel.getChildAt(1);
        assertEquals(1, row.getChildCount());
        assertEquals("Account country", ((TextView) row.getChildAt(0)).getText().toString());
    }

    @Test public void theFactsButtonOpensTheSheetAndCopyTakesItAll() {
        Settings.ACCOUNT_FACTS.save(true);
        Utils.setActivity(activity);
        ProfilePackage nasa = profile("6812345678901234567", "nasa");
        nasa.user.region = "US";
        nasa.user.isSecret = true;
        FrameLayout panel = panel();
        CopyIds.onSharePackage(nasa);
        CopyIds.onSharePanel(panel);
        idle();

        LinearLayout row = (LinearLayout) panel.getChildAt(1);
        assertEquals(3, row.getChildCount());
        TextView facts = (TextView) row.getChildAt(2);
        assertEquals("Account facts", facts.getText().toString());
        clipboard().setPrimaryClip(android.content.ClipData.newPlainText("before", "before"));
        assertTrue(facts.performClick());
        assertEquals("the button opens the sheet rather than copying", "before", clip());

        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        assertEquals("@nasa", Shadows.shadowOf(dialog).getTitle().toString());
        String message = Shadows.shadowOf(dialog).getMessage().toString();
        assertTrue(message, message.contains("Region: United States (US)"));
        assertTrue(message, message.contains("Private account: Yes"));

        assertTrue(dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick());
        idle();
        assertEquals(message, clip());
        assertEquals("Account facts copied", ShadowToast.getTextOfLatestToast());
    }

    @Test public void withSheetsOnACopyButtonShowsTheValueFirstAndCopyCopiesIt() {
        Settings.COPY_SHEETS.save(true);
        Utils.setActivity(activity);
        FrameLayout panel = panel();
        CopyIds.onSharePackage(profile("6812345678901234567", "nasa"));
        CopyIds.onSharePanel(panel);
        idle();
        LinearLayout row = (LinearLayout) panel.getChildAt(1);
        TextView username = (TextView) row.getChildAt(0);
        assertEquals("Copy username", username.getText().toString());

        clipboard().setPrimaryClip(android.content.ClipData.newPlainText("before", "before"));
        ShadowToast.reset();
        assertTrue(username.performClick());
        idle();
        assertEquals("the button opens the sheet rather than copying", "before", clip());
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        assertEquals("Username", Shadows.shadowOf(dialog).getTitle().toString());
        List<View> values = tagged(dialog.getWindow().getDecorView(), AccountFacts.BAR_VALUE);
        assertEquals(1, values.size());
        TextView value = (TextView) values.get(0);
        assertEquals("nasa", value.getText().toString());
        assertTrue("part of a value can be selected", value.isTextSelectable());
        assertEquals("the sheet sits at the bottom", android.view.Gravity.BOTTOM,
                dialog.getWindow().getAttributes().gravity & android.view.Gravity.VERTICAL_GRAVITY_MASK);
        assertEquals("Close", dialog.getButton(AlertDialog.BUTTON_NEGATIVE).getText().toString());

        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        idle();
        assertEquals("nasa", clip());
        assertEquals("Username copied", ShadowToast.getTextOfLatestToast());
        assertFalse("Copy closes the sheet", dialog.isShowing());

        // A video's button does the same with its ID.
        CopyIds.onSharePackage(video("7312345678901234567"));
        CopyIds.onSharePanel(panel);
        idle();
        assertTrue(row.getChildAt(0).performClick());
        idle();
        AlertDialog video = ShadowAlertDialog.getLatestAlertDialog();
        assertEquals("Video ID", Shadows.shadowOf(video).getTitle().toString());
        video.dismiss();
    }

    @Test public void sheetsFollowCopyBioAndIdsWhenItIsOff() {
        Settings.COPY_SHEETS.save(true);
        assertTrue(CopySheet.enabled());
        Settings.COPY_IDS.save(false);
        assertFalse("the row is greyed out under an off parent, so it does nothing", CopySheet.enabled());
    }

    @Test public void withSheetsOnTheFactsSitAtTheBottomWithACopyOnEachLine() {
        Settings.ACCOUNT_FACTS.save(true);
        Settings.COPY_SHEETS.save(true);
        Utils.setActivity(activity);
        ProfilePackage nasa = profile("6812345678901234567", "nasa");
        nasa.user.region = "US";
        nasa.user.isSecret = true;
        FrameLayout panel = panel();
        CopyIds.onSharePackage(nasa);
        CopyIds.onSharePanel(panel);
        idle();
        LinearLayout row = (LinearLayout) panel.getChildAt(1);
        assertTrue(row.getChildAt(2).performClick());
        idle();

        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        assertEquals("@nasa", Shadows.shadowOf(dialog).getTitle().toString());
        assertEquals(android.view.Gravity.BOTTOM,
                dialog.getWindow().getAttributes().gravity & android.view.Gravity.VERTICAL_GRAVITY_MASK);
        View root = dialog.getWindow().getDecorView();
        List<View> values = tagged(root, AccountFacts.BAR_VALUE);
        List<View> copies = tagged(root, AccountFacts.LINE_COPY);
        assertTrue(values.size() > 2);
        assertEquals("a Copy on every line", values.size(), copies.size());

        View regionCopy = null;
        for (int index = 0; index < values.size(); index++) {
            if ("United States (US)".equals(((TextView) values.get(index)).getText().toString())) {
                regionCopy = copies.get(index);
            }
        }
        assertNotNull("the region line", regionCopy);
        assertEquals("Copy", ((TextView) regionCopy).getText().toString());
        assertFalse("a plain line is no button itself, its Copy is",
                ((View) regionCopy.getParent()).isClickable());
        ShadowToast.reset();
        assertTrue(regionCopy.performClick());
        idle();
        assertEquals("United States (US)", clip());
        assertEquals("Copied to the clipboard", ShadowToast.getTextOfLatestToast());

        TextView copyAll = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        assertEquals("Copy all", copyAll.getText().toString());
        assertTrue(copyAll.performClick());
        idle();
        assertTrue(clip(), clip().contains("Region: United States (US)"));
        assertTrue(clip(), clip().contains("Private account: Yes"));
        assertEquals("Account facts copied", ShadowToast.getTextOfLatestToast());
    }

    private static List<View> tagged(View view, String tag) {
        List<View> found = new java.util.ArrayList<>();
        collect(view, tag, found);
        return found;
    }

    private static void collect(View view, String tag, List<View> found) {
        if (tag.equals(view.getTag())) found.add(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) collect(group.getChildAt(index), tag, found);
        }
    }

    @Test public void somethingOtherThanTheFrameIsLeftAlone() {
        LinearLayout notAPanel = new LinearLayout(activity);
        CopyIds.onSharePackage(video("7312345678901234567"));
        CopyIds.onSharePanel(notAPanel);
        CopyIds.onSharePanel(null);
        idle();
        assertEquals(0, notAPanel.getChildCount());
        assertNull(notAPanel.getTag());
    }

    private FrameLayout panel() {
        FrameLayout panel = frame("Report");
        activity.setContentView(panel);
        return panel;
    }

    /** A panel holding one list, standing in for TikTok's action or apps list. */
    private FrameLayout frame(String label) {
        FrameLayout panel = new FrameLayout(activity);
        TextView list = new TextView(activity);
        list.setText(label);
        panel.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return panel;
    }

    /** The LIVE card's user, with the members the extension reads by name. */
    public static final class LiveUser {
        public String username = "nasa_fan";
        public String nickName = "Space Fan";
        public String idStr = "6812345678901234567";

        public String getUsername() { return username; }
        public String getNickName() { return nickName; }
        public String getIdStr() { return idStr; }
    }

    private TextView liveLine(String text) {
        TextView line = new TextView(activity);
        line.setText(text);
        line.setWidth(600);
        line.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.AT_MOST));
        line.layout(0, 0, 600, 80);
        return line;
    }

    @Test public void theLiveCardCopiesItsBioItsNameAndTheUserIdOnALongPress() {
        TextView bio = liveLine("hello");
        TextView name = liveLine("Space Fan");
        TextView handle = liveLine("nasa_fan");

        CopyIds.onLiveUser(new LiveUser());
        CopyIds.onLiveBio(bio, (char) 0x200e + "I love space" + (char) 0x200f);
        CopyIds.onLiveText(name, "Space Fan");
        CopyIds.onLiveText(handle, "nasa_fan");

        assertTrue(bio.performLongClick());
        assertEquals("I love space", clip());
        assertEquals("Bio copied", ShadowToast.getTextOfLatestToast());
        assertTrue(name.performLongClick());
        assertEquals("Space Fan", clip());
        assertEquals("Name copied", ShadowToast.getTextOfLatestToast());
        assertTrue(handle.performLongClick());
        assertEquals("6812345678901234567", clip());
        assertEquals("User ID copied", ShadowToast.getTextOfLatestToast());
    }

    @Test public void theCopyMarkByTheUsernameCopiesItAndATapElsewhereGoesToTikTok() {
        TextView handle = liveLine("nasa_fan");
        CopyIds.onLiveUser(new LiveUser());
        CopyIds.onLiveText(handle, "nasa_fan");
        assertNotNull(handle.getCompoundDrawablesRelative()[2]);

        long now = android.os.SystemClock.uptimeMillis();
        android.view.MotionEvent middleDown = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, 100f, 40f, 0);
        assertFalse("a tap on the text isn't taken", CopyIds.markHit(handle, middleDown));
        middleDown.recycle();

        android.view.MotionEvent down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, 590f, 40f, 0);
        android.view.MotionEvent up = android.view.MotionEvent.obtain(now, now + 40, android.view.MotionEvent.ACTION_UP, 590f, 40f, 0);
        assertTrue(handle.dispatchTouchEvent(down));
        assertTrue(handle.dispatchTouchEvent(up));
        down.recycle();
        up.recycle();
        assertEquals("nasa_fan", clip());
        assertEquals("Username copied", ShadowToast.getTextOfLatestToast());
    }

    @Test public void theLiveCardIsLeftAloneWhenOffOrForTextThatIsNotTheUsers() {
        TextView other = liveLine("Join");
        TextView bio = liveLine("hello");
        CopyIds.onLiveUser(new LiveUser());
        CopyIds.onLiveText(other, "Join");
        assertFalse(other.isLongClickable());
        assertNull(other.getCompoundDrawablesRelative()[2]);
        CopyIds.onLiveBio(bio, "   ");
        assertFalse(bio.isLongClickable());

        Settings.COPY_IDS.save(false);
        TextView name = liveLine("Space Fan");
        CopyIds.onLiveText(name, "Space Fan");
        CopyIds.onLiveBio(bio, "A bio");
        assertFalse(name.isLongClickable());
        assertFalse(bio.isLongClickable());
    }

    @Test public void aProfileSheetCopiesTheDisplayNameToo() {
        ProfilePackage sharePackage = profile("6812345678901234567", "fang_yuan01010");
        sharePackage.user.nickname = "Fang Yuan";

        List<CopyIds.Target> targets = CopyIds.targetsOf(sharePackage);

        assertEquals(3, targets.size());
        assertEquals(CopyIds.COPY_NAME, targets.get(0).label);
        assertEquals("Fang Yuan", targets.get(0).text);
        assertEquals(CopyIds.NAME_COPIED, targets.get(0).toast);
        assertEquals(CopyIds.COPY_USERNAME, targets.get(1).label);
        assertEquals("fang_yuan01010", targets.get(1).text);
    }

    /** #549: Save whole profile sits last on a profile's sheet with Advanced downloads and its switch on. */
    @Test public void aProfileSheetOffersSaveWholeProfileOnlyWhenItIsOn() {
        boolean advanced = SettingsStatus.advancedDownloadsEnabled;
        try {
            assertFalse(labels(CopyIds.targetsOf(profile("6812345678901234567", "nasa")))
                    .contains(CopyIds.SAVE_WHOLE_PROFILE));
            SettingsStatus.advancedDownloadsEnabled = true;
            Settings.SAVE_WHOLE_PROFILE.save(true);

            List<CopyIds.Target> targets = CopyIds.targetsOf(profile("6812345678901234567", "nasa"));
            CopyIds.Target last = targets.get(targets.size() - 1);
            assertEquals(CopyIds.SAVE_WHOLE_PROFILE, last.label);
            assertNotNull(last.tap);
            assertFalse("a video's sheet", labels(CopyIds.targetsOf(video("7312345678901234567")))
                    .contains(CopyIds.SAVE_WHOLE_PROFILE));

            SettingsStatus.advancedDownloadsEnabled = false;
            assertFalse("without Advanced downloads", labels(CopyIds.targetsOf(profile("6812345678901234567", "nasa")))
                    .contains(CopyIds.SAVE_WHOLE_PROFILE));
        } finally {
            SettingsStatus.advancedDownloadsEnabled = advanced;
            Settings.SAVE_WHOLE_PROFILE.resetToDefault();
        }
    }

    /** The button starts the save for the sheet's account: before Android 10 it asks for storage first. */
    @Test public void tappingSaveWholeProfileStartsTheSave() {
        boolean advanced = SettingsStatus.advancedDownloadsEnabled;
        try {
            SettingsStatus.advancedDownloadsEnabled = true;
            Settings.SAVE_WHOLE_PROFILE.save(true);
            Utils.setActivity(activity);
            Shadows.shadowOf(RuntimeEnvironment.getApplication())
                    .denyPermissions(android.Manifest.permission.WRITE_EXTERNAL_STORAGE);
            FrameLayout panel = panel();
            CopyIds.onSharePackage(profile("6812345678901234567", "nasa"));
            CopyIds.onSharePanel(panel);
            idle();

            LinearLayout row = (LinearLayout) panel.getChildAt(1);
            TextView save = (TextView) row.getChildAt(row.getChildCount() - 1);
            assertEquals("Save whole profile", save.getText().toString());
            assertTrue(save.performClick());
            idle();

            assertEquals("Allow storage for TikTok to save profile pictures", ShadowToast.getTextOfLatestToast());
        } finally {
            Utils.setActivity(null);
            SettingsStatus.advancedDownloadsEnabled = advanced;
            Settings.SAVE_WHOLE_PROFILE.resetToDefault();
        }
    }

    /** #599: someone else's profile sheet gets Edit on this phone, and it opens the editor once the sheet is gone. */
    @Test public void aProfileSheetOpensEditOnThisPhoneForSomeoneElseOnly() {
        boolean follow = SettingsStatus.followStatusEnabled;
        try {
            SettingsStatus.followStatusEnabled = true;
            SignedInUser.idForTests = "6800000000000000001";
            assertFalse("off by default", labels(CopyIds.targetsOf(profile("6812345678901234567", "nasa")))
                    .contains(LocalOtherProfileEditor.EDIT));
            Settings.LOCAL_OTHER_PROFILES.save(true);
            List<CopyIds.Target> targets = CopyIds.targetsOf(profile("6812345678901234567", "nasa"));
            CopyIds.Target edit = targets.get(labels(targets).indexOf(LocalOtherProfileEditor.EDIT));
            assertNotNull(edit.tap);
            assertFalse("your own profile", labels(CopyIds.targetsOf(profile("6800000000000000001", "me")))
                    .contains(LocalOtherProfileEditor.EDIT));
            assertFalse("a video's sheet", labels(CopyIds.targetsOf(video("7312345678901234567")))
                    .contains(LocalOtherProfileEditor.EDIT));
            SettingsStatus.followStatusEnabled = false;
            assertFalse("without Show follow status", labels(CopyIds.targetsOf(profile("6812345678901234567", "nasa")))
                    .contains(LocalOtherProfileEditor.EDIT));
            SettingsStatus.followStatusEnabled = true;

            owner.visible().windowFocusChanged(true);
            Utils.setActivity(activity);
            FrameLayout panel = panel();
            CopyIds.onSharePackage(profile("6812345678901234567", "nasa"));
            CopyIds.onSharePanel(panel);
            idle();
            TextView button = findText(panel, "Edit on this phone");
            assertNotNull(button);
            // The sheet holds focus until it closes; the editor waits for the profile to get it back.
            owner.windowFocusChanged(false);
            assertTrue(button.performClick());
            idle();
            assertNull(ShadowAlertDialog.getLatestDialog());
            owner.windowFocusChanged(true);
            idle();
            AlertDialog dialog = (AlertDialog) ShadowAlertDialog.getLatestDialog();
            assertNotNull(dialog);
            assertTrue(dialog.isShowing());
            assertNotNull("the editor says whose profile it is", findText(dialog.getWindow().getDecorView(), "@nasa"));
            dialog.dismiss();
        } finally {
            Settings.LOCAL_OTHER_PROFILES.resetToDefault();
            SignedInUser.idForTests = null;
            SettingsStatus.followStatusEnabled = follow;
            Utils.setActivity(null);
        }
    }

    private static TextView findText(View root, String text) {
        if (root instanceof TextView && text.contentEquals(((TextView) root).getText())) return (TextView) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) {
                TextView found = findText(group.getChildAt(index), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static List<String> labels(List<CopyIds.Target> targets) {
        List<String> labels = new java.util.ArrayList<>();
        for (CopyIds.Target target : targets) labels.add(target.label);
        return labels;
    }

    @Test public void buttonsThatDoNotFitMoveToANewLineInsteadOfOffTheSheet() {
        FrameLayout panel = new FrameLayout(activity);
        ProfilePackage sharePackage = profile("6812345678901234567", "fang_yuan01010");
        sharePackage.user.nickname = "Fang Yuan";
        CopyIds.showRow(panel, CopyIds.targetsOf(sharePackage));
        LinearLayout row = (LinearLayout) panel.getChildAt(0);
        int oneLine = fit(row, 4000);

        int narrow = row.getChildAt(0).getMeasuredWidth() + row.getChildAt(1).getMeasuredWidth();
        int wrapped = fit(row, narrow);

        assertTrue("a narrow row takes more lines than a wide one", wrapped > oneLine);
        for (int index = 0; index < row.getChildCount(); index++) {
            View button = row.getChildAt(index);
            assertTrue("button " + index + " stays inside the row", button.getRight() <= narrow);
            assertTrue("button " + index + " stays inside the row", button.getBottom() <= wrapped);
        }
        assertTrue("the last button went below the first",
                row.getChildAt(2).getTop() >= row.getChildAt(0).getBottom());
    }

    private static int fit(LinearLayout row, int width) {
        row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        row.layout(0, 0, width, row.getMeasuredHeight());
        return row.getMeasuredHeight();
    }

    private static ProfilePackage profile(String uid, String handle) {
        ProfilePackage sharePackage = new ProfilePackage();
        sharePackage.user = new User();
        sharePackage.user.uid = uid;
        sharePackage.user.uniqueId = handle;
        return sharePackage;
    }

    private static VideoPackage video(String aid) {
        VideoPackage sharePackage = new VideoPackage();
        sharePackage.aweme = new Video();
        sharePackage.aweme.aid = aid;
        return sharePackage;
    }

    private ClipboardManager clipboard() {
        return (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
    }

    private String clip() {
        return clipboard().getPrimaryClip().getItemAt(0).getText().toString();
    }

    private static void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }
}
