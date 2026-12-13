/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.follow;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

/**
 * The answer to a follow or like as TikTok 48.1.3 hands it over (#579). Its parsed response
 * keeps the HTTP status only in the raw response it holds, and its own LIZ and LIZJ are
 * two-argument factories, so a read of LIZ() and LIZJ() on it found nothing and every follow
 * TikTok accepted was reported as response_not_success.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FollowResponseShapeTest {
    private static final String FOLLOW = "/aweme/v1/commit/follow/user/";
    private static final String LIKE = "/aweme/v1/commit/item/digg/";
    private boolean previousDebug;

    @Before public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        previousDebug = BaseSettings.DEBUG.get();
        BaseSettings.DEBUG.save(true);
        FollowDiagnostics.resetForTests();
        ShadowLog.clear();
    }

    @After public void tearDown() {
        BaseSettings.DEBUG.save(previousDebug);
        FollowDiagnostics.resetForTests();
        ShadowLog.clear();
    }

    @Test public void aFollowTikTokAcceptedReadsAsAcceptedWithItsHttpStatus() {
        FollowDiagnostics.logParsedResponse(new FollowProfileReadbackTest.Request(FOLLOW),
                SsResponse.LIZJ(new FollowProfileReadbackTest.FollowStatus(), new RawResponse(200)));

        String line = only("parsed response");
        assertTrue(line, line.contains("responseSuccess=true responseCode=200"));
        assertTrue(line, line.contains("outcome=server_accept_1"));
        assertFalse(line, line.contains("response_not_success"));
    }

    @Test public void aFailedRequestReadsAsItsOwnStatus() {
        FollowDiagnostics.logParsedResponse(new FollowProfileReadbackTest.Request(FOLLOW),
                SsResponse.LIZJ(new FollowProfileReadbackTest.FollowStatus(), new RawResponse(503)));

        String line = only("parsed response");
        assertTrue(line, line.contains("responseSuccess=false responseCode=503"));
    }

    @Test public void aLikeCarriesItsHttpStatus() {
        FollowDiagnostics.logParsedResponse(new FollowProfileReadbackTest.Request(LIKE),
                SsResponse.LIZJ("{\"status_code\":0}", new RawResponse(200)));

        String line = only("like response");
        assertTrue(line, line.contains("responseSuccess=true responseCode=200"));
        assertTrue(line, line.contains("outcome=server_accept"));
    }

    @Test public void theOlderShapeWithItsOwnGettersIsStillRead() {
        FollowDiagnostics.logParsedResponse(new FollowProfileReadbackTest.Request(FOLLOW),
                new FollowProfileReadbackTest.ParsedResponse(new FollowProfileReadbackTest.FollowStatus()));

        String line = only("parsed response");
        assertTrue(line, line.contains("responseSuccess=true responseCode=200"));
        assertTrue(line, line.contains("outcome=server_accept_1"));
    }

    private static String only(String event) {
        List<String> lines = new ArrayList<>();
        for (ShadowLog.LogItem log : ShadowLog.getLogs()) {
            if (log.msg.startsWith("[Morphe TikTok FollowProbe] " + event + " ")) lines.add(log.msg);
        }
        assertEquals(String.valueOf(lines), 1, lines.size());
        return lines.get(0);
    }

    /** 48.1.3's raw response (X.0AQe): the status in int field LIZIZ, LIZJ() its 200 to 299 check. */
    public static final class RawResponse {
        public final String LIZ = "url";
        public final int LIZIZ;
        public final String LIZJ = "reason";

        RawResponse(int status) { LIZIZ = status; }

        public final String LIZ(String name) { return null; }

        public final List<Object> LIZIZ(String name) { return new ArrayList<>(); }

        public final boolean LIZJ() { return LIZIZ >= 200 && LIZIZ < 300; }
    }

    /**
     * 48.1.3's parsed response (X.0AsR): the raw response in LIZ, the body in LIZIZ, LIZIZ() its
     * success check, and LIZ and LIZJ static factories that each take two arguments.
     */
    public static final class SsResponse {
        public final RawResponse LIZ;
        public final Object LIZIZ;

        private SsResponse(RawResponse raw, Object body) {
            LIZ = raw;
            LIZIZ = body;
        }

        public static SsResponse LIZ(Object errorBody, RawResponse raw) { return new SsResponse(raw, null); }

        public static SsResponse LIZJ(Object body, RawResponse raw) { return new SsResponse(raw, body); }

        public final boolean LIZIZ() { return LIZ.LIZJ(); }
    }
}
