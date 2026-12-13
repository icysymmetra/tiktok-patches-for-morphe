/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */

package com.ss.android.ugc.profile.platform.base.data;

/**
 * What a server-built profile cell does when tapped (48.1.3). A {@code "router"} action opens
 * {@code router.url}, the way a cell without a component of its own opens its page.
 */
@SuppressWarnings("unused")
public final class Action {
    public String type;
    public RouterInfo router;

    public static final class RouterInfo {
        public String url;
    }
}
