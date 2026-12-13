/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

/**
 * Glass sheets and menus (#549): a sheet's solid surface becomes see-through glass of its own
 * color with Pill corners' radius, the fills in that color under it open up, a sheet or dialog in
 * its own window blurs the screen behind it on Android 12 and up (or the activity under it while it
 * shows, where the phone can't blur across windows), the side menu blurs the page under it while
 * TikTok says it's shown, and with the switch off everything goes back.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GlassSheetsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private HookStatus.Snapshot hooks;
    private FakeBackdrop backdrop;

    /** Stands in for the phone's blurs and writes down each one asked for. */
    private static final class FakeBackdrop implements GlassSheets.Backdrop {
        boolean available = true;
        final List<String> calls = new ArrayList<>();

        @Override public boolean windowBlurAvailable(Window window) {
            return available;
        }

        @Override public void blurBehind(Window window, int radius) {
            calls.add("behind " + radius);
        }

        @Override public void blurBackground(Window window, int radius) {
            calls.add("background " + radius);
        }

        @Override public void blurView(View view, float radius) {
            calls.add("view " + view.getTag() + (radius > 0f ? " on" : " off"));
        }
    }

    /** Named like TikTok's side bar fragment, which is how the menu tells its kind. */
    private static final class FakeProfileSidebarPageFragment {
    }

    @Before public void setUp() {
        hooks = HookStatus.snapshotAndClear();
        GlassSheets.resetForTests();
        backdrop = new FakeBackdrop();
        GlassSheets.backdrop = backdrop;
    }

    @After public void tearDown() {
        Settings.GLASS_SHEETS.save(false);
        Settings.GLASS_OPACITY.save("standard");
        Settings.GLASS_CORNERS.save("round");
        GlassSheets.resetForTests();
        HookStatus.restore(hooks);
    }

    private static void idle() {
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Lets the window lay out, then runs its layout listeners once more for certain. */
    private static void settle(View view) {
        idle();
        view.getViewTreeObserver().dispatchOnGlobalLayout();
    }

    private static View block(Activity activity, String tag, int width, int height, int color) {
        View view = new View(activity);
        view.setTag(tag);
        view.setBackground(new ColorDrawable(color));
        view.setLayoutParams(new LinearLayout.LayoutParams(width, height));
        return view;
    }

    @Test public void theSwitchIsOffByDefaultAndNeedsNoRestart() {
        assertEquals("glass_sheets", Settings.GLASS_SHEETS.key);
        assertFalse(Settings.GLASS_SHEETS.defaultValue);
        assertFalse(Settings.GLASS_SHEETS.rebootApp);
    }

    @Test public void theTintKeepsMostOfTheSheetsColorAndGlassOpacityMovesIt() {
        assertEquals(0.78f, GlassSheets.share(true, "standard"), 0.001f);
        assertEquals(0.9f, GlassSheets.share(false, "standard"), 0.001f);
        assertTrue(GlassSheets.share(true, "frosted") > GlassSheets.share(true, "standard"));
        assertTrue(GlassSheets.share(true, "light") < GlassSheets.share(true, "standard"));
        // Most see-through still leaves text readable over anything.
        assertEquals(0.6f, GlassSheets.share(true, "clear"), 0.001f);
        assertEquals(0.8f, GlassSheets.share(false, "clear"), 0.001f);
        // A window with nothing blurred behind it is nearly solid, so busy text can't read through.
        assertEquals(0.96f, GlassSheets.solidShare("standard"), 0.001f);
        assertEquals(0.92f, GlassSheets.solidShare("clear"), 0.001f);
        assertTrue(GlassSheets.solidShare("frosted") > GlassSheets.solidShare("standard"));
        assertTrue(GlassSheets.solidShare("frosted") <= 0.98f);
    }

    @Test public void aWindowGetsThePhonesBlurThenTheActivityUnderItBlurredThenASolidTint() {
        assertEquals(GlassSheets.Backing.WINDOW_BLUR, GlassSheets.backing(true, true, true));
        assertEquals(GlassSheets.Backing.WINDOW_BLUR, GlassSheets.backing(true, true, false));
        assertEquals(GlassSheets.Backing.BLUR_UNDER, GlassSheets.backing(true, false, true));
        assertEquals(GlassSheets.Backing.SOLID_TINT, GlassSheets.backing(true, false, false));
        // Before Android 12 nothing blurs, whatever the phone says.
        assertEquals(GlassSheets.Backing.SOLID_TINT, GlassSheets.backing(false, true, true));
        assertEquals(GlassSheets.Backing.SOLID_TINT, GlassSheets.backing(false, false, true));
    }

    @Test public void pillCornersSetTheSheetsRadius() {
        assertEquals(24f, GlassSheets.radiusPx("standard", 2f), 0.001f);
        assertEquals(40f, GlassSheets.radiusPx("rounder", 2f), 0.001f);
        assertEquals(56f, GlassSheets.radiusPx("round", 2f), 0.001f);
    }

    @Test public void theCornersFollowWhereTheSurfaceSits() {
        // A sheet up from the bottom, a drawer in from the right, a full page and a card.
        assertEquals(GlassSheets.TOP, GlassSheets.corners(new Rect(0, 900, 1080, 2400), 1080, 2400, 2.625f));
        assertEquals(GlassSheets.LEFT, GlassSheets.corners(new Rect(240, 0, 1080, 2400), 1080, 2400, 2.625f));
        assertEquals(GlassSheets.RIGHT, GlassSheets.corners(new Rect(0, 60, 800, 2400), 1080, 2400, 2.625f));
        assertEquals(0, GlassSheets.corners(new Rect(0, 0, 1080, 2400), 1080, 2400, 2.625f));
        assertEquals(GlassSheets.ALL, GlassSheets.corners(new Rect(60, 600, 1020, 1400), 1080, 2400, 2.625f));
    }

    @Test public void theGlassLetsWhatsBehindShowThroughInTheSheetsOwnColor() {
        GlassSheets.Face face = new GlassSheets.Face(1f, Color.WHITE, 12f);
        GlassSheets.GlassColor glass = new GlassSheets.GlassColor(face);
        glass.setBounds(0, 0, 100, 100);
        Bitmap bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.RED);
        glass.draw(canvas);
        int middle = bitmap.getPixel(50, 50);
        assertEquals(255, Color.red(middle));
        assertTrue("some red shows through: " + Integer.toHexString(middle), Color.green(middle) < 245);
        assertTrue("mostly the sheet's white: " + Integer.toHexString(middle), Color.green(middle) > 200);
        assertEquals("the corner is rounded off", Color.RED, bitmap.getPixel(0, 0));
        assertEquals(PixelFormat.TRANSLUCENT, glass.getOpacity());

        // TikTok painting its surface again recolors the glass, still see-through.
        glass.setColor(Color.BLACK);
        canvas.drawColor(Color.RED);
        glass.draw(canvas);
        middle = bitmap.getPixel(50, 50);
        assertTrue(Integer.toHexString(middle), Color.red(middle) > 0 && Color.red(middle) < 60);
        assertEquals(Color.BLACK, glass.getColor());
    }

    @Test public void theCommentSheetBecomesGlassAndComesBackWithTheSwitchOff() {
        Settings.GLASS_SHEETS.save(true);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout root = new FrameLayout(activity);
        LinearLayout sheet = new LinearLayout(activity);
        sheet.setOrientation(LinearLayout.VERTICAL);
        ColorDrawable surface = new ColorDrawable(Color.WHITE);
        sheet.setBackground(surface);
        FrameLayout.LayoutParams bottom = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 300);
        bottom.gravity = Gravity.BOTTOM;
        root.addView(sheet, bottom);
        View header = block(activity, "header", ViewGroup.LayoutParams.MATCH_PARENT, 50, Color.GRAY);
        View list = block(activity, "list", ViewGroup.LayoutParams.MATCH_PARENT, 200, Color.WHITE);
        View badge = block(activity, "badge", 20, 20, Color.WHITE);
        sheet.addView(header);
        sheet.addView(list);
        sheet.addView(badge);

        // As TikTok calls it: in onViewCreated, before the view is in the window.
        GlassSheets.commentSheetCreated(root);
        activity.setContentView(root);
        settle(root);

        Drawable glass = sheet.getBackground();
        assertTrue("the surface is glass: " + glass, glass instanceof GlassSheets.GlassColor);
        assertTrue("still a ColorDrawable to TikTok", glass instanceof ColorDrawable);
        assertEquals(Color.WHITE, ((ColorDrawable) glass).getColor());
        assertEquals("a sheet up from the bottom rounds its top", GlassSheets.TOP, ((GlassSheets.GlassColor) glass).face.corners);
        assertNotNull("the comment sheet blurs the video behind it", ((GlassSheets.GlassColor) glass).face.blur);
        assertEquals("the list in the sheet's white opens up", 0, list.getBackground().getAlpha());
        assertEquals("a small white badge keeps its fill", 255, badge.getBackground().getAlpha());
        assertEquals("a header in another color keeps it", 255, header.getBackground().getAlpha());

        Settings.GLASS_SHEETS.save(false);
        root.requestLayout();
        settle(root);
        assertSame("TikTok's surface is back", surface, sheet.getBackground());
        assertEquals(255, list.getBackground().getAlpha());
    }

    @Test public void withTheSwitchOffTheCommentSheetIsLeftAlone() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout root = new FrameLayout(activity);
        ColorDrawable surface = new ColorDrawable(Color.WHITE);
        root.setBackground(surface);
        GlassSheets.commentSheetCreated(root);
        activity.setContentView(root);
        idle();
        assertSame(surface, root.getBackground());
        assertTrue(HookStatus.missing(GlassSheets.FAMILY).isEmpty());
    }

    private Dialog sheetDialog(Activity activity, View surface) {
        Dialog dialog = new Dialog(activity);
        FrameLayout content = new FrameLayout(activity);
        FrameLayout.LayoutParams bottom = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 200);
        bottom.gravity = Gravity.BOTTOM;
        content.addView(surface, bottom);
        dialog.setContentView(content);
        dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        dialog.show();
        idle();
        return dialog;
    }

    @Test public void aTuxSheetBecomesGlassOverABlurredScreen() {
        Settings.GLASS_SHEETS.save(true);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        View surface = new View(activity);
        GradientDrawable theirs = new GradientDrawable();
        theirs.setColor(Color.rgb(18, 18, 18));
        surface.setBackground(theirs);
        Dialog dialog = sheetDialog(activity, surface);

        GlassSheets.tuxSheetShown(dialog);
        settle(dialog.getWindow().getDecorView());

        Drawable glass = surface.getBackground();
        assertTrue("the surface is glass: " + glass, glass instanceof GlassSheets.GlassGradient);
        assertTrue("still a GradientDrawable to TikTok", glass instanceof GradientDrawable);
        assertEquals(Color.rgb(18, 18, 18), ((GradientDrawable) glass).getColor().getDefaultColor());
        assertTrue(backdrop.calls.toString(), backdrop.calls.contains("behind 24"));
        assertTrue("the tint thins over the blur", ((GlassSheets.GlassGradient) glass).face.backdropBlurred);

        // A second onStart, as a sheet comes back, dresses nothing twice.
        GlassSheets.tuxSheetShown(dialog);
        settle(dialog.getWindow().getDecorView());
        assertEquals(1, backdrop.calls.size());

        Settings.GLASS_SHEETS.save(false);
        dialog.getWindow().getDecorView().requestLayout();
        settle(dialog.getWindow().getDecorView());
        assertSame(theirs, surface.getBackground());
        assertEquals(backdrop.calls.toString(), "behind 0", backdrop.calls.get(backdrop.calls.size() - 1));
    }

    /** An activity whose content view the fake backdrop names "content". */
    private static ActivityController<Activity> taggedActivity() {
        ActivityController<Activity> owner = Robolectric.buildActivity(Activity.class).setup();
        owner.get().findViewById(android.R.id.content).setTag("content");
        return owner;
    }

    /** The names hookdetails prints for the family on a phone. */
    private static java.util.Collection<?> bound() {
        java.util.Map<?, ?> families = ReflectionHelpers.getStaticField(HookStatus.class, "FAMILIES");
        Object family = families.get(GlassSheets.FAMILY);
        return family == null ? List.of() : ReflectionHelpers.getField(family, "bound");
    }

    /** What ViewRootImpl tells the activity's window when it gets focus back. */
    private static void focusBack(Activity activity) {
        ReflectionHelpers.callInstanceMethod(activity.findViewById(android.R.id.content).getViewTreeObserver(),
                "dispatchOnWindowFocusChange", ReflectionHelpers.ClassParameter.from(boolean.class, true));
    }

    @Test public void withNoCrossWindowBlurATuxSheetBlursTheActivityUnderItWhileItShows() {
        Settings.GLASS_SHEETS.save(true);
        backdrop.available = false;
        Activity activity = taggedActivity().get();
        View surface = new View(activity);
        surface.setBackground(new ColorDrawable(Color.WHITE));
        Dialog dialog = sheetDialog(activity, surface);

        GlassSheets.tuxSheetShown(dialog);
        settle(dialog.getWindow().getDecorView());

        assertTrue(surface.getBackground() instanceof GlassSheets.GlassColor);
        GlassSheets.Face face = ((GlassSheets.GlassColor) surface.getBackground()).face;
        assertTrue("the tint thins over the blurred page", face.backdropBlurred);
        assertFalse(face.nothingBehind);
        assertEquals(List.of("view content on"), backdrop.calls);
        assertTrue(bound().toString(), bound().contains("tux sheet blurred behind"));

        // Laying out again blurs nothing twice.
        settle(dialog.getWindow().getDecorView());
        assertEquals(1, backdrop.calls.size());

        dialog.dismiss();
        idle();
        assertEquals(List.of("view content on", "view content off"), backdrop.calls);

        // The same sheet back again, then cancelled.
        dialog.show();
        GlassSheets.tuxSheetShown(dialog);
        settle(dialog.getWindow().getDecorView());
        assertEquals("view content on", backdrop.calls.get(backdrop.calls.size() - 1));
        dialog.cancel();
        idle();
        assertEquals(backdrop.calls.toString(), "view content off", backdrop.calls.get(backdrop.calls.size() - 1));
        assertEquals(4, backdrop.calls.size());
    }

    @Test public void theBlurUnderASheetComesOffWhenItHidesThePagePausesOrTheSwitchGoesOff() {
        Settings.GLASS_SHEETS.save(true);
        backdrop.available = false;
        ActivityController<Activity> owner = taggedActivity();
        Activity activity = owner.get();
        View surface = new View(activity);
        surface.setBackground(new ColorDrawable(Color.WHITE));
        Dialog dialog = sheetDialog(activity, surface);
        GlassSheets.tuxSheetShown(dialog);
        settle(dialog.getWindow().getDecorView());
        assertEquals(List.of("view content on"), backdrop.calls);

        // Leaving the app with the sheet open, then coming back to it.
        owner.pause();
        assertEquals(List.of("view content on", "view content off"), backdrop.calls);
        owner.resume();
        assertEquals(List.of("view content on", "view content off", "view content on"), backdrop.calls);

        // Hidden without a dismiss, the way a DialogFragment's stop hides it.
        dialog.hide();
        focusBack(activity);
        assertEquals("view content off", backdrop.calls.get(backdrop.calls.size() - 1));
        dialog.show();
        GlassSheets.tuxSheetShown(dialog);
        settle(dialog.getWindow().getDecorView());
        assertEquals("view content on", backdrop.calls.get(backdrop.calls.size() - 1));

        // The switch going off doesn't wait for a layout.
        int before = backdrop.calls.size();
        Settings.GLASS_SHEETS.save(false);
        assertEquals(backdrop.calls.toString(), before + 1, backdrop.calls.size());
        assertEquals("view content off", backdrop.calls.get(before));
        dialog.getWindow().getDecorView().requestLayout();
        settle(dialog.getWindow().getDecorView());
        assertFalse(surface.getBackground() instanceof GlassSheets.GlassColor);
        dialog.dismiss();
        idle();
        assertEquals("nothing's left blurred", before + 1, backdrop.calls.size());
    }

    @Config(sdk = 28)
    @Test public void beforeAndroid12ASheetIsGlassWithNoBlur() {
        Settings.GLASS_SHEETS.save(true);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        View surface = new View(activity);
        surface.setBackground(new ColorDrawable(Color.WHITE));
        Dialog dialog = sheetDialog(activity, surface);

        GlassSheets.tuxSheetShown(dialog);
        settle(dialog.getWindow().getDecorView());

        assertTrue(surface.getBackground() instanceof GlassSheets.GlassColor);
        assertFalse(((GlassSheets.GlassColor) surface.getBackground()).face.backdropBlurred);
        assertTrue("nothing blurs, so the tint is nearly solid",
                ((GlassSheets.GlassColor) surface.getBackground()).face.nothingBehind);
        assertTrue(backdrop.calls.toString(), backdrop.calls.isEmpty());
    }

    @Test public void withNoCrossWindowBlurHushfeedsOwnDialogBlursTheSettingsUnderIt() {
        Settings.GLASS_SHEETS.save(true);
        backdrop.available = false;
        Activity activity = taggedActivity().get();
        Dialog dialog = new Dialog(activity);
        dialog.setContentView(new View(activity));
        dialog.show();
        idle();

        Drawable glass = GlassSheets.ownDialog(dialog.getWindow(), Color.rgb(30, 30, 46));
        GlassSheets.Face face = ((GlassSheets.GlassGradient) glass).face;
        assertTrue(face.backdropBlurred);
        assertFalse(face.nothingBehind);
        assertEquals(List.of("view content on"), backdrop.calls);
        assertTrue(bound().toString(), bound().contains("own dialog blurred behind"));

        // A second dialog over the first blurs the page once, and it stays blurred until both close.
        Dialog second = new Dialog(activity);
        second.setContentView(new View(activity));
        second.show();
        idle();
        GlassSheets.ownDialog(second.getWindow(), Color.rgb(30, 30, 46));
        assertEquals(1, backdrop.calls.size());
        second.dismiss();
        idle();
        assertEquals(1, backdrop.calls.size());
        dialog.dismiss();
        idle();
        assertEquals(List.of("view content on", "view content off"), backdrop.calls);

        // Styled before it shows, it blurs once it's on screen.
        Dialog early = new Dialog(activity);
        early.setContentView(new View(activity));
        GlassSheets.ownDialog(early.getWindow(), Color.rgb(30, 30, 46));
        assertEquals(2, backdrop.calls.size());
        early.show();
        idle();
        assertEquals("view content on", backdrop.calls.get(2));
        early.dismiss();
        idle();
        assertEquals(List.of("view content on", "view content off", "view content on", "view content off"),
                backdrop.calls);
    }

    @Test public void withNothingUnderItToBlurADialogGetsANearlySolidTint() {
        Settings.GLASS_SHEETS.save(true);
        backdrop.available = false;
        Dialog dialog = new Dialog(RuntimeEnvironment.getApplication());
        Drawable glass = GlassSheets.ownDialog(dialog.getWindow(), Color.rgb(30, 30, 46));
        GlassSheets.Face face = ((GlassSheets.GlassGradient) glass).face;
        assertFalse(face.backdropBlurred);
        assertTrue(face.nothingBehind);
        assertTrue(backdrop.calls.toString(), backdrop.calls.isEmpty());
        assertEquals(Math.round(255 * 0.96f), Color.alpha(face.tint(false)));
        assertTrue("thicker than a sharp backdrop's", Color.alpha(face.tint(false))
                > Math.round(255 * GlassSheets.share(false, "standard")));
    }

    @Test public void hushfeedsOwnDialogsTurnToGlassWithTheSwitch() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Dialog dialog = new Dialog(activity);
        assertNull("off: the panel stays", GlassSheets.ownDialog(dialog.getWindow(), Color.rgb(30, 30, 46)));

        Settings.GLASS_SHEETS.save(true);
        Settings.GLASS_CORNERS.save("standard");
        Drawable glass = GlassSheets.ownDialog(dialog.getWindow(), Color.rgb(30, 30, 46));
        assertTrue(String.valueOf(glass), glass instanceof GlassSheets.GlassGradient);
        GlassSheets.Face face = ((GlassSheets.GlassGradient) glass).face;
        assertEquals(GlassSheets.ALL, face.corners);
        assertEquals(12f, face.radius, 0.001f);
        assertTrue(face.backdropBlurred);
        assertEquals(List.of("background 24"), backdrop.calls);
    }

    @Test public void theSideMenuBlursThePageUnderItWhileItsShown() {
        Settings.GLASS_SHEETS.save(true);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout root = new FrameLayout(activity);
        View profile = new View(activity);
        profile.setTag("profile");
        root.addView(profile, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout page = new FrameLayout(activity);
        page.setBackground(new ColorDrawable(Color.WHITE));
        FrameLayout.LayoutParams right = new FrameLayout.LayoutParams(200, ViewGroup.LayoutParams.MATCH_PARENT);
        right.gravity = Gravity.END;
        Object fragment = new FakeProfileSidebarPageFragment();

        GlassSheets.menuPageCreated(fragment, page);
        root.addView(page, right);
        activity.setContentView(root);
        settle(root);

        assertTrue(page.getBackground() instanceof GlassSheets.GlassColor);
        GlassSheets.Face face = ((GlassSheets.GlassColor) page.getBackground()).face;
        assertEquals("a drawer in from the right rounds its inner side", GlassSheets.LEFT, face.corners);
        assertTrue("nothing blurred before TikTok shows it", backdrop.calls.isEmpty());

        GlassSheets.menuPageShown(fragment);
        assertEquals(List.of("view profile on"), backdrop.calls);
        assertTrue(face.backdropBlurred);
        assertEquals("side menu", GlassSheets.menuOf(fragment).kind);

        GlassSheets.menuPageHidden(fragment);
        assertEquals(List.of("view profile on", "view profile off"), backdrop.calls);
        assertFalse(face.backdropBlurred);
    }

    @Test public void theSideMenuNeverBlursAPageHoldingTheVideo() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout root = new FrameLayout(activity);
        FrameLayout feed = new FrameLayout(activity);
        feed.addView(new android.view.SurfaceView(activity));
        root.addView(feed, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View page = new View(activity);
        root.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        activity.setContentView(root);
        idle();
        assertTrue(GlassSheets.under(page).isEmpty());
    }

    @Test public void aHookTheBuildLackedShowsAsMissingOnceTheSwitchIsOn() {
        GlassSheets.tuxSheetHooked();
        GlassSheets.commentSheetHooked();
        GlassSheets.checkHooks();
        assertTrue("off: nothing to report", HookStatus.missing(GlassSheets.FAMILY).isEmpty());

        Settings.GLASS_SHEETS.save(true);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        GlassSheets.ownDialog(new Dialog(activity).getWindow(), Color.WHITE);
        List<String> missing = HookStatus.missing(GlassSheets.FAMILY);
        assertEquals(missing.toString(), 2, missing.size());
        assertTrue(missing.toString(), missing.get(0).contains("ProfileSidebarPageFragment"));
        assertTrue(missing.toString(), missing.get(1).contains("ProfilePageMenuFragment"));
    }
}
