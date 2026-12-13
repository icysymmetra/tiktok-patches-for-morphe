/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.feed;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.os.Build;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * Light the glass rim (#573): the glass pill's rim lit from the top left, in place of the plain
 * line that only brightens toward the top. A liquid glass bar reads as glass mostly because of
 * its rim: the light lands on the curve that faces it and fades where the edge turns away, so the
 * pill looks rounded rather than outlined.
 *
 * <p>Each point of a band {@link #RIM_DP} deep along the edge gets an ambient share plus how
 * squarely its edge faces the light, and the far curve catches a little of it back. The band
 * fades toward the inside and is added over the glass as light (PorterDuff ADD), so the video
 * under it brightens instead of being covered. The edge's direction comes from the same
 * rounded-rect distance {@link GlassRefraction} bends the blur with.
 *
 * <p>The band is worked out once per pill size into an alpha mask and drawn as white through it,
 * so a frame costs one bitmap draw and any canvas can take it. A runtime shader would have done
 * it per frame, but Android refuses one on a canvas drawn in software. It sits beside the bent
 * edge, which needs Android 13, so it runs on Android 13 and up too. Below that, or once the
 * mask failed, {@link #draw} draws nothing and returns false, and the pill keeps its plain rim.
 */
final class GlassEdgeLight {
    /** How bright the rim gets where its edge faces the light squarely, as a share of white. */
    static final float STRENGTH = 0.85f;
    /** The share of {@link #STRENGTH} every point of the rim gets, whichever way it faces. */
    static final float AMBIENT = 0.15f;
    /** How much of the light the far side, facing straight away, catches back. */
    static final float BOUNCE = 0.35f;
    /** How deep the lit band along the edge is, in dp, at most. */
    static final float RIM_DP = 2f;
    /** Where the light comes from: the top left, as a unit vector toward it. */
    private static final float LIGHT = (float) -Math.sqrt(0.5);

    private final Paint paint = new Paint();
    private Bitmap mask;
    private int maskWidth, maskHeight;
    private float maskRadius, maskRim;
    private boolean broken;

    GlassEdgeLight() {
        paint.setColor(Color.WHITE);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
    }

    /** Whether this Android draws it at all. */
    static boolean supported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;
    }

    /** True while the switch is on, Hushfeed isn't paused and the phone can draw it. */
    static boolean wanted() {
        return supported() && Settings.GLASS_EDGE_LIGHT.get();
    }

    /**
     * How bright the rim is where its edge points along the unit vector ({@code nx}, {@code ny}):
     * {@link #AMBIENT} everywhere, plus how squarely it faces the top left, or, facing away, a
     * {@link #BOUNCE} share of how squarely it faces the other way, all scaled by
     * {@link #STRENGTH}.
     */
    static float shine(float nx, float ny) {
        float facing = nx * LIGHT + ny * LIGHT;
        float lit = AMBIENT + (1f - AMBIENT) * (facing > 0f ? facing : -facing * BOUNCE);
        return STRENGTH * lit;
    }

    /** How deep the lit band is, in pixels: {@link #RIM_DP}, and never past the middle of the pill's short side. */
    static float rimPx(int width, int height, float density) {
        float half = Math.max(0f, Math.min(width, height) / 2f);
        return Math.min(RIM_DP * density, half);
    }

    /**
     * Adds the lit rim of a pill filling {@code box} with {@code radius} corners onto
     * {@code canvas}, at {@code alpha} (0 to 255) of its full strength. False when nothing was
     * drawn and the plain rim should stay: an empty pill, Android 12 or lower, or a mask that
     * failed, once and for good.
     */
    boolean draw(Canvas canvas, RectF box, float radius, float density, int alpha) {
        if (broken || !supported()) return false;
        int width = Math.round(box.width()), height = Math.round(box.height());
        float rim = rimPx(width, height, density);
        if (width <= 0 || height <= 0 || rim <= 0f) return false;
        if (alpha <= 0) return true;
        try {
            Bitmap lit = mask(width, height, GlassRefraction.radius(width, height, radius), rim);
            paint.setAlpha(Math.min(255, alpha));
            canvas.drawBitmap(lit, box.left, box.top, paint);
            return true;
        } catch (RuntimeException | OutOfMemoryError failure) {
            broken = true;
            mask = null;
            Logger.printException(() -> "Could not light the glass pill's rim", failure);
            return false;
        }
    }

    /** True once the mask failed, which leaves the plain rim for the rest of this pill. */
    boolean broken() {
        return broken;
    }

    /** The band's brightness for a pill this size, worked out again only when the size changes. */
    private Bitmap mask(int width, int height, float radius, float rim) {
        if (mask != null && maskWidth == width && maskHeight == height && maskRadius == radius && maskRim == rim) {
            return mask;
        }
        Bitmap fresh = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8);
        int stride = fresh.getRowBytes();
        byte[] pixels = new byte[stride * height];
        float hx = width / 2f, hy = height / 2f;
        for (int y = 0; y < height; y++) {
            float cy = y + 0.5f - hy;
            for (int x = 0; x < width; x++) {
                float light = light(x + 0.5f - hx, cy, hx, hy, radius, rim);
                if (light > 0f) pixels[y * stride + x] = (byte) Math.min(255, Math.round(light * 255f));
            }
        }
        fresh.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(pixels));
        mask = fresh;
        maskWidth = width;
        maskHeight = height;
        maskRadius = radius;
        maskRim = rim;
        return fresh;
    }

    /**
     * The light at ({@code cx}, {@code cy}) from the middle of a pill with half sizes {@code hx}
     * and {@code hy}: the rounded rectangle's distance tells how deep inside the edge the point
     * is and which way that edge faces, the rim fades from the edge to {@code rim} inside it, and
     * the outermost pixel is shaded by how much of it the pill covers.
     */
    static float light(float cx, float cy, float hx, float hy, float radius, float rim) {
        float qx = Math.abs(cx) - (hx - radius), qy = Math.abs(cy) - (hy - radius);
        float mx = Math.max(qx, 0f), my = Math.max(qy, 0f);
        float outside = (float) Math.sqrt(mx * mx + my * my);
        float d = outside + Math.min(Math.max(qx, qy), 0f) - radius;
        if (d >= 0.5f || -d >= rim) return 0f;
        float nx, ny;
        if (outside > 0f) {
            nx = mx / outside;
            ny = my / outside;
        } else if (qx > qy) {
            nx = 1f;
            ny = 0f;
        } else {
            nx = 0f;
            ny = 1f;
        }
        if (cx < 0f) nx = -nx;
        if (cy < 0f) ny = -ny;
        float depth = 1f - Math.min(1f, Math.max(0f, -d / rim));
        float edge = Math.min(1f, Math.max(0f, 0.5f - d));
        return shine(nx, ny) * depth * edge;
    }
}
