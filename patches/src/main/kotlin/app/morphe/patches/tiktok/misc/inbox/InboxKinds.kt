/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.inbox

import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.addInstructions

internal const val INBOX_KINDS_DESCRIPTOR = "Lapp/morphe/extension/tiktok/inbox/InboxKinds;"

/**
 * #558, Keep out of the Inbox: hands (view model, response, reason) to InboxKinds before the
 * Activity page's handler reads the page, so the notices of a kind kept out of the Inbox leave
 * the page's lists before TikTok wraps and publishes them. Group likes per comment folds its
 * likes at the same index; the two read the same three parameters and write no register.
 */
internal fun MutableMethod.keepKindsOutBeforePage() {
    check(definingClass == NOTIFICATION_RESULT_VM_DESCRIPTOR && returnType == "V" &&
        parameterTypes.map(CharSequence::toString).let { it.size == 2 && it[0] == NOTICE_LISTS_RESPONSE_DESCRIPTOR }
    ) { "Hide inbox items: the Activity page handler changed shape" }
    // p0..p2 are consecutive, so the range form reaches them at any register count.
    addInstructions(
        0,
        "invoke-static/range { p0 .. p2 }, $INBOX_KINDS_DESCRIPTOR->" +
            "onPage(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V",
    )
}
