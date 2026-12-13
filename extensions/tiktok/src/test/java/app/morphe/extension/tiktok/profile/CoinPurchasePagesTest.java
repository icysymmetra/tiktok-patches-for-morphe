package app.morphe.extension.tiktok.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;

import com.bytedance.hybrid.spark.SparkContext;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;

/** Hide coin purchases (#565): which pages close, and only with the switch on. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 28, qualifiers = "en")
public class CoinPurchasePagesTest {
    private static final String GET_COINS =
            "https://inapp.tiktokv.com/falcon/webcast_mt/page/wallet_v2/recharge/index.html?flag=/wallet/recharge&enter_from=balance";
    private static final String BALANCE =
            "https://inapp.tiktokv.com/falcon/webcast_mt/page/wallet_v2/recharge/index.html?flag=/wallet/home";
    /** The two pages as 48.0.4 opened them on the S22, each in an sslocal://webview link. */
    private static final String GET_COINS_4804 = "https://inapp.tiktokv.com/web-inapp/unified-wallet/coin/iap";
    private static final String BALANCE_4804 = "https://inapp.tiktokv.com/web-inapp/wallet-main/balance";

    /** SparkActivity's shape as far as the extension reads it: a SparkContext field on the page. */
    public static final class SparkPage extends Activity {
        public SparkContext context = new SparkContext();
    }

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private ActivityController<SparkPage> owner;
    private boolean previous;

    @Before
    public void setUp() {
        previous = Settings.HIDE_COIN_PURCHASES.get();
        owner = Robolectric.buildActivity(SparkPage.class).setup();
    }

    @After
    public void tearDown() {
        Settings.HIDE_COIN_PURCHASES.save(previous);
        owner.destroy();
    }

    @Test
    public void theGetCoinsPageAndItsDeepLinkWrapAreCoinPurchasePages() {
        assertTrue(CoinPurchasePages.isCoinPurchasePage(GET_COINS));
        assertTrue(CoinPurchasePages.isCoinPurchasePage(
                "https://www.tiktok.com/falcon/webcast_mt/page/wallet_v2/recharge/index.html"));
        // GET_COINS percent-encoded inside TikTok's own deep link.
        assertTrue(CoinPurchasePages.isCoinPurchasePage("aweme://webview/?url="
                + "https%3A%2F%2Finapp.tiktokv.com%2Ffalcon%2Fwebcast_mt%2Fpage%2Fwallet_v2%2Frecharge%2Findex.html"
                + "%3Fflag%3D%2Fwallet%2Frecharge%26enter_from%3Dbalance&hide_nav_bar=1"));
        // Encoded twice over: the inner page's own flag was already encoded.
        assertTrue(CoinPurchasePages.isCoinPurchasePage("sslocal://webcast_webview?url="
                + "https%3A%2F%2Fwebcast.tiktokv.us%2Ffalcon%2Flive_web%2Frecharge%2F%3Fflag%3D%252Fwallet%252Frecharge"));
    }

    /** 48.0.4's Get Coins is the unified wallet's coin store, with no recharge folder or flag. */
    @Test
    public void theUnifiedWalletCoinStoreIsACoinPurchasePage() {
        assertTrue(CoinPurchasePages.isCoinPurchasePage(GET_COINS_4804));
        assertTrue(CoinPurchasePages.isCoinPurchasePage(GET_COINS_4804 + "?enter_from=balance#top"));
        assertTrue(CoinPurchasePages.isCoinPurchasePage("sslocal://webview?url="
                + "https%3A%2F%2Finapp.tiktokv.com%2Fweb-inapp%2Funified-wallet%2Fcoin%2Fiap%3Fenter_from%3Dbalance"));

        assertFalse("Balance", CoinPurchasePages.isCoinPurchasePage(BALANCE_4804));
        assertFalse(CoinPurchasePages.isCoinPurchasePage("sslocal://webview?url="
                + "https%3A%2F%2Finapp.tiktokv.com%2Fweb-inapp%2Fwallet-main%2Fbalance"));
        assertFalse("the email notice", CoinPurchasePages.isCoinPurchasePage(
                "https://inapp.tiktokv.com/web-inapp/unified-wallet/iap/open-email-notification"));
        assertFalse(CoinPurchasePages.isCoinPurchasePage("https://inapp.tiktokv.com/web-inapp/unified-wallet/trampoline"));
        assertFalse(CoinPurchasePages.isCoinPurchasePage("https://inapp.tiktokv.com/web-inapp/unified-wallet/coin"));
        assertFalse("another site", CoinPurchasePages.isCoinPurchasePage("https://example.com/web-inapp/unified-wallet/coin/iap"));

        assertTrue("48.0.4's Balance page is the wallet", CoinPurchasePages.isWalletPage(BALANCE_4804));
        assertFalse("Get Coins sells coins", CoinPurchasePages.isWalletPage(GET_COINS_4804));
    }

    @Test
    public void balanceOtherPagesAndOtherSitesStayOpen() {
        assertFalse(CoinPurchasePages.isCoinPurchasePage(BALANCE));
        assertFalse(CoinPurchasePages.isCoinPurchasePage(
                "https://inapp.tiktokv.com/falcon/webcast_mt/page/wallet_v2/recharge/index.html?flag=/wallet/transactions"));
        assertFalse(CoinPurchasePages.isCoinPurchasePage("https://inapp.tiktokv.com/falcon/webcast_mt/page/gift_gallery/index.html"));
        assertFalse(CoinPurchasePages.isCoinPurchasePage("https://example.com/recharge/index.html"));
        assertFalse(CoinPurchasePages.isCoinPurchasePage("https://tiktokv.com.example.com/recharge/"));
        assertFalse(CoinPurchasePages.isCoinPurchasePage("https://inapp.tiktokv.com/recharged/index.html"));
        assertFalse(CoinPurchasePages.isCoinPurchasePage(null));
        assertFalse(CoinPurchasePages.isCoinPurchasePage(""));
    }

    /** #194: the wallet is the page Balance opens, so a renamed Balance row is known by it. */
    @Test
    public void theWalletIsThePageBalanceOpensAndNotGetCoins() {
        assertTrue(CoinPurchasePages.isWalletPage(BALANCE));
        // The link 48.0.4 built for Balance, with the page's flag encoded twice over.
        assertTrue(CoinPurchasePages.isWalletPage("aweme://webview/?url=https%3A%2F%2Finapp.tiktokv.com%2Ffalcon%2Fmain"
                + "%2Fwallet%2Frecharge%3Fhide_status_bar%3D0%26flag%3D%252Fwallet%252Fhome%26entry%3Dsettings"));
        assertTrue(CoinPurchasePages.isWalletPage("https://www.tiktok.com/falcon/webcast_mt/page/wallet_v2/index.html"));
        assertTrue(CoinPurchasePages.isWalletPage("aweme://pipo/wallet/entry?enter_from=profile"));
        assertTrue(CoinPurchasePages.isWalletPage(" sslocal://wallet/home "));

        assertFalse("Get Coins sells coins", CoinPurchasePages.isWalletPage(GET_COINS));
        assertFalse(CoinPurchasePages.isWalletPage(
                "https://inapp.tiktokv.com/falcon/webcast_mt/page/wallet_v2/recharge/index.html"));
        assertFalse("another site", CoinPurchasePages.isWalletPage("https://example.com/wallet/home"));
        assertFalse(CoinPurchasePages.isWalletPage("aweme://webview/?url=https%3A%2F%2Fexample.com%2Fwallet%2Fhome"));
        assertFalse("creator earnings", CoinPurchasePages.isWalletPage("aweme://pipo/creator_wallet/entry"));
        assertFalse(CoinPurchasePages.isWalletPage("aweme://pipo/refund_wallet/entry/silent"));
        assertFalse(CoinPurchasePages.isWalletPage("https://inapp.tiktokv.com/falcon/webcast_mt/page/gift_gallery/index.html"));
        assertFalse(CoinPurchasePages.isWalletPage("aweme://webview/?url=&from=wallet"));
        assertFalse(CoinPurchasePages.isWalletPage("aweme://user/profile?walletless=1"));
        assertFalse(CoinPurchasePages.isWalletPage("wallet/home"));
        assertFalse(CoinPurchasePages.isWalletPage(null));
    }

    @Test
    public void theLogNamesThePageAndItsRouteButNoTokens() {
        assertEquals("https://inapp.tiktokv.com/falcon/webcast_mt/page/wallet_v2/recharge/index.html flag=/wallet/home",
                CoinPurchasePages.pageForLog(BALANCE + "&token=secret123#top"));
        // A deep link logs the page it wraps, not its own query.
        assertEquals("https://inapp.tiktokv.com/falcon/webcast_mt/page/wallet_v2/recharge/index.html flag=/wallet/recharge",
                CoinPurchasePages.pageForLog("aweme://webview/?url="
                        + "https%3A%2F%2Finapp.tiktokv.com%2Ffalcon%2Fwebcast_mt%2Fpage%2Fwallet_v2%2Frecharge%2Findex.html"
                        + "%3Fflag%3D%2Fwallet%2Frecharge%26sec_token%3Dabc&access_key=xyz"));
        assertEquals("https://www.tiktok.com/falcon/live", CoinPurchasePages.pageForLog("https://www.tiktok.com/falcon/live?ticket=1"));
        assertEquals("(no web page)", CoinPurchasePages.pageForLog("aweme://webview/?access_key=xyz"));
        assertEquals("(none)", CoinPurchasePages.pageForLog(null));
    }

    @Test
    public void theGetCoinsPageClosesOnlyWithTheSwitchOn() {
        SparkPage page = owner.get();
        page.context.url = GET_COINS;

        Settings.HIDE_COIN_PURCHASES.save(false);
        assertFalse(CoinPurchasePages.closeSparkPage(page));
        assertFalse(page.isFinishing());

        Settings.HIDE_COIN_PURCHASES.save(true);
        assertTrue(CoinPurchasePages.closeSparkPage(page));
        assertTrue(page.isFinishing());
    }

    @Test
    public void balanceStaysOpenWithTheSwitchOn() {
        SparkPage page = owner.get();
        page.context.fullUrl = BALANCE;
        Settings.HIDE_COIN_PURCHASES.save(true);
        assertFalse(CoinPurchasePages.closeSparkPage(page));
        assertFalse(page.isFinishing());
    }

    @Test
    public void the4804GetCoinsPageClosesAndItsBalanceStaysOpen() {
        Settings.HIDE_COIN_PURCHASES.save(true);
        SparkPage balance = owner.get();
        balance.context.url = "sslocal://webview?url=https%3A%2F%2Finapp.tiktokv.com%2Fweb-inapp%2Fwallet-main%2Fbalance";
        assertFalse(CoinPurchasePages.closeSparkPage(balance));
        assertFalse(balance.isFinishing());

        ActivityController<SparkPage> second = Robolectric.buildActivity(SparkPage.class).setup();
        try {
            SparkPage getCoins = second.get();
            getCoins.context.url = "sslocal://webview?url=https%3A%2F%2Finapp.tiktokv.com%2Fweb-inapp%2Funified-wallet%2Fcoin%2Fiap";
            assertTrue(CoinPurchasePages.closeSparkPage(getCoins));
            assertTrue(getCoins.isFinishing());
        } finally {
            second.destroy();
        }
    }
}
