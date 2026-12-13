/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.playback;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.FrameLayout;
import android.widget.TextView;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * The black cover over TikTok's LIVE window while the next room has no picture after an arrow
 * (#554). A black line drawn in the window wasn't seen on the emulator: the window kept the last
 * room's frame, as it does when a video surface is composed above the window, or when a video
 * surface drawn after the line punches its hole through it. So the cover carries a surface of its
 * own set on top of the window and every video surface in it, painted black with the line, and
 * the cover itself is raised above every view beside it, so the line it draws in the window,
 * there for an Android that gives the surface nothing, comes last too. Main thread only.
 */
final class NoPictureCover extends FrameLayout implements SurfaceHolder.Callback2 {
    /** Above any elevation TikTok gives a view in the window, so the cover draws after it. */
    static final float RAISED = 10000f;
    private static final float TEXT_SP = 12;
    private static final float PADDING_DP = 8;

    /** The cover's own surface, on top of the window. */
    final SurfaceView surface;
    private final String line;
    private final long arrowAt;
    private boolean drawnSaid;
    private boolean failedSaid;

    NoPictureCover(Context context, String line, long arrowAt) {
        super(context);
        this.line = line;
        this.arrowAt = arrowAt;
        setBackgroundColor(Color.BLACK);
        setTranslationZ(RAISED);
        // Raised for the drawing order only: no shadow around the window.
        setOutlineProvider(null);
        TextView text = new TextView(context);
        text.setText(line);
        text.setTextColor(Color.WHITE);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_SP);
        text.setGravity(Gravity.CENTER);
        int pad = padding();
        text.setPadding(pad, pad, pad, pad);
        addView(text, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        surface = new SurfaceView(context);
        surface.setZOrderOnTop(true);
        surface.getHolder().setFormat(PixelFormat.OPAQUE);
        surface.getHolder().addCallback(this);
        addView(surface, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        boolean shown = isShown();
        float z = getZ();
        Logger.printDebug(() -> "Picture-in-picture lays out its no picture cover at " + width + "x" + height
                + (shown ? ", shown" : ", not shown") + ", at Z " + z + " above every view beside it, "
                + since() + " ms after the arrow");
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        // Drawn once Android hands over its size.
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        paint(holder, width, height);
    }

    @Override
    public void surfaceRedrawNeeded(SurfaceHolder holder) {
        Rect frame = holder.getSurfaceFrame();
        paint(holder, frame.width(), frame.height());
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        // Nothing held: the cover goes with its surface.
    }

    private void paint(SurfaceHolder holder, int width, int height) {
        try {
            Canvas canvas = holder.lockCanvas();
            if (canvas == null) {
                if (!failedSaid) {
                    failedSaid = true;
                    Logger.printDebug(() -> "Picture-in-picture got no canvas for its no picture cover's surface "
                            + width + "x" + height + ", so only the cover drawn in the window shows");
                }
                return;
            }
            try {
                canvas.drawColor(Color.BLACK);
                drawLine(canvas, width, height);
            } finally {
                holder.unlockCanvasAndPost(canvas);
            }
        } catch (RuntimeException failure) {
            // The surface went while it was drawn: the cover is on its way out.
            Logger.printDebug(() -> "Picture-in-picture couldn't draw its no picture cover's surface: " + failure);
            return;
        }
        if (drawnSaid) return;
        drawnSaid = true;
        Logger.printDebug(() -> "Picture-in-picture draws its no picture cover's surface, " + width + "x" + height
                + ", black with the line, on top of the LIVE window and every video surface in it, "
                + since() + " ms after the arrow");
        HookStatus.bound(PictureInPicture.HOOK_FAMILY, "LIVE window no picture cover drawn on top");
    }

    private void drawLine(Canvas canvas, int width, int height) {
        TextPaint paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.WHITE);
        paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TEXT_SP,
                getResources().getDisplayMetrics()));
        int pad = padding();
        int room = Math.max(1, width - 2 * pad);
        StaticLayout layout = StaticLayout.Builder.obtain(line, 0, line.length(), paint, room)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .build();
        canvas.save();
        canvas.translate(pad, Math.max(0, (height - layout.getHeight()) / 2f));
        layout.draw(canvas);
        canvas.restore();
    }

    private int padding() {
        return Math.round(PADDING_DP * getResources().getDisplayMetrics().density);
    }

    private long since() {
        return SystemClock.uptimeMillis() - arrowAt;
    }
}
