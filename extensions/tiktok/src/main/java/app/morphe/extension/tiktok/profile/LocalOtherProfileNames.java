/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.profile;

import android.text.SpannableStringBuilder;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.profile.LocalOtherProfiles.Name;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * A display name and @username kept on this phone for someone else's profile (#599), drawn where
 * TikTok shows that account's name: the profile's header and top bar, its Inbox row and the
 * chat's title. Only the text on screen changes. TikTok's own models keep the real name and
 * @username, so a mention, a share, a copied name or link and a search still carry those, and
 * other people see them.
 *
 * <p>Each hook hands back the text TikTok should show and remembers the view it went to, so a
 * name saved or cleared in the editor shows at once where it's already on screen.
 */
@SuppressWarnings("unused")
public final class LocalOtherProfileNames {
    private static final char NO_BREAK_SPACE = (char) 0x00A0, OBJECT_PLACEHOLDER = (char) 0xFFFC;

    /** A name on screen: whose it is, what TikTok gave the view, and what the view shows now. */
    private static final class Worn {
        final String uid, original;
        String shown;

        Worn(String uid, String original, String shown) {
            this.uid = uid;
            this.original = original;
            this.shown = shown;
        }
    }

    /** Views showing an account's name or @username. Main thread. */
    private static final Map<View, EnumMap<Name, Worn>> WORN = new WeakHashMap<>();

    private LocalOtherProfileNames() {}

    // ---- hooks ----

    /**
     * The @username under a profile's name (AccountUserNameProtocol's bind), just before TikTok
     * compares it with what the view shows and sets it. Only the profile's own @username is
     * swapped. Never throws.
     */
    public static String profileUsername(View view, Object commonInfo, String text) {
        try {
            HookStatus.bound(LocalOtherProfiles.FAMILY, "profile username");
            Identity identity = Identity.of(commonInfo);
            if (view == null || text == null || identity == null || !FollowStatus.isHandle(text, identity.username)) {
                forget(view, Name.USERNAME);
                return text;
            }
            String shown = display(identity.uid, Name.USERNAME, text);
            remember(view, Name.USERNAME, identity.uid, text, shown);
            return shown;
        } catch (Throwable error) {
            Logger.printException(() -> "Local edits on other profiles: could not show a username", error);
            return text;
        }
    }

    /**
     * The name at the top of a profile and in its top bar, as TikTok's nickname renderers get it
     * ({@code root} is the part of the header they draw in). Only the profile's own name is
     * swapped, which leaves the badge TikTok draws after it alone. Never throws.
     */
    public static String profileName(View root, Object commonInfo, String name) {
        try {
            HookStatus.bound(LocalOtherProfiles.FAMILY, "profile name");
            Identity identity = Identity.of(commonInfo);
            if (root == null || name == null || identity == null || !identity.isName(name)) return name;
            String shown = display(identity.uid, Name.NAME, name);
            remember(root, Name.NAME, identity.uid, name, shown);
            return shown;
        } catch (Throwable error) {
            Logger.printException(() -> "Local edits on other profiles: could not show a name", error);
            return name;
        }
    }

    /**
     * The name at the top of someone else's profile and in its top bar on 48.1.3, which
     * ProfileInfoOtherNicknameProtocol and its top bar twin bind (the renderers {@link #profileName}
     * hooks draw only your own). Handed over where the server's describe text, the profile's
     * nickname and the empty case meet, before TikTok measures and sets the text ({@code root} is
     * the part of the header the protocol draws in). Only the profile's own name is swapped. Never
     * throws.
     */
    public static String otherProfileName(View root, Object commonInfo, String name) {
        try {
            HookStatus.bound(LocalOtherProfiles.FAMILY, "other profile name");
            Identity identity = Identity.of(commonInfo);
            if (name == null || identity == null || !identity.isName(name)) return name;
            String shown = display(identity.uid, Name.NAME, name);
            boolean fresh;
            if (root != null) {
                synchronized (WORN) {
                    EnumMap<Name, Worn> kinds = WORN.get(root);
                    Worn before = kinds == null ? null : kinds.get(Name.NAME);
                    fresh = before == null || !before.shown.equals(shown) || !before.uid.equals(identity.uid);
                }
                remember(root, Name.NAME, identity.uid, name, shown);
            } else {
                fresh = true;
            }
            if (fresh && !shown.equals(name)) {
                Logger.printDebug(() -> "Local edits on other profiles: the profile header shows the name kept on this phone");
            }
            return shown;
        } catch (Throwable error) {
            Logger.printException(() -> "Local edits on other profiles: could not show a profile's name", error);
            return name;
        }
    }

    /** The name on an Inbox row, with the row's item (a group has no account and is left alone). Never throws. */
    public static String inboxName(View text, Object item, String name) {
        try {
            HookStatus.bound(LocalOtherProfiles.FAMILY, "inbox name");
            Object uid = Reflect.invoke(item, "getInboxUid");
            return contactName(text, uid instanceof String ? (String) uid : null, name);
        } catch (Throwable error) {
            Logger.printException(() -> "Local edits on other profiles: could not show an Inbox name", error);
            return name;
        }
    }

    /** The name over a one-to-one chat, with the chat's IMUser. Never throws. */
    public static String chatTitle(View text, Object user, String name) {
        try {
            HookStatus.bound(LocalOtherProfiles.FAMILY, "chat title");
            return contactName(text, Reflect.string(user, "getUid", "uid"), name);
        } catch (Throwable error) {
            Logger.printException(() -> "Local edits on other profiles: could not show a chat title", error);
            return name;
        }
    }

    // ---- the older profile header ----

    /**
     * The older profile header, where each text is its own item and is read once TikTok has set
     * it (FollowStatus). Puts this profile's name or @username in the item that shows it.
     */
    static void onHeaderItem(TextView text, @Nullable String uid, @Nullable String username, @Nullable String nickname) {
        try {
            if (text == null) return;
            String current = FollowStatus.shown(text.getText());
            Name which = FollowStatus.isHandle(current, username) ? Name.USERNAME
                    : nickname != null && !nickname.trim().isEmpty() && current.equals(nickname.trim()) ? Name.NAME
                    : null;
            if (which == null) {
                // Already ours from an earlier bind: TikTok left the text alone, so keep showing it.
                WornKind ours = wornOn(text, uid);
                if (ours != null) wearOn(text, ours.uid, ours.which, ours.worn);
                return;
            }
            if (!LocalOtherProfiles.otherAccount(uid)) {
                forget(text, which);
                return;
            }
            HookStatus.bound(LocalOtherProfiles.FAMILY, which == Name.NAME ? "header name" : "header username");
            Worn worn = new Worn(uid, current, current);
            synchronized (WORN) {
                kinds(text).put(which, worn);
            }
            wearOn(text, uid, which, worn);
        } catch (Throwable error) {
            Logger.printException(() -> "Local edits on other profiles: could not show the header name", error);
        }
    }

    /** True when this text shows a @username of ours for this profile, standing in for its handle. */
    static boolean showsLocalHandle(@Nullable TextView text, @Nullable String uid) {
        if (text == null || uid == null) return false;
        synchronized (WORN) {
            EnumMap<Name, Worn> kinds = WORN.get(text);
            Worn worn = kinds == null ? null : kinds.get(Name.USERNAME);
            return worn != null && worn.uid.equals(uid) && !worn.shown.equals(worn.original)
                    && FollowStatus.shown(text.getText()).equals(worn.shown);
        }
    }

    // ---- shared ----

    /** What a name shows as: the kept one, or TikTok's own. A @username keeps TikTok's at sign. */
    static String display(String uid, Name which, String original) {
        String kept = LocalOtherProfiles.name(uid, which);
        if (kept == null) return original;
        return which == Name.USERNAME && original.trim().startsWith("@") ? "@" + kept : kept;
    }

    /** Shows a saved or cleared name at once wherever this profile's name is on screen. Main thread. */
    static void refresh(String uid) {
        List<View> views = new ArrayList<>();
        List<Name> kinds = new ArrayList<>();
        List<Worn> worn = new ArrayList<>();
        synchronized (WORN) {
            for (Map.Entry<View, EnumMap<Name, Worn>> entry : WORN.entrySet()) {
                for (Map.Entry<Name, Worn> kind : entry.getValue().entrySet()) {
                    if (!kind.getValue().uid.equals(uid)) continue;
                    views.add(entry.getKey());
                    kinds.add(kind.getKey());
                    worn.add(kind.getValue());
                }
            }
        }
        for (int index = 0; index < views.size(); index++) {
            wearOn(views.get(index), uid, kinds.get(index), worn.get(index));
        }
    }

    private static String contactName(View text, @Nullable String uid, String name) {
        if (text == null) return name;
        if (!LocalOtherProfiles.otherAccount(uid)) {
            forget(text, Name.NAME);
            return name;
        }
        String original = name == null ? "" : name;
        String shown = display(uid, Name.NAME, original);
        remember(text, Name.NAME, uid, original, shown);
        return shown.equals(original) ? name : shown;
    }

    private static void wearOn(View view, String uid, Name which, Worn worn) {
        String wanted = display(uid, which, worn.original);
        if (wanted.equals(worn.shown)) return;
        if (replaceIn(view, worn.shown, wanted)) worn.shown = wanted;
    }

    /**
     * Puts {@code now} where {@code old} starts a text in {@code view} or the first text under it
     * that has it, keeping the text's spans (the badge TikTok draws after a name is one).
     */
    static boolean replaceIn(View view, String old, String now) {
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            CharSequence current = text.getText();
            if (current == null) current = "";
            int start = leading(current);
            String rest = current.toString().substring(start);
            boolean found = old.isEmpty() ? FollowStatus.shown(current).isEmpty() : rest.startsWith(old);
            if (!found) return false;
            SpannableStringBuilder swapped = new SpannableStringBuilder(current);
            swapped.replace(start, start + old.length(), now);
            text.setText(swapped);
            return true;
        }
        if (view instanceof ViewGroup && !old.isEmpty()) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                if (replaceIn(group.getChildAt(index), old, now)) return true;
            }
        }
        return false;
    }

    /** Where a text's words start, past the spaces and picture placeholders TikTok puts first. */
    private static int leading(CharSequence text) {
        int start = 0;
        while (start < text.length()) {
            char next = text.charAt(start);
            if (next != ' ' && next != NO_BREAK_SPACE && next != OBJECT_PLACEHOLDER) break;
            start++;
        }
        return start;
    }

    private static void remember(View view, Name which, String uid, String original, String shown) {
        synchronized (WORN) {
            kinds(view).put(which, new Worn(uid, original, shown));
        }
    }

    private static void forget(@Nullable View view, Name which) {
        if (view == null) return;
        synchronized (WORN) {
            EnumMap<Name, Worn> kinds = WORN.get(view);
            if (kinds == null) return;
            kinds.remove(which);
            if (kinds.isEmpty()) WORN.remove(view);
        }
    }

    private static EnumMap<Name, Worn> kinds(View view) {
        EnumMap<Name, Worn> kinds = WORN.get(view);
        if (kinds == null) {
            kinds = new EnumMap<>(Name.class);
            WORN.put(view, kinds);
        }
        return kinds;
    }

    /** The name of ours this text shows for this profile, if it still shows one. */
    @Nullable
    private static WornKind wornOn(TextView text, @Nullable String uid) {
        if (uid == null) return null;
        String current = FollowStatus.shown(text.getText());
        synchronized (WORN) {
            EnumMap<Name, Worn> kinds = WORN.get(text);
            if (kinds == null) return null;
            for (Map.Entry<Name, Worn> kind : kinds.entrySet()) {
                Worn worn = kind.getValue();
                if (worn.uid.equals(uid) && current.equals(worn.shown)) return new WornKind(uid, kind.getKey(), worn);
            }
        }
        return null;
    }

    private static final class WornKind {
        final String uid;
        final Name which;
        final Worn worn;

        WornKind(String uid, Name which, Worn worn) {
            this.uid = uid;
            this.which = which;
            this.worn = worn;
        }
    }

    /** The account a profile's common info is for, with the name and @username TikTok has for it. */
    private static final class Identity {
        final String uid;
        @Nullable final String username, nickname;

        private Identity(String uid, @Nullable String username, @Nullable String nickname) {
            this.uid = uid;
            this.username = username;
            this.nickname = nickname;
        }

        @Nullable
        static Identity of(@Nullable Object commonInfo) {
            Object profile = Reflect.property(commonInfo, "getUserProfileInfo", "userProfileInfo");
            String uid = Reflect.string(profile, "getUid", "uid");
            if (!LocalOtherProfiles.otherAccount(uid)) return null;
            return new Identity(uid, Reflect.string(profile, "getUsername", "username"),
                    Reflect.string(profile, "getNickname", "nickname"));
        }

        /** The profile's own name, or its @username where TikTok shows that for a profile with no name. */
        boolean isName(String text) {
            String shown = text.trim();
            if (nickname != null) return shown.equals(nickname.trim());
            return !shown.isEmpty() && FollowStatus.isHandle(shown, username);
        }
    }
}
