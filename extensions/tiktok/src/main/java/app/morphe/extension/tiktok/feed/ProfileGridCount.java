/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.feed;

import android.content.SharedPreferences;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.DynamicDrawableSpan;
import android.text.style.ImageSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.tiktok.download.SavedVideoMark;
import app.morphe.extension.tiktok.publishdate.AlwaysShowPublishDatePatch;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.AnimatedText;

/**
 * What a profile grid cell shows for its view count. The grid adapter's bind and the cell holder's
 * own bind both ask here right after TikTok formats the count, as does TikTok Lite's own cell
 * (#588), and Show engagement rate,
 * Always show publish date and Advanced downloads each add their part while their switch is on:
 * the rate after the count ("12.3K · 4.2%"), the date and the video's length on a line of their
 * own under it ("Oct 7 · 0:42"; Where the date goes on grids can put the date after the count or
 * that line above it, #546), and a check mark before the count for a video saved here. The
 * count's view takes the cell's width less its icons, so the date and length get their own line
 * rather than pushing the count and the rate over it. TikTok's bar is a fixed 50dp and a long date
 * wraps to a third line, which it cut in half (#449, #462), so {@link #show} lets the bar grow.
 *
 * <p>Hide view counts on profile grids (#449) drops the count and, through {@link #show}, the play
 * icon in front of it. Whatever else is on moves up to the first line, and a cell with nothing
 * else to show is left blank.
 *
 * <p>The cells on screen follow those switches as they change (#588). A profile left open under
 * settings never binds its cells again, so each cell drawn here is kept in mind with its count and
 * video and redrawn in place when a switch that shapes the label changes.
 */
public final class ProfileGridCount {
    private static final String SEPARATOR = " · ";
    /** Where the date goes on grids (#546): after the count on its line, or on a line above it. */
    static final String SPOT_BESIDE = "beside";
    static final String SPOT_ABOVE = "above";

    /** A cell as it was last drawn here: what from, the label it got and the bind's own icons. */
    private static final class Drawn {
        final String count;
        final Object item;
        final boolean lite;
        /** TikTok's icons as its bind left them, before a date's line or a hidden count moved them. */
        final Drawable[] icons;
        /** Lite's play icon's visibility before a hidden count took it away, or -1 when it's untouched. */
        final int iconWas;
        final String shown;

        Drawn(String count, Object item, boolean lite, Drawable[] icons, int iconWas, String shown) {
            this.count = count;
            this.item = item;
            this.lite = lite;
            this.icons = icons;
            this.iconWas = iconWas;
            this.shown = shown;
        }
    }

    /** Every cell drawn here and what from, until its view goes. Main thread. */
    private static final Map<TextView, Drawn> DRAWN = new WeakHashMap<>();
    /** The label {@link #text} answered last and what from, for the show call right after it. */
    private static String answered;
    private static String answeredCount;
    private static Object answeredItem;
    /** The store the switches are watched in. The app has one; tests hand each test its own. */
    private static SharedPreferences watched;
    /** Held here, since SharedPreferences keeps its listeners weakly. */
    private static final SharedPreferences.OnSharedPreferenceChangeListener FLIPPED = (preferences, key) -> {
        if (shapesLabel(key)) redrawSoon();
    };

    private ProfileGridCount() {
    }

    public static String text(String count, Object item) {
        String label = label(count, item);
        answered = label;
        answeredCount = count;
        answeredItem = item;
        return label;
    }

    private static String label(String count, Object item) {
        if (count == null) {
            return null;
        }
        boolean hide = hidesViews();
        String top = hide ? EngagementRate.gridRate(item) : EngagementRate.gridCount(count, item);
        String date = AlwaysShowPublishDatePatch.gridDate(item);
        String length = GridVideoLength.gridLength(item);
        String spot = dateSpot();
        if (top != null && date != null && SPOT_BESIDE.equals(spot)) {
            top = top + SEPARATOR + date;
            date = null;
        }
        String under = date == null ? length : length == null ? date : date + SEPARATOR + length;
        if (top != null && under != null && SPOT_ABOVE.equals(spot)) {
            // The count's line goes last, with a saved video's mark still in front of the count.
            return under + "\n" + SavedVideoMark.gridText(top, item);
        }
        String text = top == null ? under : under == null ? top : top + "\n" + under;
        if (text == null) {
            // Nothing left but a saved video's mark, if it has one.
            return SavedVideoMark.gridText("", item);
        }
        return SavedVideoMark.gridText(text, item);
    }

    /**
     * Stands in for the holder bind's setText on its count view, right after TikTok put the play
     * icon in front of it. With the count hidden the icon goes too; otherwise the view is left as
     * TikTok set it, so a recycled cell gets its icon back on the next bind. A label that can run
     * past one line gets a bar tall enough for it.
     */
    public static void show(TextView view, CharSequence text) {
        Drawable[] icons = view.getCompoundDrawablesRelative();
        boolean hide = hidesViews();
        boolean lines = text != null && TextUtils.indexOf(text, '\n') >= 0;
        view.setText(!hide && lines ? iconOnCountLine(view, text) : text);
        remember(view, text, false, icons, -1);
        animate(view);
        if (hide || lines) {
            fitBar(view);
        }
        if (!hide) {
            return;
        }
        try {
            view.setCompoundDrawablesRelative(null, null, null, null);
        } catch (Throwable ex) {
            Logger.printException(() -> "Could not take the play icon off a grid cell", ex);
        }
    }

    /**
     * Stands in for the setText of TikTok Lite's grid cell (#588). Lite's play icon is a view of
     * its own, right before the count in the cell, so a hidden count takes that view away. Lite
     * shows it again on every bind, so a recycled cell gets it back once the switch is off. The
     * count's view sits at the bottom of the cell and grows upward, so a second line needs no
     * room made for it.
     */
    public static void showOnLite(TextView view, CharSequence text) {
        view.setText(text);
        int iconWas = -1;
        try {
            View icon = hidesViews() ? liteIcon(view) : null;
            if (icon != null) {
                iconWas = icon.getVisibility();
                icon.setVisibility(View.GONE);
            }
        } catch (Throwable ex) {
            Logger.printException(() -> "Could not take the play icon off a TikTok Lite grid cell", ex);
        }
        remember(view, text, true, null, iconWas);
        animate(view);
    }

    /** Lite's play icon: the image view right before the count in its cell, if there is one. */
    private static View liteIcon(TextView view) {
        if (!(view.getParent() instanceof ViewGroup)) {
            return null;
        }
        ViewGroup cell = (ViewGroup) view.getParent();
        int at = cell.indexOfChild(view);
        View icon = at > 0 ? cell.getChildAt(at - 1) : null;
        return icon instanceof ImageView ? icon : null;
    }

    /**
     * Keeps {@code view} in mind with the count and video {@link #text} answered for it, when
     * {@code text} is that answer (#588). Anything else on the view now isn't ours to redraw.
     */
    private static void remember(TextView view, CharSequence text, boolean lite, Drawable[] icons, int iconWas) {
        try {
            // The same object, not an equal label: the hooks hand the answer straight to the view.
            if (text == null || text != answered) {
                DRAWN.remove(view);
                return;
            }
            DRAWN.put(view, new Drawn(answeredCount, answeredItem, lite, icons, iconWas, view.getText().toString()));
            watch();
        } catch (Throwable ex) {
            Logger.printException(() -> "Could not note a grid cell for redrawing", ex);
        } finally {
            answered = null;
            answeredCount = null;
            answeredItem = null;
        }
    }

    /** Whether {@code key} is a switch the grid's label reads, or every key at once (null). */
    static boolean shapesLabel(String key) {
        return key == null || key.startsWith("publish_date_")
                || key.equals(Settings.VIDEO_LENGTH_ON_GRID.key) || key.equals(Settings.HIDE_GRID_VIEW_COUNT.key)
                || key.equals(Settings.SHOW_ENGAGEMENT_RATE.key) || key.equals(Settings.MARK_SAVED_VIDEOS.key)
                || key.equals(Settings.CHECK_SAVED_VIDEOS.key);
    }

    /**
     * Redraws once the store is done telling its listeners, so the settings page's own listener
     * has moved a flipped switch's value into its setting first. Main thread.
     */
    private static void redrawSoon() {
        new Handler(Looper.getMainLooper()).post(ProfileGridCount::redraw);
    }

    /**
     * Draws every cell still showing what was drawn here again from its count and video, with
     * TikTok's icons from its bind put back first (#588). A cell TikTok has hidden or set other
     * text on since is left to its next bind. Main thread.
     */
    static void redraw() {
        int redrawn = 0;
        for (Map.Entry<TextView, Drawn> entry : new ArrayList<>(DRAWN.entrySet())) {
            TextView view = entry.getKey();
            Drawn drawn = entry.getValue();
            if (view == null || drawn == null) continue;
            if (view.getVisibility() != View.VISIBLE || !drawn.shown.equals(view.getText().toString())) {
                DRAWN.remove(view);
                continue;
            }
            try {
                if (drawn.lite) {
                    View icon = drawn.iconWas >= 0 ? liteIcon(view) : null;
                    if (icon != null) icon.setVisibility(drawn.iconWas);
                    showOnLite(view, text(drawn.count, drawn.item));
                } else {
                    Drawable[] icons = drawn.icons;
                    view.setCompoundDrawablesRelative(icons[0], icons[1], icons[2], icons[3]);
                    show(view, text(drawn.count, drawn.item));
                }
                redrawn++;
            } catch (Throwable ex) {
                Logger.printException(() -> "Could not redraw a grid cell", ex);
            }
        }
        int count = redrawn;
        if (count > 0) Logger.printDebug(() -> "Profile grids: redrew " + count + " cells for a changed grid switch");
    }

    private static void watch() {
        SharedPreferences store = Setting.preferences.preferences;
        if (store == watched) return;
        if (watched != null) watched.unregisterOnSharedPreferenceChangeListener(FLIPPED);
        store.registerOnSharedPreferenceChangeListener(FLIPPED);
        watched = store;
    }

    /**
     * Keeps the play icon beside the count when a date or length takes a line under it (#519).
     * Android centers a start icon on the whole label, so with two lines it sat between them and
     * with three by the date. The icon moves into the count's line instead, at TikTok's size and
     * with its gap, and the other lines start at the cell's edge. That's the first line, or the
     * last with the date above the count (#546). TikTok puts the icon back on the next bind, so a
     * recycled cell with one line shows it as before.
     */
    static CharSequence iconOnCountLine(TextView view, CharSequence text) {
        try {
            Drawable[] icons = view.getCompoundDrawablesRelative();
            Drawable icon = icons[0];
            if (icon == null) {
                return text;
            }
            Rect bounds = icon.getBounds();
            int width = bounds.width() > 0 ? bounds.width() : icon.getIntrinsicWidth();
            int height = bounds.height() > 0 ? bounds.height() : icon.getIntrinsicHeight();
            if (width <= 0 || height <= 0) {
                return text;
            }
            // Its own copy, as the cells may share the one TikTok hands out.
            Drawable.ConstantState state = icon.getConstantState();
            Drawable own = state != null ? state.newDrawable(view.getResources()).mutate() : icon;
            int gap = Math.max(0, view.getCompoundDrawablePadding());
            boolean rtl = view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            Drawable placed = new InsetDrawable(own, rtl ? gap : 0, 0, rtl ? 0 : gap, 0);
            placed.setBounds(0, 0, width + gap, height);
            int align = Build.VERSION.SDK_INT >= 29 ? DynamicDrawableSpan.ALIGN_CENTER : DynamicDrawableSpan.ALIGN_BOTTOM;
            int at = SPOT_ABOVE.equals(dateSpot()) ? TextUtils.lastIndexOf(text, '\n') + 1 : 0;
            SpannableStringBuilder label = new SpannableStringBuilder(text);
            label.insert(at, " ");
            label.setSpan(new ImageSpan(placed, align), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            view.setCompoundDrawablesRelative(null, icons[1], icons[2], icons[3]);
            return label;
        } catch (Throwable ex) {
            Logger.printException(() -> "Could not keep the play icon by a grid cell's count", ex);
            return text;
        }
    }

    /**
     * Turns the bar's fixed height into its minimum, so it looks the same until the label needs
     * more and then grows up the cell from the bottom edge it's pinned to. A recycled cell's bar is
     * already done, and a shorter label in it still sits at TikTok's height.
     */
    private static void fitBar(TextView view) {
        try {
            if (!(view.getParent() instanceof View)) {
                return;
            }
            View bar = (View) view.getParent();
            ViewGroup.LayoutParams params = bar.getLayoutParams();
            if (params == null || params.height <= 0) {
                return;
            }
            bar.setMinimumHeight(params.height);
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            bar.setLayoutParams(params);
        } catch (Throwable ex) {
            Logger.printException(() -> "Could not make room for a grid cell's label", ex);
        }
    }

    static boolean hidesViews() {
        return SettingsStatus.alwaysShowPublishDateEnabled && Settings.HIDE_GRID_VIEW_COUNT.get();
    }

    /** Whether this build hooks the grid's count, so Animated counts can reach it (#606). */
    public static boolean hooked() {
        return SettingsStatus.engagementRateEnabled || SettingsStatus.alwaysShowPublishDateEnabled
                || SettingsStatus.advancedDownloadsEnabled;
    }

    /**
     * Animated counts (#606). Every cell is noted, so the switch reaches the grid on screen as it
     * changes; a cell wears the look only while the switch is on and a look is picked.
     */
    private static void animate(TextView view) {
        try {
            AnimatedText.wearChosen(view, AnimatedText.GRID_COUNTS);
        } catch (Throwable ex) {
            Logger.printException(() -> "Could not animate a grid cell's count", ex);
        }
    }

    /**
     * Where the date's line goes (#546): "under" the count as before, "beside" it after the
     * count, or "above" it, which takes the length along. Under while grid dates are off.
     */
    private static String dateSpot() {
        if (!SettingsStatus.alwaysShowPublishDateEnabled || !Settings.PUBLISH_DATE_ON_GRID.get()) return "under";
        return Settings.PUBLISH_DATE_GRID_SPOT.get();
    }
}
