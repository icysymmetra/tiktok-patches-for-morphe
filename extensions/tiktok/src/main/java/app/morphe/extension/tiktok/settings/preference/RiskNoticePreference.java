/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * The card follows HushGram's risk notice (SysAdminDoc/HushGram, SettingsDialog.riskNotice), the
 * shared settings look of the Hush packages.
 */
package app.morphe.extension.tiktok.settings.preference;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.preference.Preference;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.morphe.extension.tiktok.settings.L10n;

/**
 * The card at the top of the main page that says plainly where your TikTok account stands: a red
 * "!", "About your TikTok account" and a short why. Got it takes it off for good. It never shows on
 * a category's page.
 */
@SuppressWarnings("deprecation")
public final class RiskNoticePreference extends Preference {
    public static final String KEY = "hushfeed_risk_notice";
    static final String TITLE = "About your TikTok account";
    // Only what reports show: no Hushfeed user has reported a ban, so it says that, not HushGram's
    // ban wording. The app and its company are named in words anyone can follow.
    static final String SUMMARY = "TikTok's terms don't allow changed versions of its app like this one, but so "
            + "far nobody has reported an account banned for using Metra. Switches with a red ! change what "
            + "the app tells ByteDance, the company behind TikTok, so it can see when they're on. Leave those off "
            + "if you'd rather play it safe.";
    static final String GOT_IT = "Got it";
    /** Tags the Got it button, for a test to find. */
    static final String BUTTON_TAG = "hushfeed_risk_notice_got_it";
    /** The About row that shows the notice again. */
    static final String AGAIN_KEY = "hushfeed_risk_notice_again";
    static final String AGAIN_SUMMARY = "Read the warning from the top of these settings again";

    private final Runnable dismiss;

    /**
     * The last row of About Hushfeed: the notice again, for whoever tapped Got it without reading
     * it, since Got it takes the card off the top for good. It changes no setting, so the card
     * stays off. The same row HushGram's About has (SysAdminDoc/HushGram, AboutCategory).
     */
    static Preference againRow(Context context) {
        Preference row = new Preference(context);
        row.setKey(AGAIN_KEY);
        row.setPersistent(false);
        row.setTitle(L10n.t(context, TITLE));
        row.setSummary(L10n.t(context, AGAIN_SUMMARY));
        row.setOnPreferenceClickListener(preference -> {
            showAgain(context);
            return true;
        });
        return row;
    }

    /** The card's words in a dialog, as HushGram's showRiskNotice puts them. */
    static void showAgain(Context context) {
        if (SettingsUi.dialogOpen(AGAIN_KEY, context)) return;
        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(L10n.t(context, TITLE))
                .setMessage(L10n.t(context, SUMMARY))
                .setPositiveButton(L10n.t(context, "OK"), (target, which) -> target.dismiss())
                .create();
        dialog.show();
        SettingsUi.dialogOpened(AGAIN_KEY, context, dialog);
        SettingsUi.styleStandardAlertDialog(dialog);
    }

    public RiskNoticePreference(Context context, Runnable dismiss) {
        super(context);
        this.dismiss = dismiss;
        setKey(KEY);
        setPersistent(false);
        setSelectable(false);
        setTitle(L10n.t(context, TITLE));
        setSummary(L10n.t(context, SUMMARY));
        // Over the search (-900), under the header (-1000).
        setOrder(-950);
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        Context context = getContext();
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(context);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView bang = new ImageView(context);
        bang.setId(android.R.id.icon);
        bang.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int size = SettingsUi.dp(context, 24);
        LinearLayout.LayoutParams bangRoom = new LinearLayout.LayoutParams(size, size);
        bangRoom.setMarginEnd(SettingsUi.dp(context, 12));
        head.addView(bang, bangRoom);
        TextView title = new TextView(context);
        title.setId(android.R.id.title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(head);

        TextView summary = new TextView(context);
        summary.setId(android.R.id.summary);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        summary.setLineSpacing(0, 1.15f);
        LinearLayout.LayoutParams summaryRoom = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        summaryRoom.topMargin = SettingsUi.dp(context, 6);
        card.addView(summary, summaryRoom);

        // A text button at the card's end, as tall as a touch target, read out as a button.
        Button gotIt = new Button(context);
        gotIt.setTag(BUTTON_TAG);
        gotIt.setAllCaps(false);
        gotIt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        gotIt.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        gotIt.setMinHeight(SettingsUi.dp(context, 48));
        gotIt.setMinimumHeight(SettingsUi.dp(context, 48));
        gotIt.setMinWidth(SettingsUi.dp(context, 64));
        gotIt.setMinimumWidth(SettingsUi.dp(context, 64));
        gotIt.setPadding(SettingsUi.dp(context, 12), 0, SettingsUi.dp(context, 12), 0);
        gotIt.setStateListAnimator(null);
        gotIt.setOnClickListener(view -> {
            if (dismiss != null) dismiss.run();
        });
        LinearLayout.LayoutParams buttonRoom = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        buttonRoom.gravity = Gravity.END;
        buttonRoom.topMargin = SettingsUi.dp(context, 2);
        card.addView(gotIt, buttonRoom);
        return card;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        Context context = getContext();
        ScreenColors colors = ScreenColors.current();
        int side = SettingsUi.dp(context, ScreenColors.CARD_SIDE_DP);
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(colors.card);
        surface.setStroke(SettingsUi.dp(context, 1), colors.outline);
        surface.setCornerRadius(SettingsUi.dp(context, ScreenColors.CARD_RADIUS_DP));
        view.setBackground(new InsetDrawable(surface, side, SettingsUi.dp(context, 4), side, SettingsUi.dp(context, 8)));
        int inside = SettingsUi.dp(context, SettingsHeader.SIDE_DP);
        view.setPaddingRelative(inside, SettingsUi.dp(context, 18), SettingsUi.dp(context, ScreenColors.CARD_SIDE_DP + 4),
                SettingsUi.dp(context, 10));
        int red = RowMarks.red(colors);
        ImageView bang = view.findViewById(android.R.id.icon);
        if (bang != null) bang.setImageDrawable(new RowMarks.Bang(red, SettingsUi.dp(context, 24)));
        TextView title = view.findViewById(android.R.id.title);
        if (title != null) {
            title.setText(getTitle());
            title.setTextColor(colors.title);
            if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        }
        TextView summary = view.findViewById(android.R.id.summary);
        if (summary != null) {
            summary.setText(getSummary());
            summary.setTextColor(colors.summary);
            summary.setVisibility(TextUtils.isEmpty(getSummary()) ? View.GONE : View.VISIBLE);
        }
        Button gotIt = view.findViewWithTag(BUTTON_TAG);
        if (gotIt != null) {
            gotIt.setText(L10n.t(context, GOT_IT));
            gotIt.setTextColor(colors.accent);
            GradientDrawable press = new GradientDrawable();
            press.setColor(0xFFFFFFFF);
            press.setCornerRadius(SettingsUi.dp(context, 12));
            gotIt.setBackground(new RippleDrawable(ScreenColors.interactionRipple(colors.accent), null, press));
        }
    }
}
