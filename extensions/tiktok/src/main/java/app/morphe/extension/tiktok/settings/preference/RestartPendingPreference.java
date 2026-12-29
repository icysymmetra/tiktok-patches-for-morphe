/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.settings.preference;

import android.content.Context;
import android.view.View;
import android.widget.ImageView;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.SettingsReturn;

/** The restart affordance lives in the toolbar, outside the scrolling preference list. */
public final class RestartPendingPreference {
    private RestartPendingPreference() {}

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

    /** Include the pending count for assistive technologies. */
    public static String label(Context context) {
        int count = AbstractPreferenceFragment.restartPending.size();
        return L10n.quantity(context, count,
                "Restart TikTok to apply this change", "Restart TikTok to apply %1$d changes");
    }

    /** Always occupies a fixed 48 dp slot, even when the action is hidden. */
    public static ImageView button(Context context, View.OnClickListener press) {
        ImageView action = new ImageView(context);
        action.setTag(ROW_TAG);
        action.setImageDrawable(new RestartIcon(SettingsUi.accent()));
        int inset = SettingsUi.dp(context, 12);
        action.setPadding(inset, inset, inset, inset);
        action.setBackground(SettingsUi.pressAndFocusOver(context, SettingsUi.RADIUS_CONTROL,
                SettingsUi.focusRing(context, SettingsUi.RADIUS_CONTROL)));
        action.setFocusable(true);
        SettingsUi.markAsButton(action);
        action.setOnClickListener(press);
        if (android.os.Build.VERSION.SDK_INT >= 26)
            action.setTooltipText(L10n.t(context, "Restart now"));
        refresh(action);
        return action;
    }

    public static void refresh(View action) {
        Context context = action.getContext();
        action.setContentDescription(L10n.t(context, "Restart now") + ". " + label(context));
    }

    /** A clockwise refresh arrow on a 24 dp grid. */
    private static final class RestartIcon extends android.graphics.drawable.Drawable {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        RestartIcon(int color) {
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(2);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            paint.setColor(color);
        }
        @Override public void draw(android.graphics.Canvas c) {
            android.graphics.Rect r = getBounds();
            int save = c.save();
            c.translate(r.left, r.top);
            c.scale(r.width() / 24f, r.height() / 24f);
            c.drawArc(4, 4, 20, 20, 22, 308, false, paint);
            c.drawLine(19, 3, 19, 8, paint);
            c.drawLine(19, 8, 14, 8, paint);
            c.restoreToCount(save);
        }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) {
            paint.setColorFilter(filter);
            invalidateSelf();
        }
    }

    /** Test seam: the press would otherwise end the test process. */
    public static void setRestarterForTests(Restarter replacement) {
        restarter = replacement == null ? Utils::restartApp : replacement;
    }

    /** Return to the current page and scroll position after a toolbar or banner restart. */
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
