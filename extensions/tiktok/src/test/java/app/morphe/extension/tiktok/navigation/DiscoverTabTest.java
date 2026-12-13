package app.morphe.extension.tiktok.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.settings.Settings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class DiscoverTabTest {
    @Before public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        Settings.DISCOVER_BOTTOM_TAB.save(true);
        Settings.FRIENDS_TOP_TAB.save(true);
    }

    @After public void tearDown() {
        Settings.DISCOVER_BOTTOM_TAB.save(false);
        Settings.FRIENDS_TOP_TAB.save(false);
        Settings.COMMUNITY_BOTTOM_TAB.save(false);
    }

    /** The US bottom bar with the row of tabs along the top that the test account gets. */
    private static TabConfig usLayoutUnder(String... topKeys) {
        return new TabConfig(usLayout().bottomTab, topRow(topKeys).topTab);
    }

    /** The names hookdetails prints for the Community family on a phone. */
    private static java.util.Collection<?> communityBound() {
        Map<?, ?> families = ReflectionHelpers.getStaticField(HookStatus.class, "FAMILIES");
        Object family = families.get(DiscoverTab.COMMUNITY_FAMILY);
        return family == null ? Collections.emptyList() : ReflectionHelpers.getField(family, "bound");
    }

    /** TikTok's Community tab turns its bottom button on when a spot lists "explore" (#558). */
    @Test public void communityAloneTakesTheSecondSpotAndLeavesTheTopRow() {
        Settings.DISCOVER_BOTTOM_TAB.save(false);
        Settings.FRIENDS_TOP_TAB.save(false);
        Settings.COMMUNITY_BOTTOM_TAB.save(true);

        for (String key : Arrays.asList(
                DiscoverTab.GATE_KEY, DiscoverTab.OLDER_GATE_KEY, DiscoverTab.FRAME_GATE_KEY)) {
            TabConfig config = usLayoutUnder("live", "explore", "following", "hot");
            ArrayList<BottomTab> home = config.bottomTab.get("0");

            assertSame(key, config, DiscoverTab.apply(key, config));

            assertEquals(key, Arrays.asList("0", "1", "2", "3", "4"), new ArrayList<>(config.bottomTab.keySet()));
            List<BottomTab> second = config.bottomTab.get("1");
            assertEquals(key, 1, second.size());
            assertEquals(key, "explore", second.get(0).bottomTabKey);
            assertNull(key, second.get(0).filterRules);
            assertSame(key, home, config.bottomTab.get("0"));
            assertEquals(key, Arrays.asList("live", "following", "hot"), keys(config));
        }
        assertTrue(communityBound().contains("bottom bar"));
        assertTrue(communityBound().contains("top row"));
    }

    @Test public void aSecondCommunityPassLeavesTheSameTabInPlace() {
        Settings.COMMUNITY_BOTTOM_TAB.save(true);
        TabConfig config = usLayoutUnder("explore", "hot");
        DiscoverTab.apply(DiscoverTab.GATE_KEY, config);
        BottomTab first = config.bottomTab.get("1").get(0);

        DiscoverTab.apply(DiscoverTab.GATE_KEY, config);

        assertSame(first, config.bottomTab.get("1").get(0));
        assertEquals(Arrays.asList("friends", "hot"), keys(config));
    }

    /** Only one tab fits the spot, and Community is the one asked for by name. Friends still goes on top. */
    @Test public void communityWinsTheSpotOverDiscover() {
        Settings.COMMUNITY_BOTTOM_TAB.save(true);
        TabConfig config = usLayoutUnder("explore", "following", "hot");

        DiscoverTab.apply(DiscoverTab.GATE_KEY, config);

        assertEquals(1, config.bottomTab.get("1").size());
        assertEquals("explore", config.bottomTab.get("1").get(0).bottomTabKey);
        assertEquals(Arrays.asList("friends", "following", "hot"), keys(config));
    }

    @Test public void theCommunitySwitchOffLeavesItOnTop() {
        TabConfig config = usLayoutUnder("explore", "following", "hot");

        DiscoverTab.apply(DiscoverTab.GATE_KEY, config);

        assertEquals("discover", config.bottomTab.get("1").get(0).bottomTabKey);
        assertEquals(Arrays.asList("explore", "friends", "following", "hot"), keys(config));
    }

    @Test public void aReadOnlyMapGetsCommunityInACopy() {
        Settings.COMMUNITY_BOTTOM_TAB.save(true);
        Map<String, ArrayList<BottomTab>> sent = usLayout().bottomTab;
        TabConfig locked = new TabConfig(Collections.unmodifiableMap(sent));

        DiscoverTab.apply(DiscoverTab.GATE_KEY, locked);

        assertNotSame(sent, locked.bottomTab);
        assertEquals(5, locked.bottomTab.size());
        assertEquals("explore", locked.bottomTab.get("1").get(0).bottomTabKey);
    }

    @Test public void communityTakesFriendsOutOfTheBottomBarAndSkipsTheSavedTabs() {
        Settings.DISCOVER_BOTTOM_TAB.save(false);
        Settings.FRIENDS_TOP_TAB.save(false);
        Settings.COMMUNITY_BOTTOM_TAB.save(true);

        assertFalse(DiscoverTab.friendsInBottomBar(true));
        assertFalse("the fast start would bring back last run's bar", DiscoverTab.useSavedTabs(true));

        Settings.COMMUNITY_BOTTOM_TAB.save(false);
        assertTrue(DiscoverTab.friendsInBottomBar(true));
        assertTrue(DiscoverTab.useSavedTabs(true));
    }

    @Test public void theBottomFilterKeepsCommunityWhileTheSwitchIsOn() {
        Settings.DISCOVER_BOTTOM_TAB.save(false);
        Settings.FRIENDS_TOP_TAB.save(false);
        Settings.COMMUNITY_BOTTOM_TAB.save(true);
        Settings.BOTTOM_NAVIGATION.save(true);
        Settings.BOTTOM_NAVIGATION_TABS.save("HOME,PROFILE");
        Settings.BOTTOM_NAVIGATION_OBSERVED_TABS.save("HOME,PROFILE," + DiscoverTab.COMMUNITY_FILTER_KEY);
        Settings.BOTTOM_NAVIGATION_BLOCK_NEW_TABS.save(true);
        try {
            NavigationTabsFilterTest.BottomTab home = new NavigationTabsFilterTest.BottomTab("home");
            NavigationTabsFilterTest.BottomTab community = new NavigationTabsFilterTest.BottomTab("homepage_explore");
            NavigationTabsFilterTest.BottomTab profile = new NavigationTabsFilterTest.BottomTab("me");
            List<?> tabs = Arrays.asList(home, community, profile);

            assertEquals(Arrays.asList(home, community, profile), NavigationTabsFilter.filterBottomTabs(tabs));

            Settings.COMMUNITY_BOTTOM_TAB.save(false);
            assertEquals(Arrays.asList(home, profile), NavigationTabsFilter.filterBottomTabs(tabs));
        } finally {
            Settings.BOTTOM_NAVIGATION.save(false);
            Settings.BOTTOM_NAVIGATION_TABS.save(BottomNavigationTabOptions.defaultEnabledKeys());
            Settings.BOTTOM_NAVIGATION_OBSERVED_TABS.save("HOME,PROFILE");
            Settings.BOTTOM_NAVIGATION_BLOCK_NEW_TABS.save(false);
        }
    }

    /** Off the top even with Filter feed tabs off, so a layout TikTok built itself can't show it twice. */
    @Test public void theTopFilterDropsCommunityWhileTheSwitchIsOn() {
        Settings.FRIENDS_TOP_TAB.save(false);
        Settings.COMMUNITY_BOTTOM_TAB.save(true);
        try {
            NavigationTabsFilterTest.GetterTab community = new NavigationTabsFilterTest.GetterTab("homepage_explore");
            NavigationTabsFilterTest.GetterTab hot = new NavigationTabsFilterTest.GetterTab("homepage_hot");
            List<?> tabs = Arrays.asList(community, hot);

            assertEquals(Arrays.asList(hot), NavigationTabsFilter.filterTopTabs(tabs, false));

            Settings.FEED_NAVIGATION.save(true);
            Settings.FEED_NAVIGATION_TABS.save("HOT," + NavigationTabOptions.EXPLORE);
            assertEquals("its place in the list doesn't bring it back", Arrays.asList(hot),
                    NavigationTabsFilter.filterTopTabs(tabs, false));

            Settings.COMMUNITY_BOTTOM_TAB.save(false);
            assertEquals(Arrays.asList(community, hot), NavigationTabsFilter.filterTopTabs(tabs, false));
        } finally {
            Settings.FEED_NAVIGATION.save(false);
            Settings.FEED_NAVIGATION_TABS.save(NavigationTabOptions.defaultEnabledKeys());
            Settings.FEED_NAVIGATION_OBSERVED_TABS.save(NavigationTabOptions.HOT);
        }
    }

    private static TabConfig topRow(String... keys) {
        ArrayList<TopTabItem> items = new ArrayList<>();
        for (String key : keys) {
            items.add(new TopTabItem(key));
        }
        return new TabConfig(new LinkedHashMap<>(), new TopTab(items));
    }

    private static List<String> keys(TabConfig config) {
        List<String> found = new ArrayList<>();
        for (TopTabItem item : config.topTab.topTabList) {
            found.add(item.topTabKey);
        }
        return found;
    }

    /** The row the test account gets on 47.9.3, with Friends going just left of Following. */
    @Test public void friendsGoesJustLeftOfFollowing() {
        TabConfig config = topRow("live", "stem", "following", "mall", "hot");

        assertSame(config, DiscoverTab.apply(DiscoverTab.GATE_KEY, config));

        assertEquals(Arrays.asList("live", "stem", "friends", "following", "mall", "hot"), keys(config));
        TopTabItem friends = config.topTab.topTabList.get(2);
        assertSame(TopTabItem.class, friends.getClass());
        assertNull(friends.leftEntrance);
        assertNull(friends.filterRules);
    }

    /** An installed app reads the older gates; only the newest one's edit never reached the screen. */
    @Test public void everyGateTheLayoutComesFromGetsBothEdits() {
        for (String key : Arrays.asList(
                DiscoverTab.GATE_KEY, DiscoverTab.OLDER_GATE_KEY, DiscoverTab.FRAME_GATE_KEY)) {
            TabConfig row = topRow("following", "hot");
            DiscoverTab.apply(key, row);
            assertEquals(key, Arrays.asList("friends", "following", "hot"), keys(row));

            TabConfig bar = usLayout();
            DiscoverTab.apply(key, bar);
            assertEquals(key, "discover", bar.bottomTab.get("1").get(0).bottomTabKey);
        }
    }

    @Test public void theFriendsSwitchAnswersTikToksOwnChecks() {
        assertTrue(DiscoverTab.friendsOnTop(false));
        assertEquals(1, DiscoverTab.friendsTopIndex(-1));
        assertEquals("TikTok's own place stays", 3, DiscoverTab.friendsTopIndex(3));

        Settings.FRIENDS_TOP_TAB.save(false);
        assertFalse(DiscoverTab.friendsOnTop(false));
        assertTrue("TikTok's own yes stays", DiscoverTab.friendsOnTop(true));
        assertEquals(-1, DiscoverTab.friendsTopIndex(-1));
    }

    @Test public void theDiscoverSwitchTakesFriendsOutOfTheBottomBar() {
        assertFalse(DiscoverTab.friendsInBottomBar(true));

        Settings.DISCOVER_BOTTOM_TAB.save(false);
        assertFalse("Friends on top leaves the bar too", DiscoverTab.friendsInBottomBar(true));

        Settings.FRIENDS_TOP_TAB.save(false);
        assertTrue(DiscoverTab.friendsInBottomBar(true));
        assertFalse("TikTok's own no stays", DiscoverTab.friendsInBottomBar(false));
    }

    /** With Friends still a candidate of the spot it stayed in the bottom bar and never reached the top row. */
    @Test public void theFriendsSwitchAloneGivesDiscoverTheSpot() {
        Settings.DISCOVER_BOTTOM_TAB.save(false);

        for (String key : Arrays.asList(
                DiscoverTab.GATE_KEY, DiscoverTab.OLDER_GATE_KEY, DiscoverTab.FRAME_GATE_KEY)) {
            TabConfig bar = usLayout();
            DiscoverTab.apply(key, bar);
            assertEquals(key, 1, bar.bottomTab.get("1").size());
            assertEquals(key, "discover", bar.bottomTab.get("1").get(0).bottomTabKey);
        }
    }

    @Test public void eitherSwitchMakesTikTokBuildTheTabsFresh() {
        assertFalse(DiscoverTab.useSavedTabs(true));

        Settings.FRIENDS_TOP_TAB.save(false);
        assertFalse("Discover alone", DiscoverTab.useSavedTabs(true));

        Settings.DISCOVER_BOTTOM_TAB.save(false);
        assertTrue("both off keeps TikTok's fast start", DiscoverTab.useSavedTabs(true));
        assertFalse("TikTok's own no stays", DiscoverTab.useSavedTabs(false));

        Settings.FRIENDS_TOP_TAB.save(true);
        assertFalse("Friends alone", DiscoverTab.useSavedTabs(true));
    }

    @Test public void aGateThatIsntTheLayoutIsLeftAlone() {
        TabConfig row = topRow("following", "hot");

        assertSame(row, DiscoverTab.apply("tab_fcp_config_nuj_opt", row));

        assertEquals(Arrays.asList("following", "hot"), keys(row));
    }

    @Test public void aRowWithoutFollowingGetsFriendsLeftOfTheLastTab() {
        TabConfig config = topRow("live", "hot");

        DiscoverTab.apply(DiscoverTab.GATE_KEY, config);

        assertEquals(Arrays.asList("live", "friends", "hot"), keys(config));
    }

    @Test public void aRowThatHasFriendsIsLeftAloneAndASecondPassAddsNothing() {
        TabConfig sent = topRow("friends", "following", "hot");
        TopTabItem theirs = sent.topTab.topTabList.get(0);
        DiscoverTab.apply(DiscoverTab.GATE_KEY, sent);
        assertSame(theirs, sent.topTab.topTabList.get(0));
        assertEquals(3, sent.topTab.topTabList.size());

        TabConfig added = topRow("following", "hot");
        DiscoverTab.apply(DiscoverTab.GATE_KEY, added);
        DiscoverTab.apply(DiscoverTab.GATE_KEY, added);
        assertEquals(Arrays.asList("friends", "following", "hot"), keys(added));
    }

    @Test public void theFriendsSwitchOffOrAnEmptyRowLeavesTheRowAlone() {
        TabConfig empty = topRow();
        DiscoverTab.apply(DiscoverTab.GATE_KEY, empty);
        assertTrue(empty.topTab.topTabList.isEmpty());

        Settings.FRIENDS_TOP_TAB.save(false);
        TabConfig off = topRow("following", "hot");
        DiscoverTab.apply(DiscoverTab.GATE_KEY, off);
        assertEquals(Arrays.asList("following", "hot"), keys(off));
    }

    @Test public void discoverStillAppliesWhenTheTopRowCantTakeFriends() {
        TabConfig config = usLayout();
        ArrayList<Object> row = new ArrayList<>();
        row.add(new NoKeyConstructorItem());
        NoKeyRowConfig broken = new NoKeyRowConfig(config.bottomTab, new NoKeyRow(row));

        assertSame(broken, DiscoverTab.apply(DiscoverTab.GATE_KEY, broken));

        assertEquals(1, row.size());
        assertEquals("discover", config.bottomTab.get("1").get(0).bottomTabKey);
    }

    @Test public void theFeedFilterKeepsFriendsWhileTheSwitchIsOn() {
        Settings.FEED_NAVIGATION.save(true);
        Settings.FEED_NAVIGATION_TABS.save("HOT");
        Settings.FEED_NAVIGATION_OBSERVED_TABS.save("HOT," + NavigationTabOptions.FRIENDS);
        Settings.FEED_NAVIGATION_BLOCK_NEW_TABS.save(true);
        try {
            NavigationTabsFilterTest.GetterTab hot = new NavigationTabsFilterTest.GetterTab("homepage_hot");
            NavigationTabsFilterTest.GetterTab friends = new NavigationTabsFilterTest.GetterTab("friends");
            List<?> tabs = Arrays.asList(friends, hot);

            assertEquals(Arrays.asList(friends, hot), NavigationTabsFilter.filterTopTabs(tabs, false));

            Settings.FRIENDS_TOP_TAB.save(false);
            assertEquals(Arrays.asList(hot), NavigationTabsFilter.filterTopTabs(tabs, false));
        } finally {
            Settings.FEED_NAVIGATION.save(false);
            Settings.FEED_NAVIGATION_TABS.save(NavigationTabOptions.defaultEnabledKeys());
            Settings.FEED_NAVIGATION_OBSERVED_TABS.save(NavigationTabOptions.HOT);
            Settings.FEED_NAVIGATION_BLOCK_NEW_TABS.save(false);
        }
    }

    /** The US layout TikTok sent on 47.7.2: Friends, then Discover, in the second spot. */
    private static TabConfig usLayout() {
        Map<String, ArrayList<BottomTab>> slots = new LinkedHashMap<>();
        slots.put("0", list(new BottomTab("home", null)));
        slots.put("1", list(new BottomTab("friends", null), new BottomTab("discover", rules("can_show_x"))));
        slots.put("2", list(new BottomTab("shoot", null)));
        slots.put("3", list(new BottomTab("inbox", null)));
        slots.put("4", list(new BottomTab("my_profile", null)));
        return new TabConfig(slots);
    }

    @Test public void discoverAloneTakesTheSecondSpotAndTheOtherFourStayAsSent() {
        TabConfig config = usLayout();
        ArrayList<BottomTab> home = config.bottomTab.get("0");

        Object result = DiscoverTab.apply(DiscoverTab.GATE_KEY, config);

        assertSame(config, result);
        assertEquals(Arrays.asList("0", "1", "2", "3", "4"), new ArrayList<>(config.bottomTab.keySet()));
        List<BottomTab> second = config.bottomTab.get("1");
        assertEquals(1, second.size());
        assertEquals("discover", second.get(0).bottomTabKey);
        // A fresh candidate: TikTok's own Discover carried rules that may be what holds it back.
        assertNull(second.get(0).filterRules);
        assertSame(home, config.bottomTab.get("0"));
        assertEquals("inbox", config.bottomTab.get("3").get(0).bottomTabKey);
    }

    @Test public void aLayoutWithoutDiscoverGetsOneOfTikToksOwnTabClass() {
        TabConfig config = usLayout();
        config.bottomTab.put("1", list(new BottomTab("friends", null)));

        DiscoverTab.apply(DiscoverTab.GATE_KEY, config);

        Object discover = config.bottomTab.get("1").get(0);
        assertSame(BottomTab.class, discover.getClass());
        assertEquals("discover", ((BottomTab) discover).bottomTabKey);
    }

    @Test public void aSecondPassLeavesTheSameDiscoverInPlace() {
        TabConfig config = usLayout();
        DiscoverTab.apply(DiscoverTab.GATE_KEY, config);
        BottomTab first = config.bottomTab.get("1").get(0);

        DiscoverTab.apply(DiscoverTab.GATE_KEY, config);

        assertSame(first, config.bottomTab.get("1").get(0));
    }

    @Test public void aReadOnlyMapIsCopiedWithTheSpotReplaced() {
        TabConfig config = usLayout();
        Map<String, ArrayList<BottomTab>> sent = config.bottomTab;
        TabConfig locked = new TabConfig(Collections.unmodifiableMap(sent));

        DiscoverTab.apply(DiscoverTab.GATE_KEY, locked);

        assertNotSame(sent, locked.bottomTab);
        assertEquals(5, locked.bottomTab.size());
        assertEquals("discover", locked.bottomTab.get("1").get(0).bottomTabKey);
        assertEquals(2, sent.get("1").size());
    }

    @Test public void theSwitchOffOrAnotherGateLeavesTheValueAlone() {
        TabConfig other = usLayout();
        DiscoverTab.apply("some_other_gate", other);
        assertEquals(2, other.bottomTab.get("1").size());

        Settings.DISCOVER_BOTTOM_TAB.save(false);
        Settings.FRIENDS_TOP_TAB.save(false);
        TabConfig off = usLayout();
        DiscoverTab.apply(DiscoverTab.GATE_KEY, off);
        assertEquals("friends", off.bottomTab.get("1").get(0).bottomTabKey);

        assertNull(DiscoverTab.apply(DiscoverTab.GATE_KEY, null));
    }

    @Test public void aLayoutWithNoSecondSpotIsLeftForTikTokToJudge() {
        TabConfig config = usLayout();
        config.bottomTab.remove("1");

        DiscoverTab.apply(DiscoverTab.GATE_KEY, config);

        assertEquals(4, config.bottomTab.size());
        assertTrue(!config.bottomTab.containsKey("1"));
    }

    @Test public void theBottomFilterKeepsDiscoverWhileTheSwitchIsOn() {
        Settings.BOTTOM_NAVIGATION.save(true);
        Settings.BOTTOM_NAVIGATION_TABS.save("HOME,PROFILE");
        Settings.BOTTOM_NAVIGATION_OBSERVED_TABS.save("HOME,PROFILE," + DiscoverTab.FILTER_KEY);
        Settings.BOTTOM_NAVIGATION_BLOCK_NEW_TABS.save(true);
        try {
            NavigationTabsFilterTest.BottomTab home = new NavigationTabsFilterTest.BottomTab("home");
            NavigationTabsFilterTest.BottomTab discover = new NavigationTabsFilterTest.BottomTab("discover");
            NavigationTabsFilterTest.BottomTab profile = new NavigationTabsFilterTest.BottomTab("me");
            List<?> tabs = Arrays.asList(home, discover, profile);

            assertEquals(Arrays.asList(home, discover, profile), NavigationTabsFilter.filterBottomTabs(tabs));

            Settings.DISCOVER_BOTTOM_TAB.save(false);
            assertEquals("Friends on top hands its spot to Discover", Arrays.asList(home, discover, profile),
                    NavigationTabsFilter.filterBottomTabs(tabs));

            Settings.FRIENDS_TOP_TAB.save(false);
            assertEquals(Arrays.asList(home, profile), NavigationTabsFilter.filterBottomTabs(tabs));
        } finally {
            Settings.BOTTOM_NAVIGATION.save(false);
            Settings.BOTTOM_NAVIGATION_TABS.save(BottomNavigationTabOptions.defaultEnabledKeys());
            Settings.BOTTOM_NAVIGATION_OBSERVED_TABS.save("HOME,PROFILE");
            Settings.BOTTOM_NAVIGATION_BLOCK_NEW_TABS.save(false);
        }
    }

    @SafeVarargs
    private static <T> ArrayList<T> list(T... items) {
        return new ArrayList<>(Arrays.asList(items));
    }

    private static Map<String, Boolean> rules(String name) {
        Map<String, Boolean> rules = new LinkedHashMap<>();
        rules.put(name, true);
        return rules;
    }

    /** Shaped like TikTok's com.ss.android.ugc.aweme.experiment.TabConfig. */
    static final class TabConfig {
        public final Map<String, ArrayList<BottomTab>> bottomTab;
        public final TopTab topTab;

        TabConfig(Map<String, ArrayList<BottomTab>> bottomTab) {
            this(bottomTab, null);
        }

        TabConfig(Map<String, ArrayList<BottomTab>> bottomTab, TopTab topTab) {
            this.bottomTab = bottomTab;
            this.topTab = topTab;
        }
    }

    /** Shaped like TikTok's TopTab. */
    static final class TopTab {
        public final ArrayList<TopTabItem> topTabList;

        TopTab(ArrayList<TopTabItem> topTabList) {
            this.topTabList = topTabList;
        }
    }

    /** Shaped like TikTok's TopTabItem: the key first, then what it can go without. */
    static final class TopTabItem {
        public final String topTabKey;
        public final Object leftEntrance;
        public final Map<String, Boolean> filterRules;

        TopTabItem(String topTabKey) {
            this(topTabKey, null, null);
        }

        TopTabItem(String topTabKey, Object leftEntrance, Map<String, Boolean> filterRules) {
            this.topTabKey = topTabKey;
            this.leftEntrance = leftEntrance;
            this.filterRules = filterRules;
        }
    }

    static final class NoKeyRowConfig {
        public final Map<String, ArrayList<BottomTab>> bottomTab;
        public final NoKeyRow topTab;

        NoKeyRowConfig(Map<String, ArrayList<BottomTab>> bottomTab, NoKeyRow topTab) {
            this.bottomTab = bottomTab;
            this.topTab = topTab;
        }
    }

    static final class NoKeyRow {
        public final ArrayList<Object> topTabList;

        NoKeyRow(ArrayList<Object> topTabList) {
            this.topTabList = topTabList;
        }
    }

    static final class NoKeyConstructorItem {
    }

    /** Shaped like TikTok's BottomTab, which has no constructor without arguments. */
    static final class BottomTab {
        public final String bottomTabKey;
        public final Map<String, Boolean> filterRules;

        BottomTab(String bottomTabKey, Map<String, Boolean> filterRules) {
            this.bottomTabKey = bottomTabKey;
            this.filterRules = filterRules;
        }
    }
}
