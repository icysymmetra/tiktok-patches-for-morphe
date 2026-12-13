/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.inbox;

import java.lang.reflect.Field;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * Stops TikTok telling people you have read their messages.
 *
 * <p>When a chat is opened, TikTok's IM SDK marks it read on the phone, which clears your unread
 * badge, and then sends a "mark conversation read" request. The server passes that on to the
 * other person's app, which is what shows them "Seen". With the switch on, the patch asks this
 * class before a request is sent, and a request that marks a chat as read is answered as if it
 * had gone out. The phone has already updated itself, so nothing looks different to you.
 *
 * <p>TikTok sends those requests three ways: through the IM SDK's two request senders, through
 * the newer chat layer's "mark conversation read" use case, which builds its own request and
 * sends it past both senders (#595), and as one batch request for several chats. Each asks here,
 * and each one held back is counted under "read receipts" in the diagnostic report.
 *
 * <p>Anything unexpected, such as a request body shaped differently from the one this was written
 * for, is sent as TikTok always did. Missing a receipt to hide is better than a message that
 * never goes out.
 */
public final class HideReadReceipts {
    static final String HOOK_FAMILY = "read receipts";
    static final String SENDER = "request sender";
    static final String USE_CASE = "read use case";
    static final String BATCH = "batch read";

    private static volatile Class<?> knownType;
    private static volatile Field markRead;
    private static volatile Field batchMarkRead;
    private static volatile Field requestBody;

    private HideReadReceipts() {}

    /**
     * True when this request should not be sent because it only tells someone you read their messages.
     *
     * @param requestBody the request about to be sent, whatever it is
     */
    public static boolean shouldSkip(Object requestBody) {
        try {
            if (requestBody == null || !Settings.HIDE_READ_RECEIPTS.get()) return false;
            return receipt(requestBody, SENDER);
        } catch (Throwable error) {
            return false;
        }
    }

    /**
     * The same question for a whole request, which the newer chat layer's read use case sends on
     * its own (#595). Null is that send carrying on after it went out, which stays TikTok's.
     *
     * @param request the request about to be sent, whatever it is
     */
    public static boolean shouldSkipRequest(Object request) {
        try {
            if (request == null || !Settings.HIDE_READ_RECEIPTS.get()) return false;
            Field body = requestBody;
            if (body == null || !body.getDeclaringClass().isInstance(request)) {
                body = request.getClass().getField("body");
                requestBody = body;
            }
            Object value = body.get(request);
            return value != null && receipt(value, USE_CASE);
        } catch (Throwable error) {
            return false;
        }
    }

    /**
     * True when TikTok is about to tell the server a batch of chats were read, which holds nothing
     * else. Null is that send carrying on after it went out, which stays TikTok's.
     *
     * @param chats the chats about to be marked read on the server
     */
    public static boolean shouldSkipBatch(Object chats) {
        try {
            if (chats == null || !Settings.HIDE_READ_RECEIPTS.get()) return false;
            held(BATCH);
            return true;
        } catch (Throwable error) {
            return false;
        }
    }

    private static boolean receipt(Object requestBody, String path) throws ReflectiveOperationException {
        Class<?> type = requestBody.getClass();
        if (type != knownType) {
            markRead = type.getField("mark_conversation_read_body");
            batchMarkRead = type.getField("batch_mark_read_body");
            knownType = type;
        }
        boolean receipt = markRead.get(requestBody) != null || batchMarkRead.get(requestBody) != null;
        if (receipt) held(path);
        return receipt;
    }

    private static void held(String path) {
        HookStatus.bound(HOOK_FAMILY, path);
        Logger.printDebug(() -> "Held back a read receipt (" + path + ")");
    }
}
