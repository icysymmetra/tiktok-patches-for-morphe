/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.HushfeedPause;
import app.morphe.extension.tiktok.settings.L10n;

/** A compact, readable proof that the injected settings runtime is alive. */
@SuppressWarnings("deprecation")
public final class SettingsStatusPreference extends Preference {
    public static final String KEY = "hushfeed_status";
    public static final String ROW_TAG = "hushfeed_status_card";
    public static final String ACTION_TAG = "hushfeed_status_diagnostics";
    public static final String TURN_BACK_ON_TAG = "hushfeed_status_turn_back_on";
    private static final String TITLE_TAG = "hushfeed_status_title";
    private static final String SUMMARY_TAG = "hushfeed_status_summary";

    private final Runnable diagnosticsAction;
    private Runnable turnBackOnAction;
    /** Paused now, but nothing pauses the next start: the way back has been taken. */
    private boolean backOnAtRestart;

    public SettingsStatusPreference(Context context, Runnable diagnosticsAction) {
        this(context, Utils.getPatchesReleaseVersion(), Utils.getAppVersionName(), diagnosticsAction);
    }

    SettingsStatusPreference(
            Context context,
            String bundleVersion,
            String appVersion,
            Runnable diagnosticsAction
    ) {
        super(context);
        this.diagnosticsAction = diagnosticsAction;
        setKey(KEY);
        setPersistent(false);
        setSelectable(false);
        if (HushfeedPause.isPaused()) {
            setTitle(L10n.t(context, "Metra is paused"));
            showPause(context);
        } else {
            setTitle(L10n.t(context, "Metra is active"));
            setSummary(MorpheTikTokAboutPreference.versionSummary(
                    context, bundleVersion, appVersion));
        }
    }

    /** What the card offers while Hushfeed is paused, in place of Diagnostics. */
    public void setTurnBackOnAction(Runnable action) {
        turnBackOnAction = action;
    }

    /**
     * Reads the pause again, after the way back was taken or the Pause switch was flipped. The
     * two summaries differ, so setSummary rebinds the card and the way back hides or returns.
     */
    public void refresh() {
        if (!HushfeedPause.isPaused()) return;
        showPause(getContext());
    }

    private void showPause(Context context) {
        backOnAtRestart = !HushfeedPause.pausesNextStart(context);
        setSummary(backOnAtRestart
                ? L10n.t(context, "Metra turns back on when TikTok restarts.")
                : pausedSummary(context, HushfeedPause.reason()));
    }

    /** Why this start runs paused, and that nothing the reader saved has changed. */
    static String pausedSummary(Context context, HushfeedPause.Reason reason) {
        switch (reason) {
            case CRASH_LOOP:
                return L10n.t(context, "TikTok closed three times within a minute of starting, so Metra paused itself. Your settings stay as they are.");
            case MARKER_FILE:
                return L10n.f(context, "A file named %1$s in TikTok's folder under Android/data paused Metra. Your settings stay as they are.",
                        HushfeedPause.markerFileName(context));
            default:
                return L10n.t(context, "Metra's switches are paused. Your settings stay saved. Changes made when you patched, like the app's name or icon, stay.");
        }
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        Context context = getContext();
        // The paused card carries a sentence and a longer action, so the action goes underneath.
        boolean stack = context.getResources().getConfiguration().fontScale > 1.3f
                || context.getResources().getConfiguration().screenWidthDp < 360
                || HushfeedPause.isPaused();
        LinearLayout card = new LinearLayout(context);
        card.setTag(ROW_TAG);
        card.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        card.setGravity(stack ? Gravity.NO_GRAVITY : Gravity.CENTER_VERTICAL);
        card.setMinimumHeight(SettingsUi.dp(context, 64));
        card.setPaddingRelative(
                SettingsUi.dp(context, SettingsHeader.SIDE_DP),
                SettingsUi.dp(context, 12),
                SettingsUi.dp(context, 12),
                SettingsUi.dp(context, 12));
        card.setBackgroundColor(SettingsUi.background());

        LinearLayout information = new LinearLayout(context);
        information.setOrientation(LinearLayout.HORIZONTAL);
        information.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setGravity(Gravity.CENTER_VERTICAL);
        // Grouped so a screen reader says the title and status together. Keyboard focus is
        // another matter: the group does nothing when chosen and drew nothing when focused, so
        // from API 28 it is a screen reader stop only.
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            labels.setScreenReaderFocusable(true);
        } else {
            labels.setFocusable(true);
        }

        TextView title = SettingsUi.text(
                context, String.valueOf(getTitle()), SettingsUi.TEXT_TITLE, SettingsUi.textPrimary(),
                android.graphics.Typeface.NORMAL);
        SettingsFont.LABEL.apply(title, 14);
        title.setTag(TITLE_TAG);
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        labels.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView summary = SettingsUi.text(
                context, String.valueOf(getSummary()), SettingsUi.TEXT_BODY_SMALL, SettingsUi.textSecondary(), 0);
        SettingsFont.BODY.apply(summary, 13);
        summary.setTag(SUMMARY_TAG);
        summary.setSingleLine(false);
        summary.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        labels.addView(summary, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, -2, 1);
        labelParams.setMarginEnd(SettingsUi.dp(context, 8));
        information.addView(labels, labelParams);

        LinearLayout.LayoutParams informationParams = stack
                ? new LinearLayout.LayoutParams(-1, -2)
                : new LinearLayout.LayoutParams(0, -2, 1);
        card.addView(information, informationParams);

        // Paused, the one thing the card offers is the way back; Diagnostics is on the home page.
        boolean offerTurnBackOn = HushfeedPause.isPaused() && turnBackOnAction != null;
        Runnable cardAction = offerTurnBackOn ? turnBackOnAction : diagnosticsAction;
        if (cardAction != null) {
            String label = L10n.t(context, offerTurnBackOn ? "Turn Metra back on" : "Diagnostics");
            TextView action = SettingsUi.text(
                    context, label, SettingsUi.TEXT_BODY_SMALL, SettingsUi.accent(),
                    android.graphics.Typeface.BOLD);
            action.setTag(offerTurnBackOn ? TURN_BACK_ON_TAG : ACTION_TAG);
            action.setContentDescription(label);
            action.setPadding(SettingsUi.dp(context, 10), 0, SettingsUi.dp(context, 10), 0);
            SettingsUi.styleTextAction(action, true);
            SettingsFont.LABEL.apply(action, 14);
            action.setBackground(SettingsUi.pressAndFocusOver(context, SettingsUi.RADIUS_CONTROL,
                    SettingsUi.focusRing(context, SettingsUi.RADIUS_CONTROL)));
            action.setOnClickListener(view -> cardAction.run());
            LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                    stack ? -1 : -2,
                    SettingsUi.dp(context, 48));
            if (stack) actionParams.topMargin = SettingsUi.dp(context, 8);
            card.addView(action, actionParams);
        }

        updateLabels(card);

        FrameLayout holder = new FrameLayout(context);
        holder.setBackgroundColor(SettingsUi.background());
        holder.setPadding(0, SettingsUi.dp(context, 4), 0, SettingsUi.dp(context, 8));
        holder.addView(card, new FrameLayout.LayoutParams(-1, -2));
        return holder;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        updateLabels(view);
    }

    private void updateLabels(View root) {
        // Taken once, the way back has nothing left to do; the restart row above applies it.
        View back = root.findViewWithTag(TURN_BACK_ON_TAG);
        if (back != null) back.setVisibility(backOnAtRestart ? View.GONE : View.VISIBLE);
        TextView title = root.findViewWithTag(TITLE_TAG);
        TextView summary = root.findViewWithTag(SUMMARY_TAG);
        if (title != null) title.setText(getTitle());
        if (summary != null) {
            CharSequence detail = getSummary();
            summary.setText(detail);
            summary.setVisibility(detail == null || detail.length() == 0 ? View.GONE : View.VISIBLE);
        }
        View labels = title == null ? null : (View) title.getParent();
        if (labels != null) {
            CharSequence detail = getSummary();
            labels.setContentDescription(detail == null || detail.length() == 0
                    ? getTitle()
                    : String.valueOf(getTitle()) + '.' + ' ' + detail);
        }
    }
}
