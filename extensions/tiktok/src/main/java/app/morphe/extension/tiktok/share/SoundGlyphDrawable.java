/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.share;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Save sound's symbol, a pair of joined music notes, drawn like the cover glyph. */
public final class SoundGlyphDrawable extends Drawable {
    /** Half the glyph's size as a fraction of the shorter side. */
    private static final float HALF_FRACTION = 0.30f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path stems = new Path();

    public SoundGlyphDrawable(int color, float strokeWidthPx) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(color);
        paint.setStrokeWidth(strokeWidthPx);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) {
            return;
        }

        float centreX = bounds.exactCenterX();
        float centreY = bounds.exactCenterY();
        float half = Math.min(bounds.width(), bounds.height()) * HALF_FRACTION;
        float head = half * 0.28f;
        float leftX = centreX - half * 0.60f;
        float rightX = centreX + half * 0.60f;
        float leftHeadY = centreY + half * 0.70f;
        float rightHeadY = centreY + half * 0.50f;

        // Two stems rising from the right side of each note head, joined by a beam at the top.
        stems.reset();
        stems.moveTo(leftX + head, leftHeadY);
        stems.lineTo(leftX + head, centreY - half * 0.70f);
        stems.lineTo(rightX + head, centreY - half * 0.90f);
        stems.lineTo(rightX + head, rightHeadY);
        canvas.drawPath(stems, paint);
        canvas.drawCircle(leftX, leftHeadY, head, paint);
        canvas.drawCircle(rightX, rightHeadY, head, paint);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
