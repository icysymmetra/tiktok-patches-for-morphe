/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.ghostmode;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.interaction.BioMentions;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.preference.SettingsUi;

/**
 * The card a tap on the host's pill opens over a LIVE watched unseen (#554), in the look of
 * TikTok's own LIVE user card: a black sheet with a rounded top over the dimmed room, the host's
 * picture, name and @username, and how many follow them when the room says. Under them Open
 * profile, which is what a tap on the pill did before, and Copy username. There's no Follow.
 *
 * <p>TikTok's own card can't stand in for it. Its first step is asking TikTok's LIVE server for
 * {@code /webcast/room/profile_card/} with the room's ID, the host's and the viewer's own account,
 * which tells the server you're in the room. This card is built only from what the room TikTok
 * loaded with the feed already holds ({@link LiveUnseenRoomBar.Host}), so it sends nothing. The
 * picture is the one the pill already shows, through TikTok's image loader and its cache.
 *
 * <p>It opens in a dialog of the room's own window, like Hushfeed's LIVE menu, since a screen of
 * its own over the room would pause it. The room leaving the screen closes it. Main thread only.
 */
public final class LiveHostCard {
    static final String OPEN_PROFILE = "Open profile";
    static final String COPY_USERNAME = "Copy username";
    static final String USERNAME_COPIED = "Username copied";

    private static final int SCRIM = 0x99000000;
    private static final int PICTURE_DP = 80;
    private static final int CORNER_DP = 16;

    /** The card while it's up, so the room leaving the screen closes it. */
    private static WeakReference<Dialog> shown = new WeakReference<>(null);

    /** The dimmed room, which holds the card. */
    final FrameLayout screen;
    /** The card itself. */
    final LinearLayout card;
    final TextView name;
    /** The @username, gone when the host has none. */
    final TextView handle;
    /** How many follow the host, gone when the room doesn't say. */
    final TextView followers;
    /** Gone when the username makes no profile link. */
    final Button openProfile;
    /** Gone when the host has no username. */
    final Button copyUsername;
    private final Context context;

    LiveHostCard(Context context, LiveUnseenRoomBar.Host host, Runnable open, Runnable copy, Runnable close) {
        this.context = context;
        screen = new FrameLayout(context);
        screen.setBackgroundColor(SCRIM);
        screen.setOnClickListener(outside -> close.run());

        card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(20), dp(8), dp(20), dp(24));
        GradientDrawable background = new GradientDrawable();
        background.setColor(SettingsUi.DARK_DIALOG);
        float corner = dp(CORNER_DP);
        background.setCornerRadii(new float[]{corner, corner, corner, corner, 0, 0, 0, 0});
        background.setStroke(Math.max(1, dp(1)), SettingsUi.DARK_BORDER);
        card.setBackground(background);
        card.setClipToOutline(true);
        // A tap on the card stays on it rather than closing it.
        card.setClickable(true);

        View grip = new View(context);
        GradientDrawable bar = new GradientDrawable();
        bar.setColor(SettingsUi.DARK_BORDER);
        bar.setCornerRadius(dp(2));
        grip.setBackground(bar);
        LinearLayout.LayoutParams gripPlace = new LinearLayout.LayoutParams(dp(36), dp(4));
        gripPlace.bottomMargin = dp(16);
        card.addView(grip, gripPlace);

        card.addView(picture(host), new LinearLayout.LayoutParams(dp(PICTURE_DP), dp(PICTURE_DP)));

        name = text(host.name, SettingsUi.TEXT_TITLE_LARGE, SettingsUi.DARK_TEXT_PRIMARY);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams namePlace = wrap();
        namePlace.topMargin = dp(12);
        card.addView(name, namePlace);

        String username = username(host);
        handle = text(username == null ? "" : "@" + username, SettingsUi.TEXT_BODY_SMALL, SettingsUi.DARK_TEXT_SECONDARY);
        handle.setSingleLine(true);
        handle.setEllipsize(TextUtils.TruncateAt.END);
        handle.setVisibility(username == null ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams handlePlace = wrap();
        handlePlace.topMargin = dp(2);
        card.addView(handle, handlePlace);

        String count = followers(context, host.followers);
        followers = text(count == null ? "" : count, SettingsUi.TEXT_BODY_SMALL, SettingsUi.DARK_TEXT_PRIMARY);
        followers.setVisibility(count == null ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams followersPlace = wrap();
        followersPlace.topMargin = dp(8);
        card.addView(followers, followersPlace);

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        openProfile = button(L10n.t(OPEN_PROFILE), true);
        openProfile.setOnClickListener(tapped -> open.run());
        openProfile.setVisibility(BioMentions.profileLink(username) == null ? View.GONE : View.VISIBLE);
        copyUsername = button(L10n.t(COPY_USERNAME), false);
        copyUsername.setOnClickListener(tapped -> copy.run());
        copyUsername.setVisibility(username == null ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        actions.addView(openProfile, first);
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        second.setMarginStart(openProfile.getVisibility() == View.VISIBLE ? dp(8) : 0);
        actions.addView(copyUsername, second);
        LinearLayout.LayoutParams actionsPlace = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsPlace.topMargin = dp(20);
        card.addView(actions, actionsPlace);

        screen.addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
    }

    /**
     * Opens the card for {@code host} over the LIVE in {@code activity}, the room watched unseen.
     * Nothing goes to TikTok. Returns whether it opened. Main thread only.
     */
    static boolean showOver(Activity activity, LiveUnseenRoomBar.Host host) {
        try {
            if (activity == null || activity.isFinishing() || host == null) return false;
            dismiss();
            Context app = activity.getApplicationContext() != null ? activity.getApplicationContext() : activity;
            String username = username(host);
            Dialog dialog = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar);
            LiveHostCard card = new LiveHostCard(activity, host, () -> {
                dialog.dismiss();
                LiveUnseenRoomBar.openProfile(activity, username);
            }, () -> {
                dialog.dismiss();
                copy(app, username);
            }, dialog::dismiss);
            dialog.setTitle(host.name);
            dialog.setContentView(card.screen);
            dialog.show();
            shown = new WeakReference<>(dialog);
            HookStatus.bound(LiveUnseen.HOOK_FAMILY, "LIVE host card over a room watched unseen");
            boolean counted = host.followers > 0;
            Logger.printDebug(() -> "LIVE host card: shown from the room TikTok loaded, "
                    + (counted ? "with" : "without") + " a follower count, and nothing sent");
            return true;
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Could not open the LIVE host's card", failure);
            return false;
        }
    }

    /** Closes the card if it's up: the room is leaving the screen. */
    static void dismiss() {
        Dialog dialog = shown.get();
        shown = new WeakReference<>(null);
        try {
            if (dialog != null && dialog.isShowing()) dialog.dismiss();
        } catch (RuntimeException gone) {
            // Its window went with the room's.
        }
    }

    /** The card while it's up, for the tests. */
    static Dialog shownForTests() {
        return shown.get();
    }

    /** The host's username, or null when they have none. */
    static String username(LiveUnseenRoomBar.Host host) {
        if (host == null || host.handle == null) return null;
        String handle = host.handle.trim();
        return handle.isEmpty() ? null : handle;
    }

    /**
     * "1.2K followers", shortened the way the bar shortens its viewer count and whole when Show
     * exact counts is on, or null when the room doesn't say.
     */
    static String followers(Context context, long count) {
        if (count <= 0) return null;
        String number = LiveUnseenRoomBar.viewerCount(count, Settings.SHOW_EXACT_COUNTS.get(), Locale.getDefault());
        return L10n.quantity(context, count, "%1$s follower", "%1$s followers", number);
    }

    private static void copy(Context context, String username) {
        if (username == null) return;
        try {
            Utils.setClipboard(context, "Username", username);
            Utils.showToastShort(L10n.t(USERNAME_COPIED));
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Could not copy the LIVE host's username", failure);
        }
    }

    /** The host's picture in a circle, their initial until or instead of it. */
    private FrameLayout picture(LiveUnseenRoomBar.Host host) {
        FrameLayout picture = new FrameLayout(context);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(SettingsUi.OVERLAY_ACCENT);
        picture.setBackground(circle);
        picture.setClipToOutline(true);
        TextView initial = text(LiveUnseenRoomBar.initial(host.name), SettingsUi.TEXT_DISPLAY_SMALL, SettingsUi.OVERLAY_TEXT);
        initial.setGravity(Gravity.CENTER);
        initial.setTypeface(Typeface.DEFAULT_BOLD);
        picture.addView(initial, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View image = LiveUnseenRoomBar.pictureView(context, host.picture);
        if (image != null) {
            picture.addView(image, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        return picture;
    }

    /** A full-width button: the accent filled for Open profile, a lifted surface for the other. */
    private Button button(String label, boolean primary) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, SettingsUi.TEXT_BODY);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setTextColor(primary ? SettingsUi.DARK_ON_ACCENT : SettingsUi.DARK_TEXT_PRIMARY);
        button.setSingleLine(false);
        button.setMaxLines(2);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(primary ? SettingsUi.ACCENT : SettingsUi.DARK_SURFACE_LIFTED);
        surface.setCornerRadius(dp(SettingsUi.RADIUS_FIELD));
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), surface, null));
        button.setStateListAnimator(null);
        return button;
    }

    private TextView text(String value, float sp, int color) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextColor(color);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        text.setGravity(Gravity.CENTER);
        return text;
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
