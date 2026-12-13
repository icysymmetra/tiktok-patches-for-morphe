package app.morphe.extension.tiktok.spoof.sim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.preference.LogBufferManager;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * #415 came back on 0.86.0 with both earlier fixes showing as active, and the report could only
 * say "task canceled" and "native error". With Log diagnostics on, IMAGE LOADS now says which
 * address each picture fetch reached, which resolver gave that address, whether TikTok's route
 * config moved the host, and what the loader said, with no address or signed URL in the text.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ImageRoutesTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Stand-ins for the image loader's kept classes, with the public fields TikTok keeps by name. */
    public static class TaskConfig {
        public final List<String> urls;

        TaskConfig(String... urls) {
            this.urls = Arrays.asList(urls);
        }
    }

    public static class Request {
        public final TaskConfig taskConfig;

        Request(String... urls) {
            taskConfig = new TaskConfig(urls);
        }
    }

    public static class Detail {
        public String url;
        public String remoteIp;
        public int statusCode;
        public int retryCount;
        public long totalTime;
        public long dnsTime;
        public long connectTime;
        public long tlsTime;
        public long waitTime;
        public JSONObject extraInfo;
    }

    public static class Response {
        public final int code;
        public final String desc;
        public final Detail detail;

        Response(int code, String desc, Detail detail) {
            this.code = code;
            this.desc = desc;
            this.detail = detail;
        }
    }

    public static class LoaderError {
        public final int code;
        public final String desc;

        LoaderError(int code, String desc) {
            this.code = code;
            this.desc = desc;
        }
    }

    public static class DnsInfo {
        public int mType;
        public String mIpList;
        public String mErrorStr;

        DnsInfo(int type, String ips, String error) {
            mType = type;
            mIpList = ips;
            mErrorStr = error;
        }
    }

    private static final String COMMON = "p16-common-sign.tiktokcdn.com";
    private static final String P19 = "p19-common-sign.tiktokcdn.com";
    private static final String SG = "p16-sg.tiktokcdn.com";
    private static final String VIDEO = "v16-webapp-prime.tiktok.com";

    private static String url(String host) {
        return "https://" + host + "/tos-alisg-avt-0068/abc~tplv-tiktokx-cropcenter:100:100.heic"
            + "?dr=1&x-expires=1764720000&x-signature=SECRETSIG%3D";
    }

    private static Detail detail(String host, String remote, int status, int retries, long total, JSONObject log) {
        Detail detail = new Detail();
        detail.url = url(host);
        detail.remoteIp = remote;
        detail.statusCode = status;
        detail.retryCount = retries;
        detail.totalTime = total;
        detail.extraInfo = log;
        return detail;
    }

    @Before public void setUp() {
        ImageLoads.resetForTests();
        BaseSettings.DEBUG.resetToDefault();
        Settings.SIM_SPOOF.resetToDefault();
        Settings.SIM_SPOOF_ISO.resetToDefault();
    }

    @After public void tearDown() {
        ImageLoads.resetForTests();
        BaseSettings.DEBUG.resetToDefault();
    }

    /** What the loader saw for one picture host on a phone like the reporter's. */
    private static void loadSomePictures() throws JSONException {
        ImageLoads.requested(new ImageLoadsTest.FetchState(url(COMMON)));
        ImageRoutes.resolved(COMMON, new DnsInfo(0, "203.0.113.5,203.0.113.6", ""));
        ImageRoutes.resolved(COMMON, new DnsInfo(5, "198.51.100.7", null));
        ImageRoutes.resolved(COMMON, new DnsInfo(1, "", "timeout after 3000 ms asking 192.0.2.53"));
        ImageRoutes.backedUp(P19, new DnsInfo(3, "2001:db8::9", null));
        ImageRoutes.resolved(VIDEO, new DnsInfo(0, "192.0.2.80", null));
        ImageRoutes.dispatched(0, url(COMMON), url(COMMON));
        ImageRoutes.dispatched(0, url(COMMON), url(COMMON));
        ImageRoutes.dispatched(0, url(COMMON), "https://p16-common-sign-va.tiktokcdn-us.com/x.heic?x-signature=SIG2");
        ImageRoutes.dispatched(3, url(COMMON), "");
        ImageRoutes.dispatched(0, url(VIDEO), url(VIDEO));

        Request request = new Request(url(COMMON), url(P19), url(SG));
        ImageRoutes.answered(request, new Response(0, "", detail(COMMON, "203.0.113.5:443", 200, 0, 180, null)));
        ImageRoutes.answered(request, new Response(0, "", detail(COMMON, "203.0.113.5:443", 200, 0, 420, null)));
        JSONObject log = new JSONObject()
            .put("err_msg", "connect to " + url(COMMON) + " at 198.51.100.7 timed out")
            .put("trace", new JSONObject().put("hop", "nested stays out"))
            .put("host_ip", "198.51.100.7")
            .put("fail_count", 2);
        ImageRoutes.answered(request, new Response(-10010, "native error", detail(COMMON, "198.51.100.7:443", 0, 2, 15020, log)));
        ImageRoutes.answered(request, new Response(-10010, "native error", detail(P19, "[2001:db8::9]:443", 0, 0, 900, null)));
        ImageRoutes.stopped(request, new LoaderError(-1004, "task canceled"));
        ImageRoutes.stopped(request, new LoaderError(-1004, "task canceled"));
    }

    @Test public void withLogDiagnosticsOnTheReportSaysWhereEachAddressCameFromAndWhatItAnswered() throws JSONException {
        BaseSettings.DEBUG.save(true);
        loadSomePictures();

        List<String> lines = ImageLoads.sectionForTests().lines();
        int from = lines.indexOf("Image loader, with Log diagnostics on:");
        assertTrue(lines.toString(), from > 0);
        assertEquals(Arrays.asList(
            "Image loader, with Log diagnostics on:",
            "Picture loader: TikTok's media loader took 6 picture requests since the app started"
                + " (2 loaded, 2 failed, 2 stopped before an answer)",
            "Address A: IPv4, from the phone's DNS",
            "Address B: IPv4, from the feed's address list",
            "Address C: IPv6, from a backup entry from Google's DNS over HTTPS",
            "Address D: IPv4, from the phone's DNS",
            "Address E: IPv4, from no lookup seen here",
            "Lookup " + COMMON + ": 1 time by the phone's DNS (A, D), 1 time by the feed's address list (B),"
                + " 1 time by TikTok's HTTPDNS, which said timeout after 3000 ms asking address E",
            "Lookup " + P19 + ": 1 time by a backup entry from Google's DNS over HTTPS (C)",
            "Route config " + COMMON + ": kept 2 times, moved to p16-common-sign-va.tiktokcdn-us.com 1 time,"
                + " route lookup timed out 1 time",
            "Loader " + COMMON + " from address A: loaded, 2 times, HTTP 200, 180 to 420 ms",
            "Loader " + COMMON + " from address B: native error (code -10010), 1 time, HTTP 0, up to 2 retries,"
                + " 15020 ms, said err_msg=connect to " + COMMON + " at address B timed out fail_count=2",
            "Loader " + COMMON + ", answered by " + P19 + " from address C: native error (code -10010), 1 time,"
                + " HTTP 0, 900 ms",
            "Loader stopped before an answer, asking " + COMMON + " then " + P19 + ", " + SG
                + ": task canceled (code -1004), 2 times"), lines.subList(from, lines.size()));

        String all = lines.toString();
        for (String secret : new String[]{"203.0.113", "198.51.100", "2001:db8", "192.0.2", "SECRETSIG", "SIG2",
                "x-expires", "tos-alisg", "nested stays out", VIDEO}) {
            assertFalse(secret + " in " + all, all.contains(secret));
        }
    }

    @Test public void theExportedReportKeepsTheLettersAndHosts() throws JSONException {
        BaseSettings.DEBUG.save(true);
        loadSomePictures();

        LogBufferManager.appendEvent(DiagnosticCategory.FEED_AND_NAVIGATION, "Test", "INFO", "something worth reporting");
        String report = LogBufferManager.buildExportText();
        assertTrue(report, report.contains("\nLoader " + COMMON + " from address A: loaded, 2 times, HTTP 200, 180 to 420 ms\n"));
        assertTrue(report, report.contains("\nAddress B: IPv4, from the feed's address list\n"));
        assertFalse(report, report.contains("SECRETSIG") || report.contains("203.0.113"));
    }

    @Test public void withLogDiagnosticsOffNoLoaderLineShows() throws JSONException {
        loadSomePictures();

        List<String> lines = ImageLoads.sectionForTests().lines();
        assertEquals(lines.toString(), "Since the app started: 1 image fetch, 0 failed", lines.get(lines.size() - 2));
        for (String line : lines) {
            assertFalse(line, line.startsWith("Image loader") || line.startsWith("Address ")
                || line.startsWith("Lookup") || line.startsWith("Route config") || line.startsWith("Loader"));
        }
    }

    /** When the loader resolved and routed nothing through Java, the report says so instead of staying quiet. */
    @Test public void aLoaderThatLooksNothingUpSaysSo() {
        BaseSettings.DEBUG.save(true);
        ImageLoads.requested(new ImageLoadsTest.FetchState(url(COMMON)));
        ImageRoutes.stopped(new Request(url(COMMON)), new LoaderError(-1004, "task canceled"));

        List<String> lines = ImageLoads.sectionForTests().lines();
        List<String> loader = lines.subList(lines.indexOf("Image loader, with Log diagnostics on:"), lines.size());
        assertEquals(Arrays.asList(
            "Image loader, with Log diagnostics on:",
            "Picture loader: TikTok's media loader took the 1 picture fetch since the app started"
                + " (0 loaded, 0 failed, 1 stopped before an answer)",
            "Lookups: none of the picture hosts went through the loader's DNS cache",
            "Route config: no picture host went through TikTok's route dispatch",
            "Loader stopped before an answer, asking " + COMMON + ": task canceled (code -1004), 1 time"), loader);
    }

    /**
     * Where TikTok's server leaves the media loader off for pictures, every fetch goes through the
     * regular network stack and none of the loader's hooks hear a thing. The block still prints
     * with Log diagnostics on and says which loader carried the pictures, instead of nothing.
     */
    @Test public void withNoMediaLoaderTheReportSaysTheRegularStackCarriedThePictures() {
        BaseSettings.DEBUG.save(true);
        ImageLoads.requested(new ImageLoadsTest.FetchState(url(COMMON)));
        ImageLoads.requested(new ImageLoadsTest.FetchState(url(P19)));
        ImageRoutes.resolved(VIDEO, new DnsInfo(0, "192.0.2.80", null));
        ImageRoutes.dispatched(0, url(VIDEO), url(VIDEO));

        List<String> lines = ImageLoads.sectionForTests().lines();
        int from = lines.indexOf("Image loader, with Log diagnostics on:");
        assertTrue(lines.toString(), from > 0);
        assertEquals(Arrays.asList(
            "Image loader, with Log diagnostics on:",
            "Picture loader: TikTok's regular network stack carried all 2 picture fetches since the app started,"
                + " and its media loader took none",
            "Lookups: none of the picture hosts went through the loader's DNS cache",
            "Route config: no picture host went through TikTok's route dispatch"), lines.subList(from, lines.size()));
    }

    @Test public void withNothingFetchedTheBlockStillPrintsWithLogDiagnosticsOn() {
        assertEquals(new ArrayList<String>(), ImageLoads.sectionForTests().lines());

        BaseSettings.DEBUG.save(true);
        assertEquals(Arrays.asList(
            "Image loader, with Log diagnostics on:",
            "Picture loader: no picture fetch has gone out since the app started",
            "Lookups: none of the picture hosts went through the loader's DNS cache",
            "Route config: no picture host went through TikTok's route dispatch"),
            ImageLoads.sectionForTests().lines());
    }

    @Test public void theLoaderLineSaysHowManyFetchesTheMediaLoaderTook() {
        BaseSettings.DEBUG.save(true);
        for (int i = 0; i < 3; i++) ImageLoads.requested(new ImageLoadsTest.FetchState(url(COMMON)));
        for (int i = 0; i < 2; i++) ImageLoads.requested(new ImageLoadsTest.FetchState(url(P19)));
        Request request = new Request(url(COMMON));
        ImageRoutes.answered(request, new Response(0, "", detail(COMMON, "203.0.113.5:443", 200, 0, 180, null)));
        ImageRoutes.answered(request, new Response(-10010, "native error", detail(COMMON, "203.0.113.5:443", 0, 0, 900, null)));
        ImageRoutes.stopped(new Request(url(P19)), new LoaderError(-1004, "task canceled"));

        assertEquals(Arrays.asList("Picture loader: TikTok's media loader took 3 of the 5 picture fetches since the"
                + " app started (1 loaded, 1 failed, 1 stopped before an answer), and the other 2 went through"
                + " TikTok's regular network stack"),
            starting(ImageLoads.sectionForTests().lines(), "Picture loader"));
    }

    /** Requests the media loader started and never answered count apart, the way a stalled picture looks. */
    @Test public void requestsTheMediaLoaderNeverAnsweredAreCounted() {
        BaseSettings.DEBUG.save(true);
        for (int i = 0; i < 4; i++) ImageLoads.requested(new ImageLoadsTest.FetchState(url(COMMON)));
        Request loaded = new Request(url(COMMON));
        ImageRoutes.started(loaded);
        ImageRoutes.answered(loaded, new Response(0, "", detail(COMMON, "203.0.113.5:443", 200, 0, 180, null)));
        ImageRoutes.started(new Request(url(COMMON), url(P19)));
        ImageRoutes.started(new Request(url(SG)));
        ImageRoutes.started(new Object());
        ImageRoutes.started(null);
        ImageRoutes.resolved(SG, new DnsInfo(4, "198.51.100.9", null));

        List<String> lines = ImageLoads.sectionForTests().lines();
        assertEquals(Arrays.asList("Picture loader: TikTok's media loader took 3 of the 4 picture fetches since the"
                + " app started (1 loaded, 0 failed, 0 stopped before an answer, 2 with no answer yet), and the other 1"
                + " went through TikTok's regular network stack"),
            starting(lines, "Picture loader"));
        // A host the loader was asked for and never answered from still shows how it was looked up.
        assertEquals(Arrays.asList("Lookup " + SG + ": 1 time by TikTok's custom HTTPDNS (B)"), starting(lines, "Lookup "));
    }

    /** A failed fetch says where its time went, so a stalled lookup reads apart from a stalled connect. */
    @Test public void aFailedFetchSaysWhereItsTimeWent() {
        BaseSettings.DEBUG.save(true);
        ImageLoads.requested(new ImageLoadsTest.FetchState(url(COMMON)));
        Detail slow = detail(COMMON, "203.0.113.5:443", 0, 1, 15020, null);
        slow.dnsTime = 3010;
        slow.connectTime = 12000;
        ImageRoutes.answered(new Request(url(COMMON)), new Response(-10010, "native error", slow));

        assertEquals(Arrays.asList("Loader " + COMMON + " from address A: native error (code -10010), 1 time, HTTP 0,"
                + " up to 1 retry, 15020 ms, longest DNS 3010 ms, connect 12000 ms"),
            starting(ImageLoads.sectionForTests().lines(), "Loader "));
    }

    /** The loader's own error text, when its request log keeps it one level down, reaches the line. */
    @Test public void theLoadersNestedErrorTextReachesTheLine() throws JSONException {
        BaseSettings.DEBUG.save(true);
        ImageLoads.requested(new ImageLoadsTest.FetchState(url(COMMON)));
        JSONObject log = new JSONObject()
            .put("error", new JSONObject().put("code", -110).put("desc", "connect to 203.0.113.5 timed out"))
            .put("stage", new JSONObject().put("deeper", new JSONObject().put("err", "two levels down stays out")))
            .put("net", new JSONObject().put("fail_step", "tcp").put("rtt", 0));
        ImageRoutes.answered(new Request(url(COMMON)),
            new Response(-10010, "native error", detail(COMMON, "203.0.113.5:443", 0, 0, 900, log)));

        List<String> lines = ImageLoads.sectionForTests().lines();
        assertEquals(Arrays.asList("Loader " + COMMON + " from address A: native error (code -10010), 1 time, HTTP 0,"
                + " 900 ms, said error.code=-110 error.desc=connect to address A timed out net.fail_step=tcp"),
            starting(lines, "Loader "));
        assertFalse(lines.toString(), lines.toString().contains("two levels down") || lines.toString().contains("203.0.113"));
    }

    @Test public void oddObjectsNeverThrowAndCountNothing() {
        BaseSettings.DEBUG.save(true);
        ImageLoads.requested(new ImageLoadsTest.FetchState(url(COMMON)));
        ImageRoutes.resolved(null, null);
        ImageRoutes.resolved(42, new DnsInfo(0, "203.0.113.5", null));
        ImageRoutes.resolved(COMMON, "not a cache entry");
        ImageRoutes.dispatched(0, null, null);
        ImageRoutes.dispatched(0, 7, "not a url");
        ImageRoutes.answered(null, new Response(0, "", null));
        ImageRoutes.answered(new Object(), new Object());
        ImageRoutes.answered(new Request(), new Response(0, "", null));
        ImageRoutes.stopped(null, null);
        ImageRoutes.stopped(new Object(), "not an error");

        assertEquals(List.of("SIM spoof: off", "TikTok's store region: not set yet",
            "Since the app started: 1 image fetch, 0 failed", COMMON + ": 1 fetched, 0 failed",
            "Image loader, with Log diagnostics on:",
            "Picture loader: TikTok's regular network stack carried the 1 picture fetch since the app started,"
                + " and its media loader took none",
            "Lookups: none of the picture hosts went through the loader's DNS cache",
            "Route config: no picture host went through TikTok's route dispatch"),
            ImageLoads.sectionForTests().lines());
    }

    private static List<String> starting(List<String> lines, String prefix) {
        List<String> found = new ArrayList<>();
        for (String line : lines) if (line.startsWith(prefix)) found.add(line);
        return found;
    }

    @Test public void hostsAnswersAndStopsStayBounded() {
        BaseSettings.DEBUG.save(true);
        ImageLoads.requested(new ImageLoadsTest.FetchState(url(COMMON)));
        for (int i = 0; i < ImageRoutes.HOST_LIMIT + 20; i++) {
            String host = "https://h" + i + ".example/a";
            ImageRoutes.resolved("h" + i + ".example", new DnsInfo(0, "", null));
            ImageRoutes.dispatched(0, host, host);
            ImageRoutes.stopped(new Request(host), new LoaderError(-1004, "task canceled"));
            ImageRoutes.answered(new Request(host), new Response(-1, "native error", null));
        }

        List<String> lines = ImageLoads.sectionForTests().lines();
        assertEquals(ImageRoutes.HOST_LIMIT, starting(lines, "Lookup h").size());
        assertEquals(ImageRoutes.HOST_LIMIT, starting(lines, "Route config h").size());
        assertEquals(ImageRoutes.STOP_LIMIT, starting(lines, "Loader stopped").size());
        assertEquals(ImageRoutes.ANSWER_LIMIT, starting(lines, "Loader h").size());
        assertEquals("Loader h0.example from no address: native error (code -1), 1 time",
            starting(lines, "Loader h").get(0));
        assertFalse(lines.toString(), lines.toString().contains("h" + ImageRoutes.HOST_LIMIT + ".example"));
    }

    /** Past the last letter an address reads as another address, and a full answer list hands out none. */
    @Test public void lettersRunOutAsAnotherAddress() {
        BaseSettings.DEBUG.save(true);
        ImageLoads.requested(new ImageLoadsTest.FetchState(url(COMMON)));
        Request request = new Request(url(COMMON));
        ImageRoutes.answered(request, new Response(0, "", detail(COMMON, "10.0.0.1:443", 200, 0, 10, null)));
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < ImageRoutes.LABEL_LIMIT; i++) many.append("10.1.0.").append(i).append(' ');
        assertTrue(ImageRoutes.clean(many.toString()).startsWith("address B address C address D"));
        assertEquals("another address", ImageRoutes.clean("10.2.0.1"));
        ImageRoutes.answered(request, new Response(0, "", detail(COMMON, "10.3.0.1:443", 200, 0, 30, null)));

        List<String> lines = ImageLoads.sectionForTests().lines();
        List<String> addresses = starting(lines, "Address ");
        assertEquals(ImageRoutes.LABEL_LIMIT, addresses.size());
        assertEquals("Address A: IPv4, from no lookup seen here", addresses.get(0));
        assertEquals("Address A2: IPv4, from no lookup seen here", addresses.get(26));
        assertEquals("Address Z3: IPv4, from no lookup seen here", addresses.get(ImageRoutes.LABEL_LIMIT - 1));
        assertEquals(Arrays.asList(
            "Loader " + COMMON + " from address A: loaded, 1 time, HTTP 200, 10 ms",
            "Loader " + COMMON + " from another address: loaded, 1 time, HTTP 200, 30 ms"),
            starting(lines, "Loader "));
    }

    @Test public void aFullAnswerListGivesNewAddressesNoLetter() {
        BaseSettings.DEBUG.save(true);
        ImageLoads.requested(new ImageLoadsTest.FetchState(url(COMMON)));
        Request request = new Request(url(COMMON));
        for (int i = 0; i < ImageRoutes.ANSWER_LIMIT + 10; i++) {
            ImageRoutes.answered(request, new Response(0, "", detail(COMMON, "10.0.0." + i + ":443", 200, 0, 10, null)));
        }
        ImageRoutes.answered(request, new Response(0, "", detail(COMMON, "10.0.0.0:443", 200, 0, 20, null)));

        List<String> lines = ImageLoads.sectionForTests().lines();
        assertEquals(ImageRoutes.ANSWER_LIMIT, starting(lines, "Loader ").size());
        assertEquals(ImageRoutes.ANSWER_LIMIT, starting(lines, "Address ").size());
        assertEquals("Loader " + COMMON + " from address A: loaded, 2 times, HTTP 200, 10 to 20 ms",
            starting(lines, "Loader ").get(0));
    }

    @Test public void addressesAreToldApartFromTimesAndVersions() {
        assertTrue(ImageRoutes.isAddress("203.0.113.5"));
        assertTrue(ImageRoutes.isAddress("2001:db8::9"));
        assertTrue(ImageRoutes.isAddress("2001:0db8:0000:0000:0000:ff00:0042:8329"));
        assertFalse(ImageRoutes.isAddress("12:30:45"));
        assertFalse(ImageRoutes.isAddress("p16-sg.tiktokcdn.com"));
        assertFalse(ImageRoutes.isAddress(""));
        assertEquals("203.0.113.5", ImageRoutes.address("203.0.113.5:443"));
        assertEquals("2001:db8::9", ImageRoutes.address("[2001:db8::9]:443"));
        assertEquals("2001:db8::9", ImageRoutes.address("2001:db8::9"));
        assertEquals("took 12:30:45 here", ImageRoutes.clean("took 12:30:45 here"));
        assertEquals("p16-sg.tiktokcdn.com", ImageRoutes.host("HTTPS://P16-SG.tiktokcdn.com:443/a?x=1"));
    }
}
