/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.feed;

import android.app.Activity;
import android.graphics.Rect;
import android.text.Layout;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import app.morphe.extension.shared.GlobalLayoutHook;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.blockauthor.CurrentVideoAuthor;
import app.morphe.extension.tiktok.blockauthor.FeedVisibility;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.interaction.GestureActions;
import app.morphe.extension.tiktok.navigation.FrontWindow;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Puts the country a video was posted from next to the creator's name on the feed, and on a
 * video opened from search, a profile or a sound, which plays in a detail pager of its own.
 * Show engagement rate puts the video's rate after it on the same row, through the same hook.
 *
 * The name lives in a {@code title} button, which is a generic id the comment rows use as
 * well, so the row is identified structurally instead: the feed's author row is the parent
 * that holds both {@code title} and {@code tv_post_time}. The region comes from the Aweme
 * that {@link CurrentVideoAuthor} says is on screen, so it follows the player rather than
 * the feed's prefetch.
 */
public final class AuthorRegion {
    private static final String NAME_ID = "title";
    private static final String POST_TIME_ID = "tv_post_time";

    /**
     * Separates the name from the country, matching the row's own middle dot. A comment's
     * country follows its time with the same one.
     */
    public static final String SEPARATOR = " · ";

    private static final String FIRST_STRONG_ISOLATE = String.valueOf((char) 0x2068);
    private static final String POP_DIRECTIONAL_ISOLATE = String.valueOf((char) 0x2069);

    private static int nameViewId;
    private static int postTimeViewId;

    private static WeakReference<Activity> activityReference = new WeakReference<>(null);
    private static final GlobalLayoutHook LAYOUT_HOOK = new GlobalLayoutHook();

    /** The name as TikTok wrote it, before a country was appended to it. */
    private static WeakReference<TextView> decoratedName = new WeakReference<>(null);
    private static CharSequence originalName;

    /** Exactly what was written over it, so a row TikTok has since rebound is left alone. */
    private static CharSequence decoratedText;

    /** What that text was asked to say, so a name shortened to fit still counts as settled. */
    private static String decoratedHandle;
    private static String decoratedRegion;
    private static boolean decoratedIsolated;

    /** The row's width when the name was cut to fit, or -1 while no cut of ours is showing. */
    private static int fittedRowWidth = -1;

    /**
     * A video opened from search, a profile or a sound plays in its own activity, with the same
     * author row, and the hook only watched the main feed's window, so those videos never got a
     * country (#75). The hook moves to whichever feed window comes to the front. TikTok's
     * launcher entry is a second MainActivity under the feed's, and a theme change resumes it for
     * a moment while the feed can stay in front, so the hook goes back to the feed when it pauses.
     */
    private static final FrontWindow FRONT = new FrontWindow(true, new FrontWindow.Listener() {
        @Override public void onFront(Activity activity) {
            if (activity != activityReference.get()) installNow(activity);
        }

        @Override public void onGone(Activity activity) {
        }
    });

    /** The region is read by reflection, so it is resolved once per video, not per frame. */
    private static WeakReference<Object> regionAweme = new WeakReference<>(null);
    private static String regionValue;

    private static WeakReference<Object> handleAweme = new WeakReference<>(null);
    private static String handleValue;

    private AuthorRegion() {
    }

    /**
     * Called from the patched {@code MainActivity.onCreate} and {@code DetailActivity.onCreate};
     * the work is posted. A copy recreated behind the window in front runs it after it has
     * stopped again, and leaves the hook where it is.
     */
    public static void install(Activity activity) {
        if (activity == null) {
            return;
        }
        FRONT.add(activity);
        Utils.runOnMainThread(() -> {
            if (FRONT.mayTake(activity)) installNow(activity);
        });
    }

    private static void installNow(Activity activity) {
        try {
            if (activity.isFinishing()) {
                // Only the window the hook is on is torn down. A detail page whose posted install
                // runs after the user has already gone back would otherwise strip the feed's row
                // and take its hook, and the feed has resumed by then, so nothing reinstalls it.
                if (activity == activityReference.get()) {
                    stop();
                }
                return;
            }
            if (activity != activityReference.get()) {
                // The row in the window left behind gets its own name back.
                restore();
            }
            ViewGroup root = activity.findViewById(android.R.id.content);
            if (root == null) {
                stop();
                Logger.printInfo(() -> "Author region found no content view to watch");
                return;
            }
            // The running package, not TikTok's: a cloned build renames it, resource table and all (#59).
            // Both windows share it, so once found the ids hold for the process.
            if (nameViewId == 0 || postTimeViewId == 0) {
                nameViewId = activity.getResources().getIdentifier(NAME_ID, "id", activity.getPackageName());
                postTimeViewId = activity.getResources().getIdentifier(POST_TIME_ID, "id", activity.getPackageName());
            }
            if (nameViewId == 0 || postTimeViewId == 0) {
                stop();
                Logger.printInfo(() -> "Author region could not resolve the feed name row");
                return;
            }

            boolean installed = LAYOUT_HOOK.install(root, AuthorRegion::apply);
            activityReference = new WeakReference<>(activity);
            if (installed) {
                Logger.printDebug(() -> "Author region installed");
            }
            // A window coming back from behind a detail page need not lay out again, and its video
            // can be the one the detail page played, so no video change follows either.
            Utils.runOnMainThread(AuthorRegion::apply);
        } catch (Throwable ex) {
            Logger.printException(() -> "Could not install the author region", ex);
        }
    }

    /**
     * Takes the hook off and forgets the window it was on. Remembering it would leave the feed
     * bare: a detail page that finishes as it resumes takes the hook, and when the feed comes
     * back it still looks like the window the hook is on, so nothing installs it again.
     */
    private static void stop() {
        LAYOUT_HOOK.detach();
        restore();
        CaptionLine.clear();
        activityReference = new WeakReference<>(null);
    }

    /**
     * The player moved on to another video. A layout pass usually follows and does this anyway,
     * but a detail page lays out first while the feed's video is still the current one, and
     * nothing on it may lay out again once its own video starts.
     */
    public static void onVideoChanged() {
        if (!(SettingsStatus.authorRegionEnabled || SettingsStatus.engagementRateEnabled)
                || activityReference.get() == null) {
            return;
        }
        Utils.runOnMainThread(AuthorRegion::apply);
    }

    /**
     * The story each creator's row was last bound to, by the row's own view (#572). TikTok's story
     * viewer shows the feed's row, name and post time alike, and binds it again for every story it
     * moves to. The player can't say which story is up, since it never names a photo story, so
     * the row's own bind is what does. Weak both ways: the row and the story are TikTok's.
     */
    private static final Map<View, WeakReference<Object>> BOUND_ROWS = new WeakHashMap<>();

    /**
     * Called as TikTok binds a creator's row, on the feed and in the story viewer, with the row's
     * component and the VideoItemParams it was handed.
     */
    public static void onRowBound(Object row, Object params) {
        // The viewer binds the row again as it opens, so a switch turned on later still finds it.
        if (!SettingsStatus.authorRegionEnabled || !Settings.SHOW_AUTHOR_REGION.get()) return;
        try {
            Object view = Reflect.property(row, "getContainerView", "containerView");
            if (!(view instanceof View)) return;
            Object story = Reflect.property(params, "getAweme", "aweme");
            Object before;
            synchronized (BOUND_ROWS) {
                WeakReference<Object> previous = story == null
                        ? BOUND_ROWS.remove(view)
                        : BOUND_ROWS.put((View) view, new WeakReference<>(story));
                before = previous == null ? null : previous.get();
            }
            // A story moved to need not lay the row out again, if its text came back the same.
            if (before != story) onVideoChanged();
        } catch (RuntimeException ex) {
            Logger.printException(() -> "Could not read the creator row's story", ex);
        }
    }

    /** The story the row holding {@code name} was last bound to, or null. */
    static Object boundStory(View name) {
        synchronized (BOUND_ROWS) {
            for (View at = name; at != null; ) {
                WeakReference<Object> story = BOUND_ROWS.get(at);
                if (story != null) return story.get();
                ViewParent parent = at.getParent();
                at = parent instanceof View ? (View) parent : null;
            }
        }
        return null;
    }

    /**
     * Puts the country by the creator's name in TikTok's story viewer (#572), read off the story
     * the row was bound to. Only the country: the handle and the engagement rate stay on the feed.
     * False when the viewer isn't up or has nothing to show, which leaves the caller to put the
     * row back.
     */
    private static boolean storyRow(Activity activity) {
        if (!SettingsStatus.authorRegionEnabled || !Settings.SHOW_AUTHOR_REGION.get()
                || !FeedVisibility.isStoryVisible(activity)) {
            return false;
        }
        TextView name = findName(activity.findViewById(android.R.id.content));
        if (name == null) return false;
        String region = shown(region(boundStory(name)));
        if (region == null) return false;
        decorate(name, null, region);
        HookStatus.bound("story country", "story row");
        return true;
    }

    private static void apply() {
        try {
            Activity activity = activityReference.get();
            if (activity == null) {
                LAYOUT_HOOK.detach();
                return;
            }
            if (activity.isFinishing()) {
                stop();
                return;
            }

            if (!FeedVisibility.isOnFeed(activity)) {
                if (!storyRow(activity)) restore();
                return;
            }

            // Resolving the text first keeps the view tree search off the layout path for
            // every video that has nothing to show.
            Object aweme = CurrentVideoAuthor.getAweme();
            boolean line = CaptionLine.wanted();
            String[] wanted = decoration(aweme, line);
            if (wanted == null && !line) {
                restore();
                CaptionLine.clear();
                return;
            }

            View content = activity.findViewById(android.R.id.content);
            TextView name = findName(content);
            if (line && !CaptionLine.show(name, content, lineCountry(aweme))) {
                // No caption to go under (#410), so the country stays beside the name.
                wanted = decoration(aweme, false);
            } else if (!line) {
                CaptionLine.clear();
            }
            if (wanted == null) {
                restore();
            } else {
                decorate(name, wanted[0], wanted[1]);
            }
        } catch (Throwable ex) {
            Logger.printException(() -> "Could not show the author region", ex);
        }
    }

    /**
     * The feed's author row is the one holding both the name and the post time. A comment
     * row carries the same {@code title} id but no post time, which is what keeps this off
     * the comment panel.
     *
     * <p>The pager keeps the cells either side of the video attached, so there is a row per
     * cell, and the first one in the tree is the cell above once you have swiped down. Taking
     * it put the country on the video off screen, and it only showed after swiping back up
     * (#75). With more than one row, the one whose cell shows most is the video's.
     */
    static TextView findName(View root) {
        if (root == null) {
            return null;
        }
        List<TextView> names = new ArrayList<>(3);
        collectNames(root, names);
        if (names.isEmpty()) {
            return null;
        }
        // Outside the pager there is no neighbour to mistake it for. Inside, a lone row still
        // has to be on screen: on a LIVE preview or an ad with no author row, the only row left
        // can be the cell beside it, and it would take this video's country.
        if (names.size() == 1 && GestureActions.cellOf(names.get(0)) == names.get(0)) {
            return names.get(0);
        }
        Rect visible = new Rect();
        TextView best = null;
        float bestShare = 0;
        for (TextView name : names) {
            float share = GestureActions.onScreenShare(GestureActions.cellOf(name), visible);
            if (share > bestShare) {
                best = name;
                bestShare = share;
            }
        }
        return best;
    }

    /** Every author row's name under {@code view}, skipping whatever is hidden. */
    private static void collectNames(View view, List<TextView> names) {
        // The post time marks the row even while it's hidden: TikTok keeps it GONE in the feed
        // unless the publish date is shown, and the name beside it still needs the country.
        if (view.getId() == postTimeViewId && view.getParent() instanceof ViewGroup) {
            View name = ((ViewGroup) view.getParent()).findViewById(nameViewId);
            if (name instanceof TextView && name.getVisibility() == View.VISIBLE) {
                names.add((TextView) name);
            }
        }
        if (view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                collectNames(group.getChildAt(i), names);
            }
        }
    }

    /**
     * Writes the row once. The handle replaces the display name; the country is appended
     * after whichever of the two is showing. TikTok rewrites the row's text on every bind,
     * so whatever is read here is its own text unless this already ran against the view.
     */
    static void decorate(TextView name, String handle, String region) {
        if (name == null || (handle == null && region == null)) {
            restore();
            return;
        }

        CharSequence current = name.getText();
        CharSequence written = decoratedText;
        boolean ours = name == decoratedName.get() && current != null && written != null
                && current.toString().equals(written.toString());

        if (ours && Objects.equals(handle, decoratedHandle) && Objects.equals(region, decoratedRegion)
                && decoratedIsolated == (region != null && isolate(name, label(originalName, handle), region))) {
            // Already saying this. Every layout pass lands here, and the first one after the
            // write is when a name TikTok cut short can be fitted. A call before that pass, from
            // a video change posted ahead of it, still sees the width of the name the row had
            // before, and a name cut to it never grew back: in a weighted row the name is as
            // wide as its text, so "Shaur… · CA" stayed beside an empty row (#127).
            if (!name.isLayoutRequested()) refit(name, originalName, handle, region);
            return;
        }

        // Put back whatever was written before, then read the name again: on a video
        // change the text read a moment ago belonged to the previous video, and building
        // on that is how a row ends up reading "creator - US - GB".
        restore();

        CharSequence text = name.getText();
        CharSequence updated = build(name, text, handle, region);
        if (text == null || updated == null || updated.toString().equals(text.toString())) {
            return;
        }

        decoratedName = new WeakReference<>(name);
        originalName = text;
        decoratedText = updated;
        decoratedHandle = handle;
        decoratedRegion = region;
        decoratedIsolated = region != null && isolate(name, label(text, handle), region);
        name.setText(updated);
        if (hasFixedWidth(name)) {
            // A row with a fixed width takes the new text without a layout pass, so no later pass
            // would come to fit it. Its layout is already rebuilt here.
            refit(name, text, handle, region);
        } else {
            // TikTok's name is 0dp with weight 1 in a wrap_content row (47.1.4), and a TextView
            // whose width isn't wrap_content keeps its old width on setText without asking for a
            // layout. The country was then squeezed into the width of the name alone and fit()
            // cut the name to make room, so a short name read "Rn D… · TR" beside a row with
            // plenty of space (#127). The row measures the new text first; the pass it asks for
            // fits it only if it's really out of room.
            name.requestLayout();
        }
    }

    /** A width the row can't change by measuring the text again. */
    private static boolean hasFixedWidth(TextView name) {
        ViewGroup.LayoutParams params = name.getLayoutParams();
        return params != null && params.width > 0;
    }

    private static void refit(TextView name, CharSequence original, String handle, String region) {
        CharSequence fitted = fit(name, label(original, handle), region);
        if (fitted != null && !fitted.toString().equals(String.valueOf(name.getText()))) {
            decoratedText = fitted;
            // Taken now, while the row still has the width the whole name overflowed. The next
            // pass can already be the one where the badge shrank, and a width read then would
            // make the smaller row the baseline (#127).
            fittedRowWidth = name.getParent() instanceof View ? ((View) name.getParent()).getWidth() : -1;
            name.setText(fitted);
        } else if (fitted == null) {
            regrow(name, original, handle, region);
        }
    }

    /**
     * Gives a name cut to fit more of its text back once the row has made room. A photo post's
     * badge reads "Photo" as the post comes up and shrinks to an icon a moment later, and a name
     * cut beside the wide badge stayed cut beside the small one (#127, S22). In TikTok's
     * wrap_content row (47.1.4) the row shrinks with the badge while the name stays as wide as
     * its cut text, so the room the name has now is its own width plus what the row gave up
     * since the cut. A row that keeps its width widens the name instead, which counts the same.
     */
    private static void regrow(TextView name, CharSequence original, String handle, String region) {
        CharSequence whole = build(name, original, handle, region);
        CharSequence label = label(original, handle);
        CharSequence shown = name.getText();
        if (whole == null || label == null || region == null || shown == null || fittedRowWidth < 0
                || whole.toString().equals(shown.toString()) || !(name.getParent() instanceof View)) {
            return;
        }
        boolean isolated = isolate(name, label, region);
        String tail = tail(region, isolated);
        if (!shown.toString().endsWith(tail)) return;
        String cutName = shown.subSequence(isolated ? 1 : 0, shown.length() - tail.length()).toString();
        int gaveUp = Math.max(0, fittedRowWidth - ((View) name.getParent()).getWidth());
        float room = name.getWidth() - name.getCompoundPaddingLeft() - name.getCompoundPaddingRight()
                + gaveUp - name.getPaint().measureText(tail);
        if (room <= 0) return;
        // The same cut again means nothing came free: a row measured afresh also gives back the
        // part of a letter the cut left unused, and writing the whole name for that would only
        // flash it for a frame before the next pass cut it to the same place. Compared as text:
        // a name cut by one letter is as long as the whole one, the "…" standing in for it.
        String longer = TextUtils.ellipsize(label, name.getPaint(), room, TextUtils.TruncateAt.END).toString();
        if (longer.equals(cutName) || longer.length() < cutName.length()) return;
        fittedRowWidth = -1;
        decoratedText = whole;
        name.setText(whole);
        name.requestLayout();
    }

    /**
     * TikTok cuts a long name short with an ellipsis, and the country after it went with it
     * (#75). Once the row has been laid out cut, the name itself is shortened so the country
     * reads whole. Null when the row fits, isn't laid out yet, or has no room for the country.
     */
    static CharSequence fit(TextView name, CharSequence label, String region) {
        if (label == null || region == null) {
            return null;
        }
        Layout layout = name.getLayout();
        if (layout == null || layout.getLineCount() != 1 || layout.getEllipsisCount(0) == 0) {
            return null;
        }
        boolean isolated = isolate(name, label, region);
        String tail = tail(region, isolated);
        float room = name.getWidth() - name.getCompoundPaddingLeft() - name.getCompoundPaddingRight()
                - name.getPaint().measureText(tail);
        if (room <= 0) {
            return null;
        }
        CharSequence shortened = TextUtils.ellipsize(label, name.getPaint(), room, TextUtils.TruncateAt.END);
        return shortened.length() == 0 ? null : join(shortened, tail, isolated);
    }

    /**
     * What the row should say. The handle replaces the display name outright; the country
     * follows whichever of the two is showing. concat rather than string addition, so a
     * styled name keeps its spans.
     */
    private static CharSequence build(TextView name, CharSequence original, String handle, String region) {
        CharSequence text = label(original, handle);
        if (text == null) {
            return null;
        }
        if (region == null) return text;
        boolean isolated = isolate(name, text, region);
        return join(text, tail(region, isolated), isolated);
    }

    /** Keep names and suffixes separate, letting their separator follow TikTok's paragraph direction. */
    private static boolean isolate(TextView name, CharSequence label, String region) {
        if (hasRtl(label) || hasRtl(region)) return true;
        switch (name.getTextDirection()) {
            case View.TEXT_DIRECTION_RTL:
            case View.TEXT_DIRECTION_FIRST_STRONG_RTL:
                return true;
            case View.TEXT_DIRECTION_LOCALE:
                return TextUtils.getLayoutDirectionFromLocale(Locale.getDefault()) == View.LAYOUT_DIRECTION_RTL;
            case View.TEXT_DIRECTION_INHERIT:
            case View.TEXT_DIRECTION_FIRST_STRONG:
                return name.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            default:
                return false;
        }
    }

    private static boolean hasRtl(CharSequence text) {
        for (int at = 0; at < text.length();) {
            int point = Character.codePointAt(text, at);
            at += Character.charCount(point);
            byte direction = Character.getDirectionality(point);
            if (direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT
                    || direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
                    || direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING
                    || direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE || point == 0x2067) return true;
        }
        return false;
    }

    private static String tail(String region, boolean isolated) {
        String text = SEPARATOR + region;
        // Country and rate are separate fields. Their own directions keep localized numbers
        // intact, while the paragraph puts the country nearest the name in either direction.
        return isolated ? POP_DIRECTIONAL_ISOLATE + SEPARATOR + FIRST_STRONG_ISOLATE
                + region.replace(SEPARATOR, POP_DIRECTIONAL_ISOLATE + SEPARATOR + FIRST_STRONG_ISOLATE)
                + POP_DIRECTIONAL_ISOLATE : text;
    }

    private static CharSequence join(CharSequence label, String tail, boolean isolated) {
        return isolated ? TextUtils.concat(FIRST_STRONG_ISOLATE, label, tail) : TextUtils.concat(label, tail);
    }

    /** The name part of the row: the handle when asked for, otherwise TikTok's own name. */
    private static CharSequence label(CharSequence original, String handle) {
        if (original == null) {
            return null;
        }
        return handle == null ? original : "@" + handle;
    }

    /** Lets a test drive the ids the activity's resources would otherwise supply. */
    static void setViewIds(int nameId, int postTimeId) {
        nameViewId = nameId;
        postTimeViewId = postTimeId;
    }

    /** The post time's id, which CaptionLine finds the row's date by. */
    static int postTimeId() {
        return postTimeViewId;
    }

    /**
     * The country for the line under the caption (#410), named in full, or null when Show where
     * a video was posted is off or the video has none.
     */
    static String lineCountry(Object aweme) {
        if (!SettingsStatus.authorRegionEnabled || !Settings.SHOW_AUTHOR_REGION.get()) {
            return null;
        }
        return CaptionLine.countryLabel(region(aweme));
    }

    /** The two letter country the current video was posted from, upper case. */
    private static String region(Object aweme) {
        if (aweme == null) {
            regionAweme = new WeakReference<>(null);
            regionValue = null;
            return null;
        }
        if (aweme == regionAweme.get()) {
            return regionValue;
        }

        regionValue = countryCode(Reflect.string(aweme, "getRegion", "region"));
        regionAweme = new WeakReference<>(aweme);
        Object author = Reflect.property(aweme, "getAuthor", "author");
        rememberSeen(Reflect.string(author, "getUid", "uid"), handle(aweme), regionValue);
        return regionValue;
    }

    /** How many creators' countries are kept for the comment list to fall back on. */
    private static final int MAX_SEEN = 256;

    /**
     * The country of every creator whose video was bound in the feed lately, by handle. Some
     * payloads leave the country off a comment's account (S22, 47.1.4), while the video it sits
     * under, or an earlier one by the same creator, did carry it. Access ordered and bounded, so
     * it keeps the creators the reader met last; the bind runs on the main thread but the
     * comment cell may ask from another, so every touch is under the map's lock.
     */
    private static final Map<String, String> SEEN_AT_BIND = new LinkedHashMap<String, String>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_SEEN;
        }
    };

    /**
     * One spelling of a handle for both sides of the cache: the at sign and spaces off, lower
     * case, because handles are not case sensitive. Null for no handle.
     */
    static String handleKey(String handle) {
        if (handle == null) {
            return null;
        }
        String key = handle.trim();
        if (key.startsWith("@")) {
            key = key.substring(1).trim();
        }
        return key.isEmpty() ? null : key.toLowerCase(Locale.ROOT);
    }

    /**
     * The same countries by account id (#201). A uid never changes spelling or owner, so it
     * answers for a commenter whose handle is missing or was changed since the video was bound.
     * Bounded and access ordered like the handle cache, under its own lock.
     */
    private static final Map<String, String> SEEN_BY_UID = new LinkedHashMap<String, String>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_SEEN;
        }
    };

    public static void rememberSeen(String handle, String region) {
        rememberSeen(null, handle, region);
    }

    /** Remembers a country under the account's id and its handle, whichever of the two is known. */
    public static void rememberSeen(String uid, String handle, String region) {
        String code = countryCode(region);
        if (code == null) {
            return;
        }
        String key = handleKey(handle);
        if (key != null) {
            synchronized (SEEN_AT_BIND) {
                SEEN_AT_BIND.put(key, code);
            }
        }
        String id = uid == null ? null : uid.trim();
        if (id != null && !id.isEmpty()) {
            synchronized (SEEN_BY_UID) {
                SEEN_BY_UID.put(id, code);
            }
        }
    }

    /**
     * What a comment's own account carried, kept for the same person's later comments: the uid
     * always, the handle only when the feed hasn't already remembered one, so a country the
     * feed bound is never replaced by a comment's.
     */
    public static void learnFromComment(String uid, String handle, String region) {
        String code = countryCode(region);
        if (code == null) {
            return;
        }
        String key = handleKey(handle);
        if (key != null) {
            synchronized (SEEN_AT_BIND) {
                if (!SEEN_AT_BIND.containsKey(key)) {
                    SEEN_AT_BIND.put(key, code);
                }
            }
        }
        rememberSeen(uid, null, code);
    }

    /** The country last remembered for this account id, or null. */
    public static String seenRegionByUid(String uid) {
        String id = uid == null ? null : uid.trim();
        if (id == null || id.isEmpty()) {
            return null;
        }
        synchronized (SEEN_BY_UID) {
            return SEEN_BY_UID.get(id);
        }
    }

    /**
     * The country a creator's video last showed in the feed, or null when none was bound with
     * one. The exact handle is the key, so a different commenter never gets someone else's.
     */
    public static String seenRegion(String handle) {
        String key = handleKey(handle);
        if (key == null) {
            return null;
        }
        synchronized (SEEN_AT_BIND) {
            return SEEN_AT_BIND.get(key);
        }
    }

    /** Lets a test start from no remembered creators. */
    public static void forgetSeenRegions() {
        synchronized (SEEN_AT_BIND) {
            SEEN_AT_BIND.clear();
        }
        synchronized (SEEN_BY_UID) {
            SEEN_BY_UID.clear();
        }
        regionAweme = new WeakReference<>(null);
        regionValue = null;
    }

    /**
     * A country code the way Hushfeed shows one, trimmed and upper case, or null when there's
     * none. The feed's row and a comment's time both go through this.
     */
    public static String regionCode(String raw) {
        String trimmed = raw == null ? null : raw.trim();
        return trimmed == null || trimmed.isEmpty() ? null : trimmed.toUpperCase(Locale.ROOT);
    }

    /**
     * A real country: two letters A to Z, upper case, or null. Ads carry a made up region such
     * as {@code FAKE-AD} (#410), which must never show as a country or land in the caches.
     */
    public static String countryCode(String raw) {
        String code = regionCode(raw);
        if (code == null || code.length() != 2) {
            return null;
        }
        for (int i = 0; i < 2; i++) {
            char c = code.charAt(i);
            if (c < 'A' || c > 'Z') {
                return null;
            }
        }
        return code;
    }

    /**
     * A country code the way the reader asked to see it: its flag with Show the country as a
     * flag on (#157), made of the two regional indicator letters every flag emoji is, or else the
     * code. With Keep the letters after the flag on too (#547) it's both, the flag and then the
     * code, since a small country's flag is hard to tell apart. Anything that isn't two letters
     * A to Z stays as it is. Wherever the code shows, it has the letters Country code letters
     * picked (#592).
     */
    public static String shown(String code) {
        if (!Settings.REGION_AS_FLAG.get()) {
            return letters(code);
        }
        String flag = flag(code);
        if (flag == null) {
            return code;
        }
        return Settings.REGION_FLAG_WITH_CODE.get() ? flag + " " + letters(code) : flag;
    }

    /** Country code letters' picks: TikTok's two letters, or ISO 3166's three. */
    public static final String LETTERS_TWO = "two";
    public static final String LETTERS_THREE = "three";

    /** ISO 3166's countries, each two-letter code with its three-letter one, read once. */
    private static Map<String, String> threeByTwo;
    private static String keptFrom;
    private static Set<String> kept = Collections.emptySet();

    /**
     * A country's code with as many letters as Country code letters asks for (#592): TikTok's
     * two, or with Three letters picked the code ISO 3166 gives the same country, so US reads USA
     * and PG reads PNG. A country on the Keep two letters for list stays at two, and so does a
     * code ISO 3166 has no country for (AA, ZZ), which has no three-letter code to show.
     */
    public static String letters(String code) {
        if (code == null || !LETTERS_THREE.equals(Settings.REGION_CODE_LETTERS.get())) {
            return code;
        }
        String three = threeByTwo().get(code);
        if (three == null || keptAtTwo().contains(code)) {
            return code;
        }
        return three;
    }

    private static synchronized Map<String, String> threeByTwo() {
        if (threeByTwo == null) {
            Map<String, String> codes = new HashMap<>();
            for (String two : Locale.getISOCountries()) {
                try {
                    String three = new Locale("", two).getISO3Country();
                    if (three != null && three.length() == 3) {
                        codes.put(two, three.toUpperCase(Locale.ROOT));
                    }
                } catch (MissingResourceException noThreeLetters) {
                    // A listed country the platform has no three-letter code for keeps its two.
                }
            }
            threeByTwo = codes;
        }
        return threeByTwo;
    }

    /** The two-letter code of a country written with two or three letters, or null for none. */
    static String twoLettersOf(String entry) {
        String upper = entry.toUpperCase(Locale.ROOT);
        Map<String, String> codes = threeByTwo();
        if (upper.length() == 2) {
            return codes.containsKey(upper) ? upper : null;
        }
        if (upper.length() == 3) {
            for (Map.Entry<String, String> country : codes.entrySet()) {
                if (country.getValue().equals(upper)) {
                    return country.getKey();
                }
            }
        }
        return null;
    }

    /** The countries on Keep two letters for, by their two letters, read again when it changes. */
    private static synchronized Set<String> keptAtTwo() {
        String value = Settings.REGION_CODE_KEEP_TWO.get();
        if (value == null) {
            value = "";
        }
        if (!value.equals(keptFrom)) {
            Set<String> codes = new HashSet<>();
            for (String entry : entries(value)) {
                String two = twoLettersOf(entry);
                if (two != null) {
                    codes.add(two);
                }
            }
            kept = codes;
            keptFrom = value;
        }
        return kept;
    }

    /** What was typed, cut at commas, semicolons, spaces and new lines. */
    private static List<String> entries(String value) {
        List<String> entries = new ArrayList<>();
        StringBuilder entry = new StringBuilder();
        for (int i = 0; i <= value.length(); i++) {
            char c = i < value.length() ? value.charAt(i) : ',';
            if (c == ',' || c == ';' || Character.isWhitespace(c)) {
                if (entry.length() > 0) {
                    entries.add(entry.toString());
                    entry.setLength(0);
                }
            } else {
                entry.append(c);
            }
        }
        return entries;
    }

    /** Keep two letters for's check: names the first entry that isn't a country's code. */
    public static String keepTwoProblem(String value) {
        if (value == null) {
            return null;
        }
        for (String entry : entries(value)) {
            if (twoLettersOf(entry) == null) {
                return L10n.f("%1$s isn't a country code. Use two or three letters, like FJ or FJI.", entry);
            }
        }
        return null;
    }

    /** The flag emoji for two letters A to Z, whatever the switches say, or null for anything else. */
    static String flag(String code) {
        if (code == null || code.length() != 2) {
            return null;
        }
        StringBuilder flag = new StringBuilder(4);
        for (int i = 0; i < 2; i++) {
            char letter = code.charAt(i);
            if (letter < 'A' || letter > 'Z') {
                return null;
            }
            flag.appendCodePoint(0x1F1E6 + (letter - 'A'));
        }
        return flag.toString();
    }

    /**
     * The handle and what follows the name for the video on screen, in that order, or null
     * when no switch asks for anything this video can supply. What follows is the country, the
     * engagement rate or both. Each switch only ever reads its own value: turning the country
     * on must not start showing handles. Either patch installs this row, so each switch also
     * needs its own patch, or a switch saved before it was left out would still show.
     */
    static String[] decoration(Object aweme) {
        return decoration(aweme, CaptionLine.wanted());
    }

    /** As above, with {@code line} saying whether the country goes on the caption's line instead. */
    static String[] decoration(Object aweme, boolean line) {
        boolean names = SettingsStatus.authorRegionEnabled;
        String handle = names && Settings.SHOW_AUTHOR_HANDLE.get() ? handle(aweme) : null;
        boolean showRegion = names && Settings.SHOW_AUTHOR_REGION.get();
        // Reading the country is also what feeds the comment list's fallback, so it is read
        // when the commenter switch wants it even if the feed's own row does not show it.
        boolean wantSeen = names && SettingsStatus.commenterDetailsEnabled && Settings.SHOW_COMMENTER_REGION.get();
        String read = showRegion || wantSeen ? region(aweme) : null;
        // With the line under the caption on, the country goes there instead (#410).
        String region = showRegion && !line ? shown(read) : null;
        String rate = EngagementRate.forVideo(aweme);
        String tail = region == null ? rate : rate == null ? region : region + SEPARATOR + rate;
        return handle == null && tail == null ? null : new String[]{handle, tail};
    }

    /** The creator's @name for the current video, without the at sign. */
    private static String handle(Object aweme) {
        if (aweme == null) {
            handleAweme = new WeakReference<>(null);
            handleValue = null;
            return null;
        }
        if (aweme == handleAweme.get()) {
            return handleValue;
        }

        Object author = Reflect.property(aweme, "getAuthor", "author");
        String unique = Reflect.string(author, "getUniqueId", "uniqueId");
        String trimmed = unique == null ? null : unique.trim();
        handleValue = trimmed == null || trimmed.isEmpty() ? null : trimmed;
        handleAweme = new WeakReference<>(aweme);
        return handleValue;
    }

    static void restore() {
        TextView name = decoratedName.get();
        CharSequence previous = originalName;
        CharSequence written = decoratedText;
        decoratedName = new WeakReference<>(null);
        originalName = null;
        decoratedText = null;
        decoratedHandle = null;
        decoratedRegion = null;
        decoratedIsolated = false;
        fittedRowWidth = -1;

        if (name == null || previous == null || written == null) {
            return;
        }

        // Only undo the exact edit made here. A row TikTok has rebound since carries its
        // own text, and a new creator's name can begin with the old one, so a prefix test
        // would truncate a genuine name.
        CharSequence now = name.getText();
        if (now != null && now.toString().equals(written.toString())) {
            name.setText(previous);
            // Putting the name back is a write like any other: in TikTok's weighted row it keeps
            // the width of what was showing, so a display name longer than "@handle · US" came
            // back cut beside an empty row until something else laid the row out (#127).
            if (!hasFixedWidth(name)) name.requestLayout();
        }
    }
}
