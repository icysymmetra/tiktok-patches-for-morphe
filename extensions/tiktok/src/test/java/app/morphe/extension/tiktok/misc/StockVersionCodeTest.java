package app.morphe.extension.tiktok.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Process;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowProcess;

import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.privacy.StoreIdentity;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * Hide Play Store update offer's stock version code (#506): TikTok's own package reads as the code
 * it was patched from while the installed package keeps the raised one, and any other package, and
 * a build without the patch, reads as it always did.
 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 28)
@SuppressWarnings("deprecation")
public class StockVersionCodeTest {
    /** TikTok 48.1.3's code, as the patch reads it from the manifest. */
    private static final int STOCK = 2024801030;

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private Context context;
    private int unpatchedStock;
    private int originalUid;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        unpatchedStock = StockVersionCode.stock;
        originalUid = Process.myUid();
        StockVersionCode.stock = STOCK;
    }

    @After public void tearDown() {
        StockVersionCode.stock = unpatchedStock;
        ShadowProcess.setUid(originalUid);
        Settings.STORE_IDENTITY.save(Settings.STORE_IDENTITY.defaultValue);
    }

    @Test public void theUnpatchedStubHasNoStockCode() {
        assertEquals(0, unpatchedStock);
    }

    @Test public void tikTokReadsItsOwnPackageAsTheStockBuild() {
        PackageInfo installed = ownPackage(StockVersionCode.RAISED);
        PackageInfo read = StockVersionCode.restore(installed);
        assertNotNull(read);
        assertEquals(STOCK, read.versionCode);
        assertEquals(STOCK, read.getLongVersionCode());
        assertEquals(context.getPackageName(), read.packageName);
        assertEquals("48.1.3", read.versionName);
        // What the PackageManager handed over, which Android can share with later callers, is left
        // with the raised code.
        assertNotSame(installed, read);
        assertEquals(StockVersionCode.RAISED, installed.versionCode);
    }

    @Test public void anotherPackageIsHandedBackAsItWas() {
        PackageInfo other = packageInfo("com.example.other", Process.myUid() + 1, StockVersionCode.RAISED);
        assertSame(other, StockVersionCode.restore(other));
        assertEquals(StockVersionCode.RAISED, other.versionCode);
    }

    @Test public void withoutThePatchTikTokReadsWhatIsInstalled() {
        StockVersionCode.stock = 0;
        PackageInfo installed = ownPackage(StockVersionCode.RAISED);
        assertSame(installed, StockVersionCode.restore(installed));
        assertEquals(StockVersionCode.RAISED, installed.versionCode);
    }

    @Test public void aCodeThePatchDidNotWriteIsLeftAlone() {
        PackageInfo installed = ownPackage(STOCK + 10);
        assertSame(installed, StockVersionCode.restore(installed));
        assertEquals(STOCK + 10, installed.versionCode);
    }

    @Test public void aMissingPackageStaysMissing() {
        assertNull(StockVersionCode.restore(null));
    }

    @Test public void aPackageManagerReadOfTikTokComesBackStockAndTheInstallKeepsTheRaisedCode() throws Exception {
        PackageManager manager = installRaised();
        PackageInfo read = StockVersionCode.restore(manager.getPackageInfo(context.getPackageName(), 0));
        assertNotNull(read);
        assertEquals(STOCK, read.getLongVersionCode());
        assertEquals(StockVersionCode.RAISED, manager.getPackageInfo(context.getPackageName(), 0).versionCode);
    }

    /** Look like the store app answers its reads before TikTok's lookup runs, so it reads stock itself. */
    @Test public void theStoreCertificateAnswerCarriesTheStockCodeToo() throws Exception {
        Settings.STORE_IDENTITY.save(true);
        PackageManager manager = installRaised();
        // Not GET_SIGNATURES alone, which StoreIdentity caches across tests.
        PackageInfo info = StoreIdentity.packageInfo(manager, context.getPackageName(),
                PackageManager.GET_SIGNATURES | PackageManager.GET_META_DATA);
        assertNotNull("a read of its own certificate should be answered", info);
        assertEquals(STOCK, info.versionCode);
        assertEquals(1, info.signatures.length);
        assertEquals(StockVersionCode.RAISED, manager.getPackageInfo(context.getPackageName(), 0).versionCode);
    }

    /** TikTok installed with the raised code, and this process running as it. */
    private PackageManager installRaised() throws Exception {
        PackageManager manager = context.getPackageManager();
        shadowOf(manager).installPackage(ownPackage(StockVersionCode.RAISED));
        ShadowProcess.setUid(manager.getPackageInfo(context.getPackageName(), 0).applicationInfo.uid);
        return manager;
    }

    private PackageInfo ownPackage(int versionCode) {
        PackageInfo info = packageInfo(context.getPackageName(), Process.myUid(), versionCode);
        ApplicationInfo application = new ApplicationInfo(context.getApplicationInfo());
        application.uid = Process.myUid();
        info.applicationInfo = application;
        return info;
    }

    private static PackageInfo packageInfo(String packageName, int uid, int versionCode) {
        PackageInfo info = new PackageInfo();
        info.packageName = packageName;
        info.versionName = "48.1.3";
        info.setLongVersionCode(versionCode);
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = packageName;
        info.applicationInfo.uid = uid;
        return info;
    }
}
