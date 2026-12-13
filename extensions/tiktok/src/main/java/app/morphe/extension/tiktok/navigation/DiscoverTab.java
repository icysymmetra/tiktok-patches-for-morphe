/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.navigation;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * Puts Discover in the bottom bar, in the second spot where Friends sits (#98). Indonesia gets
 * that layout from TikTok; everywhere else needed a region change, which changes the feed too.
 *
 * <p>TikTok lays the bar out from a server gate it parses into its TabConfig class. It has three of
 * them, {@code tab_fcp_config_v2}, {@code tab_fcp_config} and {@code feed_tab_frame_config}, and
 * which one a screen reads depends on the install, so all three get the same edit.
 * TabConfig's {@code bottomTab} map holds five spots, "0" to "4", each a list
 * of candidate tabs, and TikTok shows the first candidate of a spot that passes its rules. In the
 * US spot "1" is [friends, discover], so Friends wins. With the switch on that spot holds Discover
 * alone. TikTok checks the layout before using it, and a map without all five spots sends it back
 * to its built-in layout, so the one spot is replaced and every other one stays as sent.
 *
 * <p>The layout only says what's on offer. TikTok's Friends tabs each ask a check of their own, and
 * to TikTok "Friends is on top" and "Friends is in the bottom bar" are one answer: with Friends on
 * top the bottom tab turns itself off and Discover gets the spot. That's the layout some countries
 * have. {@link #friendsOnTop}, {@link #friendsTopIndex} and {@link #friendsInBottomBar} answer those
 * checks, and {@link #useSavedTabs} makes TikTok ask them: on its fast start it reuses the last run's
 * tab list without asking any tab.
 *
 * <p>Community goes in the same spot (#558). TikTok has a bottom Community tab of its own, with its
 * own icon, that turns on when a spot of this layout lists "explore", and its top tab turns off
 * when the top row doesn't. TikTok only lets that tab sit in the second spot.
 */
public final class DiscoverTab {
    static final String GATE_KEY = "tab_fcp_config_v2";
    static final String OLDER_GATE_KEY = "tab_fcp_config";
    static final String FRAME_GATE_KEY = "feed_tab_frame_config";
    static final String SPOT = "1";
    static final String DISCOVER = "discover";
    /** The key both of TikTok's Community tabs look for in the layout. */
    static final String EXPLORE = "explore";
    static final String FRIENDS = "friends";
    static final String FOLLOWING = "following";
    private static final String BOTTOM_KEY_FIELD = "bottomTabKey";
    private static final String TOP_KEY_FIELD = "topTabKey";
    /** What the bottom tab filter calls the Discover tab once TikTok shows it. */
    public static final String FILTER_KEY = BottomNavigationTabOptions.normalizeRuntimeTag(DISCOVER);
    /** What the bottom tab filter calls the Community tab, whose tag is the top one's too. */
    public static final String COMMUNITY_FILTER_KEY = BottomNavigationTabOptions.normalizeRuntimeTag("homepage_explore");
    /** The {@code hookdetails} family that shows the Community edits landed. */
    static final String COMMUNITY_FAMILY = "community tab";

    private DiscoverTab() {
    }

    /**
     * The key the switches give the second spot, or null when TikTok keeps its own. Friends on top
     * hands that spot to Discover, and Community, asked for by name, wins over both.
     */
    static String secondSpot() {
        if (Settings.COMMUNITY_BOTTOM_TAB.get()) {
            return EXPLORE;
        }
        return Settings.DISCOVER_BOTTOM_TAB.get() || Settings.FRIENDS_TOP_TAB.get() ? DISCOVER : null;
    }

    static boolean discoverHasTheSpot() {
        return DISCOVER.equals(secondSpot());
    }

    static boolean communityHasTheSpot() {
        return EXPLORE.equals(secondSpot());
    }

    /** Every value the App AB class's typed object getter returns, with its key. */
    @SuppressWarnings("unused")
    public static Object apply(String key, Object value) {
        if (value == null
                || !(GATE_KEY.equals(key) || OLDER_GATE_KEY.equals(key) || FRAME_GATE_KEY.equals(key))) {
            return value;
        }
        String spot = secondSpot();
        try {
            if (spot != null && putInSecondSpot(value, spot) && EXPLORE.equals(spot)) {
                HookStatus.bound(COMMUNITY_FAMILY, "bottom bar");
            }
        } catch (Throwable problem) {
            Logger.printException(() -> "Bottom bar: left the second spot as TikTok sent it, without " + spot, problem);
        }
        try {
            if (EXPLORE.equals(spot) && takeOffTopRow(value, EXPLORE)) {
                HookStatus.bound(COMMUNITY_FAMILY, "top row");
            }
        } catch (Throwable problem) {
            Logger.printException(() -> "Community tab: left the top tabs as TikTok sent them", problem);
        }
        try {
            if (Settings.FRIENDS_TOP_TAB.get()) {
                putFriendsOnTop(value);
            }
        } catch (Throwable problem) {
            Logger.printException(() -> "Friends tab: left the top tabs as TikTok sent them", problem);
        }
        return value;
    }

    /** TikTok's answer to whether Friends is in the top row. Most installs get it from an experiment. */
    @SuppressWarnings("unused")
    public static boolean friendsOnTop(boolean sent) {
        return sent || Settings.FRIENDS_TOP_TAB.get();
    }

    /** Where the experiment puts Friends in the top row, -1 meaning it isn't there. */
    @SuppressWarnings("unused")
    public static int friendsTopIndex(int sent) {
        return sent < 0 && Settings.FRIENDS_TOP_TAB.get() ? 1 : sent;
    }

    /** Whether TikTok's Friends tab stays in the bottom bar, so with this off Discover or Community wins the spot. */
    @SuppressWarnings("unused")
    public static boolean friendsInBottomBar(boolean sent) {
        return sent && secondSpot() == null;
    }

    /** TikTok's fast start reuses the last run's tab list and asks none of the checks above. */
    @SuppressWarnings("unused")
    public static boolean useSavedTabs(boolean sent) {
        return sent && secondSpot() == null;
    }

    /**
     * Adds Friends to the row along the top of the feed, just left of Following (#98). TikTok's
     * Friends tab asks this same layout whether it has an item with its key, so the item is what
     * turns it on. False when there's no row to add to, which leaves the layout as it was.
     */
    static boolean putFriendsOnTop(Object config) throws ReflectiveOperationException {
        List<Object> items = topRow(config);
        if (items == null || items.isEmpty()) {
            return false;
        }
        // Left of the last tab, For You, on an account with no Following tab to sit beside.
        int spot = items.size() - 1;
        for (int index = 0; index < items.size(); index++) {
            String itemKey = tabKey(items.get(index), TOP_KEY_FIELD);
            if (FRIENDS.equals(itemKey)) {
                return true;
            }
            if (FOLLOWING.equals(itemKey)) {
                spot = index;
            }
        }
        items.add(spot, newTopTab(items.get(0).getClass()));
        return true;
    }

    /**
     * Takes every item with the key out of the top row, which is what turns that top tab off.
     * False when there's no row, which leaves the layout as it was.
     */
    static boolean takeOffTopRow(Object config, String key) throws ReflectiveOperationException {
        List<Object> items = topRow(config);
        if (items == null) {
            return false;
        }
        for (int index = items.size() - 1; index >= 0; index--) {
            if (key.equals(tabKey(items.get(index), TOP_KEY_FIELD))) {
                items.remove(index);
            }
        }
        return true;
    }

    /** The layout's row of top tab items, as the list TikTok reads, or null when it has none. */
    @SuppressWarnings("unchecked")
    private static List<Object> topRow(Object config) throws IllegalAccessException {
        Field topField = findField(config.getClass(), "topTab");
        if (topField == null) {
            return null;
        }
        topField.setAccessible(true);
        Object top = topField.get(config);
        if (top == null) {
            return null;
        }
        Field rowField = findField(top.getClass(), "topTabList");
        if (rowField == null) {
            return null;
        }
        rowField.setAccessible(true);
        Object row = rowField.get(top);
        return row instanceof List ? (List<Object>) row : null;
    }

    /** TikTok's item takes its key first and can go without the rest; the Kotlin defaults constructor is synthetic. */
    private static Object newTopTab(Class<?> type) throws ReflectiveOperationException {
        Constructor<?> widest = null;
        for (Constructor<?> candidate : type.getDeclaredConstructors()) {
            Class<?>[] parameters = candidate.getParameterTypes();
            if (!candidate.isSynthetic() && parameters.length > 0 && parameters[0] == String.class
                    && (widest == null || parameters.length > widest.getParameterTypes().length)) {
                widest = candidate;
            }
        }
        if (widest == null) {
            throw new NoSuchMethodException("a constructor taking the key on " + type.getName());
        }
        widest.setAccessible(true);
        Object[] arguments = new Object[widest.getParameterTypes().length];
        arguments[0] = FRIENDS;
        return widest.newInstance(arguments);
    }

    /**
     * Makes a tab with the key the only candidate of the second spot. False when the layout has no
     * such spot or no tab to copy the class from, which leaves it as it was.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static boolean putInSecondSpot(Object config, String wanted) throws ReflectiveOperationException {
        Field slotsField = findField(config.getClass(), "bottomTab");
        if (slotsField == null) {
            return false;
        }
        slotsField.setAccessible(true);
        Object slots = slotsField.get(config);
        if (!(slots instanceof Map)) {
            return false;
        }
        Map map = (Map) slots;
        Object spot = map.get(SPOT);
        if (!(spot instanceof List)) {
            return false;
        }
        List<?> candidates = (List<?>) spot;
        if (candidates.size() == 1 && wanted.equals(tabKey(candidates.get(0), BOTTOM_KEY_FIELD))) {
            return true;
        }
        Object template = anyTab(map);
        if (template == null) {
            return false;
        }
        // A new one rather than TikTok's own Discover candidate, whose rules may be what keeps it
        // out where it is listed. The field is declared as an ArrayList.
        ArrayList<Object> only = new ArrayList<>(1);
        only.add(newTab(template.getClass(), wanted));
        try {
            map.put(SPOT, only);
        } catch (UnsupportedOperationException readOnly) {
            Map copy = new LinkedHashMap(map);
            copy.put(SPOT, only);
            slotsField.set(config, copy);
        }
        return true;
    }

    private static Object anyTab(Map<?, ?> slots) {
        for (Object spot : slots.values()) {
            if (spot instanceof List) {
                for (Object tab : (List<?>) spot) {
                    if (tab != null) {
                        return tab;
                    }
                }
            }
        }
        return null;
    }

    private static Object newTab(Class<?> type, String tabKey) throws ReflectiveOperationException {
        try {
            Constructor<?> constructor = type.getDeclaredConstructor(String.class, Map.class);
            constructor.setAccessible(true);
            return constructor.newInstance(tabKey, null);
        } catch (NoSuchMethodException noKeyConstructor) {
            Constructor<?> constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            Object tab = constructor.newInstance();
            Field key = findField(type, BOTTOM_KEY_FIELD);
            if (key == null) {
                throw new NoSuchFieldException(BOTTOM_KEY_FIELD + " on " + type.getName());
            }
            key.setAccessible(true);
            key.set(tab, tabKey);
            return tab;
        }
    }

    private static String tabKey(Object tab, String keyField) throws IllegalAccessException {
        if (tab == null) {
            return null;
        }
        Field key = findField(tab.getClass(), keyField);
        if (key == null) {
            return null;
        }
        key.setAccessible(true);
        Object value = key.get(tab);
        return value instanceof String ? (String) value : null;
    }

    /** An instance field only: every write above is to the tab layout's own fields, never a static. */
    private static Field findField(Class<?> type, String name) {
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                if (!Modifier.isStatic(field.getModifiers())) {
                    return field;
                }
            } catch (NoSuchFieldException ignored) {
                // Declared further up, or not at all.
            }
        }
        return null;
    }
}
