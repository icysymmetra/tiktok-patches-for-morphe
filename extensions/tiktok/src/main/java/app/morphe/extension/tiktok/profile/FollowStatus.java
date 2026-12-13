/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.profile;

import android.content.Context;
import android.graphics.Color;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.style.AbsoluteSizeSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.tiktok.SignedInUser;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.publishdate.AlwaysShowPublishDatePatch;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.AnimatedText;

/**
 * Says on a profile whether it follows you, and marks the accounts in a follow list that you
 * follow and that don't follow you back.
 *
 * <p>Both come from data TikTok already has. A profile's header is laid out by TikTok's server
 * from text items, and each item can reach the profile's common info, whose relation part holds
 * {@code followStatus} (yours towards them: 0 none, 1 following, 2 mutual) and
 * {@code followerStatus} (theirs towards you: 1 when they follow you). A follow list cell binds
 * the account's {@code User}, which carries the same two numbers. The label is a small text view
 * of ours placed under the @username, or beside it when the row it sits in is horizontal. Where
 * the layout is something else, nothing is added.
 *
 * <p>The same header label can also say the month the account was made ("Joined Jan 2020"). The
 * profile response doesn't send that, but the account's ID carries it in its top 32 bits, the way
 * a post ID carries its posting time.
 *
 * <p>A second label under that one says what changed since the last visit ({@link ProfileChanges}).
 */
public final class FollowStatus {
    static final int FOLLOWING = 1;
    static final int MUTUAL = 2;
    static final String FOLLOWS_YOU = "Follows you";
    static final String NOT_FOLLOWING_BACK = "Doesn't follow you back";
    static final String JOINED = "Joined %s";
    /** Marks the label views this class adds, so a rebind finds and reuses them. */
    static final String LABEL_TAG = "hushfeed_follow_status";
    /** Marks the second header label, the one that says what changed since the last visit. */
    static final String CHANGES_TAG = "hushfeed_profile_changes";
    /** Marks the Edit on this phone button of Local edits on other profiles (#549), last of them all. */
    static final String EDIT_TAG = "hushfeed_local_profile_edit";
    private static final int MAX_CLIMB = 4;
    private static final String USER_CLASS = "com.ss.android.ugc.aweme.profile.model.User";

    private static final Map<Class<?>, Field> USER_FIELDS = new ConcurrentHashMap<>();
    /** The @username a header label was last placed under, and its profile, for a late count. */
    private static volatile WeakReference<TextView> lastHandle;
    private static volatile String lastHandleUid;
    /**
     * The size TikTok draws a profile's stat words at (Following, Followers, Likes under their
     * numbers), in px, read from the last count a profile header bound, or 0 before the first.
     * TikTok picks that style by experiment, so it is read rather than fixed (#519).
     */
    static volatile float statWordPx;
    /** The header label last placed, so a stat bound after it can resize its video count. */
    private static volatile WeakReference<TextView> lastHeaderLabel;

    private FollowStatus() {
    }

    static boolean enabled() {
        return SettingsStatus.followStatusEnabled && Settings.SHOW_FOLLOW_STATUS.get();
    }

    /** A profile header gets a label while any of its four switches, or Local edits on other profiles, is on. */
    static boolean headerEnabled() {
        return SettingsStatus.followStatusEnabled && (Settings.SHOW_FOLLOW_STATUS.get()
                || Settings.SHOW_JOIN_DATE.get() || Settings.SHOW_PROFILE_CHANGES.get()
                || Settings.SHOW_PROFILE_VIDEO_COUNT.get() || Settings.LOCAL_OTHER_PROFILES.get());
    }

    /**
     * The month and year the account with this ID was made, the way the phone's language writes
     * them ("Jan 2020"), or null for an ID that carries no time.
     */
    @Nullable
    static String joinMonth(@Nullable String uid, long nowMillis, Locale locale, TimeZone zone) {
        long seconds = AlwaysShowPublishDatePatch.fromId(uid, nowMillis);
        if (seconds <= 0) return null;
        SimpleDateFormat format = new SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "MMMy"), locale);
        format.setTimeZone(zone);
        return format.format(new Date(seconds * 1000L));
    }

    /**
     * The header label in the phone's language: the follow label, the join month, both with a
     * dot between, or null when neither has anything to say.
     */
    @Nullable
    static String headerText(Context context, @Nullable String label, @Nullable String month) {
        return headerText(context, label, month, null);
    }

    /**
     * As above, with how many videos the profile has last ("22 videos"), or none for null (#519).
     * The count gets a line of its own after anything else, since at the stat words' size it no
     * longer fits beside the follow label and the join month before the avatar.
     */
    @Nullable
    static String headerText(Context context, @Nullable String label, @Nullable String month,
                             @Nullable Integer videos) {
        StringBuilder text = new StringBuilder();
        if (label != null) text.append(L10n.t(context, label));
        if (month != null) append(text, L10n.f(context, JOINED, month));
        if (videos != null && videos >= 0) {
            if (text.length() > 0) text.append('\n');
            text.append(videoText(context, videos));
        }
        return text.length() == 0 ? null : text.toString();
    }

    /** "22 videos" in the phone's language and digits (#519). */
    static String videoText(Context context, int videos) {
        String count = NumberFormat.getIntegerInstance(Locale.getDefault()).format(videos);
        return L10n.quantity(context, videos, "%1$s video", "%1$s videos", count);
    }

    /**
     * The header label {@link #headerText} words, with its video count, always last, drawn at the
     * size of the header's stat words, so it reads like Followers and Likes rather than the small
     * print the rest of the label is (#519). Before any stat has bound, the count takes the size
     * of the handle it sits under.
     */
    @Nullable
    static CharSequence headerLine(TextView anchor, @Nullable String label, @Nullable String month,
                                   @Nullable Integer videos) {
        Context context = anchor.getContext();
        String text = headerText(context, label, month, videos);
        if (text == null || videos == null || videos < 0) return text;
        SpannableString line = new SpannableString(text);
        float px = statWordPx > 0f ? statWordPx : anchor.getTextSize();
        line.setSpan(new AbsoluteSizeSpan(Math.round(px)), text.length() - videoText(context, videos).length(),
                text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return line;
    }

    /**
     * From the profile count bridges, as TikTok binds a stat's number: the word under it gives
     * the size a header label's video count is drawn at. A label placed before its stats bound
     * gets its count resized here. Never throws.
     */
    static void statBound(@Nullable TextView count) {
        try {
            TextView word = statWord(count);
            float px = word == null ? 0f : word.getTextSize();
            if (px <= 0f || px == statWordPx) return;
            statWordPx = px;
            WeakReference<TextView> reference = lastHeaderLabel;
            TextView label = reference == null ? null : reference.get();
            if (label == null || !label.isAttachedToWindow()) return;
            label.post(() -> {
                try {
                    resizeCount(label, px);
                } catch (Throwable error) {
                    Logger.printException(() -> "Follow status: could not resize the video count", error);
                }
            });
        } catch (Throwable error) {
            Logger.printDebug(() -> "Follow status: could not read a profile stat's size: " + error);
        }
    }

    /**
     * The word under a stat's number (Followers and the rest): the text beside {@code count} in
     * its own box that shows no digit, so a layout that puts every number in one row never hands
     * back another number. Null when there is none.
     */
    @Nullable
    static TextView statWord(@Nullable TextView count) {
        ViewParent parent = count == null ? null : count.getParent();
        if (!(parent instanceof ViewGroup)) return null;
        ViewGroup box = (ViewGroup) parent;
        for (int index = 0; index < box.getChildCount(); index++) {
            View child = box.getChildAt(index);
            if (child == count || !(child instanceof TextView) || isOurs(child)) continue;
            if (!hasDigit(((TextView) child).getText())) return (TextView) child;
        }
        return null;
    }

    private static boolean hasDigit(@Nullable CharSequence text) {
        if (text == null) return false;
        for (int index = 0; index < text.length(); index++) {
            if (Character.isDigit(text.charAt(index))) return true;
        }
        return false;
    }

    /** Draws the video count a header label ends with at {@code px}; a label without one is left alone. */
    static void resizeCount(TextView label, float px) {
        CharSequence text = label.getText();
        if (!(text instanceof Spanned)) return;
        Spanned shown = (Spanned) text;
        AbsoluteSizeSpan[] sizes = shown.getSpans(0, shown.length(), AbsoluteSizeSpan.class);
        if (sizes.length != 1 || sizes[0].getSize() == Math.round(px)) return;
        SpannableString line = new SpannableString(shown.toString());
        line.setSpan(new AbsoluteSizeSpan(Math.round(px)), shown.getSpanStart(sizes[0]), shown.getSpanEnd(sizes[0]),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setText(line);
    }

    private static void append(StringBuilder text, String part) {
        if (text.length() > 0) text.append(" · ");
        text.append(part);
    }

    /** The header label for a relation, or null when there is nothing to say. */
    @Nullable
    static String headerLabel(@Nullable Integer followStatus, @Nullable Integer followerStatus) {
        int mine = followStatus == null ? 0 : followStatus;
        int theirs = followerStatus == null ? 0 : followerStatus;
        if (theirs == FOLLOWING || mine == MUTUAL) return FOLLOWS_YOU;
        if (mine == FOLLOWING) return NOT_FOLLOWING_BACK;
        return null;
    }

    /** A follow list only marks the accounts you follow that don't follow back. */
    @Nullable
    static String listLabel(@Nullable Integer followStatus, @Nullable Integer followerStatus) {
        int mine = followStatus == null ? 0 : followStatus;
        int theirs = followerStatus == null ? 0 : followerStatus;
        return mine == FOLLOWING && theirs != FOLLOWING ? NOT_FOLLOWING_BACK : null;
    }

    /**
     * From TikTok's bind of each text item in a profile header, with the item's view and the
     * profile's common info. Only the item showing the @username gets the label.
     */
    public static void onHeaderText(View view, Object commonInfo) {
        try {
            if (!(view instanceof TextView)) return;
            animateOwnName((TextView) view, commonInfo);
            if (!headerEnabled()) {
                hideLabels(view);
                return;
            }
            if (commonInfo == null) return;
            Object profile = Reflect.property(commonInfo, "getUserProfileInfo", "userProfileInfo");
            Object relation = Reflect.property(commonInfo, "getUserRelationInfo", "userRelationInfo");
            String username = Reflect.string(profile, "getUsername", "username");
            if (username == null) return;
            String uid = Reflect.string(profile, "getUid", "uid");
            boolean own = isSignedInUser(uid);
            String label = own || !Settings.SHOW_FOLLOW_STATUS.get() ? null : headerLabel(
                    asInteger(Reflect.property(relation, "getFollowStatus", "followStatus")),
                    asInteger(Reflect.property(relation, "getFollowerStatus", "followerStatus")));
            String month = own || !Settings.SHOW_JOIN_DATE.get() ? null
                    : joinMonth(uid, System.currentTimeMillis(), Locale.getDefault(), TimeZone.getDefault());
            Object statics = Reflect.property(commonInfo, "getUserStaticsInfo", "userStaticsInfo");
            Integer videos = asInteger(Reflect.property(statics, "getAwemeCount", "awemeCount"));
            if (videos != null && ProfileChanges.enabled()) {
                ProfileChanges.observe(uid, ProfileChanges.Metric.VIDEOS, videos);
            }
            // TikTok's own count of the account's videos, on any profile, yours included (#519).
            Integer videoCount = Settings.SHOW_PROFILE_VIDEO_COUNT.get() ? videos : null;
            // Builds with Hushfeed's share sheet rows have the button there instead (#599).
            boolean editable = !own && LocalOtherProfiles.editable(uid) && LocalOtherProfileEditor.onPage();
            String nickname = Reflect.string(profile, "getNickname", "nickname");
            TextView text = (TextView) view;
            // The item sets its text after this call returns, so read it once the bind is done.
            text.post(() -> {
                try {
                    // A local @username (#599) stands in for the handle the labels go under.
                    if (isHandle(text.getText(), username) || LocalOtherProfileNames.showsLocalHandle(text, uid)) {
                        TextView header = place(text, headerLine(text, label, month, videoCount), null, LABEL_TAG);
                        lastHeaderLabel = header == null ? null : new WeakReference<>(header);
                        lastHandle = new WeakReference<>(text);
                        lastHandleUid = uid;
                        place(text, ProfileChanges.line(text.getContext(), uid), null, CHANGES_TAG);
                        TextView edit = place(text, editable ? L10n.t(text.getContext(),
                                LocalOtherProfileEditor.EDIT) : null, null, EDIT_TAG);
                        if (edit != null) LocalOtherProfileEditor.dress(edit, uid, username);
                    }
                    if (!own) LocalOtherProfileNames.onHeaderItem(text, uid, username, nickname);
                } catch (Throwable error) {
                    Logger.printException(() -> "Follow status: could not label the profile header", error);
                }
            });
        } catch (Throwable error) {
            Logger.printException(() -> "Follow status: could not read the profile header", error);
        }
    }

    /**
     * Animated text (#549): your own name and @username at the top of your profile, read once
     * the item has its text. Another text in the same item, or someone else's profile bound to
     * it, gives the colors back. It's worked out while Off too: TikTok binds the header once and
     * keeps it, so the text has to be known already for a later pick to reach it.
     */
    private static void animateOwnName(TextView text, @Nullable Object commonInfo) {
        Object profile = commonInfo == null ? null
                : Reflect.property(commonInfo, "getUserProfileInfo", "userProfileInfo");
        boolean own = isSignedInUser(Reflect.string(profile, "getUid", "uid"));
        String username = Reflect.string(profile, "getUsername", "username");
        String nickname = Reflect.string(profile, "getNickname", "nickname");
        text.post(() -> {
            try {
                if (own && isHandle(text.getText(), username)) {
                    AnimatedText.wearChosen(text, "profile username");
                } else if (own && nickname != null && !nickname.trim().isEmpty()
                        && shown(text.getText()).equals(nickname.trim())) {
                    AnimatedText.wearChosen(text, "profile name");
                } else {
                    AnimatedText.takeOff(text);
                }
            } catch (Throwable error) {
                Logger.printException(() -> "Animated text: could not color the profile name", error);
            }
        });
    }

    /**
     * A count arrived after the header was labelled (the relation bar binds on its own), so the
     * changes line under that profile's @username is worked out again. Never throws.
     */
    static void refreshChanges(String uid) {
        try {
            WeakReference<TextView> reference = lastHandle;
            TextView anchor = reference == null ? null : reference.get();
            if (anchor == null || uid == null || !uid.equals(lastHandleUid) || !anchor.isAttachedToWindow()) return;
            anchor.post(() -> {
                try {
                    if (!uid.equals(lastHandleUid)) return;
                    place(anchor, ProfileChanges.line(anchor.getContext(), uid), null, CHANGES_TAG);
                } catch (Throwable error) {
                    Logger.printException(() -> "Profile changes: could not update the profile header", error);
                }
            });
        } catch (Throwable error) {
            Logger.printException(() -> "Profile changes: could not reach the profile header", error);
        }
    }

    /** From TikTok's bind of a follower or following list cell, with the cell and its item. */
    public static void onRelationCell(View cell, Object item) {
        try {
            if (!(cell instanceof ViewGroup)) return;
            Object user = enabled() ? userOf(item) : null;
            if (user == null) {
                hideLabels(cell, cell);
                return;
            }
            String handle = Reflect.string(user, "getUniqueId", "uniqueId");
            String nickname = Reflect.string(user, "getNickname", "nickname");
            String uid = Reflect.string(user, "getUid", "uid");
            String label = isSignedInUser(uid) ? null : listLabel(
                    asInteger(Reflect.property(user, "getFollowStatus", "followStatus")),
                    asInteger(Reflect.property(user, "getFollowerStatus", "followerStatus")));
            ViewGroup root = (ViewGroup) cell;
            root.post(() -> {
                try {
                    hideLabels(root, root);
                    if (label == null) return;
                    TextView anchor = findText(root, handle, true);
                    if (anchor == null) anchor = findText(root, nickname, false);
                    if (anchor != null) place(anchor, L10n.t(anchor.getContext(), label), root);
                } catch (Throwable error) {
                    Logger.printException(() -> "Follow status: could not label a follow list cell", error);
                }
            });
        } catch (Throwable error) {
            Logger.printException(() -> "Follow status: could not read a follow list cell", error);
        }
    }

    /** Reads the account a follow list item holds: its one field of TikTok's User type. */
    @Nullable
    public static Object userOf(Object item) {
        if (item == null) return null;
        try {
            Class<?> type = item.getClass();
            Field field = USER_FIELDS.get(type);
            if (field == null) {
                for (Class<?> owner = type; owner != null && field == null; owner = owner.getSuperclass()) {
                    for (Field candidate : owner.getDeclaredFields()) {
                        if (USER_CLASS.equals(candidate.getType().getName())) {
                            candidate.setAccessible(true);
                            field = candidate;
                            break;
                        }
                    }
                }
                if (field == null) return null;
                USER_FIELDS.put(type, field);
            }
            return field.get(item);
        } catch (Throwable missing) {
            return null;
        }
    }

    static boolean isSignedInUser(@Nullable String uid) {
        if (uid == null) return false;
        String own = SignedInUser.id();
        return own != null && own.equals(uid);
    }

    @Nullable
    static Integer asInteger(@Nullable Object value) {
        return value instanceof Number ? ((Number) value).intValue() : null;
    }

    /** The text TikTok shows, without the trailing spaces and badge placeholders it adds. */
    static String shown(@Nullable CharSequence text) {
        if (text == null) return "";
        int end = text.length();
        while (end > 0) {
            char last = text.charAt(end - 1);
            if (last != ' ' && last != ' ' && last != '￼') break;
            end--;
        }
        return text.subSequence(0, end).toString().trim();
    }

    static boolean isHandle(@Nullable CharSequence text, @Nullable String handle) {
        if (handle == null || handle.isEmpty()) return false;
        String value = shown(text);
        if (value.startsWith("@")) value = value.substring(1);
        String wanted = handle.startsWith("@") ? handle.substring(1) : handle;
        return value.equals(wanted);
    }

    @Nullable
    private static TextView findText(View view, @Nullable String value, boolean handle) {
        if (value == null || value.isEmpty()) return null;
        if (view instanceof TextView) {
            if (isOurs(view)) return null;
            CharSequence text = ((TextView) view).getText();
            boolean match = handle ? isHandle(text, value) : shown(text).equals(value.trim());
            return match && view.getVisibility() == View.VISIBLE ? (TextView) view : null;
        }
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int index = 0; index < group.getChildCount(); index++) {
            TextView found = findText(group.getChildAt(index), value, handle);
            if (found != null) return found;
        }
        return null;
    }

    /**
     * Puts the label right after the anchor's row in the nearest vertical LinearLayout above it,
     * or beside the anchor when the only LinearLayout is a horizontal one. Any other layout gets
     * nothing, since a view added there without its own rules would land on top of something.
     * The climb never goes past {@code limit}, so a list cell's label stays inside the cell, where its
     * next bind can find it again. {@code label} is already in the phone's language; null hides it.
     */
    static void place(TextView anchor, @Nullable CharSequence label, @Nullable View limit) {
        place(anchor, label, limit, LABEL_TAG);
    }

    /**
     * As above, for the label marked {@code tag}. The changes line only goes below the row, under
     * the follow label when there is one, since a whole sentence beside the @username won't fit.
     */
    @Nullable
    static TextView place(TextView anchor, @Nullable CharSequence label, @Nullable View limit, String tag) {
        boolean changes = CHANGES_TAG.equals(tag), edit = EDIT_TAG.equals(tag);
        View child = anchor;
        LinearLayout row = null;
        View rowChild = null;
        ViewParent parent = anchor.getParent();
        for (int step = 0; step < MAX_CLIMB && parent instanceof ViewGroup; step++) {
            if (parent instanceof LinearLayout) {
                LinearLayout layout = (LinearLayout) parent;
                if (layout.getOrientation() == LinearLayout.VERTICAL) {
                    // The changes line goes under the follow label, the edit button under both.
                    TextView before = edit && labelIn(layout, CHANGES_TAG) != null ? labelIn(layout, CHANGES_TAG)
                            : changes || edit ? labelIn(layout, LABEL_TAG) : null;
                    return show(layout, before != null ? before : child, anchor, label, true, tag);
                }
                if (row == null) {
                    row = layout;
                    rowChild = child;
                }
            }
            if (parent == limit) break;
            child = (View) parent;
            parent = parent.getParent();
        }
        return row != null && !changes && !edit ? show(row, rowChild, anchor, label, false, tag) : null;
    }

    /** The label shown, or null when {@code label} is null and any old one was hidden. */
    @Nullable
    private static TextView show(LinearLayout layout, View after, TextView anchor, @Nullable CharSequence label,
                                 boolean below, String tag) {
        TextView view = labelIn(layout, tag);
        if (label == null) {
            if (view != null) view.setVisibility(View.GONE);
            return null;
        }
        if (view == null) {
            view = new TextView(anchor.getContext());
            view.setTag(tag);
            view.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            int gap = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, below ? 2 : 6,
                    anchor.getResources().getDisplayMetrics()));
            if (below) {
                // The row's own gravity, or none so the label lines up with its parent's like the row.
                params.topMargin = gap;
                params.gravity = gravityOf(after);
            } else {
                params.setMarginStart(gap);
                params.gravity = Gravity.CENTER_VERTICAL;
            }
            layout.addView(view, Math.min(layout.indexOfChild(after) + 1, layout.getChildCount()), params);
        }
        int color = anchor.getCurrentTextColor();
        view.setTextColor(Color.argb(Math.round(Color.alpha(color) * 0.7f),
                Color.red(color), Color.green(color), Color.blue(color)));
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, anchor.getTextSize() * 0.85f);
        view.setTypeface(anchor.getTypeface());
        // One line, cut at the end if it must, unless the video count has its own line after
        // the rest (#519): then every line shows whole and a long first line wraps.
        boolean lines = TextUtils.indexOf(label, '\n') >= 0;
        if (lines == (view.getMaxLines() == 1)) view.setSingleLine(!lines);
        view.setText(label);
        view.setVisibility(View.VISIBLE);
        return view;
    }

    private static int gravityOf(View child) {
        ViewGroup.LayoutParams params = child.getLayoutParams();
        int gravity = params instanceof LinearLayout.LayoutParams ? ((LinearLayout.LayoutParams) params).gravity : -1;
        return gravity > 0 ? gravity : -1;
    }

    @Nullable
    private static TextView labelIn(ViewGroup layout, String tag) {
        for (int index = 0; index < layout.getChildCount(); index++) {
            View child = layout.getChildAt(index);
            if (child instanceof TextView && tag.equals(child.getTag())) return (TextView) child;
        }
        return null;
    }

    private static boolean isOurs(View view) {
        Object tag = view.getTag();
        return LABEL_TAG.equals(tag) || CHANGES_TAG.equals(tag) || EDIT_TAG.equals(tag);
    }

    /** Hides every label of ours near a header item, as a switch turned off asks. */
    private static void hideLabels(View view) {
        View root = view;
        for (int step = 0; step < MAX_CLIMB && root.getParent() instanceof View; step++) {
            root = (View) root.getParent();
        }
        hideLabels(root, view);
    }

    private static void hideLabels(View root, View origin) {
        if (root instanceof TextView) {
            if (root != origin && isOurs(root)) root.setVisibility(View.GONE);
            return;
        }
        if (!(root instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) root;
        for (int index = 0; index < group.getChildCount(); index++) hideLabels(group.getChildAt(index), origin);
    }
}
