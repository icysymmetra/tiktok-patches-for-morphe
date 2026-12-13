/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.profile;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.text.style.ReplacementSpan;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The picture you picked to stand in for the blue check beside your own name (#549). It's copied
 * into TikTok's private files on this phone, drawn only on your own profile while Local verified
 * badge is on, and never sent anywhere.
 */
public final class CustomBadge {
    static final String FILE_NAME = "hushfeed_badge_picture.png";
    /** Pixels a side the picture is kept at, enough for a 16dp badge on a 4x screen. */
    static final int SIDE = 96;
    /** A picked file over this size isn't read. */
    public static final int MAX_BYTES = 20 * 1024 * 1024;

    /** Why a picked file wasn't kept. */
    public static final class Rejected extends IOException {
        public final boolean tooLarge;

        Rejected(boolean tooLarge, String message) {
            super(message);
            this.tooLarge = tooLarge;
        }
    }

    private static File cachedFile;
    private static long cachedModified, cachedLength;
    private static Bitmap cached;
    /**
     * Moves on each time the kept picture changes, so a span already laid out in a name on screen
     * draws the new picture, or the blue check once it's gone, instead of the one it was made with.
     */
    private static volatile int generation;

    private CustomBadge() {}

    /** Which kept picture is current: it moves on with each pick and each removal. */
    static int generation() {
        return generation;
    }

    static File file(Context context) {
        return new File(context.getFilesDir(), FILE_NAME);
    }

    /** Whether a badge picture is kept on this phone. */
    public static boolean present(@Nullable Context context) {
        return context != null && file(context).isFile();
    }

    /** A picked picture made ready to keep, not kept yet. */
    public static final class Prepared {
        final Bitmap square;

        Prepared(Bitmap square) {
            this.square = square;
        }
    }

    /**
     * Reads the picked file whole and makes a {@link #SIDE}-pixel square of it with its shape kept.
     * Nothing is written, so a file that isn't a picture changes nothing.
     */
    public static Prepared prepare(InputStream in) throws IOException {
        byte[] bytes;
        try (InputStream source = in) {
            bytes = readAtMost(source, MAX_BYTES);
        }
        if (bytes == null) throw new Rejected(true, "over " + MAX_BYTES + " bytes");
        Bitmap decoded = decode(bytes, SIDE);
        if (decoded == null || decoded.getWidth() <= 0 || decoded.getHeight() <= 0) {
            throw new Rejected(false, "not a picture");
        }
        Bitmap square = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888);
        float scale = Math.min((float) SIDE / decoded.getWidth(), (float) SIDE / decoded.getHeight());
        float width = decoded.getWidth() * scale, height = decoded.getHeight() * scale;
        RectF into = new RectF((SIDE - width) / 2f, (SIDE - height) / 2f, (SIDE + width) / 2f, (SIDE + height) / 2f);
        new Canvas(square).drawBitmap(decoded, null, into, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
        return new Prepared(square);
    }

    /** Keeps the prepared picture in place of any older one. */
    public static void keep(Context context, Prepared picture) throws IOException {
        Bitmap square = picture.square;
        File target = file(context);
        File temp = new File(target.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            if (!square.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("PNG encode failed");
            out.getFD().sync();
        } catch (IOException failure) {
            if (!temp.delete()) temp.deleteOnExit();
            throw failure;
        }
        if (!temp.renameTo(target)) {
            if (!temp.delete()) temp.deleteOnExit();
            throw new IOException("Could not keep the badge picture");
        }
        forget();
    }

    /** Deletes the kept picture. True when none is left. */
    public static boolean remove(@Nullable Context context) {
        if (context == null) return false;
        forget();
        File kept = file(context);
        return !kept.exists() || kept.delete();
    }

    /** The span that draws the picture in the blue check's own space, or null with no picture kept. */
    @Nullable static ReplacementSpan span(@Nullable Context context, ReplacementSpan nativeBadge) {
        if (context == null) return null;
        int made = generation;
        Bitmap picture = bitmap(context);
        return picture == null ? null : new PictureSpan(context, picture, made, nativeBadge);
    }

    /**
     * Has each screen shown again after the settings screen {@code from} draw anew (#549). TikTok
     * keeps your profile's name laid out with the span in it, and its drawing recorded, so a
     * picture removed or changed in settings stayed on the profile you went back to until TikTok
     * restarted. Every view of each screen you go back through is invalidated once, which makes
     * the name's span draw what's kept now. TikTok's first screen is the last one going back.
     */
    public static void redrawWhenShown(@Nullable Context from) {
        Activity settings = activityOf(from);
        Application application = settings == null ? null : settings.getApplication();
        if (application == null) return;
        Map<Activity, Boolean> redrawn = new WeakHashMap<>();
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity shown) {
                if (shown == settings || redrawn.containsKey(shown)) return;
                redrawn.put(shown, Boolean.TRUE);
                Window window = shown.getWindow();
                if (window != null) invalidateAll(window.getDecorView());
                if (shown.isTaskRoot()) application.unregisterActivityLifecycleCallbacks(this);
            }
            @Override public void onActivityDestroyed(Activity item) { }
            @Override public void onActivityCreated(Activity item, Bundle state) { }
            @Override public void onActivityStarted(Activity item) { }
            @Override public void onActivityPaused(Activity item) { }
            @Override public void onActivityStopped(Activity item) { }
            @Override public void onActivitySaveInstanceState(Activity item, Bundle state) { }
        });
    }

    @Nullable private static Activity activityOf(@Nullable Context context) {
        for (int depth = 0; context != null && depth < 8; depth++) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof ContextWrapper)) return null;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    private static void invalidateAll(@Nullable View view) {
        if (view == null) return;
        view.invalidate();
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) invalidateAll(group.getChildAt(i));
    }

    @Nullable static synchronized Bitmap bitmap(Context context) {
        File kept = file(context);
        long modified = kept.lastModified(), length = kept.length();
        if (kept.equals(cachedFile) && modified == cachedModified && length == cachedLength) return cached;
        Bitmap read = null;
        if (kept.isFile()) {
            try {
                read = BitmapFactory.decodeFile(kept.getPath());
            } catch (RuntimeException | OutOfMemoryError failure) {
                Logger.printException(() -> "Could not read the badge picture", failure);
            }
        }
        cachedFile = kept;
        cachedModified = modified;
        cachedLength = length;
        cached = read;
        return read;
    }

    private static synchronized void forget() {
        cachedFile = null;
        cached = null;
        generation++;
    }

    /** The bytes, or null when there are more than {@code limit}. */
    @Nullable static byte[] readAtMost(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[64 * 1024];
        int total = 0;
        for (int read; (read = in.read(chunk)) != -1; ) {
            total += read;
            if (total > limit) return null;
            out.write(chunk, 0, read);
        }
        return out.toByteArray();
    }

    /** The picture, upright, decoded no smaller than about twice {@code side} on its short side. */
    @Nullable static Bitmap decode(byte[] bytes, int side) {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                // ImageDecoder turns a photo upright from its EXIF orientation, which BitmapFactory doesn't.
                return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes)),
                        (decoder, info, source) -> {
                            int width = info.getSize().getWidth(), height = info.getSize().getHeight();
                            int shrink = Math.max(1, Math.min(width, height) / (side * 2));
                            if (shrink > 1) decoder.setTargetSize(Math.max(1, width / shrink), Math.max(1, height / shrink));
                            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        });
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 1;
            while (Math.min(bounds.outWidth, bounds.outHeight) / (options.inSampleSize * 2) >= side * 2) {
                options.inSampleSize *= 2;
            }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        } catch (IOException | RuntimeException | OutOfMemoryError failure) {
            Logger.printInfo(() -> "The picked badge file isn't a picture: " + failure);
            return null;
        }
    }

    /**
     * The picture, in the space the blue check would have taken and centred on the name's letters.
     * TikTok's header check counts a small gap beside the icon in its width, so the picture is drawn
     * at the icon's own height and the gap is left free.
     *
     * <p>It draws the picture kept now, not the one it was made with: a name TikTok laid out once
     * keeps this span, so a new pick shows in it and a removed picture gives the check back.
     */
    static final class PictureSpan extends ReplacementSpan {
        private final Context context;
        private final ReplacementSpan nativeBadge;
        private final Paint draw = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        @Nullable private Bitmap picture;
        private int pictureFrom;

        PictureSpan(Context context, Bitmap picture, int generation, ReplacementSpan nativeBadge) {
            Context application = context.getApplicationContext();
            this.context = application != null ? application : context;
            this.picture = picture;
            this.pictureFrom = generation;
            this.nativeBadge = nativeBadge;
        }

        /** The picture kept now, or null once it's been removed. Read again only after a change. */
        @Nullable Bitmap picture() {
            int now = generation;
            if (now != pictureFrom) {
                picture = bitmap(context);
                pictureFrom = now;
            }
            return picture;
        }

        @Override public int getSize(@NonNull Paint paint, CharSequence text, int start, int end,
                @Nullable Paint.FontMetricsInt metrics) {
            int size = 0;
            try {
                size = nativeBadge == null ? 0 : nativeBadge.getSize(paint, text, start, end, metrics);
            } catch (RuntimeException failure) {
                Logger.printInfo(() -> "The native badge couldn't measure itself: " + failure);
            }
            return size > 0 ? size : Math.round(paint.getTextSize());
        }

        @Override public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end, float x,
                int top, int y, int bottom, @NonNull Paint paint) {
            Bitmap picture = picture();
            if (picture == null) {
                if (nativeBadge != null) nativeBadge.draw(canvas, text, start, end, x, top, y, bottom, paint);
                return;
            }
            int slot = getSize(paint, text, start, end, null);
            float side = iconSide(paint, text, start, end, slot);
            float left = x + (slot - side) / 2f;
            float middle = y + (paint.ascent() + paint.descent()) / 2f;
            canvas.drawBitmap(picture, null, new RectF(left, middle - side / 2f, left + side, middle + side / 2f), draw);
        }

        /**
         * The check's own height, the way TikTok's span reports it: handed empty font metrics, it
         * stretches them to fit its icon. A span that says nothing gets the whole width.
         */
        private int iconSide(Paint paint, CharSequence text, int start, int end, int slot) {
            if (nativeBadge == null) return slot;
            Paint.FontMetricsInt probe = new Paint.FontMetricsInt();
            try {
                nativeBadge.getSize(paint, text, start, end, probe);
            } catch (RuntimeException failure) {
                return slot;
            }
            int side = probe.descent - probe.ascent;
            return side > 0 && side < slot ? side : slot;
        }
    }
}
