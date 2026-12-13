/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.inbox;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.SignedInUser;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * What the stories trays at the top of the Inbox and the Following feed show, and how big their
 * circles are (#449). The cells reach this from {@link InboxFilter}'s bind hooks.
 *
 * <p>A circle is resized by scaling it from its top edge, so it never reaches above the tray, and
 * the name under it moves down or up by what the circle gained or lost while keeping its own size.
 * The cell's side and bottom margins take the same difference, so the next circle and the tray's
 * height follow, and the cell stops clipping what now reaches past its old edges. Everything
 * written is put back when the size goes back to TikTok's.
 */
final class StoryTray {
    static final String SHOWS_STORIES = "stories";
    static final String SHOWS_LIVES = "lives";
    static final String SIZE_SMALL = "small";
    static final String SIZE_LARGE = "large";
    static final float SMALL_SCALE = 0.8f;
    static final float LARGE_SCALE = 1.2f;
    /** How far a view may start above the circle's bottom edge and still count as under it, in pixels. */
    private static final int UNDER_SLOP = 2;

    private StoryTray() {
    }

    /** Stories only: the LIVE circles leave both trays. */
    static boolean hidesLives() {
        return SHOWS_STORIES.equals(Settings.STORY_TRAY_SHOWS.get());
    }

    /** LIVEs only: the story circles leave both trays, all but the viewer's own. */
    static boolean hidesStory(boolean own) {
        return !own && SHOWS_LIVES.equals(Settings.STORY_TRAY_SHOWS.get());
    }

    /**
     * The viewer's own circle. The Inbox's item answers {@code isMe()}; the Following feed's item
     * has only {@code getUid()}, which is held against the signed-in account's.
     */
    static boolean isOwn(Object item) {
        Object me = Reflect.invoke(item, "isMe");
        if (me instanceof Boolean) return (Boolean) me;
        Object uid = Reflect.invoke(item, "getUid");
        String own = SignedInUser.id();
        return uid instanceof String && own != null && !own.isEmpty() && own.equals(uid);
    }

    static float scale() {
        String size = Settings.STORY_CIRCLE_SIZE.get();
        if (SIZE_SMALL.equals(size)) return SMALL_SCALE;
        if (SIZE_LARGE.equals(size)) return LARGE_SCALE;
        return 1f;
    }

    /** What a resized cell looked like before, so TikTok's size can be put back exactly. */
    private static final class Sized {
        final View circle;
        final int[] margins;
        final List<ViewGroup> unclipped = new ArrayList<>();
        final List<View> moved = new ArrayList<>();

        Sized(View circle, int[] margins) {
            this.circle = circle;
            this.margins = margins;
        }
    }

    private static final WeakHashMap<View, Sized> SIZED = new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> LISTENING = new WeakHashMap<>();

    /**
     * Sizes the circle of a cell TikTok is binding, now if the cell has been laid out and again
     * after every layout, since a cell bound off screen has no size yet and TikTok may lay it out
     * again with its own values.
     */
    static void size(View cell) {
        if (cell == null) return;
        if (!LISTENING.containsKey(cell)) {
            LISTENING.put(cell, Boolean.TRUE);
            cell.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> apply(view));
        }
        apply(cell);
    }

    static void apply(View cell) {
        try {
            float scale = scale();
            Sized sized = SIZED.get(cell);
            if (sized == null && scale == 1f) return;
            // A hidden cell keeps the sizes its hiding wrote; it's sized again once it shows.
            if (cell.getVisibility() == View.GONE || !(cell instanceof ViewGroup)) return;
            if (sized != null && scale == 1f) {
                restore(cell, sized);
                return;
            }
            if (cell.getWidth() == 0 || cell.getHeight() == 0) return;
            if (sized == null) {
                View avatar = findAvatar((ViewGroup) cell);
                if (avatar == null) {
                    HookStatus.bound("story tray", "no circle in " + cell.getClass().getSimpleName());
                    return;
                }
                ViewGroup.LayoutParams params = cell.getLayoutParams();
                if (!(params instanceof ViewGroup.MarginLayoutParams)) return;
                ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
                sized = new Sized(circleOf((ViewGroup) cell, avatar), new int[]{margins.getMarginStart(),
                        margins.getMarginEnd(), margins.leftMargin, margins.rightMargin, margins.bottomMargin});
                SIZED.put(cell, sized);
            }
            place((ViewGroup) cell, sized, scale);
            HookStatus.bound("story tray", scale < 1f ? "circles small" : "circles large");
        } catch (Throwable ex) {
            Logger.printException(() -> "Story circle size failed", ex);
        }
    }

    private static void place(ViewGroup cell, Sized sized, float scale) {
        View circle = sized.circle;
        circle.setPivotX(circle.getWidth() / 2f);
        circle.setPivotY(0f);
        if (circle.getScaleX() != scale) circle.setScaleX(scale);
        if (circle.getScaleY() != scale) circle.setScaleY(scale);

        int shift = Math.round((scale - 1f) * circle.getHeight());
        int side = Math.round((scale - 1f) * circle.getWidth() / 2f);
        int circleBottom = topIn(cell, circle) + circle.getHeight();
        List<View> under = new ArrayList<>();
        for (View child = circle; child != cell && child.getParent() instanceof ViewGroup;
             child = (View) child.getParent()) {
            ViewGroup parent = (ViewGroup) child.getParent();
            if (parent.getClipChildren()) {
                parent.setClipChildren(false);
                sized.unclipped.add(parent);
            }
            for (int index = 0; index < parent.getChildCount(); index++) {
                View sibling = parent.getChildAt(index);
                if (sibling != child && topIn(cell, sibling) >= circleBottom - UNDER_SLOP) under.add(sibling);
            }
        }
        for (View view : sized.moved) {
            if (!under.contains(view)) view.setTranslationY(0f);
        }
        sized.moved.clear();
        for (View view : under) {
            if (view.getTranslationY() != shift) view.setTranslationY(shift);
            sized.moved.add(view);
        }

        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) cell.getLayoutParams();
        int[] base = sized.margins;
        setMargins(cell, margins, base[0] + side, base[1] + side, base[2] + side, base[3] + side, base[4] + shift);
    }

    private static void restore(View cell, Sized sized) {
        SIZED.remove(cell);
        sized.circle.setScaleX(1f);
        sized.circle.setScaleY(1f);
        for (View view : sized.moved) view.setTranslationY(0f);
        for (ViewGroup group : sized.unclipped) group.setClipChildren(true);
        ViewGroup.LayoutParams params = cell.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            int[] base = sized.margins;
            setMargins(cell, (ViewGroup.MarginLayoutParams) params, base[0], base[1], base[2], base[3], base[4]);
        }
    }

    /** Writes the margins only when one differs, so the layout this asks for doesn't ask again. */
    private static void setMargins(View cell, ViewGroup.MarginLayoutParams margins,
                                   int start, int end, int left, int right, int bottom) {
        if (margins.getMarginStart() == start && margins.getMarginEnd() == end && margins.leftMargin == left
                && margins.rightMargin == right && margins.bottomMargin == bottom) {
            return;
        }
        margins.leftMargin = left;
        margins.rightMargin = right;
        margins.bottomMargin = bottom;
        margins.setMarginStart(start);
        margins.setMarginEnd(end);
        cell.setLayoutParams(margins);
    }

    /** TikTok's avatar view in a tray cell, the ring drawn with it: the first view whose class names an avatar. */
    static View findAvatar(ViewGroup group) {
        for (int index = 0; index < group.getChildCount(); index++) {
            View child = group.getChildAt(index);
            if (!(child instanceof TextView) && child.getClass().getName().contains("Avatar")) return child;
            if (child instanceof ViewGroup) {
                View found = findAvatar((ViewGroup) child);
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * The widest part of the cell that holds the avatar and none of the text under it, so a LIVE
     * label or a badge drawn over the circle grows with it while the name keeps its size.
     */
    private static View circleOf(ViewGroup cell, View avatar) {
        int avatarBottom = topIn(cell, avatar) + avatar.getHeight();
        List<View> names = new ArrayList<>();
        collectTextUnder(cell, cell, avatarBottom, names);
        View circle = avatar;
        while (circle.getParent() instanceof ViewGroup && circle.getParent() != cell) {
            ViewGroup parent = (ViewGroup) circle.getParent();
            boolean holdsName = false;
            for (View name : names) {
                if (isWithin(name, parent)) {
                    holdsName = true;
                    break;
                }
            }
            if (holdsName) break;
            circle = parent;
        }
        return circle;
    }

    private static void collectTextUnder(ViewGroup cell, ViewGroup group, int bottom, List<View> found) {
        for (int index = 0; index < group.getChildCount(); index++) {
            View child = group.getChildAt(index);
            if (child instanceof TextView && topIn(cell, child) >= bottom - UNDER_SLOP) found.add(child);
            else if (child instanceof ViewGroup) collectTextUnder(cell, (ViewGroup) child, bottom, found);
        }
    }

    private static boolean isWithin(View view, ViewGroup group) {
        for (Object at = view.getParent(); at instanceof View; at = ((View) at).getParent()) {
            if (at == group) return true;
        }
        return false;
    }

    /** A view's top inside the cell, from layout alone, so a translation this wrote never counts. */
    private static int topIn(View cell, View view) {
        int top = 0;
        for (View at = view; at != null && at != cell; at = at.getParent() instanceof View ? (View) at.getParent() : null) {
            top += at.getTop();
        }
        return top;
    }

    /** Forgets every resized cell, for the tests. */
    static void resetForTests() {
        SIZED.clear();
        LISTENING.clear();
    }
}
