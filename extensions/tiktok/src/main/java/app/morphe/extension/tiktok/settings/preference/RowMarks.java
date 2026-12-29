/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * The red risk mark follows HushGram's MetaSees, and the info icon its DescriptionInfo
 * (SysAdminDoc/HushGram), the shared settings look of the Hush packages.
 */
package app.morphe.extension.tiktok.settings.preference;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.preference.Preference;
import android.preference.TwoStatePreference;
import android.preference.DialogPreference;
import android.preference.ListPreference;
import android.preference.EditTextPreference;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.ImageView;
import android.widget.PopupWindow;
import android.widget.ScrollView;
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
 * <p>The info icon goes after a switch's title on a page, and the description waits behind it in a
 * tooltip, so a page reads as a list of switches. A screen reader keeps the description in the
 * row, where it's read with the title.
 */
@SuppressWarnings("deprecation")
final class RowMarks {
    /** Tags the info icon a title wears, so a reused row can have it taken off. */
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
    static void paint(View row, Preference preference, ScreenColors colors, boolean compact, boolean searchResult) {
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
        CharSequence help = null;
        // Keep the category in search, live state on dynamic controls and the reason a
        // setting is unavailable. A screen reader gets the full description directly.
        if (compact && preference.isEnabled() && wanted(context) && !saysItsState(preference)) {
            if (searchResult && own != null) {
                int split = own.toString().indexOf(" · ");
                if (split >= 0) {
                    help = own.subSequence(split + 3, own.length());
                    own = own.subSequence(0, split);
                }
            } else if (preference instanceof SwitchListPreference && own != null) {
                int split = own.toString().indexOf('\n');
                if (split >= 0) {
                    help = own.subSequence(0, split);
                    own = own.subSequence(split + 1, own.length());
                }
            } else if (preference instanceof TwoStatePreference || hasPickerInstructions(preference)
                    || preference instanceof SettingsBackupPreference && !((SettingsBackupPreference) preference).isBusy()) {
                help = own;
                own = null;
            } else if (preference instanceof ChoicePreference) {
                CharSequence full = preference.getSummary();
                int split = full == null ? -1 : full.toString().indexOf('\n');
                if (split >= 0) help = full.subSequence(split + 1, full.length());
            }
        }
        info(title, help);
        if (summary == null) return;
        if (marked) own = withLine(own, red, context);
        if (!TextUtils.isEmpty(own)) summary.setText(own);
        summary.setVisibility(TextUtils.isEmpty(own) ? View.GONE : View.VISIBLE);
    }

    // Editable values, dates, tab choices and paths keep their current value.
    private static boolean hasPickerInstructions(Preference preference) {
        return (preference instanceof DialogPreference && !(preference instanceof ListPreference)
                && !(preference instanceof EditTextPreference) && !(preference instanceof RangeValuePreference)
                && !(preference instanceof DownloadPathPreference))
                || preference instanceof LocalWatchHistoryPreference || preference instanceof CommentPickerPreference
                || preference instanceof SavedVideoMemoryPreference || preference instanceof ShowActivityLogPreference;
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
     * Puts the info icon at the end of [title], beside a new row's dot when it has one, and opens
     * [description] in a tooltip when it's tapped. A null description takes the badge off.
     */
    @SuppressLint("ClickableViewAccessibility") // Screen readers get the description directly.
    static void info(TextView title, CharSequence description) {
        if (title == null) return;
        ScreenColors colors = ScreenColors.current();
        if (!TextUtils.isEmpty(description) && !wanted(title.getContext())) {
            title.setContentDescription(title.getText() + ". " + description);
            description = null;
        }
        Drawable[] drawables = title.getCompoundDrawablesRelative();
        Drawable end = drawables[2];
        Drawable dot = end instanceof Beside ? ((Beside) end).first : end instanceof Mark ? null : end;
        if (TextUtils.isEmpty(description)) {
            if (end instanceof Beside || end instanceof Mark) {
                title.setCompoundDrawablesRelative(drawables[0], drawables[1], dot, drawables[3]);
            }
            title.setOnTouchListener(null);
            return;
        }
        int size = Math.max(SettingsUi.dp(title.getContext(), 16), Math.round(title.getTextSize()));
        Mark mark = new Mark(colors.light ? 0xFF767676 : 0xFFABABAB, size);
        mark.setBounds(0, 0, size, size);
        int gap = SettingsUi.dp(title.getContext(), 6);
        title.setCompoundDrawablesRelative(drawables[0], drawables[1],
                dot != null ? new Beside(dot, mark, gap) : mark, drawables[3]);
        if (dot == null) title.setCompoundDrawablePadding(gap);
        CharSequence tip = description;
        title.setOnTouchListener((view, event) -> {
            if (!onMark((TextView) view, event.getX())) return false;
            if (event.getActionMasked() == MotionEvent.ACTION_UP) show((TextView) view, tip);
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

    /** A focusable popup consumes the dismissing tap, even directly over a switch. */
    private static void show(TextView anchor, CharSequence description) {
        if (!anchor.isAttachedToWindow()) return;
        Context context = anchor.getContext();
        Rect screen = new Rect();
        anchor.getWindowVisibleDisplayFrame(screen);
        int gutter = SettingsUi.dp(context, 16);
        int width = Math.min(SettingsUi.dp(context, 304), screen.width() - 2 * gutter);
        if (width <= 0) return;
        TextView text = new TextView(context);
        SettingsFont.BODY.apply(text, 14);
        text.setText(description);
        text.setLineSpacing(0, 1.12f);
        text.setTextColor(Color.WHITE);
        int inset = SettingsUi.dp(context, 12);
        text.setPadding(gutter, inset, gutter, inset);
        ScrollView content = new ScrollView(context);
        content.addView(text);
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(0xFF38383B);
        surface.setCornerRadius(SettingsUi.dp(context, 10));
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int gap = SettingsUi.dp(context, 8);
        int above = location[1] - screen.top - gap;
        int below = screen.bottom - location[1] - anchor.getHeight() - gap;
        int available = Math.max(above, below) - gutter;
        if (available <= 0) return;
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.AT_MOST));
        int height = content.getMeasuredHeight();
        PopupWindow popup = new PopupWindow(content, width, height, true);
        popup.setBackgroundDrawable(surface);
        popup.setElevation(SettingsUi.dp(context, 5));
        popup.setOutsideTouchable(true);
        popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
        text.setOnClickListener(v -> popup.dismiss());
        int edge = location[0] + (anchor.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL
                ? anchor.getPaddingLeft() : anchor.getWidth() - anchor.getPaddingRight());
        int x = Math.max(screen.left + gutter, Math.min(edge - width / 2, screen.right - gutter - width));
        int y = above >= height ? location[1] - gap - height : location[1] + anchor.getHeight() + gap;
        int[] window = new int[2];
        anchor.getLocationInWindow(window);
        popup.showAtLocation(anchor, Gravity.TOP | Gravity.LEFT,
                x + window[0] - location[0], y + window[1] - location[1]);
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

    /** The info icon: a ring in the heading colour with the mark in it, as tall as the title's letters. */
    static final class Mark extends Drawable {
        static final String GLYPH = "i";
        private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint letter = new Paint(Paint.ANTI_ALIAS_FLAG);

        Mark(int color, int size) {
            disc.setStyle(Paint.Style.STROKE);
            disc.setStrokeWidth(size * 0.08f);
            disc.setColor(color);
            letter.setColor(color);
            letter.setTextAlign(Paint.Align.CENTER);
            letter.setTextSize(size * 0.65f);
            letter.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float x = bounds.exactCenterX();
            float y = bounds.exactCenterY();
            canvas.drawCircle(x, y, Math.min(bounds.width(), bounds.height()) * 0.44f, disc);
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
