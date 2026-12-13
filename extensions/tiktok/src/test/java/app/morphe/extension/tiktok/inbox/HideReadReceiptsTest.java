package app.morphe.extension.tiktok.inbox;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;

import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Which requests are held back, and that anything unexpected is sent as TikTok always did. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class HideReadReceiptsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** The part of TikTok's request body that says what kind of request it is. */
    public static final class FakeRequestBody {
        public Object mark_conversation_read_body;
        public Object batch_mark_read_body;
        public Object send_message_body;
    }

    /** A body that has none of those fields, as a different build of TikTok might have. */
    public static final class OtherBody {
        public Object something_else;
    }

    /** The whole request the newer chat layer's read use case sends, which carries the body (#595). */
    public static final class FakeRequest {
        public Object body;

        FakeRequest(Object body) {
            this.body = body;
        }
    }

    /** A request type from another build, with its body under the same name. */
    public static final class OtherRequest {
        public Object body;

        OtherRequest(Object body) {
            this.body = body;
        }
    }

    @Before public void start() {
        Settings.HIDE_READ_RECEIPTS.save(false);
        HookStatus.clear();
    }

    @After public void finish() {
        Settings.HIDE_READ_RECEIPTS.save(false);
        HookStatus.clear();
    }

    @Test public void theReadUseCaseRequestIsHeldBackOnlyWhileTheSwitchIsOn() {
        FakeRequestBody read = new FakeRequestBody();
        read.mark_conversation_read_body = new Object();
        FakeRequest request = new FakeRequest(read);

        assertFalse(HideReadReceipts.shouldSkipRequest(request));
        Settings.HIDE_READ_RECEIPTS.save(true);
        assertTrue(HideReadReceipts.shouldSkipRequest(request));
        assertEquals(List.of("read receipts: 1 found, 0 missing"), HookStatus.report());
        Settings.HIDE_READ_RECEIPTS.save(false);
        assertFalse(HideReadReceipts.shouldSkipRequest(request));
    }

    @Test public void theReadUseCaseSendsEverythingElse() {
        Settings.HIDE_READ_RECEIPTS.save(true);
        FakeRequestBody message = new FakeRequestBody();
        message.send_message_body = new Object();

        assertFalse(HideReadReceipts.shouldSkipRequest(new FakeRequest(message)));
        assertFalse(HideReadReceipts.shouldSkipRequest(new FakeRequest(null)));
        assertFalse(HideReadReceipts.shouldSkipRequest(new FakeRequest(new OtherBody())));
        assertFalse("a request with no body field is sent", HideReadReceipts.shouldSkipRequest(new OtherBody()));
        assertFalse("the send resuming after it went out stays TikTok's", HideReadReceipts.shouldSkipRequest(null));
        assertEquals(List.of(), HookStatus.report());
    }

    @Test public void theReadUseCaseFollowsTheRequestTypeItIsHanded() {
        Settings.HIDE_READ_RECEIPTS.save(true);
        FakeRequestBody read = new FakeRequestBody();
        read.batch_mark_read_body = new Object();

        assertTrue(HideReadReceipts.shouldSkipRequest(new FakeRequest(read)));
        assertTrue(HideReadReceipts.shouldSkipRequest(new OtherRequest(read)));
        assertFalse(HideReadReceipts.shouldSkipRequest(new OtherBody()));
        assertTrue(HideReadReceipts.shouldSkipRequest(new FakeRequest(read)));
    }

    @Test public void theBatchHandlerIsHeldBackOnlyWhileTheSwitchIsOn() {
        List<Object> chats = List.of(new Object(), new Object());

        assertFalse(HideReadReceipts.shouldSkipBatch(chats));
        assertEquals(List.of(), HookStatus.report());
        Settings.HIDE_READ_RECEIPTS.save(true);
        assertTrue(HideReadReceipts.shouldSkipBatch(chats));
        assertFalse("the send resuming after it went out stays TikTok's", HideReadReceipts.shouldSkipBatch(null));
        assertEquals(List.of("read receipts: 1 found, 0 missing"), HookStatus.report());
        Settings.HIDE_READ_RECEIPTS.save(false);
        assertFalse(HideReadReceipts.shouldSkipBatch(chats));
    }

    @Test public void eachWayAReceiptIsHeldIsCountedOnce() {
        Settings.HIDE_READ_RECEIPTS.save(true);
        FakeRequestBody read = new FakeRequestBody();
        read.mark_conversation_read_body = new Object();

        assertTrue(HideReadReceipts.shouldSkip(read));
        assertTrue(HideReadReceipts.shouldSkip(read));
        assertTrue(HideReadReceipts.shouldSkipRequest(new FakeRequest(read)));
        assertTrue(HideReadReceipts.shouldSkipBatch(List.of(new Object())));
        assertEquals(List.of("read receipts: 3 found, 0 missing"), HookStatus.report());
    }

    @Test public void aReadMarkIsHeldBackOnlyWhileTheSwitchIsOn() {
        FakeRequestBody single = new FakeRequestBody();
        single.mark_conversation_read_body = new Object();
        FakeRequestBody batch = new FakeRequestBody();
        batch.batch_mark_read_body = new Object();

        assertFalse(HideReadReceipts.shouldSkip(single));
        assertFalse(HideReadReceipts.shouldSkip(batch));

        Settings.HIDE_READ_RECEIPTS.save(true);
        assertTrue(HideReadReceipts.shouldSkip(single));
        assertTrue(HideReadReceipts.shouldSkip(batch));

        Settings.HIDE_READ_RECEIPTS.save(false);
        assertFalse(HideReadReceipts.shouldSkip(single));
    }

    @Test public void everyOtherRequestIsSent() {
        Settings.HIDE_READ_RECEIPTS.save(true);
        FakeRequestBody message = new FakeRequestBody();
        message.send_message_body = new Object();

        assertFalse(HideReadReceipts.shouldSkip(message));
        assertFalse(HideReadReceipts.shouldSkip(new FakeRequestBody()));
    }

    @Test public void aBodyShapedDifferentlyOrMissingIsSent() {
        Settings.HIDE_READ_RECEIPTS.save(true);

        assertFalse(HideReadReceipts.shouldSkip(new OtherBody()));
        assertFalse(HideReadReceipts.shouldSkip("not a body"));
        assertFalse(HideReadReceipts.shouldSkip(null));
    }

    @Test public void aReadMarkIsStillRecognisedAfterADifferentBodyWasSeen() {
        Settings.HIDE_READ_RECEIPTS.save(true);
        FakeRequestBody single = new FakeRequestBody();
        single.mark_conversation_read_body = new Object();

        assertFalse(HideReadReceipts.shouldSkip(new OtherBody()));
        assertTrue(HideReadReceipts.shouldSkip(single));
        assertFalse(HideReadReceipts.shouldSkip(new OtherBody()));
        assertTrue(HideReadReceipts.shouldSkip(single));
    }
}
