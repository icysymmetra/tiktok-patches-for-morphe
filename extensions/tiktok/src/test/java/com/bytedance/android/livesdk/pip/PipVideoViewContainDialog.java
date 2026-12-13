package com.bytedance.android.livesdk.pip;

import android.view.View;

/** Test stand-in for TikTok's LIVE window dialog on the phone layout: a fragment whose view sits in a dialog over the room. */
public class PipVideoViewContainDialog {
    public View view;
    /** Whether its dialog is up, as LiveDialogFragment's isShowing answers. */
    public boolean showing;
    /** How many times it was taken down. */
    public int dismissed;

    public View getView() {
        return view;
    }

    public boolean isShowing() {
        return showing;
    }

    public void dismissAllowingStateLoss() {
        dismissed++;
        showing = false;
    }
}
