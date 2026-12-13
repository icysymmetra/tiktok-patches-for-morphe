/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.blockauthor;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * TikTok's own "account blocked" event, posted after a Hushfeed block TikTok confirmed (#449).
 *
 * <p>TikTok posts this event on its app-wide event bus after each of its own blocks, and its
 * screens take it from there. The feed's block component removes the account's other loaded
 * videos from the feed (TikTok's {@code delete_block_user} removal), and the Inbox tray, comment
 * lists and profile caches forget the account. Posting it once Hushfeed's block is confirmed gives
 * the feed the same clean-up as TikTok's own block. The event stays on the phone: the block itself
 * already reached TikTok.
 *
 * <p>The event's class is obfuscated, so it's read off the feed component's handler, which keeps
 * its name for the event bus. The account is TikTok's own User model with the ids, the name and the
 * blocked flag, as TikTok's chat block builds it from a chat contact.
 *
 * <p>The feed component also keeps the blocked accounts in a list for the session, and only
 * TikTok's matching unblock event takes one off it, so an Undo posts that one.
 */
public final class TikTokBlockEvent {
    static final String FAMILY = "block event";
    static final String COMPONENT = "com.ss.android.ugc.aweme.feed.component.BlockAuthorComponent";
    static final String HANDLER = "onBlockUserEvent";
    static final String UNBLOCK_HANDLER = "onUnBlockUserEvent";
    static final String USER = "com.ss.android.ugc.aweme.profile.model.User";

    private TikTokBlockEvent() {
    }

    /** Posts the block event for {@code author}. False when there's no account or this build's event can't be built. */
    public static boolean post(VideoAuthor author) {
        return send(author, HANDLER, true);
    }

    /** Posts the unblock event after an Undo TikTok confirmed. */
    public static boolean postUnblock(VideoAuthor author) {
        return send(author, UNBLOCK_HANDLER, false);
    }

    private static boolean send(VideoAuthor author, String handler, boolean block) {
        if (author == null || author.uid == null || author.uid.isEmpty()) return false;
        try {
            ClassLoader loader = TikTokBlockEvent.class.getClassLoader();
            Class<?> user = Class.forName(USER, false, loader);
            Class<?> event = eventClass(Class.forName(COMPONENT, false, loader), handler);
            if (event == null) {
                HookStatus.missingMember(FAMILY, "method", COMPONENT, handler + "(event)");
                return false;
            }
            Field account = accountField(event, user);
            if (account == null) {
                HookStatus.missingMember(FAMILY, "field", event.getName(), "User");
                return false;
            }
            Object model = user.getConstructor().newInstance();
            user.getMethod("setUid", String.class).invoke(model, author.uid);
            if (author.secUid != null && !author.secUid.isEmpty()) {
                user.getMethod("setSecUid", String.class).invoke(model, author.secUid);
            }
            if (author.displayName != null && !author.displayName.isEmpty()) {
                user.getMethod("setNickname", String.class).invoke(model, author.displayName);
            }
            user.getMethod("setBlock", boolean.class).invoke(model, block);
            Object made = event.getConstructor().newInstance();
            account.set(made, model);
            event.getMethod("post").invoke(made);
            HookStatus.bound(FAMILY, handler);
            return true;
        } catch (Throwable ex) {
            HookStatus.threw(FAMILY, handler, ex);
            Logger.printException(() -> "Could not post TikTok's block event", ex);
            return false;
        }
    }

    /** The one type the feed component's handler takes. */
    static Class<?> eventClass(Class<?> component, String handler) {
        Class<?> found = null;
        for (Method method : component.getDeclaredMethods()) {
            if (!handler.equals(method.getName()) || method.getParameterTypes().length != 1) continue;
            if (found != null) return null;
            found = method.getParameterTypes()[0];
        }
        return found;
    }

    /** The event's one instance field that holds an account, never a static one. */
    static Field accountField(Class<?> event, Class<?> user) {
        Field found = null;
        for (Field field : event.getFields()) {
            if (field.getType() != user || Modifier.isStatic(field.getModifiers())
                    || Modifier.isFinal(field.getModifiers())) continue;
            if (found != null) return null;
            found = field;
        }
        return found;
    }
}
