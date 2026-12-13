/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * The red risk mark follows HushGram's MetaSees, and the "?" badge its DescriptionInfo
 * (SysAdminDoc/HushGram), the shared settings look of the Hush packages.
 */
package app.morphe.extension.tiktok.settings.preference;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.preference.Preference;
import android.preference.TwoStatePreference;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * Two marks a row can carry on top of the page's own styling.
 *
 * <p>The red "!" and red line go on the switches that change what the app tells TikTok's servers,
 * so TikTok can see the difference when they're on: on their page, in the list view and in search.
 *
 * <p>The "?" badge goes after a switch's title on a page, and the description waits behind it in a
 * help sheet, so a page reads as a list of switches. A screen reader keeps the description in the
 * row, where it's read with the title.
 */
@SuppressWarnings("deprecation")
final class RowMarks {
    /** Tags the "?" badge a title wears, so a reused row can have it taken off. */
    static final String HELP_TAG = "hushfeed_help_badge";

    /** The switches TikTok can see, by setting key. */
    static final Set<String> TIKTOK_SEES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            // Each holds back a seen, typing, presence or watch report TikTok's app would send.
            Settings.GHOST_MODE.key,
            Settings.GHOST_HIDE_ONLINE_STATUS.key,
            Settings.GHOST_HIDE_STORY_VIEWS.key,
            Settings.GHOST_HIDE_PROFILE_VISITS.key,
            Settings.GHOST_HIDE_TYPING.key,
            Settings.GHOST_HIDE_LIVE_VIEWS.key,
            // A shared link reaches TikTok without who shared it.
            Settings.GHOST_PRIVATE_LINKS.key,
            Settings.HIDE_READ_RECEIPTS.key,
            Settings.STOP_WATCH_HISTORY.key,
            // TikTok's own usage reports, held back.
            Settings.DISABLE_ANALYTICS.key,
            // A made-up SIM, region or store country in what TikTok's servers receive.
            Settings.SIM_SPOOF.key,
            Settings.REGION_SPOOF.key,
            Settings.REGION_STORE_SPOOF.key,
            Settings.REGION_REQUEST_SPOOF.key,
            // A new Android ID and advertising ID: TikTok sees a phone it hasn't met.
            DeviceIdentityPreference.KEY,
            // A scheduled post reaches TikTok's servers from an account they didn't offer it to.
            Settings.SCHEDULE_POSTS.key)));

    /** The red on the dark look: Material's error at tone 60, 5.3:1 on the black page. */
    static final int DARK_RED = 0xFFFF5449;

    private RowMarks() {
    }

    static boolean marked(Preference row) {
        String key = row.getKey();
        return key != null && TIKTOK_SEES.contains(key);
    }

    /** The red for [colors]: its error red on the light look, a brighter one on the dark look. */
    static int red(ScreenColors colors) {
        return colors.light ? colors.error : DARK_RED;
    }

    /** The line under a marked switch. */
    static String line(Context context) {
        return L10n.t(context, "TikTok can see this.");
    }

    /** Paints the marks [preference] earns on its [row], and takes off those it doesn't. */
    static void paint(View row, Preference preference, ScreenColors colors, boolean onPage) {
        Context context = row.getContext();
        boolean marked = marked(preference);
        int red = preference.isEnabled() ? red(colors) : ScreenColors.half(red(colors));
        if (marked) {
            ImageView icon = row.findViewById(android.R.id.icon);
            if (icon != null) {
                icon.setImageTintList(null);
                icon.setBackground(null);
                icon.setImageDrawable(new Bang(red, SettingsUi.dp(context, 24)));
                icon.setVisibility(View.VISIBLE);
            }
        }
        TextView title = row.findViewById(android.R.id.title);
        TextView summary = row.findViewById(android.R.id.summary);
        CharSequence own = summary == null || summary.getVisibility() != View.VISIBLE ? null : summary.getText();
        // A switch on a page, which takes taps, with a description to tell: behind its badge. A
        // greyed one keeps its line in sight, since that's where it says what to turn on first,
        // and so does one whose line is its state right now, like a Ghost mode problem.
        boolean behind = onPage && preference instanceof TwoStatePreference && preference.isEnabled()
                && !TextUtils.isEmpty(preference.getSummary()) && !saysItsState(preference)
                && wanted(context);
        badge(title, behind ? preference.getTitle() : null, behind ? preference.getSummary() : null, colors);
        if (summary == null) return;
        if (marked) {
            summary.setText(behind ? withLine(null, red, context) : withLine(own, red, context));
            summary.setVisibility(View.VISIBLE);
        } else if (behind) {
            summary.setVisibility(View.GONE);
        }
    }

    private static boolean saysItsState(Preference preference) {
        return preference instanceof TogglePreference && ((TogglePreference) preference).summaryIsStatus();
    }

    /** [own] with the red line after it, on a line of its own. */
    static CharSequence withLine(CharSequence own, int color, Context context) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        if (!TextUtils.isEmpty(own)) text.append(own).append('\n');
        int start = text.length();
        text.append(line(context));
        text.setSpan(new ForegroundColorSpan(color), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    /** Whether descriptions go behind the badge: not while a screen reader explores by touch. */
    static boolean wanted(Context context) {
        AccessibilityManager accessibility = (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
        return accessibility == null || !accessibility.isTouchExplorationEnabled();
    }

    /**
     * Puts the "?" badge at the end of [title], beside a new row's dot when it has one, and opens
     * [description] in a help sheet when it's tapped. A null description takes the badge off.
     */
    @SuppressLint("ClickableViewAccessibility") // A screen reader gets the description in the row instead.
    private static void badge(TextView title, CharSequence name, CharSequence description, ScreenColors colors) {
        if (title == null) return;
        Drawable[] drawables = title.getCompoundDrawablesRelative();
        Drawable end = drawables[2];
        Drawable dot = end instanceof Beside ? ((Beside) end).first : end instanceof Mark ? null : end;
        if (description == null) {
            if (end instanceof Beside || end instanceof Mark) {
                title.setCompoundDrawablesRelative(drawables[0], drawables[1], dot, drawables[3]);
            }
            title.setOnTouchListener(null);
            return;
        }
        int size = Math.max(SettingsUi.dp(title.getContext(), 16), Math.round(title.getTextSize()));
        Mark mark = new Mark(Mark.blend(colors.heading, colors.card, 0.2f), colors.heading, size);
        mark.setBounds(0, 0, size, size);
        int gap = SettingsUi.dp(title.getContext(), 6);
        title.setCompoundDrawablesRelative(drawables[0], drawables[1],
                dot != null ? new Beside(dot, mark, gap) : mark, drawables[3]);
        if (dot == null) title.setCompoundDrawablePadding(gap);
        title.setOnTouchListener((view, event) -> {
            if (!onMark((TextView) view, event.getX())) return false;
            if (event.getActionMasked() == MotionEvent.ACTION_UP) show(view.getContext(), name, description);
            return true;
        });
    }

    /** Whether a touch at [x] lands on the badge, with 12 dp of slack around it. */
    static boolean onMark(TextView title, float x) {
        Drawable end = title.getCompoundDrawablesRelative()[2];
        if (end == null) return false;
        int reach = end instanceof Beside
                ? ((Beside) end).second.getBounds().width() + ((Beside) end).gap + SettingsUi.dp(title.getContext(), 12)
                : end.getBounds().width() + title.getCompoundDrawablePadding() + SettingsUi.dp(title.getContext(), 12);
        boolean rtl = title.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        return rtl ? x <= title.getPaddingLeft() + reach : x >= title.getWidth() - title.getPaddingRight() - reach;
    }

    /** The help sheet: the row's name over its description, and Close. */
    static AlertDialog show(Context context, CharSequence name, CharSequence description) {
        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(name)
                .setMessage(description)
                .setPositiveButton(L10n.t(context, "Close"), null)
                .show();
        SettingsUi.styleStandardAlertDialog(dialog);
        return dialog;
    }

    /** Two end marks side by side: a new row's dot, then the badge. */
    static final class Beside extends Drawable {
        final Drawable first;
        final Drawable second;
        final int gap;

        Beside(Drawable first, Drawable second, int gap) {
            this.first = first;
            this.second = second;
            this.gap = gap;
            setBounds(0, 0, first.getBounds().width() + gap + second.getBounds().width(),
                    Math.max(first.getBounds().height(), second.getBounds().height()));
        }

        @Override public int getIntrinsicWidth() { return getBounds().width(); }
        @Override public int getIntrinsicHeight() { return getBounds().height(); }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            Drawable left = rtl ? second : first;
            Drawable right = rtl ? first : second;
            place(canvas, left, bounds.left, bounds);
            place(canvas, right, bounds.right - right.getBounds().width(), bounds);
        }

        private static void place(Canvas canvas, Drawable drawable, int left, Rect bounds) {
            Rect own = drawable.getBounds();
            int saved = canvas.save();
            canvas.translate(left - own.left, bounds.top + (bounds.height() - own.height()) / 2f - own.top);
            drawable.draw(canvas);
            canvas.restoreToCount(saved);
        }

        @Override public void setAlpha(int alpha) { first.setAlpha(alpha); second.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { first.setColorFilter(filter); second.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** The "?" badge: a soft disc of the heading colour with the mark in it, as tall as the title's letters. */
    static final class Mark extends Drawable {
        static final String GLYPH = "?";
        private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint letter = new Paint(Paint.ANTI_ALIAS_FLAG);

        Mark(int fill, int color, int size) {
            disc.setStyle(Paint.Style.FILL);
            disc.setColor(fill);
            letter.setColor(color);
            letter.setTextAlign(Paint.Align.CENTER);
            letter.setTextSize(size * 0.66f);
            letter.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        }

        static int blend(int over, int under, float amount) {
            int r = Math.round(Color.red(over) * amount + Color.red(under) * (1 - amount));
            int g = Math.round(Color.green(over) * amount + Color.green(under) * (1 - amount));
            int b = Math.round(Color.blue(over) * amount + Color.blue(under) * (1 - amount));
            return Color.rgb(r, g, b);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float x = bounds.exactCenterX();
            float y = bounds.exactCenterY();
            canvas.drawCircle(x, y, Math.min(bounds.width(), bounds.height()) / 2f, disc);
            Paint.FontMetrics metrics = letter.getFontMetrics();
            canvas.drawText(GLYPH, x, y - (metrics.ascent + metrics.descent) / 2, letter);
        }

        @Override public void setAlpha(int alpha) { disc.setAlpha(alpha); letter.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { disc.setColorFilter(filter); letter.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** The red "!": a ring with a bar and a dot, on Material's 24 grid. */
    static final class Bang extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int size;

        Bang(int color, int size) {
            this.size = size;
            paint.setColor(color);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        int color() {
            return paint.getColor();
        }

        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float unit = Math.min(bounds.width(), bounds.height()) / 24f;
            float x = bounds.exactCenterX();
            float y = bounds.exactCenterY();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * unit);
            canvas.drawCircle(x, y, 9 * unit, paint);
            canvas.drawLine(x, y - 4 * unit, x, y, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(x, y + 4 * unit, 1.2f * unit, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
