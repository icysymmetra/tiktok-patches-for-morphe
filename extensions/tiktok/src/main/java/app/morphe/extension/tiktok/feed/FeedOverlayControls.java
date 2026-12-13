/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.feed;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceIdCache;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.tiktok.settings.Settings;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/** Receives dedicated native controls proven by the patcher, never arbitrary matching text. */
public final class FeedOverlayControls {
    private static final ResourceIdCache IDS = new ResourceIdCache();
    private static final WeakHashMap<View, WeakReference<Binding>> BINDINGS = new WeakHashMap<>();
    /** The names come from the server, so the report keeps only this many kinds. */
    private static final int MAX_FEED_COMPONENT_NAMES = 40;
    private static final Set<String> FEED_COMPONENT_NAMES =
            Collections.newSetFromMap(new ConcurrentHashMap<>());

    public static void bindFullscreen(View view) {
        VideoOverlayHider.noteFullscreenEntry(view);
        bind(view, Settings.HIDE_FULLSCREEN_BUTTON, false, "full screen entry");
    }

    public static void bindLocation(View view) {
        bind(view, Settings.HIDE_LOCATION_LABELS, true, "location card");
    }

    /**
     * Whether TikTok's regional Report button above the creator's avatar is withheld (issue
     * #21). Asked in front of TikTok's own gate, whose false is what every other region gets.
     */
    public static boolean shouldHideReportButton() {
        boolean hide = Settings.HIDE_FEED_REPORT_BUTTON.get();
        HookStatus.bound("feed report button", hide ? "gate closed" : "gate left");
        return hide;
    }

    /**
     * Whether TikTok's Footnotes banner is withheld. Asked in front of the check that decides
     * whether a video gets the banner at all, so a false there is what a video with no Footnote
     * already gets and the rest of the video is left as it was.
     */
    public static boolean shouldHideFootnotes() {
        boolean hide = Settings.HIDE_FOOTNOTES.get();
        HookStatus.bound("footnote banner", hide ? "gate closed" : "gate left");
        return hide;
    }

    /**
     * Whether the people you may know tag is withheld (#462). Asked in front of the check both of
     * the tag's triggers make, so a false there is what a video without the tag already gets.
     */
    public static boolean shouldHideMayKnowTag() {
        boolean hide = Settings.HIDE_MAY_KNOW_TAG.get();
        HookStatus.bound("may know tag", hide ? "gate closed" : "gate left");
        return hide;
    }

    /**
     * The alpha the play icon fades in to when a tap pauses a video (#489). Asked with TikTok's
     * own alpha in front of the fade and in the play button's alpha getter, so with the switch on
     * the icon is still shown (TikTok reads that as paused, and the next tap plays) but can't be
     * seen, and with it off TikTok's alpha comes back untouched.
     */
    public static float pauseIconAlpha(float alpha) {
        boolean hide = Settings.HIDE_PAUSE_ICON.get();
        HookStatus.bound("pause icon", hide ? "hidden" : "left");
        return hide ? 0f : alpha;
    }

    /**
     * Whether the Following tab's LIVE and stories row may open (#262). Asked with TikTok's own
     * isShow at the top of the row's toggle, so false is the fold TikTok does when the row has
     * nothing in it, and with the switch off TikTok's answer comes back untouched.
     */
    public static boolean skylightShown(boolean show) {
        boolean hide = Settings.HIDE_FOLLOWING_LIVE_ROW.get();
        if (show) HookStatus.bound("following live row", hide ? "row kept folded" : "row left");
        return show && !hide;
    }

    /**
     * Whether the Not interested and Interested buttons TikTok sometimes lays over a feed video
     * are built (#293). Asked with TikTok's own answer to "is this component the button group",
     * so false skips it the way TikTok skips a component type it doesn't know. Hide surveys
     * covers them: like the survey card, they're TikTok asking what you think of the video. The
     * answer is an int because the register is one the verifier may type as int.
     */
    public static boolean interestButtonsShown(int matched) {
        if (matched == 0) return false;
        boolean hide = Settings.HIDE_FEED_SURVEYS.get();
        HookStatus.bound("interest buttons", hide ? "group skipped" : "group left");
        return !hide;
    }

    /**
     * Names each kind of server-built component a feed video was given, so a report taken with
     * something unwanted on screen says what it was (#293: the buttons were on the phone and
     * the report couldn't say whether they came from this factory). Runs once per component
     * while a video's holder is built, and only the first sighting of a name does any work.
     */
    public static void feedComponentBuilt(String containerType) {
        if (containerType == null || FEED_COMPONENT_NAMES.size() >= MAX_FEED_COMPONENT_NAMES
                || !FEED_COMPONENT_NAMES.add(containerType)) return;
        HookStatus.bound("feed component " + containerType, "built");
    }

    /**
     * The container type the Anole factory matches its names against, asked right after it reads
     * it (#439). TikTok can send the Not interested and Interested buttons to a renderer other
     * than the native button group (a "hybrid" or "ugen" template draws them with no view of
     * ours to find), so with Hide surveys on any component whose type or container type names
     * interest feedback gets an empty container type back. The factory matches no name to it and
     * skips the component, whichever renderer it was headed for. Also reports both names.
     */
    public static String feedComponent(String type, String containerType) {
        feedComponentBuilt(containerType == null || type == null || type.equals(containerType)
                ? containerType : containerType + " (" + type + ")");
        if (containerType == null) return null;
        if (isBrandZone(type) || isBrandZone(containerType)) {
            // Issue #484: a search's top "Ad" block (a brand's banner, its videos and a Follow
            // button) is built here from a hybrid template, and its search card has no ad field.
            boolean hideAd = Settings.REMOVE_ADS.get();
            HookStatus.bound("search brand zone", hideAd ? "component skipped" : "component left");
            if (!hideAd) return containerType;
            FeedFilterCounters.removedItems("SearchBrandZone", 1, "brandZone");
            return "";
        }
        if (!(isInterestFeedback(type) || isInterestFeedback(containerType))) {
            return containerType;
        }
        boolean hide = Settings.HIDE_FEED_SURVEYS.get();
        HookStatus.bound("interest buttons", hide ? "component skipped" : "component left");
        return hide ? "" : containerType;
    }

    /**
     * Whether the relation buttons under a feed video stay off (#439): the Not interested and
     * Interested pills, with a Follow button beside them, that TikTok mounts in the video's bottom
     * button container. That's a renderer the Anole factory above never builds, so kamik-hub's
     * pills stayed. Asked where TikTok reads which kind of relation button a video gets, and
     * where it checks a kind it kept; true answers "none" at both. Hide surveys covers them.
     */
    public static boolean relationButtonsHidden() {
        boolean hide = Settings.HIDE_FEED_SURVEYS.get();
        HookStatus.bound("relation buttons", hide ? "buttons kept off" : "buttons left");
        return hide;
    }

    /**
     * Whether the onboarding survey's Not interested and Interested pills stay off (#439, still on
     * 0.86.0). TikTok's early feedback trigger mounts them in the same bottom button container;
     * asked before it decides, and true answers the way a video with no survey does. Hide
     * surveys covers them.
     */
    public static boolean feedbackButtonsHidden() {
        boolean hide = Settings.HIDE_FEED_SURVEYS.get();
        HookStatus.bound("early feedback buttons", hide ? "buttons kept off" : "buttons left");
        return hide;
    }

    /**
     * Whether the quick comment bar under a feed video stays off (#576): "Comment..." with a
     * couple of emoji to send in one tap, which TikTok puts under friends' videos and some others.
     * Asked by each of its triggers before TikTok mounts it; true answers the way a video with no
     * bar does. Hide comment typing suggestions only covers the emoji row inside the bar.
     */
    public static boolean quickCommentBarHidden() {
        boolean hide = Settings.HIDE_QUICK_COMMENT_BAR.get();
        HookStatus.bound("quick comment bar", hide ? "bar kept off" : "bar left");
        return hide;
    }

    private static boolean isBrandZone(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).contains("brand_zone");
    }

    private static boolean isInterestFeedback(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).contains("interest_feedback");
    }

    /**
     * Whether a video gets the chip saying someone you follow reposted it (#319). Asked with
     * TikTok's own answer, so false is what a video nobody reposted gets and with the switch off
     * TikTok's answer comes back untouched. An int because the register is one the verifier may
     * type as int.
     */
    public static boolean repostChipShown(int shown) {
        if (shown == 0) return false;
        boolean hide = Settings.HIDE_REPOST_CHIP.get();
        HookStatus.bound("repost chip", hide ? "chip skipped" : "chip left");
        Logger.printDebug(() -> "Repost chip " + (hide ? "skipped" : "left"));
        return !hide;
    }

    /**
     * The visibility TikTok is about to give the repost bar. The chip above only covers a video
     * someone reposted: TikTok also raises that bar by itself as a prompt to repost the video, after
     * a loop or a like, and only this sees that one (#319).
     */
    public static int repostBarVisibility(int visibility) {
        if (visibility != View.VISIBLE) return visibility;
        boolean hide = Settings.HIDE_REPOST_CHIP.get();
        HookStatus.bound("repost bar", hide ? "bar kept off" : "bar left");
        Logger.printDebug(() -> "Repost bar " + (hide ? "kept off" : "left"));
        return hide ? View.GONE : visibility;
    }

    private static void bind(View view, BooleanSetting setting, boolean location, String name) {
        if (view == null) return;
        HookStatus.bound(name, "native control bind");
        if (!setting.get()) return;
        try {
            WeakReference<Binding> ref = BINDINGS.get(view);
            Binding binding = ref == null ? null : ref.get();
            if (binding == null) {
                binding = new Binding(view, setting, location, name);
                BINDINGS.put(view, new WeakReference<>(binding));
                view.addOnAttachStateChangeListener(binding);
            }
            binding.watch();
            view.post(binding); // Native initialization finishes before the first mutation.
        } catch (Exception error) {
            Logger.printException(() -> "Could not bind an optional feed overlay", error);
        }
    }

    private static final class Binding implements Runnable, View.OnAttachStateChangeListener,
            ViewTreeObserver.OnGlobalLayoutListener {
        final WeakReference<View> root;
        final BooleanSetting setting;
        final boolean location;
        final String name;
        final Map<View, int[]> hidden = new WeakHashMap<>();
        ViewTreeObserver observer;

        Binding(View view, BooleanSetting setting, boolean location, String name) {
            root = new WeakReference<>(view);
            this.setting = setting;
            this.location = location;
            this.name = name;
        }

        void watch() {
            View view = root.get();
            if (view == null || !view.isAttachedToWindow() || observer != null) return;
            observer = view.getViewTreeObserver();
            observer.addOnGlobalLayoutListener(this);
        }

        void unwatch() {
            if (observer != null && observer.isAlive()) observer.removeOnGlobalLayoutListener(this);
            observer = null;
        }

        @Override public void run() {
            View view = root.get();
            if (view == null) return;
            try {
                if (!setting.get() || !view.isAttachedToWindow() || !insideFeedCell(view)) {
                    restoreExcept(null, null);
                    return;
                }
                View wrapper = location ? exclusiveLocationWrapper(view) : null;
                // A recycled multi-tag host that acquires another child must be restored.
                restoreExcept(view, wrapper);
                hide(view);
                if (wrapper != null) hide(wrapper);
            } catch (Exception error) {
                unwatch();
                restoreExcept(null, null);
                Logger.printException(() -> "Could not hide an optional feed overlay", error);
            }
        }

        void hide(View view) {
            if (!hidden.containsKey(view)) {
                hidden.put(view, new int[]{view.getVisibility(), view.getImportantForAccessibility()});
                HookStatus.bound(name, "dedicated view hidden");
            }
            if (view.getVisibility() != View.GONE) view.setVisibility(View.GONE);
            if (view.getImportantForAccessibility() != View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
                view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }

        void restoreExcept(View keep, View wrapper) {
            var iterator = hidden.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                View view = entry.getKey();
                if (view == keep || view == wrapper) continue;
                view.setVisibility(entry.getValue()[0]);
                view.setImportantForAccessibility(entry.getValue()[1]);
                iterator.remove();
            }
        }

        @Override public void onGlobalLayout() { run(); }
        @Override public void onViewAttachedToWindow(View view) { watch(); view.post(this); }
        @Override public void onViewDetachedFromWindow(View view) {
            unwatch();
            view.removeCallbacks(this);
            restoreExcept(null, null);
        }
    }

    private static boolean insideFeedCell(View view) {
        int cell = IDS.resolve(view.getResources(), view.getContext().getPackageName(), "view_rootview", false);
        if (cell == 0) return false; // Unknown host layout keeps native behavior.
        for (int depth = 0; view != null && depth < 24; depth++) {
            if (view.getId() == cell) return true;
            view = view.getParent() instanceof View ? (View) view.getParent() : null;
        }
        return false;
    }

    /** Collapse the shared host only if its entire child chain is this one location card. */
    private static View exclusiveLocationWrapper(View view) {
        int host = IDS.resolve(view.getResources(), view.getContext().getPackageName(), "feed_multi_tag_layout", false);
        if (host == 0) return null;
        for (int depth = 0; depth < 8 && view.getParent() instanceof ViewGroup; depth++) {
            ViewGroup parent = (ViewGroup) view.getParent();
            if (parent.getChildCount() != 1) return null;
            if (parent.getId() == host) return parent;
            view = parent;
        }
        return null;
    }

    static void resolveForTests(String name, int id) {
        IDS.putForTests(Utils.getContext().getPackageName(), name, id);
    }
    private FeedOverlayControls() { }
}
