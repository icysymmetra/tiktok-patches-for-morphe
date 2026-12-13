/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.download;

import java.io.IOException;

/**
 * Where a link ends up, through the media transport and its checks on every redirect: HTTPS
 * only, no address on the reader's own network, five redirects at most. The page it lands on
 * is never read; the connection closes once its status is in.
 */
public final class LinkResolver {
    private static final int TIMEOUT_MS = 5000;

    private LinkResolver() {
    }

    public static String finalUrl(String url) throws IOException {
        try (MediaTransport.Response response = MediaTransport.open(url, null, TIMEOUT_MS, TIMEOUT_MS, null, true)) {
            return response.url.toString();
        }
    }

    /**
     * Where a short link's one redirect points, never followed: the same checks, no cookie, no
     * TikTok header and no device id, and the reply's Location is all that's read.
     */
    public static String redirectTarget(String url) throws IOException {
        return MediaTransport.DEFAULT.location(url, HOP_TIMEOUT_MS);
    }

    /** A short link answers at once or it's opened TikTok's way, so the wait stays short. */
    private static final int HOP_TIMEOUT_MS = 3000;
}
