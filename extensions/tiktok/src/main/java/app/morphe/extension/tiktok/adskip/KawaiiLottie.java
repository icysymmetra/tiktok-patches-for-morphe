/*
 * Copyright 2026 Metra contributors
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.adskip;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;

import androidx.annotation.Nullable;

import java.io.ByteArrayInputStream;
import java.util.concurrent.ThreadLocalRandom;
import java.util.zip.GZIPInputStream;

/** Exact source animations sampled ahead of time, independent of TikTok's private Lottie ABI. */
final class KawaiiLottie {
    static final long MIN_VISIBLE_MS = 5000L;
    static final int CYCLES_PER_SHOW = 2;
    private static final int FRAME_COUNT = KawaiiFrames.COLUMNS * KawaiiFrames.ROWS;
    private static int lastIndex = -1;

    static long visibleDurationMs(int index) {
        return MIN_VISIBLE_MS;
    }

    static synchronized int nextIndex() {
        int count = KawaiiLottieData.COUNT;
        int pick = ThreadLocalRandom.current().nextInt(lastIndex < 0 ? count : count - 1);
        if (lastIndex >= 0 && pick >= lastIndex) pick++;
        return lastIndex = pick;
    }

    static int frameAt(float remaining) {
        float elapsed = Math.max(0f, Math.min(1f, 1f - remaining));
        if (elapsed >= 1f) return FRAME_COUNT - 1;
        float cycles = elapsed * CYCLES_PER_SHOW;
        return (int) ((cycles % 1f) * FRAME_COUNT);
    }

    @Nullable
    static Bitmap decodeFrames(int index) {
        byte[] encoded = Base64.decode(KawaiiFrames.base64(index), Base64.NO_WRAP);
        return BitmapFactory.decodeByteArray(encoded, 0, encoded.length);
    }

    /** Decompresses the GZIP+Base64 JSON for {@code index}. Package-private for unit tests. */
    static byte[] decompressJson(int index) throws Exception {
        String b64 = KawaiiLottieData.base64(index);
        if (b64.isEmpty()) throw new IllegalArgumentException("Invalid emoji index " + index);
        byte[] compressed = Base64.decode(b64, Base64.DEFAULT);
        try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(compressed.length * 4);
            byte[] buf = new byte[8192];
            int r;
            while ((r = gis.read(buf)) != -1) out.write(buf, 0, r);
            return out.toByteArray();
        }
    }

}
