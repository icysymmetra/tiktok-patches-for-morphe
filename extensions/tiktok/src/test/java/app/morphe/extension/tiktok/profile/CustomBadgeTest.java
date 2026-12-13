/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.profile;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.ReplacementSpan;

import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.SignedInUser;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** #549: a picture you pick stands in for the local blue check beside your own name, on this phone only. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 28)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CustomBadgeTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Stands in for TikTok's blue check span: 40 pixels wide, draws nothing. */
    private static final class BlueCheck extends ReplacementSpan {
        @Override public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            return 40;
        }

        @Override public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y,
                int bottom, Paint paint) {
        }
    }

    private Context context;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        PausedProcess.set(false);
        SignedInUser.idForTests = "account-a";
        SettingsStatus.followStatusEnabled = true;
        Settings.LOCAL_PROFILE_VERIFIED_BADGE.save(true);
        CustomBadge.remove(context);
        LocalProfileAppearance.endBadgeRender();
        HookStatus.clear();
    }

    @After public void tearDown() {
        LocalProfileAppearance.endBadgeRender();
        HookStatus.clear();
        CustomBadge.remove(context);
        PausedProcess.set(false);
        SignedInUser.idForTests = null;
        SettingsStatus.followStatusEnabled = false;
        Settings.LOCAL_PROFILE_VERIFIED_BADGE.save(false);
    }

    @Test public void aPickedPictureStandsInForTheBlueCheckBesideYourOwnName() throws Exception {
        pick(png(200, 100, Color.RED));
        BlueCheck check = new BlueCheck();
        SpannableStringBuilder name = LocalProfileAppearance.badgeText(new Object(),
                new SpannableStringBuilder("me"), check, "account-a", LocalProfileAppearance.NICKNAME);
        ReplacementSpan badge = badgeOf(name);
        assertNotSame("the picture replaces TikTok's blue check", check, badge);
        Paint paint = paint();
        assertEquals("it takes the blue check's own width", 40, badge.getSize(paint, name, name.length() - 1, name.length(), null));
        Bitmap drawn = draw(badge, name, paint);
        int middle = middle(paint);
        assertEquals(Color.RED, drawn.getPixel(20, middle));
        // A picture twice as wide as tall keeps its shape: the square's top quarter stays clear.
        assertEquals(0, Color.alpha(drawn.getPixel(20, middle - 16)));
    }

    @Test public void theNavigationBarNameGetsItToo() throws Exception {
        pick(png(64, 64, Color.GREEN));
        SpannableStringBuilder name = LocalProfileAppearance.badgeText(new Object(),
                new SpannableStringBuilder("me"), new BlueCheck(), "account-a", LocalProfileAppearance.NAVBAR_NICKNAME);
        assertTrue(badgeOf(name) instanceof CustomBadge.PictureSpan);
    }

    @Test public void withNoPictureTheBlueCheckStays() {
        BlueCheck check = new BlueCheck();
        SpannableStringBuilder name = LocalProfileAppearance.badgeText(new Object(),
                new SpannableStringBuilder("me"), check, "account-a", LocalProfileAppearance.NICKNAME);
        assertSame(check, badgeOf(name));
    }

    @Test public void someoneElsesProfileOrTheSwitchOffNeverShowsIt() throws Exception {
        pick(png(64, 64, Color.RED));
        SpannableStringBuilder theirs = new SpannableStringBuilder("them");
        assertSame(theirs, LocalProfileAppearance.badgeText(new Object(), theirs, new BlueCheck(), "account-b",
                LocalProfileAppearance.NICKNAME));
        Settings.LOCAL_PROFILE_VERIFIED_BADGE.save(false);
        SpannableStringBuilder mine = new SpannableStringBuilder("me");
        assertSame(mine, LocalProfileAppearance.badgeText(new Object(), mine, new BlueCheck(), "account-a",
                LocalProfileAppearance.NICKNAME));
    }

    @Test public void aFileThatIsntAPictureOrIsTooBigChangesNothing() throws Exception {
        pick(png(64, 64, Color.RED));
        try {
            CustomBadge.prepare(new ByteArrayInputStream("not a picture".getBytes(StandardCharsets.UTF_8)));
            fail("text was taken for a picture");
        } catch (CustomBadge.Rejected refused) {
            assertFalse(refused.tooLarge);
        }
        try {
            CustomBadge.prepare(zeros(CustomBadge.MAX_BYTES + 1));
            fail("a file over the limit was read");
        } catch (CustomBadge.Rejected refused) {
            assertTrue(refused.tooLarge);
        }
        assertTrue(CustomBadge.present(context));
        assertEquals(Color.RED, shownColor());
    }

    @Test public void aNewPictureReplacesTheOldOneAtOnce() throws Exception {
        pick(png(64, 64, Color.RED));
        assertEquals(Color.RED, shownColor());
        pick(png(64, 64, Color.BLUE));
        assertEquals(Color.BLUE, shownColor());
    }

    @Test public void removingThePictureBringsBackTheBlueCheck() throws Exception {
        pick(png(64, 64, Color.RED));
        assertTrue(CustomBadge.remove(context));
        assertFalse(CustomBadge.present(context));
        BlueCheck check = new BlueCheck();
        SpannableStringBuilder name = LocalProfileAppearance.badgeText(new Object(),
                new SpannableStringBuilder("me"), check, "account-a", LocalProfileAppearance.NICKNAME);
        assertSame(check, badgeOf(name));
    }

    /** Stands in for TikTok's blue check, and paints its whole slot so a test can see it drawn. */
    private static final class PaintedCheck extends ReplacementSpan {
        @Override public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            return 40;
        }

        @Override public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y,
                int bottom, Paint paint) {
            Paint fill = new Paint();
            fill.setColor(Color.CYAN);
            canvas.drawRect(x, top, x + 40, bottom, fill);
        }
    }

    /**
     * On the S22, `Remove the badge picture` left the picture on the profile you went back to
     * until TikTok restarted: the name keeps the span it was laid out with. That span now draws
     * the picture kept now, the check once it's gone, and a new pick straight away.
     */
    @Test public void aNameAlreadyLaidOutFollowsARemoveAndANewPick() throws Exception {
        pick(png(64, 64, Color.RED));
        SpannableStringBuilder name = LocalProfileAppearance.badgeText(new Object(),
                new SpannableStringBuilder("me"), new PaintedCheck(), "account-a", LocalProfileAppearance.NICKNAME);
        ReplacementSpan shown = badgeOf(name);
        Paint paint = paint();
        assertEquals(Color.RED, draw(shown, name, paint).getPixel(20, middle(paint)));

        assertTrue(CustomBadge.remove(context));
        assertEquals("the removed picture is still drawn", Color.CYAN, draw(shown, name, paint).getPixel(20, middle(paint)));

        pick(png(64, 64, Color.BLUE));
        assertEquals("a new pick didn't reach the name on screen", Color.BLUE,
                draw(shown, name, paint).getPixel(20, middle(paint)));
    }

    /** A view that counts the times it's asked to draw again. */
    private static final class CountingView extends android.view.View {
        int invalidated;

        CountingView(Context context) {
            super(context);
        }

        @Override public void invalidate() {
            invalidated++;
            super.invalidate();
        }
    }

    /**
     * The profile you go back to after removing the picture draws again once, so its name's span
     * draws the check. The settings screen itself isn't touched, and the one after the first screen
     * of the task isn't either.
     */
    @Test public void theScreensYouGoBackToAfterSettingsDrawAgainOnce() {
        try (var profileOwner = org.robolectric.Robolectric.buildActivity(android.app.Activity.class).setup();
             var settingsOwner = org.robolectric.Robolectric.buildActivity(android.app.Activity.class)) {
            android.app.Activity profile = profileOwner.get();
            CountingView header = new CountingView(profile);
            profile.setContentView(header);
            header.invalidated = 0;
            profileOwner.pause();
            profileOwner.resume();
            assertEquals("a plain resume draws again by itself, so this can't tell", 0, header.invalidated);
            profileOwner.pause();
            settingsOwner.setup();
            android.app.Activity settings = settingsOwner.get();
            CountingView row = new CountingView(settings);
            settings.setContentView(row);
            header.invalidated = 0;
            row.invalidated = 0;

            CustomBadge.redrawWhenShown(new android.view.ContextThemeWrapper(settings, android.R.style.Theme_Material));
            settingsOwner.pause();
            profileOwner.resume();
            assertTrue("the profile you went back to kept its old drawing", header.invalidated > 0);
            assertEquals("the settings screen was redrawn", 0, row.invalidated);

            int once = header.invalidated;
            profileOwner.pause();
            profileOwner.resume();
            assertEquals("the redraw stayed on after the first screen", once, header.invalidated);
        }
    }

    @Test public void aBigPhotoIsKeptSmall() throws Exception {
        pick(png(1200, 1200, Color.RED));
        Bitmap kept = CustomBadge.bitmap(context);
        assertNotNull(kept);
        assertEquals(CustomBadge.SIDE, kept.getWidth());
        assertEquals(CustomBadge.SIDE, kept.getHeight());
        assertTrue(CustomBadge.file(context).length() < 64 * 1024);
    }

    /** The S25 case: TikTok's own renderer lays the name out with our check, so the picture goes where it sets it. */
    @Test public void everyHeaderTikTokDrawsOurCheckOnShowsThePicture() throws Exception {
        pick(png(64, 64, Color.RED));
        LocalProfileAppearance.beginBadgeRender(null, LocalProfileAppearance.NICKNAME);
        assertTrue(placed(LocalProfileAppearance::headerBadgeSpan) instanceof CustomBadge.PictureSpan);
        assertTrue(placed(LocalProfileAppearance::headerLayoutBadgeSpan) instanceof CustomBadge.PictureSpan);
        LocalProfileAppearance.endBadgeRender();
        LocalProfileAppearance.beginBadgeRender(null, LocalProfileAppearance.NAVBAR_NICKNAME);
        assertTrue("the top bar name after you scroll", placed(LocalProfileAppearance::navbarBadgeSpan) instanceof CustomBadge.PictureSpan);
        LocalProfileAppearance.endBadgeRender();
        assertEquals(Boolean.TRUE, LocalProfileAppearance.legacyBadge(Boolean.FALSE, "account-a", LocalProfileAppearance.LEGACY_NICKNAME));
        assertTrue("the older header", placed(LocalProfileAppearance::legacyBadgeSpan) instanceof CustomBadge.PictureSpan);
        assertTrue(String.valueOf(HookStatus.report()),
                HookStatus.report().contains(LocalProfileAppearance.BADGE_PICTURE + ": 4 found, 0 missing"));
    }

    @Test public void aRealVerifiedCheckKeepsTikToksOwnBadge() throws Exception {
        pick(png(64, 64, Color.RED));
        BlueCheck check = new BlueCheck();
        LocalProfileAppearance.beginBadgeRender(LocalProfileAppearance.VERIFIED_BADGE, LocalProfileAppearance.NICKNAME);
        assertSame(check, placed(LocalProfileAppearance::headerBadgeSpan, check));
        assertSame(check, placed(LocalProfileAppearance::headerLayoutBadgeSpan, check));
        LocalProfileAppearance.beginBadgeRender(LocalProfileAppearance.VERIFIED_BADGE, LocalProfileAppearance.NAVBAR_NICKNAME);
        assertSame(check, placed(LocalProfileAppearance::navbarBadgeSpan, check));
        assertEquals(Boolean.TRUE, LocalProfileAppearance.legacyBadge(Boolean.TRUE, "account-a", LocalProfileAppearance.LEGACY_NICKNAME));
        assertSame("an account TikTok verified", check, placed(LocalProfileAppearance::legacyBadgeSpan, check));
    }

    @Test public void someoneElsesNameOrAnotherRenderKeepsTheirCheck() throws Exception {
        pick(png(64, 64, Color.RED));
        BlueCheck check = new BlueCheck();
        // A verified creator's older header.
        assertEquals(Boolean.FALSE, LocalProfileAppearance.legacyBadge(Boolean.FALSE, "account-b", LocalProfileAppearance.LEGACY_NICKNAME));
        assertSame(check, placed(LocalProfileAppearance::legacyBadgeSpan, check));
        // A mark for the top bar's render doesn't reach the header's, nor the reverse.
        LocalProfileAppearance.beginBadgeRender(null, LocalProfileAppearance.NAVBAR_NICKNAME);
        assertSame(check, placed(LocalProfileAppearance::headerBadgeSpan, check));
        assertSame(check, placed(LocalProfileAppearance::legacyBadgeSpan, check));
        LocalProfileAppearance.beginBadgeRender(null, LocalProfileAppearance.NICKNAME);
        assertSame(check, placed(LocalProfileAppearance::navbarBadgeSpan, check));
        // Once the render is over, the next name drawn is TikTok's again.
        LocalProfileAppearance.endBadgeRender();
        assertSame(check, placed(LocalProfileAppearance::headerBadgeSpan, check));
        // A new bind starts clean too.
        LocalProfileAppearance.beginBadgeRender(null, LocalProfileAppearance.NICKNAME);
        LocalProfileAppearance.beginNicknameBind(new Object(), "account-b", LocalProfileAppearance.NICKNAME);
        assertSame(check, placed(LocalProfileAppearance::headerBadgeSpan, check));
        // Another component never marks a render.
        LocalProfileAppearance.beginBadgeRender(null, LocalProfileAppearance.RESTRICTION_NOTICE);
        assertSame(check, placed(LocalProfileAppearance::headerBadgeSpan, check));
    }

    /**
     * The older header skips laying your name out while its render key matches the last one, and the
     * key never changed with a pick, so the blue check stayed until a restart. While it draws our check
     * the key follows the kept picture, and any other render keeps TikTok's key as it is.
     */
    @Test public void theOlderHeaderLaysYourNameOutAgainWhenThePictureChanges() throws Exception {
        String tiktoks = "me|true|false|false|false|0|42.0";
        assertSame("no render drawing our check", tiktoks, LocalProfileAppearance.legacyCacheKey(tiktoks));

        assertEquals(Boolean.TRUE, LocalProfileAppearance.legacyBadge(Boolean.FALSE, "account-a", LocalProfileAppearance.LEGACY_NICKNAME));
        String blueCheck = LocalProfileAppearance.legacyCacheKey(tiktoks);
        assertEquals("the same render twice skips the layout, as TikTok meant", blueCheck,
                LocalProfileAppearance.legacyCacheKey(tiktoks));
        pick(png(64, 64, Color.RED));
        String red = LocalProfileAppearance.legacyCacheKey(tiktoks);
        assertNotEquals("a pick left the key as it was, so the blue check stays", blueCheck, red);
        pick(png(64, 64, Color.GREEN));
        String green = LocalProfileAppearance.legacyCacheKey(tiktoks);
        assertNotEquals("a second pick left the key as it was", red, green);
        CustomBadge.remove(context);
        assertNotEquals("a removal left the key as it was, so the picture stays", green,
                LocalProfileAppearance.legacyCacheKey(tiktoks));
        assertTrue("TikTok's own key parts are kept", red.startsWith(tiktoks));
        assertNull(LocalProfileAppearance.legacyCacheKey(null));

        // TikTok's own check, someone else's header and the newer headers' marks leave the key alone.
        assertEquals(Boolean.TRUE, LocalProfileAppearance.legacyBadge(Boolean.TRUE, "account-a", LocalProfileAppearance.LEGACY_NICKNAME));
        assertSame(tiktoks, LocalProfileAppearance.legacyCacheKey(tiktoks));
        assertEquals(Boolean.FALSE, LocalProfileAppearance.legacyBadge(Boolean.FALSE, "account-b", LocalProfileAppearance.LEGACY_NICKNAME));
        assertSame(tiktoks, LocalProfileAppearance.legacyCacheKey(tiktoks));
        LocalProfileAppearance.beginBadgeRender(null, LocalProfileAppearance.NICKNAME);
        assertSame(tiktoks, LocalProfileAppearance.legacyCacheKey(tiktoks));
    }

    @Test public void withNoPictureOrANonBadgeSpanTikToksSpanIsSetAsIs() {
        BlueCheck check = new BlueCheck();
        LocalProfileAppearance.beginBadgeRender(null, LocalProfileAppearance.NICKNAME);
        assertSame(check, placed(LocalProfileAppearance::headerBadgeSpan, check));
        SpannableStringBuilder text = new SpannableStringBuilder("me x");
        ForegroundColorSpan color = new ForegroundColorSpan(Color.BLUE);
        LocalProfileAppearance.headerBadgeSpan(text, color, 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        assertSame(color, text.getSpans(0, 2, ForegroundColorSpan.class)[0]);
        assertEquals(Spanned.SPAN_EXCLUSIVE_EXCLUSIVE, text.getSpanFlags(color));
        // A range TikTok's own wrapper would have caught doesn't throw out of the renderer.
        LocalProfileAppearance.headerBadgeSpan(text, check, 3, 99, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        assertTrue(String.valueOf(HookStatus.report()),
                HookStatus.report().contains(LocalProfileAppearance.BADGE_PICTURE + ": 2 found, 0 missing"));
    }

    /** TikTok's header check counts a gap beside its icon in its width: the picture takes the icon's height, centred in it. */
    @Test public void thePictureIsDrawnAtTheIconsSizeNotTheGapsToo() throws Exception {
        pick(png(64, 64, Color.RED));
        ReplacementSpan spaced = new ReplacementSpan() {
            @Override public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
                if (fm != null) {
                    fm.ascent = fm.top = -26;
                    fm.descent = fm.bottom = 6;
                }
                return 40;
            }

            @Override public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y,
                    int bottom, Paint paint) {
            }
        };
        LocalProfileAppearance.beginBadgeRender(null, LocalProfileAppearance.NICKNAME);
        ReplacementSpan badge = placed(LocalProfileAppearance::headerBadgeSpan, spaced);
        assertTrue(badge instanceof CustomBadge.PictureSpan);
        Paint paint = paint();
        SpannableStringBuilder text = new SpannableStringBuilder("me x");
        assertEquals("the line keeps TikTok's width", 40, badge.getSize(paint, text, 3, 4, null));
        Bitmap drawn = draw(badge, text, paint);
        int middle = middle(paint);
        assertEquals(Color.RED, drawn.getPixel(20, middle));
        assertEquals(Color.RED, drawn.getPixel(5, middle));
        assertEquals("the gap stays clear", 0, Color.alpha(drawn.getPixel(2, middle)));
        assertEquals(0, Color.alpha(drawn.getPixel(37, middle)));
        assertEquals("32 pixels tall, not 40", 0, Color.alpha(drawn.getPixel(20, middle - 18)));
        assertEquals(Color.RED, drawn.getPixel(20, middle - 14));
    }

    private interface SpanSetter {
        void set(SpannableStringBuilder text, Object span, int start, int end, int flags);
    }

    private static ReplacementSpan placed(SpanSetter setter) {
        return placed(setter, new BlueCheck());
    }

    /** Sets the span the way TikTok's renderer does, on the last character of the name, and reads what it set. */
    private static ReplacementSpan placed(SpanSetter setter, ReplacementSpan nativeSpan) {
        SpannableStringBuilder text = new SpannableStringBuilder("me x");
        setter.set(text, nativeSpan, 3, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        assertEquals(Spanned.SPAN_EXCLUSIVE_EXCLUSIVE, text.getSpanFlags(badgeOf(text)));
        return badgeOf(text);
    }

    private void pick(byte[] picture) throws Exception {
        CustomBadge.keep(context, CustomBadge.prepare(new ByteArrayInputStream(picture)));
    }

    private int shownColor() {
        SpannableStringBuilder name = LocalProfileAppearance.badgeText(new Object(),
                new SpannableStringBuilder("me"), new BlueCheck(), "account-a", LocalProfileAppearance.NICKNAME);
        Paint paint = paint();
        return draw(badgeOf(name), name, paint).getPixel(20, middle(paint));
    }

    private static ReplacementSpan badgeOf(SpannableStringBuilder name) {
        ReplacementSpan[] spans = name.getSpans(name.length() - 1, name.length(), ReplacementSpan.class);
        assertEquals(1, spans.length);
        return spans[0];
    }

    private static Paint paint() {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(48);
        return paint;
    }

    private static final int BASELINE = 60;

    private static int middle(Paint paint) {
        return Math.round(BASELINE + (paint.ascent() + paint.descent()) / 2f);
    }

    private static Bitmap draw(ReplacementSpan badge, CharSequence text, Paint paint) {
        Bitmap bitmap = Bitmap.createBitmap(80, 100, Bitmap.Config.ARGB_8888);
        badge.draw(new Canvas(bitmap), text, text.length() - 1, text.length(), 0, 0, BASELINE, 100, paint);
        return bitmap;
    }

    private static byte[] png(int width, int height, int color) {
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(color);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
        return out.toByteArray();
    }

    private static InputStream zeros(int count) {
        return new InputStream() {
            int left = count;

            @Override public int read() {
                return left-- > 0 ? 0 : -1;
            }

            @Override public int read(byte[] buffer, int offset, int length) {
                if (left <= 0) return -1;
                int n = Math.min(length, left);
                left -= n;
                return n;
            }
        };
    }
}
