/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.settings.preference;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.preference.Preference;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.SettingsReturn;

/**
 * The row pinned to the top of every settings page while a restart is owed.
 *
 * <p>Flip three restart-gated switches and you got three identical toasts, then nothing; come
 * back later and nothing said a restart was still owed, and there was no way to do it although
 * the app can relaunch itself. This row counts the changes waiting and restarts TikTok when
 * pressed. It sits between the page header and its caption, on every page, and goes away with
 * the process, which is the only thing that settles the debt.
 */
@SuppressWarnings("deprecation")
public final class RestartPendingPreference extends Preference {
    public static final String KEY = "hushfeed_restart_pending";
    public static final String ROW_TAG = "hushfeed_restart_pending_row";

    /** What the press does with the context it is given. */
    public interface Restarter {
        void restart(Context context);
    }

    /**
     * What the press does. Tests put a recorder here; the real thing ends the process. Its own
     * interface rather than java.util.function: that package arrives at API 24 and this runs
     * from 23.
     */
    static Restarter restarter = Utils::restartApp;

    public RestartPendingPreference(Context context) {
        super(context);
        setKey(KEY);
        setPersistent(false);
        // The row is the button, so the list must not answer the press a second time.
        setSelectable(false);
        // Between the page header (-1000) and its caption (-900).
        setOrder(-950);
    }

    /** What the row says: one change, or how many. */
    public static String label(Context context) {
        int count = AbstractPreferenceFragment.restartPending.size();
        return L10n.quantity(context, count,
                "Restart TikTok to apply this change", "Restart TikTok to apply %1$d changes");
    }

    /** What the button says, whatever is owed: the count goes to a screen reader with it. */
    public static final String BUTTON_TEXT = "Tap to apply changes";
    /** The bar's green: white bold text on it reads at 5.1:1, and it stands 3:1 off either page. */
    public static final int GREEN = 0xFF2E7D32;
    /** The glyph's tile on the green: white at a quarter. */
    static final int TILE = 0x40FFFFFF;
    static final int TILE_DP = 30;

    /**
     * The green button, which the Feature Gate Lab also shows on its own page, so a restart owed
     * there looks and reads the same as one owed on a settings page: a restart glyph on its tile,
     * "Tap to apply changes" in the middle and a chevron as wide as the tile at the end. Follows
     * HushGram's SettingsDialog.restartBar.
     */
    public static TextView button(Context context, View.OnClickListener press) {
        TextView row = SettingsUi.text(context, L10n.t(context, BUTTON_TEXT), 15, Color.WHITE, Typeface.BOLD);
        row.setTag(ROW_TAG);
        row.setGravity(Gravity.CENTER);
        int pad = SettingsUi.dp(context, 16);
        row.setPaddingRelative(pad, pad, pad, pad);
        row.setMinHeight(SettingsUi.dp(context, 56));
        row.setMinimumHeight(SettingsUi.dp(context, 56));
        row.setMaxLines(2);
        int tile = SettingsUi.dp(context, TILE_DP);
        Drawable glyph = SettingsIcons.icon(context, SettingsIcons.UPDATES, Color.WHITE);
        GradientDrawable plate = new GradientDrawable();
        plate.setColor(TILE);
        plate.setCornerRadius(SettingsUi.dp(context, 8));
        int inset = SettingsUi.dp(context, 5);
        LayerDrawable start = new LayerDrawable(new Drawable[]{plate, new InsetDrawable(glyph, inset)});
        start.setBounds(0, 0, tile, tile);
        Drawable chevron = new Chevron(Color.WHITE, SettingsUi.dp(context, 2));
        chevron.setBounds(0, 0, tile, tile);
        row.setCompoundDrawablesRelative(start, null, chevron, null);
        row.setCompoundDrawablePadding(SettingsUi.dp(context, 12));
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(GREEN);
        surface.setCornerRadius(SettingsUi.dp(context, 14));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), surface, surface));
        row.setElevation(SettingsUi.dp(context, 6));
        row.setFocusable(true);
        row.setContentDescription(spoken(context));
        // A TextView with a click listener is read as text; the role has to be said.
        SettingsUi.markAsButton(row);
        row.setOnClickListener(press);
        return row;
    }

    /** Puts the count a screen reader hears in step with what's owed now. */
    public static void refresh(TextView row) {
        row.setText(L10n.t(row.getContext(), BUTTON_TEXT));
        row.setContentDescription(spoken(row.getContext()));
    }

    /** What a screen reader hears: the button's words, then what's owed, both from the table. */
    private static String spoken(Context context) {
        return L10n.t(context, BUTTON_TEXT) + ". " + label(context);
    }

    /** A white chevron pointing on, centred in its bounds and drawn at [stroke]. */
    static final class Chevron extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Chevron(int color, int stroke) {
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float arm = Math.min(bounds.width(), bounds.height()) * 0.22f;
            float x = bounds.exactCenterX();
            float y = bounds.exactCenterY();
            boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            float tip = rtl ? x - arm / 2 : x + arm / 2;
            float back = rtl ? x + arm / 2 : x - arm / 2;
            path.reset();
            path.moveTo(back, y - arm);
            path.lineTo(tip, y);
            path.lineTo(back, y + arm);
            canvas.drawPath(path, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        Context context = getContext();
        TextView row = button(context, view -> restart(view.getContext()));

        FrameLayout holder = new FrameLayout(context);
        holder.setBackgroundColor(SettingsUi.background());
        holder.setClipToPadding(false);
        // The cards' and the search's 18 dp side line, with room under it for the shadow.
        int side = SettingsUi.dp(context, ScreenColors.CARD_SIDE_DP);
        int ends = SettingsUi.dp(context, 10);
        holder.setPaddingRelative(side, ends, side, ends);
        holder.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return holder;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        TextView row = view.findViewWithTag(ROW_TAG);
        if (row != null) refresh(row);
    }

    /** Test seam: the press would otherwise end the test process. */
    public static void setRestarterForTests(Restarter replacement) {
        restarter = replacement == null ? Utils::restartApp : replacement;
    }

    /**
     * Notes the page open now and how far down it was, so the next start lands back there, then
     * relaunches. The row and the banner's Restart both come through here, and both are pressed on
     * a settings page.
     */
    static void restart(Context context) {
        TikTokPreferenceFragment open = TikTokPreferenceFragment.active();
        restartTo(context, open == null ? TikTokPreferenceFragment.PAGE_HOME : open.returnMarker());
    }

    /** Notes the page the next start should land on, then relaunches. */
    public static void restartTo(Context context, String page) {
        SettingsReturn.rememberBeforeRestart(page);
        restarter.restart(context);
    }
}
