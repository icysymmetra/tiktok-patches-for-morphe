/*
 * Copyright 2026 icysymmetra/tiktok-patches-for-morphe contributors
 * https://github.com/icysymmetra/tiktok-patches-for-morphe
 */
package app.morphe.extension.tiktok.settings.preference;

import app.morphe.extension.tiktok.settings.L10n;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.preference.PreferenceGroup;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

@SuppressWarnings("deprecation")
public final class SettingsMenuPreference extends PreferenceGroup {
    public enum Icon {
        FILTER,
        SEARCH,
        TABS,
        LAYOUT,
        COMMENTS,
        DOWNLOADS,
        PLAYBACK,
        SCREEN_TIME,
        INBOX,
        SHARE,
        REGION,
        PRIVACY,
        BEHAVIOR,
        LAB,
        DIAGNOSTICS,
        BACKUP,
        NEWS,
        ABOUT,
        REPORT,
        SUPPORT,
        /** Colors and language: a painter's palette. */
        PALETTE,
        /** The view switches: a grid of nine tiles, and a list of three lines. */
        GRID,
        LIST,
        /** If your account gets suspended: a ring with a bar through it. */
        BLOCKED
    }

    private final Icon menuIcon;
    private boolean compact;
    private boolean expandable;
    private boolean expanded;
    /** The category colour its tile wears, or 0 for a row with a line icon. */
    private int tileColor;
    /** Whether a tap opens the row's own page rather than folding it open in place. */
    private boolean opensPage;
    /** Drawn as the head of its own open page: the large tile and the name, centred. */
    private boolean hero;

    public SettingsMenuPreference(
            Context context,
            String title,
            String summary,
            Icon icon,
            OnPreferenceClickListener listener
    ) {
        super(context, null);
        this.menuIcon = icon;
        setTitle(title);
        setSummary(summary);
        setIcon(new MenuIconDrawable(context, icon));
        setOnPreferenceClickListener(listener);
    }

    /** The same icon language for compact routes on the master page. */
    public static Drawable iconDrawable(Context context, Icon icon) {
        return new MenuIconDrawable(context, icon);
    }

    public static Drawable lineIconDrawable(Context context, Icon icon) {
        return new MenuIconDrawable(context, icon, true);
    }

    /** Home's denser grouped rows; the card layout is What's new on About. */
    public void setCompact(boolean compact) {
        if (this.compact == compact) return;
        this.compact = compact;
        setIcon(new MenuIconDrawable(getContext(), menuIcon, compact));
        notifyChanged();
    }

    public boolean isCompact() {
        return compact;
    }

    /** Leads the row with a 30 dp tile in [color], its glyph in white. 0 keeps the line icon. */
    public void setTileColor(int color) {
        if (tileColor == color) return;
        tileColor = color;
        notifyChanged();
    }

    /** The tile colour the row wears now: none while it heads its own page. */
    public int tileColor() {
        return hero ? 0 : tileColor;
    }

    /** The category colour, which its page's rows tint their icons with. */
    public int pageColor() {
        return tileColor;
    }

    public void setOpensPage(boolean opensPage) {
        this.opensPage = opensPage;
    }

    public boolean opensPage() {
        return opensPage;
    }

    /** Heads the row's open page, or goes back to being its row on the main page. */
    public void setHero(boolean hero) {
        if (this.hero == hero) return;
        this.hero = hero;
        notifyChanged();
    }

    public boolean isHero() {
        return hero;
    }

    public void setExpandable(boolean expandable) {
        if (this.expandable == expandable) return;
        this.expandable = expandable;
        if (!expandable) expanded = false;
        notifyHierarchyChanged();
        notifyChanged();
    }

    public boolean isExpandable() {
        return expandable;
    }

    public boolean isExpanded() {
        return expanded;
    }

    public void setExpanded(boolean expanded) {
        if (!expandable || this.expanded == expanded) return;
        this.expanded = expanded;
        notifyHierarchyChanged();
        notifyChanged();
    }

    @Override
    protected boolean isOnSameScreenAsChildren() {
        return !expandable || expanded;
    }

    boolean isAbout() {
        return menuIcon == Icon.ABOUT;
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        Context context = getContext();
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setMinimumHeight(SettingsUi.dp(context, compact ? 52 : 80));
        row.setPadding(
                SettingsUi.dp(context, 16),
                SettingsUi.dp(context, compact ? 6 : 12),
                SettingsUi.dp(context, 16),
                SettingsUi.dp(context, compact ? 6 : 12)
        );

        // A 24 dp icon in a 38 dp frame, so the text starts 14 dp after it, as on every other row.
        FrameLayout iconFrame = new FrameLayout(context);
        iconFrame.setId(android.R.id.icon_frame);
        iconFrame.setPaddingRelative(0, 0, SettingsUi.dp(context, 14), 0);
        ImageView icon = new ImageView(context);
        icon.setId(android.R.id.icon);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        iconFrame.addView(icon, new FrameLayout.LayoutParams(
                SettingsUi.dp(context, 24),
                SettingsUi.dp(context, 24),
                Gravity.CENTER_VERTICAL | Gravity.START
        ));
        row.addView(iconFrame, new LinearLayout.LayoutParams(
                SettingsUi.dp(context, 24 + 14),
                SettingsUi.dp(context, 24)
        ));

        LinearLayout labels = new LinearLayout(context);
        labels.setGravity(Gravity.CENTER_VERTICAL);
        labels.setOrientation(LinearLayout.VERTICAL);

        TextView title = SettingsUi.text(context, "", 16, SettingsUi.textPrimary(), 1);
        title.setId(android.R.id.title);
        title.setSingleLine(false);
        title.setEllipsize(null);
        labels.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView summary = SettingsUi.text(context, "", 13, SettingsUi.textSecondary(), 0);
        summary.setId(android.R.id.summary);
        summary.setSingleLine(false);
        summary.setEllipsize(null);
        labels.addView(summary, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, -2, 1);
        // End rather than right: in an RTL layout the chevron is on the left and this gap
        // belongs between it and the text. The icon's frame holds the gap before the text.
        labelParams.setMarginEnd(SettingsUi.dp(context, 10));
        row.addView(labels, labelParams);

        LinearLayout widget = new LinearLayout(context);
        widget.setId(android.R.id.widget_frame);
        widget.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        row.addView(widget, new LinearLayout.LayoutParams(-2, -1));
        return row;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        SettingsUi.styleTitleAndSummary(view);
        if (hero) {
            bindHero(view);
            return;
        }
        unbindHero(view);
        view.setMinimumHeight(SettingsUi.dp(getContext(), compact ? 52 : 80));
        styleText(view);
        styleIcon(view);
        ScreenColors.current().paintChevron(view, this);
        bindExpansionAccessibility(view);
        // A category's row on the main page is its tile and its name, as in every Hush package.
        TextView summary = view.findViewById(android.R.id.summary);
        if (summary != null && tileColor != 0) summary.setVisibility(View.GONE);
    }

    /**
     * The head of an open page: a 44 dp tile in the category's colour with the glyph 10 dp in, and
     * the name at 22 sp in bold on one line beside it, both centred on the page, 6 dp of air over
     * and 8 under. A screen reader hears it as the page's heading. Follows HushGram's PageHero.
     */
    private void bindHero(View view) {
        Context context = getContext();
        ScreenColors colors = ScreenColors.current();
        view.setBackground(null);
        if (view instanceof LinearLayout) ((LinearLayout) view).setGravity(Gravity.CENTER);
        int side = SettingsUi.dp(context, ScreenColors.CARD_SIDE_DP);
        view.setPaddingRelative(side, SettingsUi.dp(context, 6), side, SettingsUi.dp(context, 8));
        view.setMinimumHeight(SettingsUi.dp(context, 64));
        int size = SettingsUi.dp(context, CategoryTiles.HERO_TILE_DP);
        int gap = SettingsUi.dp(context, 12);
        View frame = view.findViewById(android.R.id.icon_frame);
        if (frame != null) {
            frame.setVisibility(View.VISIBLE);
            frame.setPaddingRelative(0, 0, gap, 0);
            ViewGroup.LayoutParams room = frame.getLayoutParams();
            if (room != null) {
                room.width = size + gap;
                room.height = size;
                frame.setLayoutParams(room);
            }
        }
        ImageView icon = view.findViewById(android.R.id.icon);
        if (icon != null) {
            ViewGroup.LayoutParams params = icon.getLayoutParams();
            if (params != null) {
                params.width = size;
                params.height = size;
                icon.setLayoutParams(params);
            }
            int inset = SettingsUi.dp(context, CategoryTiles.HERO_INSET_DP);
            icon.setPadding(inset, inset, inset, inset);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImageTintList(android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE));
            icon.setBackground(CategoryTiles.tile(context,
                    tileColor != 0 ? tileColor : colors.heading, CategoryTiles.HERO_RADIUS_DP));
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        TextView title = view.findViewById(android.R.id.title);
        if (title != null) {
            title.setTextColor(colors.title);
            title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 22);
            title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            title.setSingleLine(true);
            title.setMaxLines(1);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if (title.getParent() instanceof View) {
                View labels = (View) title.getParent();
                ViewGroup.LayoutParams room = labels.getLayoutParams();
                if (room instanceof LinearLayout.LayoutParams) {
                    LinearLayout.LayoutParams fit = (LinearLayout.LayoutParams) room;
                    fit.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                    fit.weight = 0;
                    fit.setMarginEnd(0);
                    labels.setLayoutParams(fit);
                }
            }
        }
        TextView summary = view.findViewById(android.R.id.summary);
        if (summary != null) summary.setVisibility(View.GONE);
        View widget = view.findViewById(android.R.id.widget_frame);
        if (widget != null) widget.setVisibility(View.GONE);
        view.setAccessibilityDelegate(null);
        view.setContentDescription(null);
        if (Build.VERSION.SDK_INT >= 28) view.setAccessibilityHeading(true);
        if (Build.VERSION.SDK_INT >= 30) view.setStateDescription(null);
    }

    /** A view a page's head was drawn into, given back the shape of an ordinary row. */
    private void unbindHero(View view) {
        if (view instanceof LinearLayout) ((LinearLayout) view).setGravity(Gravity.CENTER_VERTICAL);
        TextView title = view.findViewById(android.R.id.title);
        if (title == null || !(title.getParent() instanceof View)) return;
        View labels = (View) title.getParent();
        ViewGroup.LayoutParams room = labels.getLayoutParams();
        if (room instanceof LinearLayout.LayoutParams && ((LinearLayout.LayoutParams) room).weight == 0) {
            LinearLayout.LayoutParams fill = (LinearLayout.LayoutParams) room;
            fill.width = 0;
            fill.weight = 1;
            fill.setMarginEnd(SettingsUi.dp(getContext(), 10));
            labels.setLayoutParams(fill);
        }
    }

    private void bindExpansionAccessibility(View view) {
        // A row that opens its page is a link to it; one that folds open says whether it's open.
        boolean folds = expandable && !opensPage;
        // A page shown open in the list view can't be tapped, and heads the rows under it.
        if (Build.VERSION.SDK_INT >= 28) view.setAccessibilityHeading(folds || !isSelectable());
        if (Build.VERSION.SDK_INT >= 30) {
            view.setStateDescription(folds ? expansionState() : null);
        }
        // The same native view type also draws ordinary links after recycling.
        view.setContentDescription(null);
        if (!folds) {
            view.setAccessibilityDelegate(null);
            return;
        }
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                if (host.getParent() instanceof ListView) {
                    ListView list = (ListView) host.getParent();
                    int position = list.getPositionForView(host);
                    if (position >= 0 && position < list.getCount()
                            && list.getItemAtPosition(position) == SettingsMenuPreference.this) {
                        list.onInitializeAccessibilityNodeInfoForItem(host, position, info);
                    }
                }
                info.setClassName(Button.class.getName());
                info.setEnabled(isEnabled());
                info.setClickable(isEnabled() && isSelectable());
                info.setLongClickable(false);
                info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK);
                if (Build.VERSION.SDK_INT >= 28) {
                    info.setHeading(true);
                } else {
                    AccessibilityNodeInfo.CollectionItemInfo item = info.getCollectionItemInfo();
                    info.setCollectionItemInfo(AccessibilityNodeInfo.CollectionItemInfo.obtain(
                            item == null ? 0 : item.getRowIndex(), item == null ? 1 : item.getRowSpan(),
                            item == null ? 0 : item.getColumnIndex(), item == null ? 1 : item.getColumnSpan(),
                            true, item != null && item.isSelected()));
                }
                if (Build.VERSION.SDK_INT >= 30) {
                    info.setStateDescription(expansionState());
                } else {
                    CharSequence summary = getSummary();
                    String description = getTitle() + ". "
                            + (summary == null || summary.length() == 0 ? "" : summary + ". ")
                            + expansionState();
                    info.setContentDescription(description);
                }
                info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND);
                info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE);
                info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
                if (isEnabled() && isSelectable()) {
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
                    info.addAction(expanded ? AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE
                            : AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND);
                }
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle arguments) {
                if (action == AccessibilityNodeInfo.ACTION_LONG_CLICK) return false;
                if (action == AccessibilityNodeInfo.ACTION_EXPAND
                        || action == AccessibilityNodeInfo.ACTION_COLLAPSE
                        || action == AccessibilityNodeInfo.ACTION_CLICK) {
                    if (!expandable || !isEnabled() || !isSelectable()
                            || (action == AccessibilityNodeInfo.ACTION_EXPAND && expanded)
                            || (action == AccessibilityNodeInfo.ACTION_COLLAPSE && !expanded)) return false;
                    OnPreferenceClickListener listener = getOnPreferenceClickListener();
                    return listener != null && listener.onPreferenceClick(SettingsMenuPreference.this);
                }
                return super.performAccessibilityAction(host, action, arguments);
            }
        });
    }

    private String expansionState() {
        return L10n.t(getContext(), expanded ? "Expanded" : "Collapsed");
    }

    /**
     * Wrapping, which a long translation needs. The sizes are deliberately not set here: the
     * list adapter settles those after this runs, so a number written here would be read as
     * the one on screen and never be it.
     */
    private void styleText(View view) {
        TextView title = view.findViewById(android.R.id.title);
        if (title != null) {
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setSingleLine(false);
            title.setEllipsize(null);
        }

        TextView summary = view.findViewById(android.R.id.summary);
        if (summary != null) {
            summary.setSingleLine(false);
            summary.setEllipsize(null);
        }
    }

    /** The page's icon at the row icon size, in the heading colour and dimmed with its row. */
    private void styleIcon(View view) {
        ImageView icon = view.findViewById(android.R.id.icon);
        if (icon == null) {
            return;
        }
        ScreenColors.current().paintIcon(icon, SettingsUi.dp(getContext(), 24));
    }

    public static final class ChevronDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int enabledColor;
        private final int disabledColor;
        private final int verticalDirection;

        public ChevronDrawable(Context context) {
            this(context, 0);
        }

        private ChevronDrawable(Context context, int verticalDirection) {
            this.verticalDirection = verticalDirection;
            setLayoutDirection(context.getResources().getConfiguration().getLayoutDirection());
            enabledColor = SettingsUi.textSecondary();
            disabledColor = SettingsUi.textDisabled();
            paint.setColor(enabledColor);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(SettingsUi.strokePx(context, 1.8f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public boolean isAutoMirrored() {
            return verticalDirection == 0;
        }

        @Override
        public boolean isStateful() {
            return true;
        }

        @Override
        protected boolean onStateChange(int[] state) {
            boolean enabled = false;
            for (int s : state) {
                if (s == android.R.attr.state_enabled) { enabled = true; break; }
            }
            int color = enabled ? enabledColor : disabledColor;
            if (paint.getColor() != color) {
                paint.setColor(color);
                invalidateSelf();
                return true;
            }
            return false;
        }

        @Override
        public void draw(Canvas canvas) {
            float centerX = getBounds().exactCenterX();
            float centerY = getBounds().exactCenterY();
            float size = Math.min(getBounds().width(), getBounds().height()) * 0.22f;
            if (verticalDirection != 0) {
                float offset = size * verticalDirection;
                canvas.drawLine(centerX - size, centerY - offset, centerX, centerY + offset, paint);
                canvas.drawLine(centerX, centerY + offset, centerX + size, centerY - offset, paint);
                return;
            }
            float offset = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -size : size;
            canvas.drawLine(centerX - offset, centerY - size, centerX + offset, centerY, paint);
            canvas.drawLine(centerX + offset, centerY, centerX - offset, centerY + size, paint);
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

    private static final class MenuIconDrawable extends Drawable {
        private final Icon icon;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final boolean compact;

        /** Tiles take their corner from the radius scale, by size, rather than a fifth of their width. */
        private final float density;
        /** The mark's own colour, for when nothing tints it. */
        private final int lineColor;
        /**
         * The row's tint for the mark. ImageView tints through the drawable, and a drawable of its
         * own that ignores it kept the accent mark on the heading-coloured rows.
         */
        private ColorStateList tint;

        MenuIconDrawable(Context context, Icon icon) {
            this(context, icon, false);
        }

        MenuIconDrawable(Context context, Icon icon, boolean compact) {
            this.icon = icon;
            this.compact = compact;
            density = context.getResources().getDisplayMetrics().density;
            fill.setColor(SettingsUi.liftedSurface());
            border.setColor(SettingsUi.border());
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(SettingsUi.strokePx(context, 1f));
            lineColor = icon == Icon.SEARCH ? SettingsUi.textSecondary() : SettingsUi.accent();
            line.setColor(lineColor);
            line.setStyle(Paint.Style.STROKE);
            if (compact && (icon == Icon.FILTER || icon == Icon.PLAYBACK || icon == Icon.TABS
                    || icon == Icon.COMMENTS || icon == Icon.PRIVACY || icon == Icon.GRID)) {
                line.setStyle(Paint.Style.FILL_AND_STROKE);
            }
            line.setStrokeWidth(SettingsUi.strokePx(context, 1.8f));
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(Canvas canvas) {
            RectF bounds = new RectF(getBounds());
            // A fifth of the width made 10.4dp on a row's 52dp tile and 6.4dp on a quick route's
            // 32dp one, neither on the scale. Row tiles take the card radius, small ones the
            // control radius.
            float radius = (bounds.width() >= 40 * density
                    ? SettingsUi.RADIUS_CARD : SettingsUi.RADIUS_CONTROL) * density;
            if (compact) {
                // Existing glyphs occupy the middle of a tile. Expand their drawing coordinate
                // space to retain a readable 20dp mark inside the compact 24dp image.
                bounds.inset(-bounds.width() * 0.425f, -bounds.height() * 0.425f);
            } else {
                canvas.drawRoundRect(bounds, radius, radius, fill);
                canvas.drawRoundRect(bounds, radius, radius, border);
            }

            float left = bounds.left + bounds.width() * 0.27f;
            float right = bounds.right - bounds.width() * 0.27f;
            float top = bounds.top + bounds.height() * 0.27f;
            float bottom = bounds.bottom - bounds.height() * 0.27f;
            float cx = bounds.centerX();
            float cy = bounds.centerY();

            switch (icon) {
                case FILTER:
                    path.reset();
                    path.moveTo(left, top);
                    path.lineTo(right, top);
                    path.lineTo(cx + bounds.width() * 0.06f, cy);
                    path.lineTo(cx + bounds.width() * 0.06f, bottom);
                    path.lineTo(cx - bounds.width() * 0.06f, bottom + bounds.height() * 0.05f);
                    path.lineTo(cx - bounds.width() * 0.06f, cy);
                    path.close();
                    canvas.drawPath(path, line);
                    break;
                case SEARCH:
                    canvas.drawCircle(cx - bounds.width() * 0.05f, cy - bounds.height() * 0.05f,
                            bounds.width() * 0.18f, line);
                    canvas.drawLine(cx + bounds.width() * 0.08f, cy + bounds.height() * 0.08f,
                            right, bottom, line);
                    break;
                case GRID:
                    // Nine small tiles, so it isn't Feed navigation's four.
                    float cell = (right - left) / 3f;
                    float inset = bounds.width() * 0.025f;
                    for (int column = 0; column < 3; column++) {
                        for (int tileRow = 0; tileRow < 3; tileRow++) {
                            float x = left + column * cell;
                            float y = top + tileRow * cell;
                            canvas.drawRoundRect(new RectF(x + inset, y + inset, x + cell - inset,
                                    y + cell - inset), 1, 1, line);
                        }
                    }
                    break;
                case TABS:
                    float gap = bounds.width() * 0.05f;
                    canvas.drawRoundRect(new RectF(left, top, cx - gap, cy - gap), 1, 1, line);
                    canvas.drawRoundRect(new RectF(cx + gap, top, right, cy - gap), 1, 1, line);
                    canvas.drawRoundRect(new RectF(left, cy + gap, cx - gap, bottom), 1, 1, line);
                    canvas.drawRoundRect(new RectF(cx + gap, cy + gap, right, bottom), 1, 1, line);
                    break;
                case PLAYBACK:
                    path.reset();
                    path.moveTo(left + bounds.width() * 0.06f, top);
                    path.lineTo(right, cy);
                    path.lineTo(left + bounds.width() * 0.06f, bottom);
                    path.close();
                    canvas.drawPath(path, line);
                    break;
                case INBOX:
                    path.reset();
                    path.moveTo(left, cy);
                    path.lineTo(left + bounds.width() * 0.07f, top);
                    path.lineTo(right - bounds.width() * 0.07f, top);
                    path.lineTo(right, cy);
                    path.lineTo(right, bottom);
                    path.lineTo(left, bottom);
                    path.close();
                    canvas.drawPath(path, line);
                    path.reset();
                    path.moveTo(left, cy);
                    path.lineTo(cx - bounds.width() * 0.09f, cy);
                    path.lineTo(cx - bounds.width() * 0.05f, cy + bounds.width() * 0.09f);
                    path.lineTo(cx + bounds.width() * 0.05f, cy + bounds.width() * 0.09f);
                    path.lineTo(cx + bounds.width() * 0.09f, cy);
                    path.lineTo(right, cy);
                    canvas.drawPath(path, line);
                    break;
                case SHARE:
                    if (compact) {
                        float w = right - left;
                        path.reset();
                        path.moveTo(left, bottom);
                        path.quadTo(left, top + w * 0.25f, cx, top + w * 0.25f);
                        path.lineTo(cx, top);
                        path.lineTo(right, cy - w * 0.06f);
                        path.lineTo(cx, bottom - w * 0.12f);
                        path.lineTo(cx, cy + w * 0.14f);
                        path.quadTo(left + w * 0.2f, cy + w * 0.14f, left, bottom);
                        path.close();
                        line.setStyle(Paint.Style.FILL_AND_STROKE);
                        canvas.drawPath(path, line);
                        break;
                    }
                    path.reset();
                    path.moveTo(cx, top + bounds.width() * 0.08f);
                    path.lineTo(left, top + bounds.width() * 0.08f);
                    path.lineTo(left, bottom);
                    path.lineTo(right - bounds.width() * 0.08f, bottom);
                    path.lineTo(right - bounds.width() * 0.08f, cy);
                    canvas.drawPath(path, line);
                    canvas.drawLine(cx, cy, right, top, line);
                    canvas.drawLine(cx + bounds.width() * 0.04f, top, right, top, line);
                    canvas.drawLine(right, top, right, cy - bounds.width() * 0.04f, line);
                    break;
                case COMMENTS:
                    path.reset();
                    path.moveTo(left, top);
                    path.lineTo(right, top);
                    path.lineTo(right, bottom - bounds.height() * 0.08f);
                    path.lineTo(cx, bottom - bounds.height() * 0.08f);
                    path.lineTo(left + bounds.width() * 0.06f, bottom);
                    path.lineTo(left + bounds.width() * 0.08f, bottom - bounds.height() * 0.08f);
                    path.lineTo(left, bottom - bounds.height() * 0.08f);
                    path.close();
                    canvas.drawPath(path, line);
                    break;
                case DOWNLOADS:
                    canvas.drawLine(cx, top, cx, cy + bounds.height() * 0.05f, line);
                    canvas.drawLine(cx, cy + bounds.height() * 0.05f, cx - bounds.width() * 0.1f, cy - bounds.height() * 0.05f, line);
                    canvas.drawLine(cx, cy + bounds.height() * 0.05f, cx + bounds.width() * 0.1f, cy - bounds.height() * 0.05f, line);
                    canvas.drawLine(left, bottom, right, bottom, line);
                    break;
                case REGION:
                    canvas.drawCircle(cx, cy, bounds.width() * 0.23f, line);
                    canvas.drawLine(left, cy, right, cy, line);
                    canvas.drawOval(new RectF(cx - bounds.width() * 0.1f, top, cx + bounds.width() * 0.1f, bottom), line);
                    break;
                case PRIVACY:
                    // A shield with a tick in it.
                    path.reset();
                    path.moveTo(cx, top);
                    path.lineTo(right, top + bounds.height() * 0.08f);
                    path.lineTo(right, cy);
                    path.quadTo(right, bottom - bounds.height() * 0.05f, cx, bottom);
                    path.quadTo(left, bottom - bounds.height() * 0.05f, left, cy);
                    path.lineTo(left, top + bounds.height() * 0.08f);
                    path.close();
                    canvas.drawPath(path, line);
                    canvas.drawLine(cx - bounds.width() * 0.1f, cy, cx - bounds.width() * 0.02f,
                            cy + bounds.height() * 0.08f, line);
                    canvas.drawLine(cx - bounds.width() * 0.02f, cy + bounds.height() * 0.08f,
                            cx + bounds.width() * 0.11f, cy - bounds.height() * 0.09f, line);
                    break;
                case LAYOUT:
                    // A screen with the right column's buttons down its edge and a caption
                    // line at the foot: the feed as it is drawn.
                    canvas.drawRoundRect(new RectF(left, top, right, bottom),
                            bounds.width() * 0.06f, bounds.width() * 0.06f, line);
                    // Inside the frame with room to spare: on the tile's edge the three dots
                    // merged with the border and read as a bite out of the screen.
                    float railX = right - bounds.width() * 0.17f;
                    float railDot = bounds.width() * 0.025f;
                    canvas.drawCircle(railX, cy - bounds.height() * 0.13f, railDot, line);
                    canvas.drawCircle(railX, cy, railDot, line);
                    canvas.drawCircle(railX, cy + bounds.height() * 0.13f, railDot, line);
                    canvas.drawLine(left + bounds.width() * 0.1f, bottom - bounds.height() * 0.1f,
                            cx - bounds.width() * 0.02f, bottom - bounds.height() * 0.1f, line);
                    break;
                case SCREEN_TIME:
                    // A clock face.
                    canvas.drawCircle(cx, cy, bounds.width() * 0.23f, line);
                    canvas.drawLine(cx, cy, cx, cy - bounds.height() * 0.14f, line);
                    canvas.drawLine(cx, cy, cx + bounds.width() * 0.1f, cy + bounds.height() * 0.06f, line);
                    break;
                case BACKUP:
                    // An open box with an arrow rising out of it. Downloads is the arrow going
                    // the other way onto a line, so the two read as a pair.
                    path.reset();
                    path.moveTo(left, cy);
                    path.lineTo(left, bottom);
                    path.lineTo(right, bottom);
                    path.lineTo(right, cy);
                    canvas.drawPath(path, line);
                    canvas.drawLine(cx, top, cx, cy + bounds.height() * 0.1f, line);
                    canvas.drawLine(cx, top, cx - bounds.width() * 0.1f, top + bounds.height() * 0.1f, line);
                    canvas.drawLine(cx, top, cx + bounds.width() * 0.1f, top + bounds.height() * 0.1f, line);
                    break;
                case BEHAVIOR:
                    canvas.drawLine(left, top + bounds.height() * 0.05f, right, top + bounds.height() * 0.05f, line);
                    canvas.drawLine(left, cy, right, cy, line);
                    canvas.drawLine(left, bottom - bounds.height() * 0.05f, right, bottom - bounds.height() * 0.05f, line);
                    canvas.drawCircle(cx + bounds.width() * 0.09f, top + bounds.height() * 0.05f, bounds.width() * 0.045f, line);
                    canvas.drawCircle(cx - bounds.width() * 0.08f, cy, bounds.width() * 0.045f, line);
                    canvas.drawCircle(cx + bounds.width() * 0.02f, bottom - bounds.height() * 0.05f, bounds.width() * 0.045f, line);
                    break;
                case ABOUT:
                    canvas.drawCircle(cx, cy, bounds.width() * 0.23f, line);
                    canvas.drawLine(cx, cy - bounds.height() * 0.02f,
                            cx, cy + bounds.height() * 0.12f, line);
                    canvas.drawPoint(cx, cy - bounds.height() * 0.11f, line);
                    break;
                case LAB:
                    path.reset();
                    path.moveTo(cx - bounds.width() * 0.08f, top);
                    path.lineTo(cx - bounds.width() * 0.08f, cy - bounds.height() * 0.04f);
                    path.lineTo(left, bottom);
                    path.lineTo(right, bottom);
                    path.lineTo(cx + bounds.width() * 0.08f, cy - bounds.height() * 0.04f);
                    path.lineTo(cx + bounds.width() * 0.08f, top);
                    canvas.drawPath(path, line);
                    canvas.drawLine(left + bounds.width() * 0.08f, cy + bounds.height() * 0.09f,
                            right - bounds.width() * 0.08f, cy + bounds.height() * 0.09f, line);
                    break;
                case NEWS:
                    // A four-point sparkle: each arm bows in toward the centre.
                    path.reset();
                    path.moveTo(cx, top);
                    path.quadTo(cx, cy, right, cy);
                    path.quadTo(cx, cy, cx, bottom);
                    path.quadTo(cx, cy, left, cy);
                    path.quadTo(cx, cy, cx, top);
                    path.close();
                    canvas.drawPath(path, line);
                    break;
                case DIAGNOSTICS:
                    canvas.drawCircle(cx, cy, bounds.width() * 0.16f, line);
                    canvas.drawLine(cx, top, cx, cy - bounds.height() * 0.16f, line);
                    canvas.drawLine(cx, cy + bounds.height() * 0.16f, cx, bottom, line);
                    canvas.drawLine(left, cy, cx - bounds.width() * 0.16f, cy, line);
                    canvas.drawLine(cx + bounds.width() * 0.16f, cy, right, cy, line);
                    break;
                case REPORT:
                    // A flag on a pole: something to raise.
                    float pole = left + bounds.width() * 0.04f;
                    canvas.drawLine(pole, top, pole, bottom, line);
                    path.reset();
                    path.moveTo(pole, top);
                    path.lineTo(right, top);
                    path.lineTo(right - bounds.width() * 0.1f, top + bounds.height() * 0.12f);
                    path.lineTo(right, cy);
                    path.lineTo(pole, cy);
                    canvas.drawPath(path, line);
                    break;
                case SUPPORT:
                    // A cup with its handle, for the coffee.
                    float rim = top + bounds.height() * 0.08f;
                    float cupRight = right - bounds.width() * 0.12f;
                    path.reset();
                    path.moveTo(left, rim);
                    path.lineTo(cupRight, rim);
                    path.lineTo(cupRight, cy + bounds.height() * 0.06f);
                    path.quadTo(cupRight, bottom, cx - bounds.width() * 0.06f, bottom);
                    path.quadTo(left, bottom, left, cy + bounds.height() * 0.06f);
                    path.close();
                    canvas.drawPath(path, line);
                    canvas.drawArc(new RectF(cupRight - bounds.width() * 0.06f, rim + bounds.height() * 0.06f,
                            right + bounds.width() * 0.04f, cy + bounds.height() * 0.08f), -90, 180, false, line);
                    break;
                case PALETTE:
                    // A round board with three dots of paint on it.
                    canvas.drawCircle(cx, cy, bounds.width() * 0.23f, line);
                    float daub = bounds.width() * 0.03f;
                    canvas.drawCircle(cx - bounds.width() * 0.09f, cy - bounds.height() * 0.07f, daub, line);
                    canvas.drawCircle(cx + bounds.width() * 0.06f, cy - bounds.height() * 0.1f, daub, line);
                    canvas.drawCircle(cx + bounds.width() * 0.1f, cy + bounds.height() * 0.05f, daub, line);
                    break;
                case LIST:
                    // Three rows, each a dot and a line.
                    float bullet = bounds.width() * 0.025f;
                    float text = left + bounds.width() * 0.13f;
                    for (float rowY : new float[]{top + bounds.height() * 0.04f, cy, bottom - bounds.height() * 0.04f}) {
                        canvas.drawCircle(left + bullet, rowY, bullet, line);
                        canvas.drawLine(text, rowY, right, rowY, line);
                    }
                    break;
                case BLOCKED:
                    float ring = bounds.width() * 0.23f;
                    canvas.drawCircle(cx, cy, ring, line);
                    float slash = ring * 0.7071f;
                    canvas.drawLine(cx - slash, cy - slash, cx + slash, cy + slash, line);
                    break;
            }
        }

        @Override
        public void setTintList(ColorStateList tint) {
            this.tint = tint;
            tintFor(getState());
        }

        @Override
        public boolean isStateful() {
            return tint != null && tint.isStateful();
        }

        @Override
        protected boolean onStateChange(int[] state) {
            return tintFor(state);
        }

        /** Colours the mark for [state] from the tint; false when that changed nothing. */
        private boolean tintFor(int[] state) {
            int color = tint == null ? lineColor : tint.getColorForState(state, tint.getDefaultColor());
            if (line.getColor() == color) return false;
            line.setColor(color);
            invalidateSelf();
            return true;
        }

        @Override
        public void setAlpha(int alpha) {
            fill.setAlpha(alpha);
            border.setAlpha(alpha);
            line.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            fill.setColorFilter(colorFilter);
            border.setColorFilter(colorFilter);
            line.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public int getIntrinsicWidth() {
            return Math.round((compact ? 24 : 40) * density);
        }

        @Override
        public int getIntrinsicHeight() {
            return Math.round((compact ? 24 : 40) * density);
        }
    }

    @Override
    public void setTitle(CharSequence title) {
        super.setTitle(L10n.t(getContext(), title));
    }

    @Override
    public void setSummary(CharSequence summary) {
        super.setSummary(L10n.t(getContext(), summary));
    }
}
