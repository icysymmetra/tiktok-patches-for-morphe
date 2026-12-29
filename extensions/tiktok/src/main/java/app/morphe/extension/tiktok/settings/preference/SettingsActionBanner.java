/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.settings.preference;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Typeface;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.settings.L10n;

/**
 * Feedback that stays inside the Hushfeed settings window instead of disappearing as a toast.
 *
 * <p>The settings pages replace one another inside a fragment container. The banner sits in the
 * stable surface above that container, with elevation above it, so an Undo offered on one page
 * remains visible if that page is replaced. Only one banner is shown at a time.</p>
 */
public final class SettingsActionBanner {
    private SettingsActionBanner() {
    }

    /** Set on the fragment container by {@code TikTokActivityHook}. */
    public static final String CONTENT_ROOT_TAG = "hushfeed_settings_content";
    static final String BANNER_TAG = "hushfeed_settings_action_banner";
    static final String MESSAGE_TAG = "hushfeed_settings_action_message";
    static final String ACTION_TAG = "hushfeed_settings_action_button";
    static final long VISIBLE_MS = 10_000L;
    /** The longest a banner stays, however long its message. */
    static final long LONGEST_VISIBLE_MS = 30_000L;

    /**
     * How long a banner with {@code message} stays: {@link #VISIBLE_MS} for a short one, longer
     * for a long one, at about a second per fifteen characters. A restore result that listed what
     * it changed was gone after ten seconds, before it could be read.
     */
    static long visibleMs(CharSequence message) {
        int length = message == null ? 0 : message.length();
        return Math.min(LONGEST_VISIBLE_MS, Math.max(VISIBLE_MS, 3_000L + length * 70L));
    }

    private static int generation;
    private static int pendingChangeGeneration = -1;

    /** A brief confirmation. The toolbar keeps the action available after it fades. */
    static void showPendingChange(Context context) {
        show(context, L10n.t(context, "Saved"), L10n.t(context, "Restart now"),
                () -> RestartPendingPreference.restart(context),
                L10n.t(context, "Couldn't restart TikTok. Close it and open it again."), true);
    }

    static void dismissPendingChange() {
        if (generation == pendingChangeGeneration) dismissCurrent();
    }

    private static WeakReference<View> current = new WeakReference<>(null);
    /** The last job banner shown by {@link #showProgress}, and the action that names its job. */
    private static WeakReference<View> progress = new WeakReference<>(null);
    private static Runnable progressAction;

    public static void showUndo(Context context, String message, Runnable undo) {
        show(context, message, L10n.t(context, "Undo"), undo,
                L10n.t(context, "Couldn't undo that. Try again."));
    }

    public static void showNotice(Context context, String message) {
        show(context, message, null, null, null);
    }

    public static void showRestart(Context context, String message) {
        show(context, message, L10n.t(context, "Restart now"),
                () -> RestartPendingPreference.restart(context),
                L10n.t(context, "Couldn't restart TikTok. Close it and open it again."));
    }

    /** A message with an action of the caller's, such as the Lab's stop for a file app it waits on. */
    public static void showAction(Context context, String message, String actionLabel, Runnable action,
            String failure) {
        show(context, message, actionLabel, action, failure);
    }

    /**
     * Takes down the banner saying {@code message}, if it's still the one shown: an offer whose
     * action no longer applies, while a banner that has replaced it stays.
     */
    public static void dismissShowing(String message) {
        Utils.runOnMainThreadNowOrLater(() -> {
            View banner = current.get();
            View label = banner == null ? null : banner.findViewWithTag(MESSAGE_TAG);
            if (label instanceof TextView && message.contentEquals(((TextView) label).getText())) {
                dismissCurrent();
            }
        });
    }

    /**
     * @param failure what to say when the action throws. It used to be one sentence about
     *                undoing a clear for every action, so a Restart now that failed said the
     *                clear could not be undone.
     */
    private static void show(Context context, String message, String actionLabel, Runnable action,
            String failure) {
        show(context, message, actionLabel, action, failure, false);
    }

    private static void show(Context context, String message, String actionLabel, Runnable action,
            String failure, boolean pendingChange) {
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                Activity activity = activityFrom(context);
                FrameLayout root = contentRoot(activity);
                if (root == null) {
                    Utils.showToastShort(message);
                    return;
                }
                addBanner(activity, root, message, actionLabel, action, failure);
                final int token = ++generation;
                if (pendingChange) pendingChangeGeneration = token;
                Utils.runOnMainThreadDelayed(() -> {
                    if (token == generation) dismissCurrent();
                }, SettingsUi.feedbackTimeout(activity, pendingChange ? 4000 : (int) visibleMs(message), action != null));
            } catch (Throwable throwable) {
                Logger.printException(() -> "Could not show the settings action banner", throwable);
                Utils.showToastShort(message);
            }
        });
    }

    /**
     * A banner for a job that keeps going, such as a countdown or a removal run, with the job's
     * own Cancel or Stop. It stays until the job takes it down, and a later call for the same
     * {@code action} changes its text in place, so a screen reader hears each update once.
     * Runs on the main thread.
     *
     * <p>Once a job's banner is gone, because it was tapped away, another banner replaced it or
     * the settings window closed, the job's later updates stay quiet rather than pop it back.
     * {@code replace} is for a job's first banner, which takes the place of whatever is shown.</p>
     *
     * @return whether the banner is showing now
     */
    public static boolean showProgress(Context context, String message, String actionLabel,
            Runnable action, boolean replace) {
        try {
            if (showingProgressOf(action)) {
                View label = current.get().findViewWithTag(MESSAGE_TAG);
                if (label instanceof TextView) {
                    ((TextView) label).setText(message);
                    return true;
                }
            }
            if (!replace) return false;
            Activity activity = activityFrom(context);
            FrameLayout root = contentRoot(activity);
            if (root == null) return false;
            View banner = addBanner(activity, root, message, actionLabel, action, null);
            progress = new WeakReference<>(banner);
            progressAction = action;
            return true;
        } catch (Throwable throwable) {
            Logger.printException(() -> "Could not show the settings progress banner", throwable);
            return false;
        }
    }

    /**
     * Whether the banner shown now is the job banner with {@code action}, in a settings window
     * that is still open. Main thread.
     */
    public static boolean showingProgressOf(Runnable action) {
        View shown = current.get();
        if (action == null || action != progressAction || shown == null
                || shown != progress.get() || shown.getParent() == null) {
            return false;
        }
        Context context = shown.getContext();
        if (!(context instanceof Activity)) return true;
        Activity activity = (Activity) context;
        return !activity.isFinishing() && !activity.isDestroyed();
    }

    /** Takes down the job banner with {@code action}, if it's the one shown. Main thread. */
    public static void dismissProgress(Runnable action) {
        if (showingProgressOf(action)) dismissCurrent();
    }

    /** Whether a banner shown for {@code context} would land in the settings window. */
    public static boolean isOpen(Context context) {
        return contentRoot(activityFrom(context)) != null;
    }

    private static View addBanner(Activity activity, FrameLayout root, String message,
            String actionLabel, Runnable action, String failure) {
        dismissCurrent();
        LinearLayout banner = new LinearLayout(activity);
        banner.setTag(BANNER_TAG);
        int horizontal = SettingsUi.dp(activity, 16);
        int vertical = SettingsUi.dp(activity, action == null ? 14 : 4);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPaddingRelative(horizontal, vertical,
                action == null ? horizontal : SettingsUi.dp(activity, 6), vertical);
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(0xFF38383B);
        surface.setCornerRadius(SettingsUi.dp(activity, 10));
        banner.setBackground(surface);
        banner.setElevation(SettingsUi.dp(activity, 4));
        banner.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        // The banner sits over the bottom rows for up to half a minute. It wasn't
        // clickable, so a tap on it went through to the row it covered and could flip a
        // switch out of sight. A tap on it now takes it down instead.
        banner.setOnClickListener(view -> dismissCurrent());
        String close = L10n.t(activity, "Close");
        banner.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                        AccessibilityNodeInfo.ACTION_CLICK, close));
            }
        });

        TextView label = SettingsUi.text(activity, message, SettingsUi.TEXT_BODY_SMALL,
                SettingsUi.textPrimary(), Typeface.NORMAL);
        SettingsFont.BODY.apply(label, 15);
        label.setTextColor(Color.WHITE);
        label.setTag(MESSAGE_TAG);
        label.setLineSpacing(SettingsUi.dp(activity, 2), 1f);
        int width = activity.getResources().getDisplayMetrics().widthPixels;
        boolean stack = action != null && (activity.getResources().getConfiguration().fontScale > 1.3f
                || label.getPaint().measureText(actionLabel) > (width - SettingsUi.dp(activity, 80)) * .44f);
        banner.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (stack) label.setPaddingRelative(0, SettingsUi.dp(activity, 10), horizontal, 0);
        banner.addView(label, new LinearLayout.LayoutParams(
                stack ? -1 : 0, ViewGroup.LayoutParams.WRAP_CONTENT, stack ? 0 : 1f));

        if (action != null) addAction(activity, banner, actionLabel, action, failure);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        int margin = SettingsUi.dp(activity, 16);
        params.setMargins(margin, margin, margin, margin);
        root.addView(banner, params);
        app.morphe.extension.tiktok.settings.SystemBarInsets.liftAboveBottomBar(banner, margin);
        banner.bringToFront();
        current = new WeakReference<>(banner);
        return banner;
    }

    private static void addAction(Activity activity, LinearLayout banner, String actionLabel,
            Runnable action, String failure) {
        TextView button = SettingsUi.text(activity, actionLabel, SettingsUi.TEXT_BODY_SMALL,
                SettingsUi.accent(), Typeface.BOLD);
        button.setTag(ACTION_TAG);
        button.setContentDescription(actionLabel);
        button.setPadding(SettingsUi.dp(activity, 12), 0,
                SettingsUi.dp(activity, 12), 0);
        SettingsUi.styleTextAction(button, true);
        SettingsFont.TITLE.apply(button, 15);
        button.setTextColor(Color.WHITE);
        button.setBackground(SettingsUi.pressAndFocusOver(activity, 8, SettingsUi.focusRing(activity, 8)));

        final boolean[] used = {false};
        button.setOnClickListener(view -> {
            if (used[0]) return;
            used[0] = true;
            view.setEnabled(false);
            dismissCurrent();
            try {
                action.run();
            } catch (Throwable throwable) {
                Logger.printException(() -> "Could not run the settings banner action", throwable);
                if (failure != null) Utils.showToastShort(failure);
            }
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        banner.addView(button, params);
    }

    private static Activity activityFrom(Context context) {
        for (Context at = context; at instanceof ContextWrapper;
                at = ((ContextWrapper) at).getBaseContext()) {
            if (at instanceof Activity) {
                Activity activity = (Activity) at;
                if (!activity.isFinishing() && !activity.isDestroyed()) return activity;
                return null;
            }
            Context next = ((ContextWrapper) at).getBaseContext();
            if (next == at) break;
        }
        Activity activity = Utils.getActivity();
        return activity == null || activity.isFinishing() || activity.isDestroyed()
                ? null : activity;
    }

    private static FrameLayout contentRoot(Activity activity) {
        if (activity == null) return null;
        View root = activity.findViewById(android.R.id.content);
        View content = root == null ? null : root.findViewWithTag(CONTENT_ROOT_TAG);
        return content instanceof FrameLayout ? (FrameLayout) content : null;
    }

    private static void dismissCurrent() {
        generation++;
        View banner = current.get();
        if (banner != null && banner.getParent() instanceof ViewGroup) {
            ((ViewGroup) banner.getParent()).removeView(banner);
        }
        current = new WeakReference<>(null);
    }

    static void dismissForTests() {
        dismissCurrent();
        progress = new WeakReference<>(null);
        progressAction = null;
    }
}
