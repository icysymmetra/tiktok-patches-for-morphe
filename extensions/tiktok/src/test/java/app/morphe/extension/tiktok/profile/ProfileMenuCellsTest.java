/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static android.view.View.GONE;
import static android.view.View.VISIBLE;

import android.os.Looper;
import android.preference.Preference;
import android.preference.PreferenceActivity;
import android.preference.PreferenceScreen;

import com.ss.android.ugc.profile.platform.base.data.Action;
import com.ss.android.ugc.profile.platform.base.data.ProfileComponents;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.categories.ExtensionPreferenceCategory;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/**
 * Hide Balance in the profile menu (#194). The patch asks {@link ProfileMenuCells#hide} about each
 * cell of the menu your profile's top right button opens, by id. The switch starts off, hides the
 * Balance cell and nothing else, and leaves TikTok's menu alone while Hushfeed is paused.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ProfileMenuCellsTest {
    private static final String TITLE = "Hide Balance in the profile menu";

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    public static final class TestActivity extends PreferenceActivity {
        @Override public void onCreate(android.os.Bundle state) {
            setTheme(android.R.style.Theme_Material_NoActionBar);
            super.onCreate(state);
        }
    }

    @After public void tearDown() {
        PausedProcess.set(false);
        Utils.setContext(RuntimeEnvironment.getApplication());
        Settings.HIDE_PROFILE_MENU_BALANCE.resetToDefault();
        Settings.HIDE_PROFILE_MENU_MINIS_ICONS.resetToDefault();
        SettingsStatus.profileShortcutsEnabled = false;
        SettingsStatus.profileMenuCellsEnabled = false;
        HookStatus.clear();
    }

    @Test public void theSwitchStartsOffAndHidesOnlyBalance() {
        assertEquals("hide_profile_menu_balance", Settings.HIDE_PROFILE_MENU_BALANCE.key);
        assertEquals(Boolean.FALSE, Settings.HIDE_PROFILE_MENU_BALANCE.defaultValue);
        assertFalse("the menu is built each time it opens", Settings.HIDE_PROFILE_MENU_BALANCE.rebootApp);

        assertFalse("off, Balance stays", ProfileMenuCells.hide(ProfileMenuCells.BALANCE));
        Settings.HIDE_PROFILE_MENU_BALANCE.save(true);
        assertTrue(ProfileMenuCells.hide("content_section_cell_balance"));
        assertFalse("another cell stays", ProfileMenuCells.hide("content_section_cell_wallet"));
        assertFalse("a cell with no id stays", ProfileMenuCells.hide(null));
        Settings.HIDE_PROFILE_MENU_BALANCE.save(false);
        assertFalse("turned back off, Balance is back", ProfileMenuCells.hide(ProfileMenuCells.BALANCE));

        String report = String.join("\n", HookStatus.report());
        assertTrue(report, report.contains("profile menu balance"));
    }

    /**
     * #230: the icons under TikTok Minis are a cell of their own, so the Minis entry stays while
     * its card goes. Each switch moves only its own cell.
     */
    @Test public void theMinisIconsSwitchHidesOnlyTheIconCard() {
        assertEquals("hide_profile_menu_minis_icons", Settings.HIDE_PROFILE_MENU_MINIS_ICONS.key);
        assertEquals(Boolean.FALSE, Settings.HIDE_PROFILE_MENU_MINIS_ICONS.defaultValue);
        assertFalse("the menu is built each time it opens", Settings.HIDE_PROFILE_MENU_MINIS_ICONS.rebootApp);
        assertEquals("content_section_cell_tiktok_minis_rich_card", ProfileMenuCells.MINIS_ICONS);

        assertFalse("off, the icons stay", ProfileMenuCells.hide(ProfileMenuCells.MINIS_ICONS));
        Settings.HIDE_PROFILE_MENU_MINIS_ICONS.save(true);
        assertTrue(ProfileMenuCells.hide("content_section_cell_tiktok_minis_rich_card"));
        assertFalse("the Minis entry itself stays", ProfileMenuCells.hide("content_section_cell_tiktok_minis"));
        assertFalse("Balance is its own switch", ProfileMenuCells.hide(ProfileMenuCells.BALANCE));

        Settings.HIDE_PROFILE_MENU_BALANCE.save(true);
        assertTrue(ProfileMenuCells.hide(ProfileMenuCells.BALANCE));
        Settings.HIDE_PROFILE_MENU_MINIS_ICONS.save(false);
        assertFalse("turned back off, the icons are back", ProfileMenuCells.hide(ProfileMenuCells.MINIS_ICONS));
        assertTrue("Balance is unaffected", ProfileMenuCells.hide(ProfileMenuCells.BALANCE));

        Settings.HIDE_PROFILE_MENU_MINIS_ICONS.save(true);
        PausedProcess.set(true);
        assertFalse("paused, TikTok's own menu", ProfileMenuCells.hide(ProfileMenuCells.MINIS_ICONS));
        String report = String.join(" ", HookStatus.report());
        assertTrue(report, report.contains("profile menu minis icons"));
    }

    @Test public void theMinisIconsRowSitsBesideBalanceAndNamesTheEntryItKeeps() {
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            SettingsStatus.profileShortcutsEnabled = true;
            SettingsStatus.profileMenuCellsEnabled = true;
            Preference row = build(activity).findPreference(Settings.HIDE_PROFILE_MENU_MINIS_ICONS.key);
            assertNotNull(row);
            assertEquals("Hide the TikTok Minis icons in the profile menu", String.valueOf(row.getTitle()));
            String summary = String.valueOf(row.getSummary());
            assertTrue(summary, summary.contains("TikTok Minis entry") && summary.contains("icons"));
            assertFalse("no restart is asked for", summary.contains("Restart TikTok"));

            SettingsStatus.profileMenuCellsEnabled = false;
            assertNull("the row showed on a build where the menu wasn't hooked",
                    build(activity).findPreference(Settings.HIDE_PROFILE_MENU_MINIS_ICONS.key));
        }
    }

    /**
     * #194: the menu as TikTok lays it out. A slot (with the section's margins) holds the
     * section's card (its background and padding), the card holds a slot for its cell list, and
     * the list holds the cells. When TikTok fills a list with nothing because its only cell was
     * hidden here, the whole section collapses, so no empty sliver is left where Balance was. It
     * comes back once its list keeps a cell again.
     */
    @Test public void aSectionWhoseListLostItsOnlyCellCollapses() {
        try (var controller = Robolectric.buildActivity(android.app.Activity.class).setup()) {
            var activity = controller.get();
            android.widget.LinearLayout menu = new android.widget.LinearLayout(activity);
            android.widget.FrameLayout balanceSlot = new android.widget.FrameLayout(activity);
            android.widget.LinearLayout balanceCard = new android.widget.LinearLayout(activity);
            android.widget.FrameLayout balanceListSlot = new android.widget.FrameLayout(activity);
            android.widget.FrameLayout balanceList = new android.widget.FrameLayout(activity);
            balanceListSlot.addView(balanceList);
            balanceCard.addView(balanceListSlot);
            balanceSlot.addView(balanceCard);
            android.widget.FrameLayout otherSlot = new android.widget.FrameLayout(activity);
            android.widget.LinearLayout otherCard = new android.widget.LinearLayout(activity);
            android.widget.FrameLayout otherListSlot = new android.widget.FrameLayout(activity);
            android.widget.FrameLayout otherList = new android.widget.FrameLayout(activity);
            android.widget.FrameLayout loading = new android.widget.FrameLayout(activity);
            otherListSlot.addView(otherList);
            otherCard.addView(otherListSlot);
            otherCard.addView(loading);
            otherSlot.addView(otherCard);
            menu.addView(balanceSlot);
            menu.addView(otherSlot);
            activity.setContentView(menu);

            ProfileMenuCells.section(balanceCard);
            ProfileMenuCells.section(otherCard);
            ProfileMenuCells.section(otherCard);
            assertEquals("the card's slot", balanceSlot, ProfileMenuCells.slotOf(balanceCard));
            assertEquals("a section that isn't alone in its parent is its own slot", menu, ProfileMenuCells.slotOf(menu.getChildAt(0)).getParent());

            Settings.HIDE_PROFILE_MENU_BALANCE.save(true);
            fill(balanceList, ProfileMenuCells.BALANCE);
            assertEquals("the emptied section is gone, margins and all", GONE, balanceSlot.getVisibility());
            fill(otherList, "content_section_cell_activity_center");
            assertEquals("a section with a cell stays", VISIBLE, otherSlot.getVisibility());

            fill(balanceList, ProfileMenuCells.BALANCE, "content_section_cell_wallet");
            assertEquals("a list that keeps another cell keeps its section", VISIBLE, balanceSlot.getVisibility());
            fill(balanceList, ProfileMenuCells.BALANCE);
            assertEquals(GONE, balanceSlot.getVisibility());
            Settings.HIDE_PROFILE_MENU_BALANCE.save(false);
            fill(balanceList, ProfileMenuCells.BALANCE);
            assertEquals("both switches off, TikTok's own menu", VISIBLE, balanceSlot.getVisibility());

            fill(otherList, "!content_section_cell_wallet");
            assertEquals("a list TikTok left empty itself is TikTok's to show", VISIBLE, otherSlot.getVisibility());
            Settings.HIDE_PROFILE_MENU_MINIS_ICONS.save(true);
            fill(otherList, ProfileMenuCells.MINIS_ICONS);
            assertEquals("a section with something else showing stays", VISIBLE, otherSlot.getVisibility());

            otherSlot.setVisibility(GONE);
            fill(otherList, "content_section_cell_activity_center");
            assertEquals("a slot TikTok hid itself stays hidden", GONE, otherSlot.getVisibility());

            String report = String.join(" ", HookStatus.report());
            assertTrue(report, report.contains("profile menu sections"));
        }
    }

    /** TikTok can fill a section's list before the section is in the menu. It collapses once it is. */
    @Test public void aListFilledBeforeItsSectionIsShownCollapsesOnceShown() {
        try (var controller = Robolectric.buildActivity(android.app.Activity.class).setup()) {
            var activity = controller.get();
            android.widget.LinearLayout menu = new android.widget.LinearLayout(activity);
            menu.addView(new android.widget.FrameLayout(activity));
            activity.setContentView(menu);
            android.widget.FrameLayout slot = new android.widget.FrameLayout(activity);
            android.widget.LinearLayout card = new android.widget.LinearLayout(activity);
            android.widget.FrameLayout list = new android.widget.FrameLayout(activity);
            card.addView(list);
            slot.addView(card);
            ProfileMenuCells.section(card);

            Settings.HIDE_PROFILE_MENU_BALANCE.save(true);
            android.widget.FrameLayout detached = new android.widget.FrameLayout(activity);
            fill(detached, ProfileMenuCells.BALANCE);
            card.removeView(list);
            card.addView(detached);
            menu.addView(slot);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(GONE, slot.getVisibility());
        }
    }

    /**
     * #194, the black menu on 48.0.2: with Balance hidden, TikTok lays the sections out once while
     * their cell lists are still hidden, before the cells arrive. A section that never lost a cell
     * must not collapse then. A collapsed slot is never laid out again, so its cells never showed
     * and the whole menu stayed black.
     */
    @Test public void aSectionThatLostNoCellStaysWhileItsCellsLoad() {
        try (var controller = Robolectric.buildActivity(android.app.Activity.class).setup()) {
            var activity = controller.get();
            android.widget.LinearLayout menu = new android.widget.LinearLayout(activity);
            android.widget.FrameLayout[] slots = new android.widget.FrameLayout[3];
            android.widget.FrameLayout[] lists = new android.widget.FrameLayout[3];
            for (int i = 0; i < slots.length; i++) {
                slots[i] = new android.widget.FrameLayout(activity);
                android.widget.LinearLayout card = new android.widget.LinearLayout(activity);
                lists[i] = new android.widget.FrameLayout(activity);
                lists[i].addView(new android.widget.FrameLayout(activity));
                card.addView(lists[i]);
                slots[i].addView(card);
                menu.addView(slots[i]);
            }
            activity.setContentView(menu);
            for (android.widget.FrameLayout slot : slots) ProfileMenuCells.section(slot);

            Settings.HIDE_PROFILE_MENU_BALANCE.save(true);
            for (android.widget.FrameLayout list : lists) list.setVisibility(GONE);
            menu.getViewTreeObserver().dispatchOnGlobalLayout();
            for (int i = 0; i < slots.length; i++) {
                assertEquals("section " + i + " lost no cell", VISIBLE, slots[i].getVisibility());
            }

            fill(((android.view.ViewGroup) lists[0]).getChildAt(0), ProfileMenuCells.BALANCE);
            fill(((android.view.ViewGroup) lists[1]).getChildAt(0), "content_section_cell_activity_center");
            fill(((android.view.ViewGroup) lists[2]).getChildAt(0), "content_section_cell_settings");
            for (android.widget.FrameLayout list : lists) list.setVisibility(VISIBLE);
            menu.getViewTreeObserver().dispatchOnGlobalLayout();
            assertEquals("Balance's section goes", GONE, slots[0].getVisibility());
            assertEquals(VISIBLE, slots[1].getVisibility());
            assertEquals(VISIBLE, slots[2].getVisibility());
        }
    }

    /**
     * TikTok filling one list: it asks about each cell (the patch asks {@link ProfileMenuCells#hide}
     * first), then answers. A cell id starting with "!" is one TikTok leaves out itself.
     */
    private static void fill(android.view.View list, String... cells) {
        for (String cell : cells) {
            boolean tiktokDrops = cell.startsWith("!");
            String id = tiktokDrops ? cell.substring(1) : cell;
            boolean hidden = ProfileMenuCells.hide(id);
            ProfileMenuCells.cellAnswered(!hidden && !tiktokDrops);
        }
        ProfileMenuCells.listFilled(list);
    }

    private static ProfileComponents node(String name, ProfileComponents... children) {
        ProfileComponents node = new ProfileComponents();
        node.componentName = name;
        node.components = children.length == 0 ? null : new ArrayList<>(Arrays.asList(children));
        return node;
    }

    /**
     * #194 on the newer, server-built menu some accounts get: TikTok builds the sections, then each
     * section's cells, from lists its server sent. Balance goes, and so does its Assets section,
     * which held nothing else, while TikTok's own lists stay as they were.
     */
    @Test public void theNewerMenuLeavesOutBalanceAndTheSectionItEmptied() {
        ProfileComponents balance = node(ProfileMenuCells.BALANCE);
        ProfileComponents assets = node("content_section_assets", balance);
        ProfileComponents activity = node("content_section_cell_activity_center");
        ProfileComponents offline = node("content_section_cell_offline_video");
        ProfileComponents tools = node("content_section_personal_tools", activity, offline);
        List<Object> sections = new ArrayList<>(Arrays.asList(assets, tools));

        assertSame("off, TikTok builds from its own list", sections, ProfileMenuCells.components(sections));

        Settings.HIDE_PROFILE_MENU_BALANCE.save(true);
        assertEquals("the Assets section held only Balance", List.of(tools), ProfileMenuCells.components(sections));
        assertEquals("TikTok's own list is left as it was", List.of(assets, tools), sections);
        assertSame("a section that kept every cell builds from its own list",
                tools.components, ProfileMenuCells.components(tools.components));

        // Balance beside another cell: the section stays and only Balance goes from its cells.
        ProfileComponents wallet = node("content_section_cell_wallet");
        ProfileComponents mixed = node("content_section_assets", wallet, balance);
        assertEquals(List.of(mixed), ProfileMenuCells.components(new ArrayList<>(List.of(mixed))));
        assertEquals(List.of(wallet), ProfileMenuCells.components(mixed.components));

        // #230: the Minis icon card goes and the Minis entry stays.
        ProfileComponents minis = node("content_section_cell_tiktok_minis");
        ProfileComponents icons = node(ProfileMenuCells.MINIS_ICONS);
        Settings.HIDE_PROFILE_MENU_MINIS_ICONS.save(true);
        assertEquals(List.of(minis), ProfileMenuCells.components(new ArrayList<>(List.of(minis, icons))));

        String report = String.join(" ", HookStatus.report());
        assertTrue(report, report.contains("profile menu sections"));

        PausedProcess.set(true);
        assertSame("paused, TikTok's own menu", sections, ProfileMenuCells.components(sections));
    }

    /** The profile header's lists go through the same place, and a list with no hidden cell passes as it is. */
    @Test public void aListWithNoHiddenCellPassesUntouched() {
        Settings.HIDE_PROFILE_MENU_BALANCE.save(true);
        Settings.HIDE_PROFILE_MENU_MINIS_ICONS.save(true);
        List<Object> header = new ArrayList<>(Arrays.asList(
                node("advanced_feature", node("advanced_feature_tiktok_studio")), node("bio"), "not a component"));
        assertSame(header, ProfileMenuCells.components(header));
        assertNull(ProfileMenuCells.components(null));
        List<Object> empty = new ArrayList<>();
        assertSame(empty, ProfileMenuCells.components(empty));
        // A section that came with no cells is TikTok's to show or not.
        List<Object> bare = new ArrayList<>(List.of(node("content_section_assets")));
        assertSame(bare, ProfileMenuCells.components(bare));
        // A section holding something that isn't a component stays.
        ProfileComponents odd = node("content_section_assets", node(ProfileMenuCells.BALANCE));
        odd.components.add("not a component");
        List<Object> withOdd = new ArrayList<>(List.of(odd));
        assertSame(withOdd, ProfileMenuCells.components(withOdd));
    }

    private static ProfileComponents opening(String name, String url) {
        ProfileComponents node = node(name);
        node.componentId = "content_section_cell_base_item";
        Action action = new Action();
        action.type = "router";
        action.router = new Action.RouterInfo();
        action.router.url = url;
        node.actions = new ArrayList<>(List.of(action));
        return node;
    }

    /**
     * #194 again: Balance came back as "Wallet". TikTok's server names the cells, so whatever id
     * the row has, a menu cell that opens the wallet goes with Balance, and so does the section it
     * leaves empty. Get Coins, the profile header and every other page stay.
     */
    @Test public void aRenamedBalanceRowIsKnownByThePageItOpens() {
        String walletPage = "aweme://webview/?url="
                + "https%3A%2F%2Finapp.tiktokv.com%2Ffalcon%2Fmain%2Fwallet%2Frecharge%3Fflag%3D%252Fwallet%252Fhome";
        ProfileComponents wallet = opening("content_section_cell_my_wallet", walletPage);
        ProfileComponents assets = node("content_section_assets", wallet);
        ProfileComponents coins = opening("content_section_cell_get_coins",
                "https://inapp.tiktokv.com/falcon/webcast_mt/page/wallet_v2/recharge/index.html?flag=/wallet/recharge");
        ProfileComponents activity = opening("content_section_cell_activity_center", "aweme://activity_center/home");
        ProfileComponents tools = node("content_section_personal_tools", coins, activity);
        List<Object> sections = new ArrayList<>(Arrays.asList(assets, tools));

        assertSame("off, the Wallet row stays", sections, ProfileMenuCells.components(sections));
        Settings.HIDE_PROFILE_MENU_MINIS_ICONS.save(true);
        assertSame("the Minis switch leaves it too", sections, ProfileMenuCells.components(sections));

        Settings.HIDE_PROFILE_MENU_BALANCE.save(true);
        assertEquals("the Wallet section held only Wallet", List.of(tools), ProfileMenuCells.components(sections));
        assertEquals(List.of(), ProfileMenuCells.components(assets.components));
        assertSame("Get Coins and the other cells stay", tools.components, ProfileMenuCells.components(tools.components));
        assertEquals("TikTok's own list is left as it was", List.of(assets, tools), sections);

        // Beside a cell that stays, only the Wallet row goes.
        ProfileComponents mixed = node("content_section_assets", activity, wallet);
        assertEquals(List.of(mixed), ProfileMenuCells.components(new ArrayList<>(List.of(mixed))));
        assertEquals(List.of(activity), ProfileMenuCells.components(mixed.components));

        // The sheet some accounts get names its Balance row by TikTok's own id.
        ProfileComponents sheetBalance = node(ProfileMenuCells.SEMI_POP_BALANCE);
        ProfileComponents sheetSettings = node("settings_semi_pop_up_settings_and_privacy");
        assertEquals(List.of(sheetSettings),
                ProfileMenuCells.components(new ArrayList<>(List.of(sheetBalance, sheetSettings))));
        assertTrue(ProfileMenuCells.hide("settings_semi_pop_up_balance"));

        // The header isn't the menu: its entries stay wherever they go.
        ProfileComponents headerBalance = opening("advanced_feature_balance", walletPage);
        headerBalance.componentId = "advanced_feature_item";
        List<Object> header = new ArrayList<>(List.of(headerBalance));
        assertSame(header, ProfileMenuCells.components(header));

        // An action that opens no page, or isn't one, leaves the cell alone.
        ProfileComponents sheet = node("content_section_cell_qr_code");
        Action noRoute = new Action();
        noRoute.type = "sheet";
        sheet.actions = new ArrayList<>(Arrays.asList(noRoute, "not an action", null));
        List<Object> odd = new ArrayList<>(List.of(sheet));
        assertSame(odd, ProfileMenuCells.components(odd));

        // The report counts names, not lists them: "cell hidden" from the sheet's row, and the
        // wallet cell found by the page it opens.
        String report = String.join(" ", HookStatus.report());
        assertTrue(report, report.contains("profile menu balance: 2 found, 0 missing"));

        PausedProcess.set(true);
        assertSame("paused, TikTok's own menu", sections, ProfileMenuCells.components(sections));
    }

    @Test public void aPausedHushfeedLeavesTheMenuAlone() {
        Settings.HIDE_PROFILE_MENU_BALANCE.save(true);
        PausedProcess.set(true);
        assertFalse(ProfileMenuCells.hide(ProfileMenuCells.BALANCE));
        PausedProcess.set(false);
        assertTrue(ProfileMenuCells.hide(ProfileMenuCells.BALANCE));
    }

    @Test public void theRowIsOnTheAppPageOnlyWhereTheMenuWasHooked() {
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);

            SettingsStatus.profileShortcutsEnabled = true;
            assertNull("the row showed on a build where the menu wasn't hooked",
                    build(activity).findPreference(Settings.HIDE_PROFILE_MENU_BALANCE.key));

            SettingsStatus.profileMenuCellsEnabled = true;
            assertTrue(ExtensionPreferenceCategory.isAvailable());
            Preference row = build(activity).findPreference(Settings.HIDE_PROFILE_MENU_BALANCE.key);
            assertNotNull(row);
            assertEquals(TITLE, String.valueOf(row.getTitle()));
            String summary = String.valueOf(row.getSummary());
            assertTrue(summary, summary.contains("Balance") && summary.contains("coins"));
            assertFalse("no restart is asked for", summary.contains("Restart TikTok"));
        }
    }

    private static PreferenceScreen build(PreferenceActivity activity) {
        PreferenceScreen screen = activity.getPreferenceManager().createPreferenceScreen(activity);
        new ExtensionPreferenceCategory(activity, screen);
        return screen;
    }
}
