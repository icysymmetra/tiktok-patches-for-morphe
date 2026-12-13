package com.ss.android.ugc.aweme.feed.panel;

import android.os.Message;

/**
 * Stands in for TikTok's feed panel as its single tap lands: the panel's handleMsg runs the tap
 * message once a double tap is ruled out, and the player resumes from inside it.
 */
public class TapMessagePanel {
    private final Runnable tap;

    public TapMessagePanel(Runnable tap) {
        this.tap = tap;
    }

    public void handleMsg(Message message) {
        tap.run();
    }
}
