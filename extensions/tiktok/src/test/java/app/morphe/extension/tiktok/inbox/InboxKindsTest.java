/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.inbox;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.inbox.NoticeKinds.Kind;
import app.morphe.extension.tiktok.settings.Settings;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** #558: Keep out of the Inbox reads a notice's kind from its bean and drops it from the Activity page. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class InboxKindsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @After public void tearDown() {
        Settings.INBOX_HIDDEN_KINDS.resetToDefault();
        PausedProcess.set(false);
        HookStatus.clear();
    }

    /** TikTok's BaseNotice: the type, and the one sub-notice the server filled. */
    static class BaseNotice {
        public int type;
        public Object diggNotice;
        public Object commentNotice;
        public Object atMe;
        public Object followNotice;
        public Object followApproveNotice;
        public Object announcement;
        public Object templateNotice;
    }

    /** MusNotice, what the page lists hold; its fields are BaseNotice's. */
    static final class MusNotice extends BaseNotice {
        final String name;

        MusNotice(String name, int type) {
            this.name = name;
            this.type = type;
        }

        @Override public String toString() {
            return name;
        }
    }

    static MusNotice live() {
        return new MusNotice("live", InboxKinds.RECOMMEND_LIVE_TYPE);
    }

    static MusNotice like() {
        MusNotice notice = new MusNotice("like", 1);
        notice.diggNotice = new Object();
        return notice;
    }

    static MusNotice comment() {
        MusNotice notice = new MusNotice("comment", 2);
        notice.commentNotice = new Object();
        return notice;
    }

    static MusNotice system() {
        MusNotice notice = new MusNotice("system", 1);
        notice.announcement = new Object();
        return notice;
    }

    static MusNotice template(int type) {
        MusNotice notice = new MusNotice("template " + type, type);
        notice.templateNotice = new Object();
        return notice;
    }

    /** NoticeItems: one group's list on the page. */
    static final class NoticeItems {
        public final int group;
        public final List<Object> items;

        NoticeItems(int group, List<Object> items) {
            this.group = group;
            this.items = items;
        }
    }

    /** NoticeListsResponse: the page's lists. */
    static final class Response {
        public final List<NoticeItems> notices = new ArrayList<>();
    }

    /** NotificationResultViewModel: the tab the page is for. */
    static final class ViewModel {
        private final int group;

        ViewModel(int group) {
            this.group = group;
        }

        public int getGroupType() {
            return group;
        }
    }

    @Test public void theKindComesFromTheTypeOrTheSubNoticeTheServerFilled() {
        assertSame(Kind.LIVE, InboxKinds.ofNotice(live()));
        assertSame(Kind.LIKES, InboxKinds.ofNotice(like()));
        assertSame("the Likes list's own type", Kind.LIKES, InboxKinds.ofNotice(new MusNotice("t41", ActivityLikeBundler.LIKE_TYPE)));
        assertSame(Kind.COMMENTS, InboxKinds.ofNotice(comment()));
        assertSame(Kind.OTHER, InboxKinds.ofNotice(system()));
        MusNotice mention = new MusNotice("at", 3);
        mention.atMe = new Object();
        assertSame(Kind.MENTIONS, InboxKinds.ofNotice(mention));
        MusNotice follow = new MusNotice("follow", 4);
        follow.followNotice = new Object();
        assertSame(Kind.FOLLOWERS, InboxKinds.ofNotice(follow));
        MusNotice approved = new MusNotice("approve", 5);
        approved.followApproveNotice = new Object();
        assertSame(Kind.FOLLOWERS, InboxKinds.ofNotice(approved));

        assertNull("a template type nothing names is no kind", InboxKinds.ofNotice(template(20116)));
        assertNull(InboxKinds.ofNotice(new Object()));
        assertNull(InboxKinds.ofNotice(null));
    }

    @Test public void aHiddenKindLeavesEveryListButItsOwnTab() {
        EnumSet<Kind> hidden = EnumSet.of(Kind.LIVE, Kind.LIKES, Kind.OTHER);
        MusNotice live = live();
        MusNotice like = like();
        MusNotice comment = comment();
        MusNotice system = system();
        MusNotice unnamed = template(20146);
        Map<String, Integer> seen = new TreeMap<>();

        List<Object> all = new ArrayList<>(List.of(live, like, comment, system, unnamed));
        assertEquals(3, InboxKinds.drop(all, hidden, 602, seen));
        assertEquals("the All list keeps what wasn't picked and what it can't name",
                List.of(comment, unnamed), all);
        assertEquals("{1/likes=1, 1/other=1, 2/comments=1, 20146/?=1, 50/live=1}", seen.toString());

        List<Object> likes = new ArrayList<>(List.of(like, live));
        assertEquals(1, InboxKinds.drop(likes, hidden, NoticeKinds.LIKES_GROUP, new TreeMap<>()));
        assertEquals("the Likes tab is where you went to see likes", List.of(like), likes);

        List<Object> systemTab = new ArrayList<>(List.of(system));
        assertEquals("system notices have no tab of their own to stay on",
                1, InboxKinds.drop(systemTab, hidden, 1, new TreeMap<>()));
        assertTrue(systemTab.isEmpty());

        assertFalse(InboxKinds.isOwnList(Kind.OTHER, 1));
        assertTrue(InboxKinds.isOwnList(Kind.LIVE, 275));
        assertFalse("the default group is no kind's tab", InboxKinds.isOwnList(Kind.LIKES, 602));
    }

    @Test public void thePageHandlerTakesThePickedKindsOffEveryList() {
        Settings.INBOX_HIDDEN_KINDS.save("live, other");
        MusNotice live = live();
        MusNotice like = like();
        MusNotice system = system();
        Response response = new Response();
        response.notices.add(new NoticeItems(602, new ArrayList<>(List.of(live, like, system))));
        response.notices.add(new NoticeItems(3, new ArrayList<>(List.of(like))));

        InboxKinds.onPage(new ViewModel(602), response, "refresh");
        assertEquals(List.of(like), response.notices.get(0).items);
        assertEquals(List.of(like), response.notices.get(1).items);

        Response liveTab = new Response();
        liveTab.notices.add(new NoticeItems(260, new ArrayList<>(List.of(live, system))));
        InboxKinds.onPage(new ViewModel(260), liveTab, null);
        assertEquals("the LIVE tab keeps its LIVE notices", List.of(live), liveTab.notices.get(0).items);
    }

    @Test public void nothingPickedOrPausedThePageIsTikToks() {
        MusNotice live = live();
        Response response = new Response();
        response.notices.add(new NoticeItems(602, new ArrayList<>(List.of(live))));
        InboxKinds.onPage(new ViewModel(602), response, null);
        assertEquals(List.of(live), response.notices.get(0).items);

        Settings.INBOX_HIDDEN_KINDS.save("live");
        PausedProcess.set(true);
        InboxKinds.onPage(new ViewModel(602), response, null);
        assertEquals("Pause brings the notices back", List.of(live), response.notices.get(0).items);
        assertFalse(InboxKinds.isHidden(Kind.LIVE));
        PausedProcess.set(false);
        assertTrue(InboxKinds.isHidden(Kind.LIVE));
        assertFalse(InboxKinds.isHidden(null));
    }

    @Test public void aPageItCannotReadIsLeftAloneAndATabItCannotReadIsNoKindsOwn() {
        Settings.INBOX_HIDDEN_KINDS.save("live");
        InboxKinds.onPage(new Object(), new Object(), null);
        InboxKinds.onPage(null, null, null);
        Response response = new Response();
        response.notices.add(new NoticeItems(602, new ArrayList<>(List.of(live()))));
        InboxKinds.onPage(new Object(), response, null);
        assertTrue("no tab to read, every list counts as someone else's", response.notices.get(0).items.isEmpty());
    }

    @Test public void theExportNamesTheFamilyOnceThePageWasReached() {
        InboxKinds.onPage(new ViewModel(602), new Response(), null);
        assertTrue(HookStatus.report().toString(),
                HookStatus.report().stream().anyMatch(line -> line.startsWith(InboxKinds.FAMILY + ": 1 found, 0 missing")));
    }

    @Test public void theChecklistOffersTheBadgesKinds() {
        assertEquals(NoticeKinds.BADGE_KINDS, InboxKinds.OFFERED);
        assertFalse("chats have their own switch", InboxKinds.OFFERED.contains(Kind.MESSAGES));
    }
}
