package app.morphe.extension.tiktok.comment;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.blockauthor.BlockAuthorService;
import app.morphe.extension.tiktok.settings.Settings;

import com.ss.android.ugc.aweme.commentv2.commentlist.viewmodel.CommentDeleteVM;
import com.ss.android.ugc.aweme.profile.model.User;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

/** The like count and thumbs down a comment row can lose, and what a thumbs down block takes out (#314, #317). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class CommentRowControlsTest {
    private static final int AVATAR_ID = 0x7f000104;
    private static final int AVATAR_SIZE = 43;
    private Activity activity;
    private FrameLayout row;
    private View count;
    private View thumbsDown;

    @Before public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        activity = Robolectric.buildActivity(Activity.class).setup().visible().get();
        // Looked up by name against TikTok's own resources, which aren't here.
        Object cache = ReflectionHelpers.getStaticField(CommentTools.class, "RESOURCE_IDS");
        Map<String, Integer> ids = ReflectionHelpers.getField(cache, "ids");
        ids.put(activity.getPackageName() + ":tv_like_count", 0x7f000103);
        ids.put(activity.getPackageName() + ":48.1.3:k79", 0x7f000101);
        ids.put(activity.getPackageName() + ":48.1.3:mp1", 0x7f000102);
        ids.put(activity.getPackageName() + ":48.1.3:irh", AVATAR_ID);
        ReflectionHelpers.<Map<View, ?>>getStaticField(CommentTools.class, "CELL_COMMENTS").clear();
        ReflectionHelpers.<Set<String>>getStaticField(CommentTools.class, "IN_FLIGHT").clear();
        ReflectionHelpers.<Set<String>>getStaticField(CommentTools.class, "BLOCKED_UIDS").clear();
        CommentDeleteVM.POSTED.clear();

        row = new FrameLayout(activity);
        count = new View(activity);
        count.setId(0x7f000103);
        thumbsDown = new View(activity);
        thumbsDown.setId(0x7f000101);
        ImageView icon = new ImageView(activity);
        icon.setId(0x7f000102);
        row.addView(count);
        row.addView(thumbsDown);
        row.addView(icon);
        activity.setContentView(row);
    }

    @After public void restoreSwitches() {
        Settings.HIDE_COMMENT_LIKE_COUNT.resetToDefault();
        Settings.HIDE_COMMENT_DISLIKE.resetToDefault();
        Settings.HIDE_COMMENT_AVATARS.resetToDefault();
        Settings.BLOCK_FROM_COMMENT.resetToDefault();
        CommentDeleteVM.POSTED.clear();
    }

    private void bind() {
        CommentTools.registerCommentCell(row, new Manager());
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void bothStayWithTheSwitchesOff() {
        bind();
        assertEquals(View.VISIBLE, count.getVisibility());
        assertEquals(View.VISIBLE, thumbsDown.getVisibility());
    }

    @Test public void eachSwitchTakesOnlyItsOwnControl() {
        Settings.HIDE_COMMENT_LIKE_COUNT.save(true);
        bind();
        assertEquals(View.GONE, count.getVisibility());
        assertEquals(View.VISIBLE, thumbsDown.getVisibility());

        count.setVisibility(View.VISIBLE);
        Settings.HIDE_COMMENT_LIKE_COUNT.save(false);
        Settings.HIDE_COMMENT_DISLIKE.save(true);
        bind();
        assertEquals(View.VISIBLE, count.getVisibility());
        assertEquals(View.GONE, thumbsDown.getVisibility());
    }

    /** TikTok writes the count during the bind, so a row TikTok showed again goes on the next one. */
    @Test public void aControlTikTokShowsAgainGoesOnTheNextBind() {
        Settings.HIDE_COMMENT_LIKE_COUNT.save(true);
        bind();
        count.setVisibility(View.VISIBLE);
        bind();
        assertEquals(View.GONE, count.getVisibility());
    }

    /** setHateVisibility and the like state write these after the bind, with no second bind to catch it. */
    @Test public void aControlTikTokShowsAgainGoesBeforeTheNextFrame() {
        Settings.HIDE_COMMENT_LIKE_COUNT.save(true);
        Settings.HIDE_COMMENT_DISLIKE.save(true);
        bind();
        count.setVisibility(View.VISIBLE);
        thumbsDown.setVisibility(View.VISIBLE);

        int size = View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY);
        row.measure(size, size);
        row.layout(0, 0, 400, 400);

        assertEquals(View.GONE, count.getVisibility());
        assertEquals(View.GONE, thumbsDown.getVisibility());
    }

    /** The framework drops a GONE view's own layout request in a pass, so a like left the heart stranded. */
    @Test public void theHeartMovesBackWhenTheCountGoesDuringALayoutPass() {
        View heart = heartBesideTheCount();
        bind();
        assertEquals(0, heart.getLeft());

        count.setVisibility(View.VISIBLE);
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS);

        assertEquals(View.GONE, count.getVisibility());
        assertEquals(0, heart.getLeft());
    }

    /** A scroll lays a rebound row out with no pass of the window's to come, so nothing later moves the heart. */
    @Test public void theHeartMovesBackInTheLayoutOfARowARecyclerScrollPlaced() {
        View heart = heartBesideTheCount();
        bind();

        count.setVisibility(View.VISIBLE);
        int size = View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY);
        row.measure(size, size);
        row.layout(0, 0, 400, 400);

        assertEquals(View.GONE, count.getVisibility());
        assertEquals(0, heart.getLeft());
    }

    private View heartBesideTheCount() {
        Settings.HIDE_COMMENT_LIKE_COUNT.save(true);
        LinearLayout bar = new LinearLayout(activity);
        View heart = new View(activity);
        row.removeView(count);
        bar.addView(count, new LinearLayout.LayoutParams(60, 40));
        bar.addView(heart, new LinearLayout.LayoutParams(40, 40));
        row.addView(bar, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        return heart;
    }

    /**
     * #352: the picture's frame sits at the start of the row with the name and text after it. A
     * horizontal row stands in for TikTok's ConstraintLayout, which places the name after the
     * frame the same way and moves it over when the frame is GONE.
     */
    private View[] rowWithAPicture() {
        LinearLayout line = new LinearLayout(activity);
        View picture = new FrameLayout(activity);
        picture.setId(AVATAR_ID);
        View name = new View(activity);
        line.addView(picture, new LinearLayout.LayoutParams(AVATAR_SIZE, AVATAR_SIZE));
        line.addView(name, new LinearLayout.LayoutParams(120, 20));
        row.addView(line, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        return new View[] {picture, name};
    }

    private void layOut() {
        row.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.AT_MOST));
        row.layout(0, 0, 400, row.getMeasuredHeight());
    }

    @Test public void thePictureStaysWithTheSwitchOff() {
        View[] views = rowWithAPicture();
        bind();
        layOut();
        assertEquals(View.VISIBLE, views[0].getVisibility());
        assertEquals(AVATAR_SIZE, views[1].getLeft());
    }

    /** Gone during the bind itself, so the row's first layout already has the name at the start. */
    @Test public void theNameTakesThePicturesPlaceFromTheFirstLayout() {
        Settings.HIDE_COMMENT_AVATARS.save(true);
        View[] views = rowWithAPicture();
        CommentTools.registerCommentCell(row, new Manager());
        assertEquals(View.GONE, views[0].getVisibility());
        layOut();
        assertEquals("a gap was left where the picture was", 0, views[1].getLeft());
        assertEquals("the line kept the picture's height", 20,
                ((View) views[1].getParent()).getMeasuredHeight());
        assertEquals(View.VISIBLE, count.getVisibility());
        assertEquals(View.VISIBLE, thumbsDown.getVisibility());
    }

    /** TikTok can show the frame again after the bind, which the row's next layout catches. */
    @Test public void aPictureTikTokShowsAgainGoesBeforeTheNextFrame() {
        Settings.HIDE_COMMENT_AVATARS.save(true);
        View[] views = rowWithAPicture();
        bind();
        views[0].setVisibility(View.VISIBLE);
        layOut();
        assertEquals(View.GONE, views[0].getVisibility());
        assertEquals(0, views[1].getLeft());
    }

    /** The block switch's button is that thumbs down, so hiding it would take the block away. */
    @Test public void blockFromCommentKeepsTheThumbsDown() {
        Settings.BLOCK_FROM_COMMENT.save(true);
        Settings.HIDE_COMMENT_DISLIKE.save(true);
        bind();
        assertEquals(View.VISIBLE, thumbsDown.getVisibility());
    }

    @Test public void aConfirmedBlockTakesTheCommentersCommentsOutOfTheList() throws Exception {
        Settings.BLOCK_FROM_COMMENT.save(true);
        Manager manager = new Manager();
        CommentTools.registerCommentCell(row, manager);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        var serviceType = BlockAuthorService.class;
        Object previousService = ReflectionHelpers.getStaticField(serviceType, "cachedService");
        Object previousMethod = ReflectionHelpers.getStaticField(serviceType, "cachedBlockMethod");
        ReflectionHelpers.setStaticField(serviceType, "cachedService", new BlockService());
        ReflectionHelpers.setStaticField(serviceType, "cachedBlockMethod",
                BlockService.class.getMethod("block", String.class, String.class, int.class, int.class));
        try {
            assertTrue(thumbsDown.performClick());
            Utils.awaitBackgroundTasksForTests();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(List.of(manager.comment.getUser()), CommentDeleteVM.POSTED);
        } finally {
            Utils.awaitBackgroundTasksForTests();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            ReflectionHelpers.setStaticField(serviceType, "cachedService", previousService);
            ReflectionHelpers.setStaticField(serviceType, "cachedBlockMethod", previousMethod);
        }
    }

    /**
     * The bind hands the hook the comment itself, ahead of the branch only translations take: on
     * 47.5.3 and 47.6.3 the state holder was filled on that branch alone, so a comment in the
     * reader's own language never got the block.
     */
    @Test public void aCommentHandedOverItselfGetsTheThumbsDownBlock() {
        Settings.BLOCK_FROM_COMMENT.save(true);
        Comment comment = new Comment();
        CommentTools.registerCommentCell(row, comment);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        Map<View, Object> cells = ReflectionHelpers.getStaticField(CommentTools.class, "CELL_COMMENTS");
        assertSame(comment, cells.get(row));
        assertEquals("Block this commenter", String.valueOf(thumbsDown.getContentDescription()));
    }

    /** A cell state holder carrying a comment, which is what findComment reaches for. */
    public static final class Manager {
        public final Comment comment = new Comment();
    }

    @SuppressWarnings("unused")
    public static final class Comment {
        private final User user = new User();

        Comment() {
            user.uid = "200";
            user.uniqueId = "commenter200";
        }

        public User getUser() { return user; }
        public String getCid() { return "c1"; }
    }

    public static final class BlockService {
        public Call block(String uid, String secUid, int type, int source) {
            return new Call();
        }
    }

    public static final class Call {
        public Response execute() { return new Response(); }
    }

    public static final class Response {
        public Body body() { return new Body(); }
    }

    public static final class Body {
        public final int statusCode = 0;
    }
}
