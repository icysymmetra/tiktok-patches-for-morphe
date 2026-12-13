/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package com.ss.android.ugc.aweme.feed.model;

/**
 * Stub of one share or download permission TikTok sends with a video, for compiling against.
 * TikTok Lite reads these fields directly (code 0 allows it, show type 2 offers it, transcode 1
 * asks for the copy without the watermark), where TikTok goes through getters.
 */
@SuppressWarnings("unused")
public class ACLCommonShare {
    public int code;
    public int showType;
    public int transcode;
}
