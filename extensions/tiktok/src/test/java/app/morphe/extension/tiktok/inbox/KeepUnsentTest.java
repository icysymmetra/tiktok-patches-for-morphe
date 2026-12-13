package app.morphe.extension.tiktok.inbox;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.SignedInUser;
import app.morphe.extension.tiktok.settings.Settings;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Whose unsends are left in the chat, what is written down about them, and how they are marked. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KeepUnsentTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private String previousUser;

    /** The part of TikTok's message the chat reads: its server id. */
    public static final class FakeMessage {
        private final long id;
        FakeMessage(long id) { this.id = id; }
        public long getMsgId() { return id; }
    }

    /** A message as TikTok stores it, with the getters the ext and refresh steps read. */
    public static final class FakeStoredMessage {
        private final long id;
        private final long sender;
        private final Map<String, String> ext;
        FakeStoredMessage(long id, long sender, Map<String, String> ext) { this.id = id; this.sender = sender; this.ext = ext; }
        public long getMsgId() { return id; }
        public int getMsgType() { return 7; }
        public long getSender() { return sender; }
        public Map<String, String> getExt() { return ext; }
        public boolean isRecalled() { return "1".equals(ext.get("s:is_recalled")) || "true".equals(ext.get("s:recalled")); }
    }

    /** TikTok's refresh callback, which holds the stored message it fetched again. */
    public static final class FakeRefreshCallback {
        private final Object owner = new Object();
        private final String conversation = "0:1:1000:2000";
        private final long startedAt = 1L;
        private final FakeStoredMessage stored;
        FakeRefreshCallback(FakeStoredMessage stored) { this.stored = stored; }
    }

    private static Map<String, String> ext(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) map.put(pairs[i], pairs[i + 1]);
        return Collections.unmodifiableMap(map);
    }

    /** TikTok's chat service, which knows whose chats it syncs before the account service answers. */
    public static final class FakeChatService {
        private final long uid;
        FakeChatService(long uid) { this.uid = uid; }
        public long getUid() { return uid; }
    }

    @Before public void start() throws Exception {
        previousUser = SignedInUser.idForTests;
        SignedInUser.idForTests = "1000";
        KeptUnsentStore.fileForTests = new File(folder.newFolder(), "kept.json");
        KeptUnsentStore.resetForTests();
        KeepUnsent.resetForTests();
        Settings.KEEP_UNSENT_MESSAGES.save(false);
        Settings.MARK_KEPT_UNSENT_MESSAGES.save(true);
    }

    @After public void finish() {
        Settings.KEEP_UNSENT_MESSAGES.save(false);
        Settings.MARK_KEPT_UNSENT_MESSAGES.save(true);
        SignedInUser.idForTests = previousUser;
        KeptUnsentStore.fileForTests = null;
        KeptUnsentStore.resetForTests();
        KeepUnsent.resetForTests();
    }

    /**
     * A TikTok closed and started again in the background for a DM syncs its chats before the
     * account service says anyone is signed in (#596). The chat service's own uid still tells
     * whose unsend it is, on every way an unsend arrives.
     */
    @Test public void anUnsendSyncedBeforeTheAccountServiceAnswersIsStillKept() {
        Settings.KEEP_UNSENT_MESSAGES.save(true);
        SignedInUser.idForTests = "";
        KeepUnsent.imCreated(new FakeChatService(1000));

        assertTrue("a recall", KeepUnsent.shouldKeep(null, "5001", "2000", null, 7));
        assertFalse("your own recall", KeepUnsent.shouldKeep(null, "5002", "1000", null, 7));

        FakeStoredMessage stored = new FakeStoredMessage(5003, 2000, ext());
        assertFalse("newer extensions", KeepUnsent.keepExtUpdate(ext("s:is_recalled", "1"), stored, null).containsKey("s:is_recalled"));

        FakeArrivedMessage arrived = arrive(new FakeArrivedMessage(5004, 2000, "{\"text\":\"hi\"}", ext("s:is_recalled", "1")));
        assertFalse("a message that arrives unsent", arrived.isRecalled());
        FakeArrivedMessage mine = arrive(new FakeArrivedMessage(5005, 1000, "{\"text\":\"hi\"}", ext("s:is_recalled", "1")));
        assertTrue("your own message, unsent from another phone", mine.isRecalled());

        assertEquals(3, KeptUnsentStore.count());
        assertEquals("1000", KeepUnsent.self());
    }

    @Test public void theAccountServiceStillComesFirstAndAChatServiceWithNoUidIsNobody() {
        Settings.KEEP_UNSENT_MESSAGES.save(true);
        KeepUnsent.imCreated(new FakeChatService(2000));
        // The account service answers 1000, so 2000's recall is somebody else's.
        assertEquals("1000", KeepUnsent.self());
        assertTrue(KeepUnsent.shouldKeep(null, "5001", "2000", null, 7));

        SignedInUser.idForTests = "";
        KeepUnsent.imCreated(new FakeChatService(0));
        assertEquals(null, KeepUnsent.self());
        assertFalse(KeepUnsent.shouldKeep(null, "5002", "2000", null, 7));
        assertEquals(1, KeptUnsentStore.count());
    }

    @Test public void anotherPersonsUnsendIsKeptOnlyWhileTheSwitchIsOn() {
        assertFalse(KeepUnsent.shouldKeep(null, "5001", "2000", null, 7));
        assertEquals(0, KeptUnsentStore.count());

        Settings.KEEP_UNSENT_MESSAGES.save(true);
        assertTrue(KeepUnsent.shouldKeep(null, "5001", "2000", null, 7));
        assertEquals(1, KeptUnsentStore.count());
    }

    @Test public void yourOwnUnsendStillRemovesTheMessage() {
        Settings.KEEP_UNSENT_MESSAGES.save(true);
        assertFalse(KeepUnsent.shouldKeep(null, "5001", "1000", null, 7));
        assertEquals(0, KeptUnsentStore.count());
    }

    @Test public void anUnsendWhoseSenderCannotBeToldIsApplied() {
        Settings.KEEP_UNSENT_MESSAGES.save(true);
        // The recall names nobody: there is no telling whose it is, so it goes through.
        assertFalse(KeepUnsent.shouldKeep(null, "5001", null, null, 7));
        assertFalse(KeepUnsent.shouldKeep(null, "5001", "", null, 7));
        // No message id, nothing to keep.
        assertFalse(KeepUnsent.shouldKeep(null, "", "2000", null, 7));
        assertFalse(KeepUnsent.shouldKeep(null, null, "2000", null, 7));

        // Nobody is signed in, so there is nobody to be "the other person" to.
        SignedInUser.idForTests = "";
        assertFalse(KeepUnsent.shouldKeep(null, "5001", "2000", null, 7));
        assertEquals(0, KeptUnsentStore.count());
    }

    @Test public void theSameMessageIsOnlyWrittenDownOnce() {
        Settings.KEEP_UNSENT_MESSAGES.save(true);
        assertTrue(KeepUnsent.shouldKeep(null, "5001", "2000", null, 7));
        assertTrue(KeepUnsent.shouldKeep(null, "5001", "2000", null, 7));
        assertEquals(1, KeptUnsentStore.count());
    }

    @Test public void aKeptTextMessageSaysItWasUnsentAndNothingElseDoes() {
        Settings.KEEP_UNSENT_MESSAGES.save(true);
        KeepUnsent.shouldKeep(null, "5001", "2000", null, 7);

        String content = "{\"text\":\"see you at 5\"}";
        String marked = KeepUnsent.markContent(new FakeMessage(5001), content);
        assertEquals("{\"text\":\"see you at 5  (unsent)\"}", marked);

        // Marking twice, as a redraw would, doesn't pile it up.
        assertEquals(marked, KeepUnsent.markContent(new FakeMessage(5001), marked));
        // Another message, a message with no text, and a missing content are left alone.
        assertEquals(content, KeepUnsent.markContent(new FakeMessage(5002), content));
        assertEquals("{\"uri\":\"x\"}", KeepUnsent.markContent(new FakeMessage(5001), "{\"uri\":\"x\"}"));
        assertEquals("not json", KeepUnsent.markContent(new FakeMessage(5001), "not json"));
        assertEquals(null, KeepUnsent.markContent(new FakeMessage(5001), null));
    }

    @Test public void theMarkCanBeSwitchedOffAndKeptMessagesAreStillThere() {
        Settings.KEEP_UNSENT_MESSAGES.save(true);
        KeepUnsent.shouldKeep(null, "5001", "2000", null, 7);

        Settings.MARK_KEPT_UNSENT_MESSAGES.save(false);
        String content = "{\"text\":\"hi\"}";
        assertEquals(content, KeepUnsent.markContent(new FakeMessage(5001), content));
        assertEquals(1, KeptUnsentStore.count());
    }

    @Test public void clearingWithNothingKeptSaysSoAndClearingWithNoUpdaterAsksToTryAgain() {
        String[] heard = new String[1];
        KeepUnsent.clearKept(message -> heard[0] = message);
        assertEquals("Nothing has been kept", heard[0]);

        Settings.KEEP_UNSENT_MESSAGES.save(true);
        KeepUnsent.shouldKeep(null, "5001", "2000", null, 7);
        heard[0] = null;
        KeepUnsent.clearKept(message -> heard[0] = message);
        assertEquals("TikTok isn't ready yet. Open your Inbox, then try again.", heard[0]);
        // Nothing was removed from the record, so a second try is possible.
        assertEquals(1, KeptUnsentStore.count());
    }

    @Test public void anUnsendThatArrivesAsNewerExtensionsLeavesTheMessageAsItWas() {
        Settings.KEEP_UNSENT_MESSAGES.save(true);
        FakeStoredMessage stored = new FakeStoredMessage(5001, 2000, ext("s:server_message_id", "5001"));
        Map<String, String> update = ext("s:server_message_id", "5001", "s:is_recalled", "1", "s:recall_uid", "2000", "s:visible", "1");

        Map<?, ?> given = KeepUnsent.keepExtUpdate(update, stored, null);

        assertFalse(given.containsKey("s:is_recalled"));
        assertFalse(given.containsKey("s:recall_uid"));
        assertEquals("1", given.get("s:visible"));
        assertEquals(1, KeptUnsentStore.count());
        assertEquals("{\"text\":\"hi  (unsent)\"}", KeepUnsent.markContent(new FakeMessage(5001), "{\"text\":\"hi\"}"));
    }

    @Test public void newerExtensionsWithNoRecallerAreKeptWhenSomebodyElseSentTheMessage() {
        Settings.KEEP_UNSENT_MESSAGES.save(true);
        FakeStoredMessage theirs = new FakeStoredMessage(5001, 2000, ext());
        Map<String, String> update = ext("s:recalled", "true");
        assertFalse(KeepUnsent.keepExtUpdate(update, theirs, null).containsKey("s:recalled"));

        // A message the signed-in account sent, unsent from another phone, goes through.
        FakeStoredMessage mine = new FakeStoredMessage(5002, 1000, ext());
        assertSame(update, KeepUnsent.keepExtUpdate(update, mine, null));
        assertEquals(1, KeptUnsentStore.count());
    }

    @Test public void newerExtensionsGoThroughUnchangedWhenNothingIsKept() {
        FakeStoredMessage stored = new FakeStoredMessage(5001, 2000, ext());
        Map<String, String> unsent = ext("s:is_recalled", "1", "s:recall_uid", "2000");

        // The switch is off.
        assertSame(unsent, KeepUnsent.keepExtUpdate(unsent, stored, null));

        Settings.KEEP_UNSENT_MESSAGES.save(true);
        // Your own unsend.
        Map<String, String> yours = ext("s:is_recalled", "1", "s:recall_uid", "1000");
        assertSame(yours, KeepUnsent.keepExtUpdate(yours, stored, null));
        // Extensions that don't say it was unsent.
        Map<String, String> plain = ext("s:visible", "1");
        assertSame(plain, KeepUnsent.keepExtUpdate(plain, stored, null));
        // A message that is unsent already.
        assertSame(unsent, KeepUnsent.keepExtUpdate(unsent, new FakeStoredMessage(5001, 2000, ext("s:is_recalled", "1")), null));
        // No stored message to keep.
        assertSame(unsent, KeepUnsent.keepExtUpdate(unsent, null, null));
        // Nobody signed in.
        SignedInUser.idForTests = "";
        assertSame(unsent, KeepUnsent.keepExtUpdate(unsent, stored, null));
        assertEquals(0, KeptUnsentStore.count());
    }

    @Test public void aRefreshThatBringsAnUnsentCopySavesTheStoredMessageInstead() {
        Settings.KEEP_UNSENT_MESSAGES.save(true);
        FakeStoredMessage stored = new FakeStoredMessage(5001, 2000, ext());
        FakeStoredMessage fetched = new FakeStoredMessage(5001, 2000, ext("s:is_recalled", "1", "s:recall_uid", "2000"));

        Object handedOn = KeepUnsent.keepRefreshed(new FakeRefreshCallback(stored), Collections.singletonList(fetched));

        assertEquals(Collections.singletonList(stored), handedOn);
        assertEquals(1, KeptUnsentStore.count());
    }

    @Test public void aRefreshGoesThroughUnchangedWhenNothingIsKept() {
        FakeStoredMessage stored = new FakeStoredMessage(5001, 2000, ext());
        List<FakeStoredMessage> unsent = Collections.singletonList(new FakeStoredMessage(5001, 2000, ext("s:is_recalled", "1")));
        FakeRefreshCallback callback = new FakeRefreshCallback(stored);

        assertSame(unsent, KeepUnsent.keepRefreshed(callback, unsent));

        Settings.KEEP_UNSENT_MESSAGES.save(true);
        List<FakeStoredMessage> edited = Collections.singletonList(new FakeStoredMessage(5001, 2000, ext("s:visible", "1")));
        assertSame(edited, KeepUnsent.keepRefreshed(callback, edited));
        List<FakeStoredMessage> yours = Collections.singletonList(new FakeStoredMessage(5001, 2000, ext("s:is_recalled", "1", "s:recall_uid", "1000")));
        assertSame(yours, KeepUnsent.keepRefreshed(callback, yours));
        assertSame(unsent, KeepUnsent.keepRefreshed(new FakeRefreshCallback(new FakeStoredMessage(5001, 2000, ext("s:is_recalled", "1"))), unsent));
        List<Object> empty = Collections.emptyList();
        assertSame(empty, KeepUnsent.keepRefreshed(callback, empty));
        assertEquals(null, KeepUnsent.keepRefreshed(callback, null));
        assertEquals(0, KeptUnsentStore.count());
    }

    /** A message as TikTok's converter builds it from the server's copy, with the setter the arrival step writes through. */
    public static final class FakeArrivedMessage {
        private final long id;
        private final long sender;
        private final String content;
        private Map<?, ?> ext;
        FakeArrivedMessage(long id, long sender, String content, Map<String, String> ext) { this.id = id; this.sender = sender; this.content = content; this.ext = ext; }
        public long getMsgId() { return id; }
        public int getMsgType() { return 7; }
        public long getSender() { return sender; }
        public String getContent() { return content; }
        public Map<?, ?> getExt() { return ext; }
        public void setExt(Map ext) { this.ext = ext; }
        public boolean isRecalled() { return "1".equals(ext.get("s:is_recalled")) || "true".equals(ext.get("s:recalled")); }
    }

    /** Runs the converter's two calls on a message with no stored copy, as when it first reaches the phone. */
    private static FakeArrivedMessage arrive(FakeArrivedMessage message) {
        KeepUnsent.arriving(null, null);
        KeepUnsent.keepArrived(message);
        return message;
    }

    @Test public void aMessageThatArrivesUnsentStaysInTheChatWhenItsTextCameWithIt() {
        Settings.KEEP_UNSENT_MESSAGES.save(true);
        FakeArrivedMessage message = arrive(new FakeArrivedMessage(6001, 2000, "{\"text\":\"hi\",\"aweType\":0}",
                ext("s:is_recalled", "1", "s:recall_uid", "2000", "s:visible", "1")));

        assertFalse(message.isRecalled());
        assertFalse(message.getExt().containsKey("s:recall_uid"));
        assertEquals("1", message.getExt().get("s:visible"));
        assertEquals(1, KeptUnsentStore.count());
        assertEquals("{\"text\":\"hi  (unsent)\"}", KeepUnsent.markContent(new FakeMessage(6001), "{\"text\":\"hi\"}"));

        // One that names no recaller is the sender's, and somebody else sent it.
        assertFalse(arrive(new FakeArrivedMessage(6002, 2000, "{\"text\":\"yo\"}", ext("s:recalled", "true"))).isRecalled());
        assertEquals(2, KeptUnsentStore.count());
    }

    @Test public void aMessageThatArrivesUnsentWithNothingLeftStaysUnsent() {
        Settings.KEEP_UNSENT_MESSAGES.save(true);
        for (String content : new String[] {null, "", "{}", " {} ", "{\"text\":\"\"}", "{\"text\":\"  \"}", "not json"}) {
            FakeArrivedMessage message = arrive(new FakeArrivedMessage(6001, 2000, content, ext("s:is_recalled", "1", "s:recall_uid", "2000")));
            assertTrue(String.valueOf(content), message.isRecalled());
        }
        assertEquals(0, KeptUnsentStore.count());
        // A sticker or a shared video has no text field, and still has what was sent.
        assertFalse(arrive(new FakeArrivedMessage(6003, 2000, "{\"sticker_id\":\"9\"}", ext("s:is_recalled", "1"))).isRecalled());
    }

    @Test public void aMessageThatArrivesUnsentIsLeftAloneWhenNothingIsKept() {
        Map<String, String> unsent = ext("s:is_recalled", "1", "s:recall_uid", "2000");
        // The switch is off.
        assertTrue(arrive(new FakeArrivedMessage(6001, 2000, "{\"text\":\"hi\"}", unsent)).isRecalled());

        Settings.KEEP_UNSENT_MESSAGES.save(true);
        // Your own unsend, named or as the sender.
        assertTrue(arrive(new FakeArrivedMessage(6001, 1000, "{\"text\":\"hi\"}", ext("s:is_recalled", "1", "s:recall_uid", "1000"))).isRecalled());
        assertTrue(arrive(new FakeArrivedMessage(6001, 1000, "{\"text\":\"hi\"}", ext("s:is_recalled", "1"))).isRecalled());
        // A message that isn't unsent goes through as it came.
        Map<String, String> plain = ext("s:visible", "1");
        FakeArrivedMessage ordinary = arrive(new FakeArrivedMessage(6002, 2000, "{\"text\":\"hi\"}", plain));
        assertSame(plain, ordinary.getExt());

        // A stored copy that was unsent already, such as one a clear removed, stays unsent: the
        // converter writes the server's copy into that same object.
        FakeArrivedMessage cleared = new FakeArrivedMessage(6003, 2000, "{\"text\":\"hi\"}", unsent);
        KeepUnsent.arriving(cleared, null);
        KeepUnsent.keepArrived(cleared);
        assertTrue(cleared.isRecalled());

        // Without the converter's first call there is nothing to go on, and what it saw doesn't carry over.
        KeepUnsent.keepArrived(new FakeArrivedMessage(6004, 2000, "{\"text\":\"hi\"}", ext("s:is_recalled", "1")));
        // Nobody signed in.
        SignedInUser.idForTests = "";
        assertTrue(arrive(new FakeArrivedMessage(6005, 2000, "{\"text\":\"hi\"}", ext("s:is_recalled", "1"))).isRecalled());
        assertEquals(0, KeptUnsentStore.count());
    }

    @Test public void aStoredMessageTheServerNowSaysWasUnsentIsKeptToo() {
        Settings.KEEP_UNSENT_MESSAGES.save(true);
        // The converter starts on the stored copy, then writes the server's unsent extensions into it.
        FakeArrivedMessage stored = new FakeArrivedMessage(6001, 2000, "{\"text\":\"hi\"}", ext("s:visible", "1"));
        KeepUnsent.arriving(stored, null);
        stored.setExt(ext("s:visible", "1", "s:is_recalled", "1", "s:recall_uid", "2000"));
        KeepUnsent.keepArrived(stored);

        assertFalse(stored.isRecalled());
        assertEquals(1, KeptUnsentStore.count());
    }

    @Test public void theArrivalLogNamesTheContentsFieldsAndNeverItsText() {
        assertEquals("aweType, text", KeepUnsent.fieldNamesOf("{\"text\":\"secret\",\"aweType\":0}"));
        assertEquals("empty", KeepUnsent.fieldNamesOf("{}"));
        assertEquals("empty", KeepUnsent.fieldNamesOf(""));
        assertEquals("none", KeepUnsent.fieldNamesOf(null));
        assertEquals("not JSON", KeepUnsent.fieldNamesOf("secret"));
    }

    @Test public void theStatusLineCountsWhatWasKept() {
        assertEquals("Kept so far: 0", KeepUnsent.statusLine());
        Settings.KEEP_UNSENT_MESSAGES.save(true);
        KeepUnsent.shouldKeep(null, "5001", "2000", null, 7);
        KeepUnsent.shouldKeep(null, "5002", "2000", null, 7);
        assertEquals("Kept so far: 2", KeepUnsent.statusLine());
    }
}
