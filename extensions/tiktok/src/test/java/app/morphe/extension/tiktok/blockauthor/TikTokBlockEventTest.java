/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.blockauthor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import app.morphe.extension.shared.diagnostics.HookStatus;

import com.ss.android.ugc.aweme.feed.component.BlockAuthorComponent;
import com.ss.android.ugc.aweme.feed.component.BlockAuthorComponent.BlockUserEvent;
import com.ss.android.ugc.aweme.feed.component.BlockAuthorComponent.UnblockUserEvent;
import com.ss.android.ugc.aweme.profile.model.User;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** TikTok's own block event, posted after a confirmed Hushfeed block so the feed cleans up the way TikTok's block does (#449). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class TikTokBlockEventTest {
    @Before public void setUp() {
        BlockUserEvent.POSTED.clear();
        UnblockUserEvent.POSTED.clear();
        BlockUserEvent.LAST = null;
        HookStatus.clear();
    }

    @After public void tearDown() {
        BlockUserEvent.POSTED.clear();
        UnblockUserEvent.POSTED.clear();
        HookStatus.clear();
    }

    @Test public void theEventCarriesTheBlockedAccountOnce() {
        assertTrue(TikTokBlockEvent.post(new VideoAuthor("42", "MS4w", "Creator", "7001")));

        assertEquals(1, BlockUserEvent.POSTED.size());
        User account = BlockUserEvent.POSTED.get(0).LIZ;
        assertEquals("42", account.getUid());
        assertEquals("MS4w", account.secUid);
        assertEquals("Creator", account.getNickname());
        assertTrue("TikTok's handlers read the account as blocked", account.isBlock());
        assertNull("the counts TikTok's own posters leave empty stay empty", BlockUserEvent.POSTED.get(0).LIZIZ);
        assertNull("a static account field is never written", BlockUserEvent.LAST);
        assertTrue(String.join(" ", HookStatus.report()).contains("block event: 1 found, 0 missing"));
    }

    /** The feed keeps blocked accounts out for the session until TikTok's unblock event takes one off. */
    @Test public void anUndoPostsTheUnblockEventWithTheAccountNoLongerBlocked() {
        assertTrue(TikTokBlockEvent.postUnblock(new VideoAuthor("42", "MS4w", "Creator", "7001")));

        assertTrue(BlockUserEvent.POSTED.isEmpty());
        assertEquals(1, UnblockUserEvent.POSTED.size());
        User account = UnblockUserEvent.POSTED.get(0).LIZ;
        assertEquals("42", account.getUid());
        assertFalse(account.isBlock());
    }

    @Test public void anAuthorWithoutAnAccountIdPostsNothing() {
        assertFalse(TikTokBlockEvent.post(null));
        assertFalse(TikTokBlockEvent.post(new VideoAuthor(null, "MS4w", "Creator", "7001")));
        assertFalse(TikTokBlockEvent.post(new VideoAuthor("", "MS4w", "Creator", "7001")));
        assertFalse(TikTokBlockEvent.postUnblock(null));
        assertTrue(BlockUserEvent.POSTED.isEmpty());
        assertTrue(UnblockUserEvent.POSTED.isEmpty());
    }

    @Test public void theEventClassIsTheOneTheFeedHandlerTakes() {
        assertSame(BlockUserEvent.class, TikTokBlockEvent.eventClass(BlockAuthorComponent.class, TikTokBlockEvent.HANDLER));
        assertSame(UnblockUserEvent.class,
                TikTokBlockEvent.eventClass(BlockAuthorComponent.class, TikTokBlockEvent.UNBLOCK_HANDLER));
        assertNull("a component without the handler has no event",
                TikTokBlockEvent.eventClass(Object.class, TikTokBlockEvent.HANDLER));
        assertEquals("LIZ", TikTokBlockEvent.accountField(BlockUserEvent.class, User.class).getName());
    }
}
