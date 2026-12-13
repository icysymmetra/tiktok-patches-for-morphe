package app.morphe.extension.tiktok.follow;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import app.morphe.extension.shared.diagnostics.DiagnosticRedactor;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

/**
 * What the diagnostics say about TikTok's puzzle check (#612): which requests and pages are the
 * puzzle's, read off 48.1.3's dex, and the lines a feature leaves when it lets one through or
 * changes something the check sees, in the log and the export's WHAT TIKTOK ANSWERED section.
 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 28)
public class VerifyTrafficTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before public void reset() {
        VerifyTraffic.resetForTests();
        TikTokAnswers.INSTANCE.clear();
        ShadowLog.clear();
    }

    @After public void restore() {
        VerifyTraffic.resetForTests();
        TikTokAnswers.INSTANCE.clear();
        SettingsStatus.storeIdentityEnabled = false;
        SettingsStatus.resourceGovernorEnabled = false;
        SettingsStatus.devicePrivacyGuardEnabled = false;
        Settings.STORE_IDENTITY.save(Settings.STORE_IDENTITY.defaultValue);
        Settings.BLOCK_MOTION_SENSORS.save(Settings.BLOCK_MOTION_SENSORS.defaultValue);
        Settings.HIDE_ROOT.save(Settings.HIDE_ROOT.defaultValue);
    }

    @Test public void thePuzzlesPathsAndTheSecuritySdksAreKnownAndNothingElse() {
        for (String path : new String[]{"/captcha/get", "/captcha/verify", "captcha/feedback",
                "/verifycenter/ttcaptcha", "/vc/setting", "vc/setting", "/ms/get_seed", "/ms/dyn/task",
                "/ms/dyn/check", "/ms/dyn/report", "/ri/report", "/sdi/get_token", "//captcha/get"}) {
            assertTrue(path, VerifyTraffic.isVerifyPath(path));
        }
        for (String path : new String[]{null, "", "/", "/aweme/v1/feed/", "/passport/user/login/",
                "/captchas", "/vcx/setting", "/ms/other", "/webcast/feed/", "/aweme/v1/captcha/get"}) {
            assertFalse(String.valueOf(path), VerifyTraffic.isVerifyPath(path));
        }
    }

    @Test public void theVerifyAndSecurityHostsAreKnownAndLookalikesAreNot() {
        for (String host : new String[]{"verification-va.tiktokv.com", "verification-i18n.tiktokv.com",
                "verify-sg.tiktokv.com", "rc-verification-va.tiktokv.com", "rc-verification.tiktokv.eu",
                "rc-verification16-normal-useast5.tiktokv.us", "verification16-normal-useast8.tiktokv.us",
                "verification-va-useast2a.byteoversea.com", "verify-sg.byteoversea.com",
                "mssdk-va.tiktokv.com", "mssdk-sg.tiktokv.com", "mssdk-boot.tiktokv.com",
                "MSSDK-VA.TIKTOKV.COM."}) {
            assertTrue(host, VerifyTraffic.isVerifyHost(host));
        }
        for (String host : new String[]{null, "", "api16-normal-c-useast1a.tiktokv.com",
                "log16-normal-c-useast1a.tiktokv.com", "verification-va.tiktokv.com.example.com",
                "verify-sg.example.com", "www.tiktok.com", "tiktokv.com", "averification-va.tiktokv.com"}) {
            assertFalse(String.valueOf(host), VerifyTraffic.isVerifyHost(host));
        }
    }

    @Test public void thePuzzlesPagesAreKnown() {
        for (String page : new String[]{
                "https://www.tiktok.com/verifycenter/ttcaptcha/",
                "https://lf16-cdn-tos.tiktokcdn-us.com/obj/static-tx/oec-captcha-ttweb/captcha/ttp/3.0.69/2.0.0.790/index.html",
                "https://sf16-website-login.neutral.ttwstatic.com/obj/tiktok_web_login_static/oec-captcha-ttweb/captcha/va/3.0.69/1.0.0.862/index.html",
                "https://sf16-website-login.neutral.tiktokcdn-eu.com/obj/tiktok_web_login_static_eu/oec-captcha-ttweb/captcha/in/3.0.69/1.0.0.862/index.html",
                "https://rc-verification-va.tiktokv.com/",
                "https://verify-sg.tiktokv.com"}) {
            assertTrue(page, VerifyTraffic.isVerifyPage(page));
        }
        for (String page : new String[]{null, "", "https://www.tiktok.com/foryou",
                "https://inapp.tiktokv.com/tpp/inapp/watch_history", "aweme://detail/1",
                "https://www.tiktok.com/search?q=/verifycenter/"}) {
            assertFalse(String.valueOf(page), VerifyTraffic.isVerifyPage(page));
        }
    }

    @Test public void eachLineIsLoggedOnceAndReachesTheExport() {
        assertTrue("nothing seen, nothing said", TikTokAnswers.INSTANCE.lines().isEmpty());

        VerifyTraffic.letThrough("A let a puzzle request through");
        VerifyTraffic.letThrough("A let a puzzle request through");
        VerifyTraffic.changed("B changed what the check sees");

        assertEquals(List.of("Puzzle check: A let a puzzle request through",
                "Puzzle check: B changed what the check sees"), puzzleLog());
        List<String> lines = TikTokAnswers.INSTANCE.lines();
        assertTrue(lines.toString(), lines.containsAll(List.of(
                "puzzle check, let through: A let a puzzle request through",
                "puzzle check, changed: B changed what the check sees")));
        assertTrue(lines.get(lines.size() - 1).startsWith("android: "));
    }

    @Test public void theFirstPuzzleRequestNamesTheFeaturesInPlayOnce() {
        SettingsStatus.storeIdentityEnabled = true;
        Settings.STORE_IDENTITY.save(true);
        SettingsStatus.resourceGovernorEnabled = true;
        Settings.BLOCK_MOTION_SENSORS.save(true);
        SettingsStatus.devicePrivacyGuardEnabled = true;
        Settings.HIDE_ROOT.save(false);

        VerifyTraffic.seenRequest();
        VerifyTraffic.seenRequest();
        VerifyTraffic.seenRequest();

        List<String> lines = VerifyTraffic.reportLines();
        assertEquals("puzzle and security requests since TikTok started: 3", lines.get(0));
        assertTrue(lines.toString(), lines.contains("puzzle check, changed: Pass TikTok's install checks "
                + "tells TikTok's security check it came from the store"));
        assertTrue(lines.toString(), lines.contains("puzzle check, changed: Block motion sensors keeps the "
                + "motion sensors from TikTok's security check while no puzzle is open"));
        for (String line : lines) {
            assertEquals("the export's redaction leaves it whole", line, DiagnosticRedactor.redact(line));
            assertFalse("a switch that's off: " + line, line.contains("Hide root"));
            assertFalse("no proxy was put in place: " + line, line.contains("proxy"));
        }
        List<String> logged = puzzleLog();
        assertEquals(logged.toString(), new java.util.HashSet<>(logged).size(), logged.size());
    }

    private static List<String> puzzleLog() {
        List<String> lines = new ArrayList<>();
        for (ShadowLog.LogItem log : ShadowLog.getLogs()) {
            if (log.msg != null && log.msg.contains("Puzzle check: ")) {
                lines.add(log.msg.substring(log.msg.indexOf("Puzzle check: ")));
            }
        }
        return lines;
    }
}
