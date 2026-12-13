/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.search;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

/**
 * The Popular LIVE list on the search page before you type (#610).
 *
 * <p>That page is one Lynx card whose template TikTok downloads (channel
 * fe_tiktok_lynx_search_transfer), so the list is not in the app's code. What the app does hold is
 * the card's address, read from the {@code search_intermediate_schema} setting, and its
 * {@code ab_params}: the names of the switches the template asks for, one per section it may draw
 * (the built-in address names show_most_visited_account and intermediate_show_trending_billboard
 * beside the two the suggestions switch answers). The template asks for each of them through the
 * same Lynx parameter reader the suggestions switch hooks. With this switch on, every switch the
 * page's own address names that is about LIVE is answered off, so the template leaves that section
 * out the way it does for an account without it.
 *
 * <p>With Log diagnostics on, the export shows the switches the page asked for and each one
 * answered off, which is how a device check sees which of them carries the list.
 */
public final class SearchPopularLive {
    /** TikTok's own address for the page, which it uses when the setting is empty. */
    static final String DEFAULT_SCHEMA = "aweme://lynxview/?channel=fe_tiktok_lynx_search_transfer"
            + "&bundle=template.js&group=fe_tiktok_lynx_search_transfer"
            + "&ab_params=show_most_visited_account,show_suggest_search_words,"
            + "intermediate_show_trending_billboard,is_lynx_request_suggest";

    private static volatile Set<String> pageSwitches = switchesOf(DEFAULT_SCHEMA);
    private static volatile String noted;
    private static final Set<String> ANSWERED = Collections.newSetFromMap(new ConcurrentHashMap<>());

    private SearchPopularLive() {
    }

    public static boolean shouldHide() {
        return SettingsStatus.hideSearchSuggestionsEnabled && Settings.HIDE_SEARCH_POPULAR_LIVE.get();
    }

    /**
     * Called with the page's address each time TikTok reads it, and hands it back unchanged.
     * Keeps the switches it names, so only those are ever answered off.
     */
    public static String noteMiddlePageSchema(String schema) {
        try {
            Set<String> switches = switchesOf(schema == null || schema.isEmpty() ? DEFAULT_SCHEMA : schema);
            pageSwitches = switches;
            String listed = joined(switches);
            if (!listed.equals(noted)) {
                noted = listed;
                Logger.printDebug(() -> "Search page asks for: " + listed + liveSwitchesNote(switches));
            }
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not read the search page's switches", failure);
        }
        return schema;
    }

    /**
     * The answer for one switch the Lynx parameter reader was asked for: off for a LIVE switch
     * the search page names while this switch is on, TikTok's own answer for everything else.
     */
    static Object filter(String key, Object nativeValue) {
        if (key == null || !shouldHide() || !pageNames(key) || !namesLive(key)) return nativeValue;
        Object off = off(nativeValue);
        if (ANSWERED.add(key)) {
            Logger.printDebug(() -> "Popular LIVE: answered " + key + " off (TikTok said " + nativeValue + ")");
        }
        return off;
    }

    /** Whether a switch's name has a word starting with "live": show_popular_live, liveCard. */
    static boolean namesLive(String key) {
        return hasWordStarting(key, "live");
    }

    /**
     * Whether a switch's name has a word starting with one of {@code starts}, its words split at
     * underscores and at each capital: search_coin_task, incentiveBanner.
     */
    static boolean hasWordStarting(String key, String... starts) {
        if (key == null) return false;
        String spaced = key.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
        for (String word : spaced.split("[^a-z0-9]+")) {
            for (String start : starts) {
                if (word.startsWith(start)) return true;
            }
        }
        return false;
    }

    /** Whether the search page's address, as TikTok read it last, names this switch. */
    static boolean pageNames(String key) {
        return key != null && pageSwitches.contains(key);
    }

    /** "Off" in the type TikTok answered with, so the template reads it the way it reads its own. */
    static Object off(Object nativeValue) {
        if (nativeValue instanceof Integer) return 0;
        if (nativeValue instanceof Long) return 0L;
        if (nativeValue instanceof Double) return 0d;
        if (nativeValue instanceof Float) return 0f;
        if (nativeValue instanceof String) return "0";
        return Boolean.FALSE;
    }

    /** The names in the address's ab_params, in order. */
    static Set<String> switchesOf(String schema) {
        Set<String> switches = new LinkedHashSet<>();
        if (schema == null) return switches;
        int query = schema.indexOf('?');
        if (query < 0) return switches;
        int fragment = schema.indexOf('#', query);
        String parameters = schema.substring(query + 1, fragment < 0 ? schema.length() : fragment);
        for (String parameter : parameters.split("&")) {
            int equals = parameter.indexOf('=');
            if (equals < 0 || !"ab_params".equals(parameter.substring(0, equals))) continue;
            String value = parameter.substring(equals + 1).replace("%2C", ",").replace("%2c", ",");
            for (String name : value.split(",")) {
                String trimmed = name.trim();
                if (!trimmed.isEmpty()) switches.add(trimmed);
            }
        }
        return switches;
    }

    private static String liveSwitchesNote(Set<String> switches) {
        Set<String> live = new LinkedHashSet<>();
        for (String name : switches) {
            if (namesLive(name)) live.add(name);
        }
        return live.isEmpty() ? " (none about LIVE)" : " (about LIVE: " + joined(live) + ")";
    }

    private static String joined(Set<String> names) {
        StringBuilder out = new StringBuilder();
        for (String name : names) {
            if (out.length() > 0) out.append(',');
            out.append(name);
        }
        return out.toString();
    }

    /** Forgets what was noted, between tests. */
    static void resetForTests() {
        pageSwitches = switchesOf(DEFAULT_SCHEMA);
        noted = null;
        ANSWERED.clear();
    }

    /** The switches the page named last, for a test to read. */
    static Set<String> pageSwitchesForTests() {
        return pageSwitches;
    }
}
