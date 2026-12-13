/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.feed;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import androidx.annotation.Nullable;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.tiktok.settings.Settings;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Glass sheets and menus (#549): the bottom bar's glass on TikTok's comment sheet, its TUX sheets
 * (the share sheet, a video's long-press menu and every other sheet built on BaseSheet), the
 * profile's side menu and Hushfeed's own dialogs.
 *
 * <p>Each one's solid surface gives way to a see-through tint of TikTok's own color for it, as
 * solid as Glass opacity says, rounded by Pill corners and edged with the bar's thin rim. Keeping
 * the sheet's own color is what keeps its text readable in the light theme and the dark one. On
 * Android 12 and up what's behind is blurred: a sheet's or a dialog's own window blurs the screen
 * under it, the comment sheet blurs the video behind it the way the bar does, and the side menu
 * blurs the profile page under it. A phone that can't blur across windows gets the app's own
 * screen under the sheet or dialog blurred instead, only while that window shows. Where nothing
 * can blur, the tint is more solid, and nearly solid for a window with nothing blurred behind it.
 *
 * <p>Everything is read as a sheet lays out, so the switch needs no restart, and with it off the
 * next layout puts TikTok's surface back. A sheet with no solid surface to find is left as TikTok
 * draws it.
 */
public final class GlassSheets {
    static final String FAMILY = "glass sheets";

    static final int TOP_LEFT = 1, TOP_RIGHT = 2, BOTTOM_RIGHT = 4, BOTTOM_LEFT = 8;
    static final int ALL = TOP_LEFT | TOP_RIGHT | BOTTOM_RIGHT | BOTTOM_LEFT;
    static final int TOP = TOP_LEFT | TOP_RIGHT, BOTTOM = BOTTOM_LEFT | BOTTOM_RIGHT;
    static final int LEFT = TOP_LEFT | BOTTOM_LEFT, RIGHT = TOP_RIGHT | BOTTOM_RIGHT;

    /** How far a window blurs the screen behind it, in dp. */
    static final float WINDOW_BLUR_DP = 24f;
    /** How far the side menu blurs the page under it, in dp. */
    static final float PAGE_BLUR_DP = 16f;
    /** The most views one look through a sheet visits, so a long list costs a bounded pass. */
    static final int MAX_VISITS = 400;
    /** How many times one sheet's surface is dressed again after TikTok swapped it out. */
    static final int MAX_DRESSINGS = 20;

    /** The phone's blurs, which a test stands in for: Robolectric draws no window blur. */
    interface Backdrop {
        /** True when this window can blur what's behind it now (Android 12 and up, blur not turned off). */
        boolean windowBlurAvailable(Window window);

        /** Blurs the whole screen behind {@code window} by {@code radius} pixels, or stops at 0. */
        void blurBehind(Window window, int radius);

        /** Blurs the screen behind {@code window}'s own background by {@code radius} pixels. */
        void blurBackground(Window window, int radius);

        /** Blurs {@code view} as it draws by {@code radius} pixels, or stops at 0. */
        void blurView(View view, float radius);
    }

    static Backdrop backdrop = new SystemBackdrop();

    private static boolean tuxHooked, commentHooked, sidebarHooked, pageMenuHooked;
    private static boolean hooksChecked, missingNoted;

    private static final Map<View, Sheet> SHEETS = new WeakHashMap<>();
    private static final Map<Object, Menu> MENUS = new WeakHashMap<>();
    /** The blur under each window's decor that asked for one, by that decor. */
    private static final Map<View, Behind> BEHINDS = new WeakHashMap<>();
    /** How many showing windows blur each activity's content, so stacked dialogs blur it once. */
    private static final Map<View, Integer> BLURRED_UNDER = new WeakHashMap<>();
    /** Activities paused since they were last resumed. */
    private static final Map<Activity, Boolean> PAUSED = new WeakHashMap<>();
    @Nullable private static WeakReference<Application> lifecycleOn;
    @Nullable private static SharedPreferences switchWatched;
    /** Held here, since SharedPreferences keeps its listeners weakly. */
    private static final SharedPreferences.OnSharedPreferenceChangeListener SWITCH = (preferences, key) -> {
        if (key == null || key.equals(Settings.GLASS_SHEETS.key)) syncBehinds(null);
    };

    /** What sits behind a sheet or dialog in its own window. */
    enum Backing {
        /** The phone blurs the screen behind the window. */
        WINDOW_BLUR,
        /** The phone can't blur across windows, so the activity's own content under it is blurred. */
        BLUR_UNDER,
        /** Nothing behind is blurred, so the tint is nearly solid. */
        SOLID_TINT
    }

    /** Which backing a window gets: the phone's blur, else the activity's content blurred, else a solid tint. */
    static Backing backing(boolean android12, boolean windowBlur, boolean activityUnder) {
        if (!android12) return Backing.SOLID_TINT;
        if (windowBlur) return Backing.WINDOW_BLUR;
        return activityUnder ? Backing.BLUR_UNDER : Backing.SOLID_TINT;
    }

    private GlassSheets() {
    }

    // The patch calls these at settings load, one for each hook it put in.

    public static void tuxSheetHooked() {
        tuxHooked = true;
    }

    public static void commentSheetHooked() {
        commentHooked = true;
    }

    public static void sidebarMenuHooked() {
        sidebarHooked = true;
    }

    public static void pageMenuHooked() {
        pageMenuHooked = true;
    }

    /** Runs after the markers above: a hook this build didn't take shows as missing once the switch is on. */
    public static void checkHooks() {
        hooksChecked = true;
        noteMissing();
    }

    /** Puts each hook the patch couldn't place in the report, once, while the switch is on. */
    static void noteMissing() {
        if (missingNoted || !hooksChecked || !Settings.GLASS_SHEETS.get()) return;
        missingNoted = true;
        if (!tuxHooked) HookStatus.missingMember(FAMILY, "hook", "BaseSheet", "onStart");
        if (!commentHooked) HookStatus.missingMember(FAMILY, "hook", "BaseCommentPageContainerFragment", "onViewCreated");
        if (!sidebarHooked) HookStatus.missingMember(FAMILY, "hook", "ProfileSidebarPageFragment", "onViewCreated");
        if (!pageMenuHooked) HookStatus.missingMember(FAMILY, "hook", "ProfilePageMenuFragment", "onViewCreated");
    }

    /** Test seam: forgets what the patch said and what was reported. */
    static void resetForTests() {
        tuxHooked = commentHooked = sidebarHooked = pageMenuHooked = false;
        hooksChecked = missingNoted = false;
        SHEETS.clear();
        MENUS.clear();
        // A decor from an earlier test still holds its Behind as a listener: it must do nothing now.
        for (Behind behind : new ArrayList<>(BEHINDS.values())) {
            behind.wanted = false;
            behind.on = false;
        }
        BEHINDS.clear();
        BLURRED_UNDER.clear();
        PAUSED.clear();
        backdrop = new SystemBackdrop();
    }

    // Hook entry points.

    /** From BaseSheet.onStart, with the dialog it just read (null before it has one). */
    public static void tuxSheetShown(@Nullable Dialog dialog) {
        try {
            if (dialog == null) return;
            Window window = dialog.getWindow();
            if (window == null) return;
            HookStatus.bound(FAMILY, "tux sheet");
            View decor = window.peekDecorView();
            if (decor != null) track(decor, "tux sheet", window, false);
        } catch (RuntimeException failure) {
            HookStatus.threw(FAMILY, "tux sheet", failure);
            Logger.printException(() -> "Glass sheets: could not dress a TUX sheet", failure);
        }
    }

    /** From the comment sheet's onViewCreated, before TikTok's own, with its view. */
    public static void commentSheetCreated(@Nullable View view) {
        try {
            if (view == null) return;
            HookStatus.bound(FAMILY, "comment sheet");
            track(view, "comment sheet", null, true);
        } catch (RuntimeException failure) {
            HookStatus.threw(FAMILY, "comment sheet", failure);
            Logger.printException(() -> "Glass sheets: could not dress the comment sheet", failure);
        }
    }

    /** From the profile menu pages' onViewCreated: the side menu and the server-built menu page. */
    public static void menuPageCreated(@Nullable Object fragment, @Nullable View view) {
        String kind = menuKind(fragment);
        try {
            if (fragment == null || view == null) return;
            HookStatus.bound(FAMILY, kind);
            Sheet sheet = track(view, kind, null, false);
            menu(fragment).attach(view, sheet);
        } catch (RuntimeException failure) {
            HookStatus.threw(FAMILY, kind, failure);
            Logger.printException(() -> "Glass sheets: could not dress the " + kind, failure);
        }
    }

    /** From a menu page's onNodeShow: it's on screen now. */
    public static void menuPageShown(@Nullable Object fragment) {
        menuNode(fragment, true);
    }

    /** From a menu page's onNodeHide: it's gone from the screen. */
    public static void menuPageHidden(@Nullable Object fragment) {
        menuNode(fragment, false);
    }

    private static void menuNode(@Nullable Object fragment, boolean shown) {
        if (fragment == null) return;
        try {
            Menu menu = menu(fragment);
            menu.shown = shown;
            syncPage(menu);
        } catch (RuntimeException failure) {
            HookStatus.threw(FAMILY, menuKind(fragment), failure);
            Logger.printException(() -> "Glass sheets: could not follow the profile menu", failure);
        }
    }

    static String menuKind(@Nullable Object fragment) {
        return fragment != null && fragment.getClass().getName().contains("Sidebar") ? "side menu" : "page menu";
    }

    /**
     * Hushfeed's own dialogs, from SettingsUi.styleFramedDialog once it gave the window its panel:
     * with the switch on, the panel becomes glass of the same color and, where the phone can, the
     * screen behind the dialog blurs. A phone that can't blur across windows gets the settings
     * under the dialog blurred while it shows. Returns the glass it put on, or null when it left
     * the panel.
     */
    @Nullable
    public static Drawable ownDialog(Window window, int surfaceColor) {
        try {
            if (window == null || !Settings.GLASS_SHEETS.get()) return null;
            noteMissing();
            float density = window.getContext().getResources().getDisplayMetrics().density;
            Face face = new Face(density, surfaceColor, radiusPx(Settings.GLASS_CORNERS.get(), density));
            boolean android12 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
            boolean blur = android12 && backdrop.windowBlurAvailable(window);
            View under = android12 && !blur ? contentUnder(window) : null;
            Backing backing = backing(android12, blur, under != null);
            face.backdropBlurred = backing != Backing.SOLID_TINT;
            face.nothingBehind = backing == Backing.SOLID_TINT;
            GlassGradient glass = new GlassGradient(face);
            window.setBackgroundDrawable(glass);
            if (blur) {
                backdrop.blurBackground(window, Math.round(WINDOW_BLUR_DP * density));
                HookStatus.bound(FAMILY, "own dialog blurred");
            }
            Behind behind = BEHINDS.get(window.getDecorView());
            if (backing == Backing.BLUR_UNDER) {
                behindOf(window.getDecorView(), "own dialog").want(window, under, WINDOW_BLUR_DP * density);
            } else if (behind != null) {
                behind.drop();
            }
            HookStatus.bound(FAMILY, "own dialog");
            return glass;
        } catch (RuntimeException failure) {
            HookStatus.threw(FAMILY, "own dialog", failure);
            Logger.printException(() -> "Glass sheets: could not dress a Metra dialog", failure);
            return null;
        }
    }

    // The look's numbers.

    /** The radius Pill corners gives a sheet: 12dp, 20dp, or 28dp for "round". */
    static float radiusPx(String corners, float density) {
        if ("standard".equals(corners)) return 12f * density;
        if ("rounder".equals(corners)) return 20f * density;
        return 28f * density;
    }

    /**
     * How much of the tint is the sheet's own color: 78% over a blurred backdrop and 90% over a
     * sharp one at Standard, Glass opacity moving it the way it moves the bar's, never under 60%
     * and 80%, so the sheet's text stays readable over anything.
     */
    static float share(boolean blurred, String opacity) {
        float base = blurred ? 0.78f : 0.9f;
        float floor = blurred ? 0.6f : 0.8f;
        float shown = 1f - (1f - base) / SeeThroughBottomBar.opacityScale(opacity);
        return Math.max(floor, Math.min(0.97f, shown));
    }

    /**
     * The tint of a sheet or dialog in its own window with nothing blurred behind it: 96% of its
     * own color at Standard, never under 92%, so the busy text behind can't read through its own.
     */
    static float solidShare(String opacity) {
        float shown = 1f - (1f - 0.96f) / SeeThroughBottomBar.opacityScale(opacity);
        return Math.max(0.92f, Math.min(0.98f, shown));
    }

    /**
     * Which corners round for a surface at {@code box} in a window {@code width} by {@code height}:
     * the top two for a sheet up from the bottom, the inner two for a full height page in from a
     * side, none for one filling the window, else all four.
     */
    static int corners(Rect box, int width, int height, float density) {
        boolean left = box.left <= 2f * density;
        boolean right = box.right >= width - 2f * density;
        boolean top = box.top <= 56f * density;
        boolean bottom = box.bottom >= height - 64f * density;
        if (top && bottom && left && right) return 0;
        if (top && bottom && right && !left) return LEFT;
        if (top && bottom && left && !right) return RIGHT;
        if (bottom) return TOP;
        if (top && left && right) return BOTTOM;
        return ALL;
    }

    /** The color of a solid, nearly opaque background, or null for anything else. */
    @Nullable
    static Integer solid(@Nullable Drawable background) {
        if (background == null || background instanceof GlassGradient || background instanceof GlassColor) return null;
        int color;
        if (background instanceof ColorDrawable) {
            color = ((ColorDrawable) background).getColor();
        } else if (background instanceof GradientDrawable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            ColorStateList colors = ((GradientDrawable) background).getColor();
            if (colors == null || colors.isStateful()) return null;
            if (background.getAlpha() < 0xE6) return null;
            color = colors.getDefaultColor();
        } else {
            return null;
        }
        return Color.alpha(color) >= 0xE6 ? color : null;
    }

    /**
     * The sheet's surface: the first shown view, nearest the top of the tree, with a solid
     * background at least half as wide as the sheet and 48dp tall. A dialog's own window
     * background is left out, since a sheet draws inside a see-through window.
     */
    @Nullable
    static View findSurface(View root, boolean skipRoot, float density) {
        int minWidth = root.getWidth() / 2;
        float minHeight = 48f * density;
        ArrayDeque<View> queue = new ArrayDeque<>();
        ArrayDeque<Integer> depths = new ArrayDeque<>();
        queue.add(root);
        depths.add(0);
        int visits = 0;
        while (!queue.isEmpty() && visits++ < MAX_VISITS) {
            View view = queue.poll();
            int depth = depths.poll();
            if (view.getVisibility() != View.VISIBLE) continue;
            if (!(skipRoot && view == root) && view.getWidth() >= minWidth && view.getHeight() >= minHeight
                    && solid(view.getBackground()) != null) {
                return view;
            }
            if (view instanceof ViewGroup && depth < 8) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    queue.add(group.getChildAt(i));
                    depths.add(depth + 1);
                }
            }
        }
        return null;
    }

    // One sheet.

    /** One sheet or menu page: its root, where its glass went and what was there before. */
    static final class Sheet implements ViewTreeObserver.OnGlobalLayoutListener, View.OnAttachStateChangeListener {
        final String kind;
        final WeakReference<View> root;
        @Nullable final WeakReference<Window> window;
        /** The comment sheet, which blurs the video behind it the way the bar does. */
        final boolean videoBlur;
        WeakReference<View> surface = new WeakReference<>(null);
        Drawable original;
        Drawable glass;
        Face face;
        /** The fills under the glass in the sheet's own color, with the alpha each had. */
        final Map<Drawable, Integer> cleared = new WeakHashMap<>();
        boolean windowBlurred;
        /** The activity's content blurred under a sheet in its own window, where the phone can't blur across windows. */
        @Nullable Behind behind;
        /** Set by the side menu while the page under it is blurred. */
        boolean pageBlurred;
        boolean listening;
        boolean failed;
        boolean notedNoSurface;
        int dressings;

        Sheet(View root, String kind, @Nullable Window window, boolean videoBlur) {
            this.root = new WeakReference<>(root);
            this.kind = kind;
            this.window = window == null ? null : new WeakReference<>(window);
            this.videoBlur = videoBlur;
        }

        @Override
        public void onGlobalLayout() {
            refreshSafely(this);
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            listen(view);
            refreshSafely(this);
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            ViewTreeObserver observer = view.getViewTreeObserver();
            if (listening && observer.isAlive()) observer.removeOnGlobalLayoutListener(this);
            listening = false;
            if (face != null && face.blur != null) face.blur.release();
        }

        void listen(View view) {
            if (listening) return;
            view.getViewTreeObserver().addOnGlobalLayoutListener(this);
            listening = true;
        }
    }

    static Sheet track(View root, String kind, @Nullable Window window, boolean videoBlur) {
        Sheet sheet = SHEETS.get(root);
        if (sheet == null) {
            sheet = new Sheet(root, kind, window, videoBlur);
            SHEETS.put(root, sheet);
            root.addOnAttachStateChangeListener(sheet);
            if (root.isAttachedToWindow()) sheet.listen(root);
        }
        refreshSafely(sheet);
        return sheet;
    }

    /** The sheet tracked at {@code root}, for the tests. */
    @Nullable
    static Sheet sheetAt(View root) {
        return SHEETS.get(root);
    }

    static void refreshSafely(Sheet sheet) {
        if (sheet.failed) return;
        try {
            refresh(sheet);
        } catch (RuntimeException failure) {
            sheet.failed = true;
            HookStatus.threw(FAMILY, sheet.kind, failure);
            Logger.printException(() -> "Glass sheets: could not dress the " + sheet.kind, failure);
        }
    }

    /** Dresses the sheet while the switch is on and undresses it while it's off. Safe on every layout. */
    static void refresh(Sheet sheet) {
        View root = sheet.root.get();
        if (root == null) return;
        if (!Settings.GLASS_SHEETS.get()) {
            restore(sheet);
            return;
        }
        noteMissing();
        View surface = sheet.surface.get();
        if (surface != null && surface.getBackground() != sheet.glass) {
            // TikTok gave the surface another background: start over from what's there now.
            forget(sheet);
            surface = null;
        }
        if (surface == null) {
            if (root.getWidth() <= 0 || root.getHeight() <= 0 || sheet.dressings >= MAX_DRESSINGS) return;
            surface = findSurface(root, sheet.window != null, density(root));
            if (surface == null) {
                if (!sheet.notedNoSurface) {
                    sheet.notedNoSurface = true;
                    Logger.printDebug(() -> "Glass sheets: no solid surface in the " + sheet.kind + ", left as TikTok draws it");
                }
                return;
            }
            dress(sheet, surface);
            if (sheet.face == null) return;
        }
        shape(sheet, surface);
        clearFills(sheet, root, surface);
        if (sheet.window != null) blurWindow(sheet);
    }

    private static void dress(Sheet sheet, View surface) {
        Drawable original = surface.getBackground();
        Integer color = solid(original);
        if (color == null) return;
        float density = density(surface);
        Face face = new Face(density, color, radiusPx(Settings.GLASS_CORNERS.get(), density));
        face.backdropBlurred = sheet.windowBlurred || sheet.pageBlurred;
        Drawable glass = original instanceof ColorDrawable ? new GlassColor(face) : new GlassGradient(face);
        if (sheet.videoBlur) face.blur = new GlassVideoBlur(density, glass, Settings.GLASS_SHEETS, false);
        face.blurDetail = sheet.kind + " blur";
        sheet.original = original;
        sheet.glass = glass;
        sheet.face = face;
        sheet.surface = new WeakReference<>(surface);
        sheet.dressings++;
        surface.setBackground(glass);
        HookStatus.bound(FAMILY, sheet.kind + " glass");
    }

    /** Lets go of a surface TikTok took back, keeping its new background. */
    private static void forget(Sheet sheet) {
        if (sheet.face != null && sheet.face.blur != null) sheet.face.blur.release();
        sheet.surface = new WeakReference<>(null);
        sheet.original = null;
        sheet.glass = null;
        sheet.face = null;
    }

    /** Puts TikTok's surface, fills and window back as they were. */
    static void restore(Sheet sheet) {
        View surface = sheet.surface.get();
        if (surface != null && sheet.glass != null && surface.getBackground() == sheet.glass) {
            surface.setBackground(sheet.original);
        }
        forget(sheet);
        for (Map.Entry<Drawable, Integer> fill : new ArrayList<>(sheet.cleared.entrySet())) {
            fill.getKey().setAlpha(fill.getValue());
        }
        sheet.cleared.clear();
        if (sheet.windowBlurred) {
            Window window = sheet.window == null ? null : sheet.window.get();
            if (window != null) backdrop.blurBehind(window, 0);
            sheet.windowBlurred = false;
        }
        if (sheet.behind != null) sheet.behind.drop();
        sheet.dressings = 0;
    }

    /** Rounds the corners for where the surface sits now, at Pill corners' radius. */
    private static void shape(Sheet sheet, View surface) {
        Face face = sheet.face;
        if (face == null) return;
        View top = surface.getRootView();
        int[] at = new int[2];
        surface.getLocationInWindow(at);
        Rect box = new Rect(at[0], at[1], at[0] + surface.getWidth(), at[1] + surface.getHeight());
        int corners = corners(box, top.getWidth(), top.getHeight(), face.density);
        float radius = radiusPx(Settings.GLASS_CORNERS.get(), face.density);
        if (corners != face.corners || radius != face.radius) {
            face.corners = corners;
            face.radius = radius;
            face.rebuild();
            sheet.glass.invalidateSelf();
        }
    }

    /**
     * Opens up what would hide the glass: the views inside the surface, at least 60% as wide,
     * filled with the sheet's own color (TikTok paints its lists and headers again), and the ones
     * between it and the root in that color.
     */
    private static void clearFills(Sheet sheet, View root, View surface) {
        int rgb = sheet.face.base & 0x00FFFFFF;
        // Never above the root: the window behind a sheet that is its own root keeps its color.
        ViewParent parent = surface == root ? null : surface.getParent();
        while (parent instanceof View) {
            View above = (View) parent;
            clear(sheet, above.getBackground(), rgb);
            if (above == root) break;
            parent = above.getParent();
        }
        if (!(surface instanceof ViewGroup)) return;
        int minWidth = Math.round(surface.getWidth() * 0.6f);
        ArrayDeque<View> queue = new ArrayDeque<>();
        ArrayDeque<Integer> depths = new ArrayDeque<>();
        addChildren((ViewGroup) surface, 1, queue, depths);
        int visits = 0;
        while (!queue.isEmpty() && visits++ < MAX_VISITS) {
            View view = queue.poll();
            int depth = depths.poll();
            if (view.getVisibility() != View.VISIBLE) continue;
            if (view.getWidth() >= minWidth) clear(sheet, view.getBackground(), rgb);
            if (view instanceof ViewGroup && depth < 6) addChildren((ViewGroup) view, depth + 1, queue, depths);
        }
    }

    private static void addChildren(ViewGroup group, int depth, ArrayDeque<View> queue, ArrayDeque<Integer> depths) {
        for (int i = 0; i < group.getChildCount(); i++) {
            queue.add(group.getChildAt(i));
            depths.add(depth);
        }
    }

    private static void clear(Sheet sheet, @Nullable Drawable background, int rgb) {
        Integer color = solid(background);
        if (color == null || (color & 0x00FFFFFF) != rgb) return;
        Drawable own = background.mutate();
        if (!sheet.cleared.containsKey(own)) sheet.cleared.put(own, own.getAlpha());
        own.setAlpha(0);
    }

    /**
     * A sheet in its own window blurs the screen behind it while the phone can, else the
     * activity's content under it while it shows, else gets a nearly solid tint.
     */
    private static void blurWindow(Sheet sheet) {
        Window window = sheet.window.get();
        View root = sheet.root.get();
        if (window == null || root == null || sheet.face == null) return;
        boolean android12 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
        boolean windowBlur = android12 && backdrop.windowBlurAvailable(window);
        View under = android12 && !windowBlur ? contentUnder(window) : null;
        Backing backing = backing(android12, windowBlur, under != null);
        boolean want = backing == Backing.WINDOW_BLUR;
        if (want != sheet.windowBlurred) {
            backdrop.blurBehind(window, want ? Math.round(WINDOW_BLUR_DP * sheet.face.density) : 0);
            sheet.windowBlurred = want;
            if (want) HookStatus.bound(FAMILY, sheet.kind + " blurred");
        }
        if (backing == Backing.BLUR_UNDER) {
            if (sheet.behind == null) sheet.behind = behindOf(root, sheet.kind);
            sheet.behind.want(window, under, WINDOW_BLUR_DP * sheet.face.density);
        } else if (sheet.behind != null) {
            sheet.behind.drop();
        }
        boolean nothingBehind = backing == Backing.SOLID_TINT && !sheet.pageBlurred;
        if (sheet.face.nothingBehind != nothingBehind) {
            sheet.face.nothingBehind = nothingBehind;
            sheet.glass.invalidateSelf();
        }
        backdropBlurred(sheet, want || backing == Backing.BLUR_UNDER || sheet.pageBlurred);
    }

    private static void backdropBlurred(Sheet sheet, boolean blurred) {
        if (sheet.face == null || sheet.face.backdropBlurred == blurred) return;
        sheet.face.backdropBlurred = blurred;
        sheet.glass.invalidateSelf();
    }

    // The activity under a window, blurred where the phone can't blur across windows.

    /** The activity a context belongs to, through its wrappers, or null for none. */
    @Nullable
    static Activity activityOf(@Nullable Context context) {
        for (int depth = 0; context != null && depth < 12; depth++) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof ContextWrapper)) return null;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    /** The content of the activity {@code window} floats over, or null when there's none on screen to blur. */
    @Nullable
    static View contentUnder(Window window) {
        Activity activity = activityOf(window.getContext());
        if (activity == null || activity.getWindow() == window || activity.isFinishing() || activity.isDestroyed()) {
            return null;
        }
        View content = activity.findViewById(android.R.id.content);
        return content != null && content.isAttachedToWindow() ? content : null;
    }

    static Behind behindOf(View decor, String kind) {
        Behind behind = BEHINDS.get(decor);
        if (behind == null) {
            behind = new Behind(decor, kind);
            BEHINDS.put(decor, behind);
            decor.addOnAttachStateChangeListener(behind);
            watchSwitch();
        }
        return behind;
    }

    /** Looks again at every blur under a window, or only those over {@code activity}. */
    static void syncBehinds(@Nullable Activity activity) {
        for (Behind behind : new ArrayList<>(BEHINDS.values())) {
            if (activity == null || behind.activity.get() == activity) behind.sync(false);
        }
    }

    /** The switch going off takes every blur under a window off at once, not at the next layout. */
    private static void watchSwitch() {
        try {
            SharedPreferences store = Setting.preferences.preferences;
            if (store == switchWatched) return;
            if (switchWatched != null) switchWatched.unregisterOnSharedPreferenceChangeListener(SWITCH);
            store.registerOnSharedPreferenceChangeListener(SWITCH);
            switchWatched = store;
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Glass sheets: could not watch the switch", failure);
        }
    }

    private static void watchLifecycle(Activity activity) {
        Application application = activity.getApplication();
        if (application == null) return;
        if (lifecycleOn != null && lifecycleOn.get() == application) return;
        application.registerActivityLifecycleCallbacks(LIFECYCLE);
        lifecycleOn = new WeakReference<>(application);
    }

    /** A paused activity keeps nothing blurred, and gets it back on resume while the window still shows. */
    private static final Application.ActivityLifecycleCallbacks LIFECYCLE = new Application.ActivityLifecycleCallbacks() {
        @Override public void onActivityResumed(Activity activity) {
            PAUSED.remove(activity);
            syncBehindsSafely(activity);
        }

        @Override public void onActivityPaused(Activity activity) {
            PAUSED.put(activity, Boolean.TRUE);
            syncBehindsSafely(activity);
        }

        @Override public void onActivityDestroyed(Activity activity) {
            PAUSED.put(activity, Boolean.TRUE);
            syncBehindsSafely(activity);
        }

        @Override public void onActivityCreated(Activity activity, @Nullable Bundle saved) {
        }

        @Override public void onActivityStarted(Activity activity) {
        }

        @Override public void onActivityStopped(Activity activity) {
        }

        @Override public void onActivitySaveInstanceState(Activity activity, Bundle out) {
        }
    };

    private static void syncBehindsSafely(Activity activity) {
        try {
            syncBehinds(activity);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Glass sheets: could not follow the activity", failure);
        }
    }

    private static void blurUnder(View content, float radius) {
        Integer count = BLURRED_UNDER.get(content);
        BLURRED_UNDER.put(content, count == null ? 1 : count + 1);
        if (count == null) backdrop.blurView(content, radius);
    }

    private static void unblurUnder(View content) {
        Integer count = BLURRED_UNDER.get(content);
        if (count == null) return;
        if (count > 1) {
            BLURRED_UNDER.put(content, count - 1);
            return;
        }
        BLURRED_UNDER.remove(content);
        backdrop.blurView(content, 0f);
    }

    /**
     * The activity's content blurred under one sheet or dialog in its own window (#549). It's on
     * only while that window shows on a resumed activity with the switch on: a dismiss, cancel or
     * hide, the activity pausing or the switch going off takes it off, and the activity coming
     * back puts it back while the window still shows.
     */
    static final class Behind implements View.OnAttachStateChangeListener, ViewTreeObserver.OnWindowFocusChangeListener {
        final String kind;
        final WeakReference<View> decor;
        WeakReference<View> content = new WeakReference<>(null);
        WeakReference<Activity> activity = new WeakReference<>(null);
        float radius;
        boolean wanted;
        boolean on;
        @Nullable private WeakReference<View> focusWatched;

        Behind(View decor, String kind) {
            this.decor = new WeakReference<>(decor);
            this.kind = kind;
        }

        /**
         * Blurs {@code under} while {@code window} shows. The activity comes from the window's
         * context: the content's own is the decor's context, not the activity, from Android 7 on.
         */
        void want(Window window, View under, float radius) {
            View held = content.get();
            if (held != null && held != under) {
                // The window moved over another activity's content.
                off();
            }
            content = new WeakReference<>(under);
            Activity owner = activityOf(window.getContext());
            activity = new WeakReference<>(owner);
            if (owner != null) watchLifecycle(owner);
            this.radius = radius;
            wanted = true;
            sync(false);
        }

        /** Stops asking: the sheet went back to TikTok's look or the window blurs itself now. */
        void drop() {
            wanted = false;
            sync(false);
        }

        void sync(boolean detaching) {
            View window = decor.get();
            View under = content.get();
            Activity owner = activity.get();
            boolean want = wanted && !detaching && window != null && under != null && owner != null
                    && window.isAttachedToWindow() && window.getVisibility() == View.VISIBLE
                    && under.isAttachedToWindow() && !owner.isFinishing() && !PAUSED.containsKey(owner)
                    && Settings.GLASS_SHEETS.get();
            if (want == on) return;
            if (want) {
                blurUnder(under, radius);
                on = true;
                watchFocus(under);
                HookStatus.bound(FAMILY, kind + " blurred behind");
            } else {
                off();
            }
        }

        private void off() {
            if (!on) return;
            on = false;
            View under = content.get();
            if (under != null) unblurUnder(under);
            View watched = focusWatched == null ? null : focusWatched.get();
            if (watched != null && watched.getViewTreeObserver().isAlive()) {
                watched.getViewTreeObserver().removeOnWindowFocusChangeListener(this);
            }
            focusWatched = null;
        }

        /** The activity's window getting focus back while this one is hidden (Dialog.hide) ends the blur. */
        private void watchFocus(View under) {
            if (focusWatched != null && focusWatched.get() == under) return;
            under.getViewTreeObserver().addOnWindowFocusChangeListener(this);
            focusWatched = new WeakReference<>(under);
        }

        @Override
        public void onWindowFocusChanged(boolean hasFocus) {
            if (!hasFocus) return;
            try {
                sync(false);
            } catch (RuntimeException failure) {
                Logger.printException(() -> "Glass sheets: could not look at the " + kind + " again", failure);
            }
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            sync(false);
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            // Still attached while this runs, so the dismiss is said outright.
            sync(true);
        }
    }

    // The side menu's page under it.

    /** A profile menu page: whether TikTok says it's shown, and the page under it it blurred. */
    static final class Menu implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        WeakReference<View> page = new WeakReference<>(null);
        @Nullable Sheet sheet;
        String kind = "page menu";
        boolean shown;
        boolean blurring;
        boolean watching;
        final List<WeakReference<View>> blurred = new ArrayList<>();

        void attach(View view, Sheet sheet) {
            this.sheet = sheet;
            this.kind = sheet.kind;
            View old = page.get();
            if (old == view) return;
            if (old != null) {
                old.removeOnAttachStateChangeListener(this);
                stopWatching(old);
                unblur(this);
            }
            page = new WeakReference<>(view);
            view.addOnAttachStateChangeListener(this);
            if (view.isAttachedToWindow()) watch(view);
        }

        @Override
        public boolean onPreDraw() {
            if (!shown && !blurring) return true;
            try {
                syncPage(this);
            } catch (RuntimeException failure) {
                shown = false;
                unblur(this);
                HookStatus.threw(FAMILY, kind, failure);
                Logger.printException(() -> "Glass sheets: could not blur under the profile menu", failure);
            }
            return true;
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            watch(view);
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            stopWatching(view);
            unblur(this);
        }

        private void watch(View view) {
            if (watching) return;
            view.getViewTreeObserver().addOnPreDrawListener(this);
            watching = true;
        }

        private void stopWatching(View view) {
            ViewTreeObserver observer = view.getViewTreeObserver();
            if (watching && observer.isAlive()) observer.removeOnPreDrawListener(this);
            watching = false;
        }
    }

    static Menu menu(Object fragment) {
        Menu menu = MENUS.get(fragment);
        if (menu == null) {
            menu = new Menu();
            MENUS.put(fragment, menu);
        }
        return menu;
    }

    /** The menu kept for {@code fragment}, for the tests. */
    @Nullable
    static Menu menuOf(Object fragment) {
        return MENUS.get(fragment);
    }

    /**
     * Blurs the page under the menu while TikTok says the menu is shown and it's really on
     * screen, and takes the blur off the moment either stops.
     */
    static void syncPage(Menu menu) {
        View page = menu.page.get();
        boolean want = page != null && menu.shown && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && Settings.GLASS_SHEETS.get() && page.isAttachedToWindow() && page.isShown()
                && onScreen(probe(menu, page));
        if (want == menu.blurring) return;
        if (want) {
            float radius = PAGE_BLUR_DP * density(page);
            for (View under : under(page)) {
                backdrop.blurView(under, radius);
                menu.blurred.add(new WeakReference<>(under));
            }
            menu.blurring = true;
            if (!menu.blurred.isEmpty()) HookStatus.bound(FAMILY, menu.kind + " blurred under");
        } else {
            unblur(menu);
        }
        Sheet sheet = menu.sheet;
        if (sheet != null) {
            sheet.pageBlurred = !menu.blurred.isEmpty();
            backdropBlurred(sheet, sheet.pageBlurred || sheet.windowBlurred);
        }
    }

    private static View probe(Menu menu, View page) {
        View surface = menu.sheet == null ? null : menu.sheet.surface.get();
        return surface != null ? surface : page;
    }

    static void unblur(Menu menu) {
        for (WeakReference<View> held : menu.blurred) {
            View view = held.get();
            if (view != null) backdrop.blurView(view, 0f);
        }
        menu.blurred.clear();
        menu.blurring = false;
        Sheet sheet = menu.sheet;
        if (sheet != null && sheet.pageBlurred) {
            sheet.pageBlurred = false;
            backdropBlurred(sheet, sheet.windowBlurred);
        }
    }

    /** True when at least half of {@code view} is inside its window each way. */
    static boolean onScreen(View view) {
        View top = view.getRootView();
        int[] at = new int[2];
        view.getLocationInWindow(at);
        int width = view.getWidth(), height = view.getHeight();
        if (width <= 0 || height <= 0) return false;
        int across = Math.min(top.getWidth(), at[0] + width) - Math.max(0, at[0]);
        int down = Math.min(top.getHeight(), at[1] + height) - Math.max(0, at[1]);
        return across * 2 >= width && down * 2 >= height;
    }

    /**
     * What draws under the menu page: the views before it in its parent that cover at least half
     * of it, or else in the parent's parent, up to four levels. A view holding the video's
     * SurfaceView is left out, since a blur can't reach the video's own surface.
     */
    static List<View> under(View page) {
        View child = page;
        for (int level = 0; level < 4; level++) {
            ViewParent parent = child.getParent();
            if (!(parent instanceof ViewGroup)) break;
            ViewGroup group = (ViewGroup) parent;
            List<View> found = new ArrayList<>();
            int index = group.indexOfChild(child);
            long area = (long) group.getWidth() * group.getHeight();
            for (int i = 0; i < index; i++) {
                View sibling = group.getChildAt(i);
                if (sibling.getVisibility() != View.VISIBLE) continue;
                if ((long) sibling.getWidth() * sibling.getHeight() * 2 < area) continue;
                if (holdsSurface(sibling, 0)) continue;
                found.add(sibling);
            }
            if (!found.isEmpty()) return found;
            child = group;
        }
        return Collections.emptyList();
    }

    private static boolean holdsSurface(View view, int depth) {
        if (view instanceof SurfaceView) return true;
        if (!(view instanceof ViewGroup) || depth >= 6) return false;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (holdsSurface(group.getChildAt(i), depth + 1)) return true;
        }
        return false;
    }

    private static float density(View view) {
        return view.getResources().getDisplayMetrics().density;
    }

    // The glass itself.

    /**
     * What a glass surface draws: the blurred video where it has one, the tint of the surface's
     * own color over it, and the rim. Shared by the two drawables so TikTok's casts keep working
     * on whichever type its surface had.
     */
    static final class Face {
        final float density;
        int base;
        boolean hidden;
        int corners = ALL;
        float radius;
        int alpha = 255;
        /** True while the window or the page behind is blurred, so the tint can be thinner. */
        boolean backdropBlurred;
        /** True for a sheet or dialog in its own window with nothing blurred behind it: the tint is nearly solid. */
        boolean nothingBehind;
        @Nullable GlassVideoBlur blur;
        String blurDetail = "blur";
        private boolean blurNoted;
        final Rect bounds = new Rect();
        final Path fillPath = new Path();
        final Path rimPath = new Path();
        final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);

        Face(float density, int base, float radius) {
            this.density = density;
            this.base = base | 0xFF000000;
            this.radius = radius;
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1f, density));
        }

        void shape(Rect to) {
            bounds.set(to);
            rebuild();
        }

        void recolor(int color) {
            hidden = Color.alpha(color) < 0x80;
            if (hidden) return;
            base = color | 0xFF000000;
            rebuild();
        }

        void rebuild() {
            fillPath.reset();
            rimPath.reset();
            if (bounds.isEmpty()) return;
            fillPath.addRoundRect(new RectF(bounds), radii(corners, radius), Path.Direction.CW);
            // The rim runs past a side with no rounded corner, so a sheet's edge on the screen's
            // edge has none.
            float half = rim.getStrokeWidth() / 2f;
            RectF edge = new RectF(bounds);
            edge.inset(half, half);
            float past = radius + rim.getStrokeWidth();
            if ((corners & TOP) == 0) edge.top -= past;
            if ((corners & BOTTOM) == 0) edge.bottom += past;
            if ((corners & LEFT) == 0) edge.left -= past;
            if ((corners & RIGHT) == 0) edge.right += past;
            rimPath.addRoundRect(edge, radii(corners, Math.max(0f, radius - half)), Path.Direction.CW);
            boolean light = SeeThroughBottomBar.isLight(base);
            int top = light ? SeeThroughBottomBar.GLASS_RIM_TOP_ON_LIGHT : SeeThroughBottomBar.GLASS_RIM_TOP;
            int side = light ? SeeThroughBottomBar.GLASS_RIM_SIDE_ON_LIGHT : SeeThroughBottomBar.GLASS_RIM_SIDE;
            int bottom = light ? SeeThroughBottomBar.GLASS_RIM_BOTTOM_ON_LIGHT : SeeThroughBottomBar.GLASS_RIM_BOTTOM;
            float fade = Math.min(0.5f, 24f * density / Math.max(1, bounds.height()));
            rim.setShader(new LinearGradient(0, bounds.top, 0, bounds.bottom,
                    new int[]{top, side, side, bottom}, new float[]{0f, fade, 1f - fade, 1f},
                    Shader.TileMode.CLAMP));
        }

        /** The tint's color for this draw. */
        int tint(boolean blurred) {
            String opacity = Settings.GLASS_OPACITY.get();
            float share = !blurred && nothingBehind ? solidShare(opacity) : share(blurred, opacity);
            return SeeThroughBottomBar.withAlpha(base, 255f * share * alpha / 255f);
        }

        void draw(Canvas canvas, Drawable owner) {
            if (hidden || bounds.isEmpty() || alpha == 0) return;
            boolean blurred = backdropBlurred;
            if (blur != null && owner.getCallback() instanceof View) {
                int saved = canvas.save();
                canvas.clipPath(fillPath);
                blur.drawBehind(canvas, (View) owner.getCallback(), bounds, 0f);
                canvas.restoreToCount(saved);
                if (blur.drawnBackdrop() != null) {
                    blurred = true;
                    if (!blurNoted) {
                        blurNoted = true;
                        HookStatus.bound(FAMILY, blurDetail);
                    }
                }
            }
            fill.setColor(tint(blurred));
            canvas.drawPath(fillPath, fill);
            rim.setAlpha(alpha);
            int saved = canvas.save();
            canvas.clipRect(bounds);
            canvas.drawPath(rimPath, rim);
            canvas.restoreToCount(saved);
        }

        void outline(Outline outline) {
            if (bounds.isEmpty()) {
                outline.setEmpty();
                return;
            }
            if (corners == 0 || radius <= 0f) {
                outline.setRect(bounds);
            } else {
                int past = Math.round(radius);
                Rect box = new Rect(bounds);
                if ((corners & TOP) == 0) box.top -= past;
                if ((corners & BOTTOM) == 0) box.bottom += past;
                if ((corners & LEFT) == 0) box.left -= past;
                if ((corners & RIGHT) == 0) box.right += past;
                outline.setRoundRect(box, radius);
            }
            // No shadow: it would show through the glass as a dark blot.
            outline.setAlpha(0f);
        }

        static float[] radii(int corners, float radius) {
            float tl = (corners & TOP_LEFT) != 0 ? radius : 0f;
            float tr = (corners & TOP_RIGHT) != 0 ? radius : 0f;
            float br = (corners & BOTTOM_RIGHT) != 0 ? radius : 0f;
            float bl = (corners & BOTTOM_LEFT) != 0 ? radius : 0f;
            return new float[]{tl, tl, tr, tr, br, br, bl, bl};
        }
    }

    /** The glass in place of a GradientDrawable surface, still one to TikTok's code. */
    static final class GlassGradient extends GradientDrawable {
        final Face face;

        GlassGradient(Face face) {
            super();
            this.face = face;
            super.setColor(face.base);
        }

        @Override
        public void draw(Canvas canvas) {
            face.draw(canvas, this);
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            if (face != null) face.shape(bounds);
        }

        @Override
        public void getOutline(Outline outline) {
            face.outline(outline);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public void setColor(int argb) {
            super.setColor(argb);
            if (face != null) face.recolor(argb);
        }

        @Override
        public void setColor(@Nullable ColorStateList colors) {
            super.setColor(colors);
            if (face != null && colors != null) face.recolor(colors.getDefaultColor());
        }

        @Override
        public void setAlpha(int alpha) {
            super.setAlpha(alpha);
            if (face != null) face.alpha = alpha;
        }
    }

    /** The glass in place of a ColorDrawable surface, still one to TikTok's code. */
    static final class GlassColor extends ColorDrawable {
        final Face face;

        GlassColor(Face face) {
            super(face.base);
            this.face = face;
        }

        @Override
        public void draw(Canvas canvas) {
            face.draw(canvas, this);
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            if (face != null) face.shape(bounds);
        }

        @Override
        public void getOutline(Outline outline) {
            face.outline(outline);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public void setColor(int color) {
            super.setColor(color);
            if (face != null) face.recolor(color);
        }

        @Override
        public void setAlpha(int alpha) {
            super.setAlpha(alpha);
            if (face != null) face.alpha = alpha;
        }
    }

    /** The phone's own blurs, Android 12 and up. Built on every phone, so each call checks the version. */
    static final class SystemBackdrop implements Backdrop {
        @Override
        public boolean windowBlurAvailable(Window window) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;
            WindowManager manager = window.getContext().getSystemService(WindowManager.class);
            return manager != null && manager.isCrossWindowBlurEnabled();
        }

        @Override
        public void blurBehind(Window window, int radius) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
            if (radius > 0) window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            else window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.setBlurBehindRadius(radius);
            window.setAttributes(params);
        }

        @Override
        public void blurBackground(Window window, int radius) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) window.setBackgroundBlurRadius(radius);
        }

        @Override
        public void blurView(View view, float radius) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
            view.setRenderEffect(radius > 0f
                    ? RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP) : null);
        }
    }
}
