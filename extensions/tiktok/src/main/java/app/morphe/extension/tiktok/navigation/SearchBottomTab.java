/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.navigation;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.tiktok.blockauthor.FeedVisibility;
import app.morphe.extension.tiktok.comment.CommentSearch;
import app.morphe.extension.tiktok.interaction.GestureActions;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

/**
 * Search in the bottom bar (#558): one more bottom tab, after TikTok's last one, that opens
 * TikTok's own search page the way its home screen Search shortcut does.
 *
 * <p>TikTok has no Search tab to turn on. Its tab keys name SEARCH, but no tab protocol stands
 * behind that key, and the server's tab layout fills exactly five spots. So the tab is a view of
 * Hushfeed's own in TikTok's bar. On 48.1.3 that bar is a horizontal LinearLayout that TikTok
 * clears and refills with one cell per tab, each 0 wide with a weight of 1. A sixth cell with the
 * same weight takes an even share, and TikTok's tabs keep their order and their child positions,
 * so Home, Friends, Inbox and Profile stay where TikTok's code looks for them.
 *
 * <p>Rides on {@link HomeTabSettingsShortcut}'s front window and layout passes: each pass puts the
 * cell back at the end of a bar TikTok rebuilt, and takes it out when the switch goes off,
 * Hushfeed is paused, or Search instead of Home already turns Home into the search button. Before
 * each frame the cell takes the look of an unselected TikTok tab beside it (where its icon and
 * name sit, the name's size, face and colour, and whether names show at all).
 */
public final class SearchBottomTab {
    private static WeakReference<Cell> added = new WeakReference<>(null);

    private SearchBottomTab() {
    }

    /**
     * Whether the tab shows. It needs the feed tab navigation hooks, which bring the main
     * activity's layout passes, and Search instead of Home makes it a second search button.
     */
    public static boolean isOn() {
        return SettingsStatus.feedNavigationEnabled && Settings.SEARCH_BOTTOM_TAB.get()
                && !Settings.SEARCH_INSTEAD_OF_HOME.get();
    }

    /** Called on each layout pass of the main activity in front. */
    static void apply(Activity activity) {
        try {
            Cell cell = added.get();
            LinearLayout bar = isOn() ? bar(FeedVisibility.homeTabView(activity)) : null;
            if (bar == null) {
                if (cell != null) detach(cell);
                return;
            }
            if (cell == null || cell.getContext() != activity) {
                if (cell != null) detach(cell);
                cell = new Cell(activity);
                added = new WeakReference<>(cell);
            }
            int at = bar.indexOfChild(cell);
            if (at >= 0 && at == bar.getChildCount() - 1) return;
            // A rebuilt bar, or a tab TikTok added after this one: the cell goes back at the end.
            detach(cell);
            bar.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        } catch (Throwable error) {
            Logger.printException(() -> "Could not add the Search tab to the bottom bar", error);
        }
    }

    /** The bar the Home tab sits in, when it is the horizontal LinearLayout this was built for. */
    @Nullable
    static LinearLayout bar(@Nullable View home) {
        if (home == null) return null;
        ViewParent parent = home.getParent();
        if (!(parent instanceof LinearLayout)) return null;
        LinearLayout bar = (LinearLayout) parent;
        return bar.getOrientation() == LinearLayout.HORIZONTAL ? bar : null;
    }

    /** The main activity followed was destroyed: its bar goes with it, and so does the cell. */
    static void release() {
        Cell cell = added.get();
        if (cell != null) detach(cell);
        added = new WeakReference<>(null);
    }

    private static void detach(View cell) {
        ViewParent parent = cell.getParent();
        if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(cell);
    }

    /** The Search tab: a magnifier over the name Search, drawn like TikTok's tab beside it. */
    static final class Cell extends FrameLayout implements ViewTreeObserver.OnPreDrawListener {
        final ImageView icon;
        final TextView name;
        final CommentSearch.SearchGlyphDrawable glyph;
        /** Set once TikTok's tab view turns out to have no icon or name getter, so frames cost nothing. */
        private boolean missing;
        @Nullable
        private Class<?> modelType;
        @Nullable
        private Method iconGetter;
        @Nullable
        private Method titleGetter;

        Cell(Context context) {
            super(context);
            glyph = new CommentSearch.SearchGlyphDrawable(context, Color.WHITE);
            icon = new ImageView(context);
            icon.setImageDrawable(glyph);
            icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            name = new TextView(context);
            name.setText(L10n.t("Search"));
            name.setSingleLine(true);
            name.setGravity(Gravity.CENTER);
            name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(icon, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            addView(name, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
            setContentDescription(L10n.t("Search"));
            setOnClickListener(view -> GestureActions.openSearchPage(view.getContext()));
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            getViewTreeObserver().addOnPreDrawListener(this);
        }

        @Override
        protected void onDetachedFromWindow() {
            getViewTreeObserver().removeOnPreDrawListener(this);
            super.onDetachedFromWindow();
        }

        /** Always lets the frame draw: a change made here shows on the next one. */
        @Override
        public boolean onPreDraw() {
            try {
                follow();
            } catch (Throwable error) {
                missing = true;
                Logger.printException(() -> "Could not draw the Search tab like TikTok's tabs", error);
            }
            return true;
        }

        /** Takes the look of a TikTok tab in the same bar, and says whether anything changed. */
        boolean follow() {
            if (missing) return false;
            ViewParent parent = getParent();
            if (!(parent instanceof ViewGroup)) return false;
            View model = model((ViewGroup) parent);
            if (model == null) return false;
            boolean changed = false;
            TextView title = textOf(model);
            if (title != null) {
                int color = title.getCurrentTextColor();
                if (name.getCurrentTextColor() != color) {
                    name.setTextColor(color);
                    changed = true;
                }
                if (glyph.getColor() != color) {
                    glyph.setColor(color);
                    changed = true;
                }
                if (name.getTextSize() != title.getTextSize()) {
                    name.setTextSize(TypedValue.COMPLEX_UNIT_PX, title.getTextSize());
                    changed = true;
                }
                if (name.getTypeface() != title.getTypeface()) {
                    name.setTypeface(title.getTypeface());
                    changed = true;
                }
                // Hide the bottom tab names, or TikTok's own nameless bar, leaves the icon alone.
                int shown = title.getVisibility() == View.VISIBLE ? View.VISIBLE : View.GONE;
                if (name.getVisibility() != shown) {
                    name.setVisibility(shown);
                    changed = true;
                }
                int top = topIn(title, model);
                if (top >= 0 && title.getHeight() > 0) changed |= place(name, top, ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            View theirs = viewOf(model, iconGetter);
            if (theirs != null && theirs.getWidth() > 0 && theirs.getHeight() > 0) {
                int top = topIn(theirs, model);
                if (top >= 0) {
                    LayoutParams params = (LayoutParams) icon.getLayoutParams();
                    if (params.width != theirs.getWidth() || params.height != theirs.getHeight()) {
                        params.width = theirs.getWidth();
                        params.height = theirs.getHeight();
                        icon.setLayoutParams(params);
                        changed = true;
                    }
                    changed |= place(icon, top, params.height);
                }
            }
            return changed;
        }

        /** Puts {@code view} at {@code top} from the cell's top, across its middle. */
        private static boolean place(View view, int top, int height) {
            LayoutParams params = (LayoutParams) view.getLayoutParams();
            int gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            if (params.gravity == gravity && params.topMargin == top && params.height == height) return false;
            params.gravity = gravity;
            params.topMargin = top;
            params.height = height;
            view.setLayoutParams(params);
            return true;
        }

        /**
         * The TikTok tab to look like: the first one with an icon and a name that isn't selected,
         * since this tab never is, or the first one with both when every other is selected.
         */
        @Nullable
        private View model(ViewGroup bar) {
            View fallback = null;
            for (int i = 0; i < bar.getChildCount(); i++) {
                View tab = bar.getChildAt(i);
                if (tab == this || tab.getVisibility() != View.VISIBLE || !readable(tab)) continue;
                if (!tab.isSelected()) return tab;
                if (fallback == null) fallback = tab;
            }
            return fallback;
        }

        /** Whether the tab view has TikTok's icon and name getters, read once per class. */
        private boolean readable(View tab) {
            Class<?> type = tab.getClass();
            if (type == modelType) return true;
            try {
                Method icon = type.getMethod("getTabIcon");
                Method title = type.getMethod("getTabTitleView");
                modelType = type;
                iconGetter = icon;
                titleGetter = title;
                return true;
            } catch (NoSuchMethodException other) {
                // TikTok's Create button, or a tab of another kind: not a model.
                return false;
            }
        }

        @Nullable
        private TextView textOf(View tab) {
            View title = viewOf(tab, titleGetter);
            return title instanceof TextView ? (TextView) title : null;
        }

        @Nullable
        private static View viewOf(View tab, @Nullable Method getter) {
            if (getter == null) return null;
            try {
                Object value = getter.invoke(tab);
                return value instanceof View ? (View) value : null;
            } catch (ReflectiveOperationException unreadable) {
                return null;
            }
        }

        /** Where {@code child} sits from {@code ancestor}'s top, or -1 when it isn't inside it. */
        private static int topIn(View child, View ancestor) {
            int top = 0;
            View at = child;
            for (int step = 0; step < 8 && at != null; step++) {
                if (at == ancestor) return top;
                top += at.getTop();
                ViewParent parent = at.getParent();
                at = parent instanceof View ? (View) parent : null;
            }
            return -1;
        }
    }

    @Nullable
    static Cell cellForTests() {
        return added.get();
    }

    static void resetForTests() {
        release();
    }
}
