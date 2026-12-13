/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.search;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

/** Whether the search page's suggested words are asked for and shown. */
@SuppressWarnings("unused")
public final class SearchSuggestions {
    /** Rewards switches already logged, so each one is logged once. */
    private static final Set<String> REWARDS_NOTED = Collections.newSetFromMap(new ConcurrentHashMap<>());

    private SearchSuggestions() {
    }

    public static boolean shouldHide() {
        return SettingsStatus.hideSearchSuggestionsEnabled && Settings.HIDE_SEARCH_SUGGESTIONS.get();
    }

    /**
     * Whether the search rewards service is withheld (issue #21): the points banner under the
     * search box and the coin counter over results. TikTok's pages treat a missing service as
     * an account with no rewards.
     */
    public static boolean shouldHideRewards() {
        return SettingsStatus.hideSearchSuggestionsEnabled && Settings.HIDE_SEARCH_REWARDS.get();
    }

    /**
     * TikTok's answer to whether a search rewards feature is downloaded, asked by each rewards
     * service's lazy getter. Answering no hands out the placeholder service, so no coin or
     * banner is built until TikTok restarts with the switch off.
     */
    public static boolean filterRewardsLoaded(boolean loaded) {
        SearchRewardsCensus.rewardsModuleAsked(loaded);
        return loaded && !shouldHideRewards();
    }

    public static boolean filterCachedSuggestions(boolean nativeValue) {
        return nativeValue && !shouldHide();
    }

    public static Object filterLynxParameter(String key, Object nativeValue) {
        if (shouldHide()) {
            if ("show_suggest_search_words".equals(key)) return Integer.valueOf(0);
            if ("is_lynx_request_suggest".equals(key)) return Boolean.FALSE;
        }
        if (isRewardsSwitch(key) && shouldHideRewards()) return rewardsSwitchOff(key, nativeValue);
        return SearchPopularLive.filter(key, nativeValue);
    }

    /**
     * Whether a switch a search page's template asks the Lynx parameter reader for is one of its
     * rewards switches (#522): a name with a word starting with "coin" or "incentive", named by
     * the search page's own address or itself about search (search_coin_task_manual_search,
     * search_incentive_task_middle_page_banner_enable). The reader fills the switches of every
     * hybrid page's address, so the search results' cards ask it too. LIVE's and the rest of the
     * app's coin tasks keep TikTok's answers.
     */
    static boolean isRewardsSwitch(String key) {
        return SearchPopularLive.hasWordStarting(key, "coin", "incentive")
                && (SearchPopularLive.pageNames(key) || SearchPopularLive.hasWordStarting(key, "search"));
    }

    /**
     * Whether a rewards switch only tones the rewards down: a lighter coin task or a way to close
     * the banner (search_coin_task_weaken_disturbance, search_incentive_task_banner_close_opt).
     * Off would take that away from a card that still shows, so those keep TikTok's answers.
     */
    static boolean tonesRewardsDown(String key) {
        return SearchPopularLive.hasWordStarting(key, "weaken", "close", "hide", "disable");
    }

    private static Object rewardsSwitchOff(String key, Object nativeValue) {
        if (tonesRewardsDown(key)) {
            if (REWARDS_NOTED.add(key)) {
                Logger.printDebug(() -> "Search rewards: kept TikTok's " + key + " (" + nativeValue
                        + "), it only tones them down");
            }
            return nativeValue;
        }
        Object off = SearchPopularLive.off(nativeValue);
        if (REWARDS_NOTED.add(key)) {
            Logger.printDebug(() -> "Search rewards: answered " + key + " off (TikTok said " + nativeValue + ")");
        }
        return off;
    }

    /** Forgets which rewards switches were logged, between tests. */
    static void resetForTests() {
        REWARDS_NOTED.clear();
    }

    /** The rewards switches logged so far, for a test to read. */
    static Set<String> rewardsNotedForTests() {
        return REWARDS_NOTED;
    }

    public static int filterReentryVisibility(int nativeValue) {
        return shouldHide() ? 0 : nativeValue;
    }
}
