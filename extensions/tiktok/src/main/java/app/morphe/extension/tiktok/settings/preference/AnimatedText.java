/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.settings.preference;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.Build;
import android.text.Layout;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewParent;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.tiktok.settings.Settings;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Animated text (#549): moving colors along a few named pieces of text, the way the settings
 * header's title moves. Gradient drifts TikTok's cyan and red the way that title does, Rainbow
 * runs through the hues. One frame callback moves every worn text that's on screen, runs only
 * while one is in a window, and slows to a look twice a second while none of them shows. With
 * Android's animations off (Remove animations), the colors are drawn once and stay still.
 *
 * <p>TikTok's own text can wear it too, each kind behind a switch of its own (#606): comments,
 * and the counts under a video's buttons and on profile grids. Those come by the dozen, so a
 * frame walks a list kept as looks come and go and allocates nothing, and a text the feed keeps
 * a page away, attached but off the screen, isn't drawn.
 */
public final class AnimatedText implements Choreographer.FrameCallback {
    public static final String OFF = "off", GRADIENT = "gradient", RAINBOW = "rainbow";
    public static final String FAMILY = "animated text";
    /** One mirrored round of the gradient's drift, as slow as the settings title's. */
    static final long GRADIENT_MS = 8000;
    /** One whole run of the rainbow along the text. */
    static final long RAINBOW_MS = 4000;
    /** About 30 frames a second: smooth for a slow drift at half the work of every frame. */
    static final long FRAME_MS = 33;
    /** How often the loop looks again while no worn text shows. */
    static final long HIDDEN_CHECK_MS = 500;
    /** Bright hues for light letters on a dark screen, red again at the end so a run joins up. */
    static final int[] RAINBOW_ON_DARK = {0xFFFF6B6B, 0xFFFFB46B, 0xFFFFE66B, 0xFF7CF08A, 0xFF6BE4FF,
            0xFF8AA8FF, 0xFFD98BFF, 0xFFFF6B6B};
    /** Deep hues for dark letters on a light screen, each 4.5:1 or better on white. */
    static final int[] RAINBOW_ON_LIGHT = {0xFFC62828, 0xFFB04A00, 0xFF856A00, 0xFF2E7D32, 0xFF00796B,
            0xFF1565C0, 0xFF7B1FA2, 0xFFC62828};

    /** Where a text sits, for hookdetails, and the switch it also needs, if any. */
    public static final class Spot {
        final String where;
        @Nullable final BooleanSetting gate;

        Spot(String where, @Nullable BooleanSetting gate) {
            this.where = where;
            this.gate = gate;
        }
    }

    /** A comment's own text, behind Animated comments (#606). */
    public static final Spot COMMENTS = new Spot("comment text", Settings.ANIMATED_TEXT_COMMENTS);
    /** A count under a video's buttons, behind Animated counts (#606). */
    public static final Spot FEED_COUNTS = new Spot("feed count", Settings.ANIMATED_TEXT_COUNTS);
    /** A profile grid cell's view count, behind Animated counts (#606). */
    public static final Spot GRID_COUNTS = new Spot("grid view count", Settings.ANIMATED_TEXT_COUNTS);

    private static final AnimatedText LOOP = new AnimatedText();
    /** The worn texts. A look holds its text weakly, since the text's listeners hold the look. */
    private static final Map<TextView, Look> WORN = new WeakHashMap<>();
    /** The same looks in a list the frame walks by index, so a frame makes no iterator or copy. */
    private static final ArrayList<Look> LOOKS = new ArrayList<>();
    /** Where on the window a text shows, filled in place each frame. */
    private static final Rect ON_SCREEN = new Rect();
    /**
     * Every text a hook said should wear the pick, Off included, and where it is. TikTok binds
     * your profile header once and keeps it, so a new pick is put on these right away instead
     * of waiting for a bind that never comes (#549).
     */
    private static final Map<TextView, Spot> SPOTS = new WeakHashMap<>();
    /** The store the pick is watched in. The app has one; tests hand each test its own. */
    @Nullable private static SharedPreferences watched;
    /** Held here, since SharedPreferences keeps its listeners weakly. */
    private static final SharedPreferences.OnSharedPreferenceChangeListener PICKED = (preferences, key) -> {
        if (key == null || key.equals(Settings.ANIMATED_TEXT.key) || key.equals(Settings.ANIMATED_TEXT_COMMENTS.key)
                || key.equals(Settings.ANIMATED_TEXT_COUNTS.key)) {
            rewear();
        }
    };
    private static boolean running;

    private AnimatedText() {}

    /** Settings' pick, read as one of the three, so a hand-edited value is Off. */
    public static String choice() {
        String value = Settings.ANIMATED_TEXT.get();
        return GRADIENT.equals(value) || RAINBOW.equals(value) ? value : OFF;
    }

    /** Whether a look is picked and {@code gate}'s switch is on, so a hook knows to look for its text. */
    public static boolean offered(BooleanSetting gate) {
        return gate.get() && !OFF.equals(choice());
    }

    /** The look {@code spot} wears now: the pick, or Off while its switch is off. */
    private static String pickFor(Spot spot) {
        return spot.gate == null || spot.gate.get() ? choice() : OFF;
    }

    /**
     * Puts the picked look on {@code text}, or takes ours off while it's Off, and keeps it in
     * mind so a later pick reaches it without another bind. Main thread.
     */
    public static void wearChosen(@Nullable TextView text, String where) {
        if (text != null) wearChosen(text, new Spot(where, null));
    }

    /** The same for TikTok's own text, which also needs its kind's switch on (#606). Main thread. */
    public static void wearChosen(@Nullable TextView text, Spot spot) {
        if (text == null) return;
        SPOTS.put(text, spot);
        watch();
        wear(text, pickFor(spot), spot.where);
    }

    /** Takes ours off {@code text}, for a text that no longer shows what was picked for it. */
    public static void takeOff(@Nullable TextView text) {
        if (text != null) SPOTS.remove(text);
        wear(text, OFF, null);
    }

    /** Puts the current pick on every text a hook dressed. Main thread, from the store's listener. */
    static void rewear() {
        for (Map.Entry<TextView, Spot> spot : new ArrayList<>(SPOTS.entrySet())) {
            TextView text = spot.getKey();
            if (text != null) wear(text, pickFor(spot.getValue()), spot.getValue().where);
        }
    }

    private static void watch() {
        try {
            SharedPreferences store = Setting.preferences.preferences;
            if (store == watched) return;
            if (watched != null) watched.unregisterOnSharedPreferenceChangeListener(PICKED);
            store.registerOnSharedPreferenceChangeListener(PICKED);
            watched = store;
        } catch (Throwable error) {
            Logger.printException(() -> "Animated text: could not watch the setting", error);
        }
    }

    public static boolean wears(@Nullable TextView text) {
        return text != null && WORN.containsKey(text);
    }

    static void wear(@Nullable TextView text, String choice, @Nullable String where) {
        if (text == null || ShimmerTitle.wears(text)) return;
        Look look = WORN.get(text);
        if (OFF.equals(choice)) {
            if (look != null) look.remove(text);
            return;
        }
        if (look != null && look.choice.equals(choice)) {
            look.paint(text, phase(look.choice, now()));
            // A list puts a scrapped row back without attaching it again, so its bind is the
            // only word that it shows once more.
            if (text.isAttachedToWindow()) start();
            return;
        }
        if (look != null) look.remove(text);
        look = new Look(text, choice);
        WORN.put(text, look);
        LOOKS.add(look);
        text.addOnAttachStateChangeListener(look);
        text.addOnLayoutChangeListener(look);
        look.paint(text, phase(choice, now()));
        if (where != null) HookStatus.bound(FAMILY, where);
        if (text.isAttachedToWindow()) start();
    }

    /** Whether Android draws animations at all: Remove animations and a zero animator scale say no. */
    static boolean moving() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) return ValueAnimator.areAnimatorsEnabled();
        Context context = Utils.getContext();
        if (context == null) return true;
        return android.provider.Settings.Global.getFloat(context.getContentResolver(),
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f;
    }

    /** Whether the one loop is going, for tests. */
    static boolean running() {
        return running;
    }

    /** How many looks the loop walks, for tests. */
    static int looks() {
        return LOOKS.size();
    }

    /** How far along its round a look is at {@code now}, 0 to 1, and 0 while animations are off. */
    static float phase(String choice, long now) {
        if (!moving() || now <= 0L) return 0f;
        long round = RAINBOW.equals(choice) ? RAINBOW_MS : GRADIENT_MS;
        return (now % round) / (float) round;
    }

    private static long now() {
        return android.os.SystemClock.uptimeMillis();
    }

    /**
     * Whether some of {@code text} is inside the window. The feed keeps the videos above and
     * below the one playing attached and laid out past the screen's edge, counts and all.
     */
    static boolean onScreen(TextView text) {
        return text.isShown() && text.getGlobalVisibleRect(ON_SCREEN);
    }

    /**
     * Whether {@code text} is in a window's views. Attached alone isn't enough: a ListView drops
     * spare rows from its scrap heap without detaching them (opening a settings page with fewer
     * rows than the main page leaves some), and such a row says it's attached for good. Its
     * parents run out before the window's root, the way isShown() tells. getRootView() can't:
     * it hands back the window's root for any view that says it's attached.
     */
    static boolean inWindow(View text) {
        if (!text.isAttachedToWindow()) return false;
        ViewParent parent = text.getParent();
        while (parent instanceof View) parent = parent.getParent();
        return parent != null;
    }

    private static void start() {
        if (running || !moving()) return;
        running = true;
        Choreographer.getInstance().postFrameCallbackDelayed(LOOP, FRAME_MS);
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running) return;
        boolean moving = moving();
        long now = frameTimeNanos / 1_000_000L;
        boolean attached = false, shown = false;
        for (int i = LOOKS.size() - 1; i >= 0; i--) {
            Look look = LOOKS.get(i);
            TextView text = look.text.get();
            if (text == null) {
                LOOKS.remove(i);
                continue;
            }
            if (!inWindow(text)) continue;
            attached = true;
            if (!onScreen(text)) continue;
            shown = true;
            look.paint(text, moving ? phase(look.choice, now) : 0f);
        }
        if (!attached || !moving) {
            running = false;
            return;
        }
        Choreographer.getInstance().postFrameCallbackDelayed(this, shown ? FRAME_MS : HIDDEN_CHECK_MS);
    }

    /** One text's colors: its stops, the gradient across its width, and where the gradient stands. */
    static final class Look implements View.OnAttachStateChangeListener, View.OnLayoutChangeListener {
        final String choice;
        final int[] stops;
        private final WeakReference<TextView> text;
        private final Matrix move = new Matrix();
        private LinearGradient gradient;
        private float shadedWidth = -1f;

        Look(TextView text, String choice) {
            this.text = new WeakReference<>(text);
            this.choice = choice;
            // The ink says which ground the text sits on: light letters on a dark screen.
            int ink = text.getCurrentTextColor();
            boolean onDark = Color.red(ink) * 299 + Color.green(ink) * 587 + Color.blue(ink) * 114 > 128_000;
            stops = RAINBOW.equals(choice)
                    ? (onDark ? RAINBOW_ON_DARK : RAINBOW_ON_LIGHT)
                    : (onDark ? ShimmerTitle.COLORS_ON_DARK : ShimmerTitle.COLORS_ON_LIGHT);
        }

        /** Shades the text {@code phase} of the way round and has it redrawn. */
        void paint(TextView view, float phase) {
            Layout layout = view.getLayout();
            if (layout == null || layout.getLineCount() == 0) return;
            float left = Float.MAX_VALUE, right = -Float.MAX_VALUE;
            for (int line = 0; line < layout.getLineCount(); line++) {
                left = Math.min(left, layout.getLineLeft(line));
                right = Math.max(right, layout.getLineRight(line));
            }
            float width = Math.max(1f, right - left);
            boolean rainbow = RAINBOW.equals(choice);
            if (gradient == null || width != shadedWidth) {
                gradient = new LinearGradient(0f, 0f, width, 0f, stops, null,
                        rainbow ? Shader.TileMode.REPEAT : Shader.TileMode.MIRROR);
                shadedWidth = width;
            }
            // A mirrored gradient repeats every two widths, a repeating one every width.
            move.setTranslate(left + phase * (rainbow ? width : 2f * width), 0f);
            gradient.setLocalMatrix(move);
            if (view.getPaint().getShader() != gradient) view.getPaint().setShader(gradient);
            view.invalidate();
        }

        void remove(TextView view) {
            WORN.remove(view);
            LOOKS.remove(this);
            view.removeOnAttachStateChangeListener(this);
            view.removeOnLayoutChangeListener(this);
            if (view.getPaint().getShader() == gradient) view.getPaint().setShader(null);
            view.invalidate();
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            start();
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            // The loop stops by itself once no worn text is attached.
        }

        @Override
        public void onLayoutChange(View view, int left, int top, int right, int bottom,
                int oldLeft, int oldTop, int oldRight, int oldBottom) {
            TextView worn = text.get();
            if (worn != null && worn == view) paint(worn, phase(choice, now()));
        }
    }
}
