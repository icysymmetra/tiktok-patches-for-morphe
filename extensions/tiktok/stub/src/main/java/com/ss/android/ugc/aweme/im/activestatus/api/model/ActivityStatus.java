/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package com.ss.android.ugc.aweme.im.activestatus.api.model;

import java.util.List;

/**
 * One person's activity status as TikTok's activity status fetch returns it: when they were last
 * active and when they last went inactive, both in seconds. The real class's fields carry these
 * names, filled from user_id, active_time and inactive_time.
 */
@SuppressWarnings({"unused", "rawtypes"})
public final class ActivityStatus {
    public final String userID;
    public final long activeTime;
    public final long inactiveTime;
    public final List activeCrossApps;

    public ActivityStatus(String userID, long activeTime, long inactiveTime, List activeCrossApps) {
        this.userID = userID;
        this.activeTime = activeTime;
        this.inactiveTime = inactiveTime;
        this.activeCrossApps = activeCrossApps;
    }
}
