/*
 * Copyright 2026 icysymmetra/tiktok-patches-for-morphe contributors
 * https://github.com/icysymmetra/tiktok-patches-for-morphe
 */
package app.morphe.extension.tiktok.settings.preference;

import app.morphe.extension.tiktok.settings.L10n;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.preference.Preference;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

@SuppressWarnings("deprecation")
public final class SettingsHeaderPreference extends Preference {
    /** The product name, which reads the same in every language and is not translated. */
    private static final String BRAND_MARK = "Metra";

    private enum Kind {
        MASTER,
        SECTION,
        CAPTION
    }

    private final Kind kind;
    private final String heading;
    private final String detail;
    private final Runnable backAction;
    private TextView titleView;

    /**
     * The main page's bar. It carries the back arrow alone, as every Hush package's does
     * (HushGram's SettingsDialog): whether Hushfeed is on, paused or owed a restart stays in sight
     * on the page itself, in its status card and the green button while a restart is owed.
     */
    public static SettingsHeaderPreference master(Context context, Runnable backAction) {
        return new SettingsHeaderPreference(context, Kind.MASTER, BRAND_MARK, null, backAction);
    }

    public static SettingsHeaderPreference section(Context context, String title, Runnable backAction) {
        return new SettingsHeaderPreference(context, Kind.SECTION, title, null, backAction);
    }

    public static SettingsHeaderPreference caption(Context context, String caption) {
        return new SettingsHeaderPreference(context, Kind.CAPTION, null, caption, null);
    }

    private SettingsHeaderPreference(
            Context context,
            Kind kind,
            String heading,
            String detail,
            Runnable backAction
    ) {
        super(context);
        this.kind = kind;
        this.heading = L10n.t(context, heading);
        this.detail = L10n.t(context, detail);
        this.backAction = backAction;
        setSelectable(false);
        setOrder(kind == Kind.CAPTION ? -900 : -1000);
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        if (kind == Kind.MASTER) {
            return createMasterHeader();
        }
        if (kind == Kind.CAPTION) {
            return createCaption();
        }
        return createSectionHeader();
    }

    private View createMasterHeader() {
        LinearLayout header = createHeader(getContext(), heading, backAction, true);
        titleView = header.findViewWithTag("hushfeed_page_title");
        return header;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        if (kind == Kind.MASTER) titleView = view.findViewWithTag("hushfeed_page_title");
    }

    /**
     * The bar's title: [searchTitle] while a search is typed, else the page's name, which it
     * leaves off while the header below shows that name. Hidden rather than gone, so the bar keeps
     * its height and the rows don't jump.
     */
    public void showTitle(CharSequence searchTitle, boolean headerNameShown) {
        if (titleView == null) return;
        CharSequence text = searchTitle != null ? searchTitle : heading;
        if (!android.text.TextUtils.equals(titleView.getText(), text)) titleView.setText(text);
        int visibility = searchTitle == null && headerNameShown ? View.INVISIBLE : View.VISIBLE;
        if (titleView.getVisibility() != visibility) titleView.setVisibility(visibility);
    }

    private View createSectionHeader() { return createHeader(getContext(), heading, backAction); }

    /**
     * Shared compact toolbar for settings and the Lab. Back retains its whole 48 dp target.
     */
    public static LinearLayout createHeader(Context context, String title, Runnable onBack) {
        return createHeader(context, title, onBack, false);
    }

    private static LinearLayout createHeader(Context context, String title, Runnable onBack, boolean compact) {
        LinearLayout header = new LinearLayout(context);
        header.setTag("hushfeed_page_header");
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPaddingRelative(0, SettingsUi.dp(context, 2), 0, SettingsUi.dp(context, 2));
        header.setBackgroundColor(SettingsUi.background());
        LinearLayout toolbar = new LinearLayout(context);
        toolbar.setTag("hushfeed_toolbar");
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPaddingRelative(0, 0, SettingsUi.dp(context, 16), 0);
        ImageView back = new ImageView(context);
        back.setContentDescription(L10n.t(context, "Back"));
        SettingsUi.markAsButton(back);
        back.setImageDrawable(new BackDrawable(context));
        back.setOnClickListener(view -> { if (onBack != null) onBack.run(); });
        back.setFocusable(true);
        android.graphics.drawable.LayerDrawable backSurface = new android.graphics.drawable.LayerDrawable(
                new Drawable[]{new android.graphics.drawable.ColorDrawable(SettingsUi.background()),
                        SettingsUi.focusRing(context, SettingsUi.RADIUS_CONTROL)});
        back.setBackground(SettingsUi.pressAndFocusOver(context, SettingsUi.RADIUS_CONTROL, backSurface));
        toolbar.addView(back, new LinearLayout.LayoutParams(SettingsUi.dp(context, 48), SettingsUi.dp(context, 48)));
        TextView heading = SettingsUi.text(context, title, headingSizeSp(context, title),
                SettingsUi.textPrimary(), 1);
        heading.setTag("hushfeed_page_title");
        heading.setGravity(compact ? Gravity.CENTER : Gravity.START | Gravity.CENTER_VERTICAL);
        if (compact) {
            // Balance the 48 dp Back button without shrinking its target.
            toolbar.setPaddingRelative(SettingsUi.dp(context, 4), 0, SettingsUi.dp(context, 52), 0);
            SettingsFont.TITLE.apply(heading, 17);
            heading.setSingleLine(false);
            heading.setMaxLines(Integer.MAX_VALUE);
            heading.setEllipsize(null);
        }
        heading.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        SettingsUi.markHeading(heading);
        if (!compact) SettingsFont.TITLE.apply(heading, 17);
        boolean stacked = !compact && context.getResources().getConfiguration().fontScale >= 1.3f;
        if (!stacked) {
            LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1);
            if (!compact) titleParams.setMarginStart(SettingsUi.dp(context, 12));
            toolbar.addView(heading, titleParams);
        }
        header.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));
        if (stacked) {
            heading.setPaddingRelative(SettingsUi.dp(context, 16), 0, SettingsUi.dp(context, 16), 0);
            header.addView(heading, new LinearLayout.LayoutParams(-1, -2));
        }
        return header;
    }

    private View createCaption() {
        Context context = getContext();
        TextView caption = SettingsUi.text(context, detail, SettingsUi.TEXT_LABEL, SettingsUi.textSecondary(), 0);
        caption.setLineSpacing(SettingsUi.dp(context, 1), 1f);
        caption.setPadding(SettingsUi.dp(context, 16), SettingsUi.dp(context, 2),
                SettingsUi.dp(context, 16), SettingsUi.dp(context, 12));
        caption.setBackgroundColor(SettingsUi.background());
        return caption;
    }

    /**
     * How large the page title may be at the reader's text scale.
     *
     * <p>The compact title grows through the first large-text preset, then adapts to keep
     * the page below it within reach. The 20sp floor keeps it readable at larger text scales.
     */
    public static int headingSizeSp(Context context) {
        float scale = context.getResources().getConfiguration().fontScale;
        if (scale <= 1.3f) return 22;
        return Math.max(20, Math.round(22 * 1.3f / scale));
    }

    /**
     * Keeps the longest word whole when a translated title meets large text on a narrow phone.
     * Android otherwise breaks an unhyphenated word at an arbitrary character, which made the
     * German "wiederherstellen" end with a two-line fragment even though a modestly smaller
     * display heading could keep the word intact. Body text and the system font scale are left
     * untouched; only this page title adapts, with 20sp as its floor.
     */
    static int headingSizeSp(Context context, String title) {
        int preferred = headingSizeSp(context);
        if (title == null || title.trim().isEmpty()) return preferred;

        android.content.res.Resources resources = context.getResources();
        android.util.DisplayMetrics metrics = resources.getDisplayMetrics();
        int screenWidthDp = resources.getConfiguration().screenWidthDp;
        float windowWidth = screenWidthDp > 0
                ? screenWidthDp * metrics.density
                : metrics.widthPixels;
        // The list contributes a 16dp gutter and this header contributes another 8dp per side.
        float available = Math.max(SettingsUi.dp(context, 160),
                windowWidth - SettingsUi.dp(context, 48));

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        paint.setTextSize(android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, preferred, metrics));
        float longest = 0;
        for (String word : title.trim().split("\\s+")) {
            longest = Math.max(longest, paint.measureText(word));
        }
        if (longest <= available || longest <= 0) return preferred;
        int fitted = (int) Math.floor(preferred * available / longest);
        return Math.max(20, Math.min(preferred, fitted));
    }

    public static final class BackDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        public BackDrawable(Context context) {
            paint.setColor(SettingsUi.textPrimary());
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(SettingsUi.strokePx(context, 2.1f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        /**
         * The header row mirrors, by margin and gravity, and the glyph inside it did not, so an
         * Arabic or Hebrew reader got a left pointing back arrow parked at the right edge.
         */
        @Override
        public boolean isAutoMirrored() {
            return true;
        }

        @Override
        public void draw(Canvas canvas) {
            float centerX = getBounds().exactCenterX();
            float centerY = getBounds().exactCenterY();
            float size = Math.min(getBounds().width(), getBounds().height()) * 0.18f;
            float offset = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -size : size;
            float pointX = centerX - offset;
            canvas.drawLine(pointX, centerY, centerX + offset, centerY, paint);
            canvas.drawLine(pointX, centerY, centerX - offset * 0.1f, centerY - size * 0.9f, paint);
            canvas.drawLine(pointX, centerY, centerX - offset * 0.1f, centerY + size * 0.9f, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
