/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.settings.preference;

import android.database.DataSetObserver;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceGroup;
import android.preference.SwitchPreference;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListAdapter;
import android.widget.TextView;
import android.widget.WrapperListAdapter;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.tiktok.settings.Settings;

/** Adds presentation to the platform adapter without changing preference binding or persistence. */
@SuppressWarnings("deprecation")
final class SettingsListAdapter extends BaseAdapter implements WrapperListAdapter {
    private static final int SEARCH_INPUT_OWNER = 0x7f7f4006;
    /**
     * Room for kinds of row the platform never saw. It learns its kinds once, from the rows the
     * list shows when it's first bound, and draws every row of a kind it didn't see from scratch.
     * The main page shows only cards then, so no switch, picker or text row on a page or in a
     * search would ever be reused.
     */
    static final int LATE_VIEW_TYPES = 24;
    private final ListAdapter delegate;
    private final int searchInputViewType;
    /** The first of the late kinds, each a row class with its layouts. */
    private final int lateViewTypes;
    private final Map<String, Integer> lateKinds = new java.util.HashMap<>();
    /** The search's results, drawn as one section's card the way an open section draws its rows. */
    private final List<?> searchRows;
    /**
     * The rows inside an open section or the search's results, by identity, each with the menu it
     * sits under (the search's own marker for a result): they wear the section's card.
     */
    private final Map<Object, Object> sectionRows = new IdentityHashMap<>();
    private static final Object SEARCH_OWNER = new Object();
    private boolean sectionRowsStale = true;
    /** Which of the platform's rows the page shows now: an open category hides the main page's. */
    interface Shown {
        boolean shows(Object item);
    }

    /** Where a card ends early: a row that starts a card of its own though the row above is a card row too. */
    interface CardBreaks {
        boolean startsCard(Object item);
    }

    private Shown shown;
    private CardBreaks breaks;
    /** The platform position of each row shown, or null while every row is. */
    private int[] positions;
    private final DataSetObserver observer = new DataSetObserver() {
        @Override public void onChanged() { sectionRowsStale = true; positions = remap(); notifyDataSetChanged(); }
        @Override public void onInvalidated() { sectionRowsStale = true; positions = remap(); notifyDataSetInvalidated(); }
    };

    SettingsListAdapter(ListAdapter delegate) {
        this(delegate, Collections.emptyList());
    }

    SettingsListAdapter(ListAdapter delegate, List<?> searchRows) {
        this.delegate = delegate;
        this.searchRows = searchRows;
        searchInputViewType = delegate.getViewTypeCount();
        lateViewTypes = searchInputViewType + 1;
        delegate.registerDataSetObserver(observer);
    }

    void dispose() { delegate.unregisterDataSetObserver(observer); }

    /** Shows only the rows [rule] keeps, or every row again for null. */
    void setShown(Shown rule) {
        shown = rule;
        positions = remap();
        notifyDataSetChanged();
    }

    void setCardBreaks(CardBreaks rule) {
        breaks = rule;
    }

    private int[] remap() {
        if (shown == null) return null;
        int count = delegate.getCount();
        int[] kept = new int[count];
        int size = 0;
        for (int position = 0; position < count; position++) {
            if (shown.shows(delegate.getItem(position))) kept[size++] = position;
        }
        return java.util.Arrays.copyOf(kept, size);
    }

    /** The platform's position for the row at [position] here, which its click handler reads. */
    int rootPosition(int position) {
        int[] map = positions;
        return map == null || position < 0 || position >= map.length ? position : map[position];
    }

    @Override public ListAdapter getWrappedAdapter() { return delegate; }
    @Override public int getCount() { int[] map = positions; return map == null ? delegate.getCount() : map.length; }
    @Override public Object getItem(int position) { return delegate.getItem(rootPosition(position)); }
    @Override public long getItemId(int position) { return delegate.getItemId(rootPosition(position)); }
    @Override public boolean hasStableIds() { return delegate.hasStableIds(); }
    @Override public int getItemViewType(int position) {
        Object item = getItem(position);
        if (item instanceof SettingsSearchInputPreference) return searchInputViewType;
        int type = delegate.getItemViewType(rootPosition(position));
        return type == IGNORE_ITEM_VIEW_TYPE ? lateKind(item) : type;
    }
    @Override public int getViewTypeCount() { return lateViewTypes + LATE_VIEW_TYPES; }

    /**
     * A kind of our own for a row the platform won't reuse because it never saw its kind: the
     * row's class with its two layouts, the way the platform tells kinds apart. A row that asked
     * not to be reused, and any past the room kept for them, are drawn from scratch as before.
     */
    private int lateKind(Object item) {
        if (!(item instanceof Preference) || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O)
            return IGNORE_ITEM_VIEW_TYPE;
        Preference row = (Preference) item;
        if (!row.isRecycleEnabled()) return IGNORE_ITEM_VIEW_TYPE;
        String kind = row.getClass().getName() + '/' + row.getLayoutResource() + '/' + row.getWidgetLayoutResource();
        Integer type = lateKinds.get(kind);
        if (type == null) {
            if (lateKinds.size() >= LATE_VIEW_TYPES) return IGNORE_ITEM_VIEW_TYPE;
            type = lateViewTypes + lateKinds.size();
            lateKinds.put(kind, type);
        }
        return type;
    }
    @Override public boolean areAllItemsEnabled() { return delegate.areAllItemsEnabled(); }
    @Override public boolean isEnabled(int position) { return delegate.isEnabled(rootPosition(position)); }

    private boolean isBoundary(int position) {
        if (position < 0 || position >= getCount()) return true;
        Object item = getItem(position);
        return isErrorMessage(item)
                || item instanceof SettingsHeaderPreference || item instanceof PreferenceCategory
                || item instanceof SectionHeadingPreference
                || item instanceof SettingsStatusPreference
                || item instanceof SettingsSearchInputPreference
                || item instanceof SettingsSearchEntryPreference
                || item instanceof SettingsHeader
                || item instanceof RiskNoticePreference
                || item instanceof SettingsMenuPreference && ((SettingsMenuPreference) item).isHero()
                // The restart bar is a button on the 18 dp line, not a row of the page.
                || item instanceof RestartPendingPreference;
    }

    /**
     * Whether [item] sits inside an open section or among the search's results. The main page's
     * own rows run full bleed; these sit in their section's card.
     */
    private boolean isSectionRow(Object item) {
        return owner(item) != null;
    }

    /** The menu [item] sits under, or null: what an open page's rule keeps its rows by. */
    SettingsMenuPreference menuOf(Object item) {
        Object owner = owner(item);
        return owner instanceof SettingsMenuPreference ? (SettingsMenuPreference) owner : null;
    }

    /** The menu [item] sits under, the search's marker for a result, or null for a main page row. */
    private Object owner(Object item) {
        if (sectionRowsStale) {
            sectionRows.clear();
            for (int position = 0; position < delegate.getCount(); position++) {
                Object each = delegate.getItem(position);
                if (each instanceof SettingsMenuPreference && !sectionRows.containsKey(each))
                    addDescendants((PreferenceGroup) each, each);
            }
            for (Object row : searchRows) sectionRows.put(row, SEARCH_OWNER);
            sectionRowsStale = false;
        }
        return sectionRows.get(item);
    }

    private void addDescendants(PreferenceGroup group, Object owner) {
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference child = group.getPreference(i);
            sectionRows.put(child, owner);
            if (child instanceof PreferenceGroup) addDescendants((PreferenceGroup) child, owner);
        }
    }

    /**
     * Whether the row at [position] shares a card with the row above it: neither is a heading or
     * a boundary, both sit under the same menu (or both on the main page), or the row above is
     * the menu that folds open into this one, and nothing starts a new card here.
     */
    private boolean joinsAbove(int position) {
        if (isBoundary(position) || isBoundary(position - 1)) return false;
        Object item = getItem(position);
        Object above = getItem(position - 1);
        if (breaks != null && breaks.startsCard(item)) return false;
        Object mine = owner(item);
        return mine == owner(above) || mine == above;
    }

    /** The colour the row's icon wears: its page's, or 0 for the heading colour. */
    private int tint(Object item) {
        Object menu = owner(item);
        return menu instanceof SettingsMenuPreference ? ((SettingsMenuPreference) menu).pageColor() : 0;
    }

    /** The recovery page's message, which is drawn as the page's title rather than as a row. */
    private static boolean isErrorMessage(Object item) {
        return item instanceof Preference && AbstractPreferenceFragment.INITIALIZATION_ERROR_KEY
                .equals(((Preference) item).getKey());
    }

    private static void alignToStart(View line) {
        if (line instanceof TextView) line.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
    }

    /** The width a row of this list gets: the list's own once it has one, the screen's before. */
    private static int rowWidth(ViewGroup list) {
        int width = list.getWidth() > 0 ? list.getWidth() : list.getMeasuredWidth();
        if (width <= 0) width = list.getResources().getDisplayMetrics().widthPixels;
        return width - list.getPaddingLeft() - list.getPaddingRight();
    }

    private static boolean compactFilter(Preference preference) {
        String key = preference.getKey();
        return Settings.REMOVE_ADS.key.equals(key) || Settings.HIDE_PAID_PARTNERSHIP.key.equals(key)
                || Settings.HIDE_PROMOTIONAL_MUSIC.key.equals(key) || Settings.HIDE_SHOP.key.equals(key)
                || Settings.HIDE_LIVE.key.equals(key) || Settings.HIDE_AI_GENERATED.key.equals(key);
    }

    // Right-align short values when the title and value can both fit without truncation.
    private static void bindValue(View row, Preference preference, String current, int width, ScreenColors colors) {
        TextView summary = row.findViewById(android.R.id.summary);
        TextView title = row.findViewById(android.R.id.title);
        View widget = row.findViewById(android.R.id.widget_frame);
        if (summary == null || title == null || !(widget instanceof android.widget.LinearLayout)) return;
        android.widget.LinearLayout frame = (android.widget.LinearLayout) widget;
        frame.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        frame.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.END);
        TextView value = frame.findViewWithTag("metra_current_value");
        if (value == null) {
            value = new TextView(row.getContext());
            value.setTag("metra_current_value");
            SettingsFont.BODY.apply(value, 16);
            value.setPaddingRelative(0, 0, SettingsUi.dp(row.getContext(), 4), 0);
            frame.addView(value, 0, new android.widget.LinearLayout.LayoutParams(-2, -2));
        }
        value.setVisibility(View.GONE);
        if (current == null || !preference.isEnabled()
                || AbstractPreferenceFragment.restartPending.contains(preference.getKey())) return;
        int available = width - row.getPaddingLeft() - row.getPaddingRight() - SettingsUi.dp(row.getContext(), 52);
        if (title.getPaint().measureText(title.getText().toString()) + value.getPaint().measureText(current) > available) {
            summary.setText(current);
            summary.setVisibility(View.VISIBLE);
            return;
        }
        value.setText(current);
        value.setTextColor(colors.light ? 0xFF6D6D6D : colors.summary);
        value.setVisibility(View.VISIBLE);
        summary.setVisibility(View.GONE);
    }

    @Override public View getView(int position, View convertView, ViewGroup parent) {
        TikTokPreferenceFragment.clearRecycledHighlight(convertView, getItem(position));
        SearchTogglePreference.clearLocationAction(convertView);
        // The platform freezes its view types when attached. Inline search arrives later,
        // so reserve its type here and bind it directly to keep the focused field reusable.
        View row;
        if (getItem(position) instanceof SettingsSearchInputPreference) {
            Preference input = (Preference) getItem(position);
            if (convertView != null && convertView.getTag(SEARCH_INPUT_OWNER) != input) convertView = null;
            row = input.getView(convertView, parent);
            row.setTag(SEARCH_INPUT_OWNER, input);
        } else if (getItemViewType(position) >= lateViewTypes) {
            // The platform would throw the old view away; the row binds into it the way the
            // platform binds a kind it knows.
            row = ((Preference) getItem(position)).getView(convertView, parent);
        } else row = delegate.getView(rootPosition(position), convertView, parent);
        if (isErrorMessage(getItem(position))) {
            SettingsUi.styleErrorHeading(row);
            return row;
        }
        // A section's heading starts on the same side as its rows (see below).
        if (getItem(position) instanceof PreferenceCategory
                || getItem(position) instanceof SectionHeadingPreference)
            alignToStart(row.findViewById(android.R.id.title));
        if (isBoundary(position)) {
            // Headings and cards stay plain, and a row bound here before gives its colors back.
            View plain = row.findViewById(android.R.id.title);
            if (plain instanceof TextView) AnimatedText.takeOff((TextView) plain);
            return row;
        }
        Preference preference = (Preference) getItem(position);
        if (parent instanceof android.widget.ListView && parent.isLongClickable()
                && (preference.getClass() == Preference.class || preference instanceof TogglePreference
                    || (preference instanceof SettingsMenuPreference
                        && !((SettingsMenuPreference) preference).isExpandable()))
                && preference.isSelectable())
            SearchTogglePreference.bindTapOnly(row, preference);
        // A card opens on its first row and closes on its last: a heading, a boundary, another
        // menu's rows or a row that starts a card of its own ends it.
        boolean section = isSectionRow(preference);
        boolean first = !joinsAbove(position);
        boolean last = position + 1 >= getCount() || !joinsAbove(position + 1);
        ScreenColors colors = ScreenColors.current();
        colors.paintRow(row, preference, !section, first, last, tint(preference));
        if (preference instanceof NumberInputPreference) {
            bindValue(row, preference, ((NumberInputPreference) preference).currentLabel(), rowWidth(parent), colors);
        } else if (preference instanceof InputTextPreference) {
            bindValue(row, preference, ((InputTextPreference) preference).compactValue(), rowWidth(parent), colors);
        } else if (preference instanceof RangeValuePreference) {
            bindValue(row, preference, ((RangeValuePreference) preference).currentLabel(), rowWidth(parent), colors);
        }
        NewSettingDots.paint(row, preference, SettingsUi.accent());
        // Keep dependency guidance, restart notices and risk warnings inline.
        RowMarks.paint(row, preference, colors, false);
        TextView label = row.findViewById(android.R.id.title);
        if (label != null && preference instanceof TogglePreference) label.setContentDescription(null);
        SettingsMenuPreference owner = menuOf(preference);
        if (owner != null && owner.isHero() && "section_feed_filter".equals(owner.getKey())
                && preference instanceof TogglePreference && preference.isEnabled()
                && !((TogglePreference) preference).summaryIsStatus()
                && !AbstractPreferenceFragment.restartPending.contains(preference.getKey())
                && !RowMarks.marked(preference) && compactFilter(preference)) {
            TextView summary = row.findViewById(android.R.id.summary);
            if (summary != null) {
                summary.setVisibility(View.GONE);
                if (label != null) label.setContentDescription(preference.getTitle() + ". " + preference.getSummary());
            }
        }
        if (preference instanceof SwitchPreference) SettingsUi.reflowSwitchRow(row, rowWidth(parent));
        // Both lines start on the icon's side. Hush has no right-to-left translation, so an
        // Arabic or Hebrew phone shows English in a mirrored row, and English left to its own
        // direction starts on the left: a switch row's summary began across the row from its
        // title, which sits at the right.
        alignToStart(row.findViewById(android.R.id.title));
        alignToStart(row.findViewById(android.R.id.summary));
        // Animated text (#549): the row's title moves its colors while a look is picked, and a
        // recycled row gives them back once it's Off. A row that's turned off keeps its gray.
        View title = row.findViewById(android.R.id.title);
        if (title instanceof TextView) {
            if (preference.isEnabled()) AnimatedText.wearChosen((TextView) title, "settings row");
            else AnimatedText.takeOff((TextView) title);
        }
        // The recovery page's two actions were styled while the rows were bound, and the row
        // styling above painted over it, so Retry and Back came out as two identical rows.
        String key = preference.getKey();
        if (AbstractPreferenceFragment.INITIALIZATION_RETRY_KEY.equals(key)
                || AbstractPreferenceFragment.INITIALIZATION_BACK_KEY.equals(key)) {
            SettingsUi.styleErrorAction(row,
                    AbstractPreferenceFragment.INITIALIZATION_RETRY_KEY.equals(key));
        }
        TextView summary = row.findViewById(android.R.id.summary);
        if (summary != null && (preference instanceof ListPreference
                || preference instanceof DownloadPathPreference)) {
            summary.setTextColor(preference.isEnabled() ? SettingsUi.accent() : SettingsUi.textDisabled());
        }
        return row;
    }
}
