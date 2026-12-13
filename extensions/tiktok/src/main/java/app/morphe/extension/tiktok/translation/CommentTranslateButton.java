/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.translation;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.EarlySwitch;
import app.morphe.extension.shared.settings.HushfeedPause;
import app.morphe.extension.tiktok.settings.Settings;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TikTok's translate button in the comment header (#85), the icon beside the comment count that
 * translates every loaded comment on one tap and shows the originals on the next.
 *
 * <p>The button, the toggle behind it and the translating are all TikTok's own. The patch answers
 * yes to the two gates TikTok builds the button behind while {@link #isOn()} says so; with the
 * switch off, and while Hushfeed is paused, TikTok reads its own values.
 *
 * <p>The toggle is TikTok's stored state, and it outlives the switch. Left on, it would keep TikTok
 * translating comments with the button gone and nothing on screen to turn it off. So the toggle's
 * writes are reported here first, and a write the header's button makes while the switch is on
 * marks the toggle as Hushfeed's to answer for. Its reads come through {@link #toggleOn(boolean)},
 * which answers off for that toggle once the switch is off or Hushfeed is paused. Any write TikTok
 * makes on its own (its server sync, its offer after a few taps of See translation, or the button
 * on an account TikTok built it for) clears the mark, and the toggle is TikTok's again.
 *
 * <p>The toggle is also the one switch for comment translation across the whole app (#282), so
 * Auto translate comments answers it on. The header's icon then shows what the reader sees, one
 * tap shows the originals, and that tap is remembered as {@link Settings#COMMENT_TRANSLATION_TURNED_OFF}
 * so the comments that load after it stay original too, on every video, until the button or the
 * switch turns translation back on. TikTok erases the toggle each time the comment page closes,
 * and that erase leaves the remembered off in place. A button tap made while Auto translate comments is on counts
 * as Hushfeed's for the mark above as well, so turning the switch off hands the toggle back off.
 */
@SuppressWarnings("unused")
public final class CommentTranslateButton {
    /** {@link Settings#COMMENT_TRANSLATE_BUTTON}'s key, for a read before the settings context. */
    static final String SWITCH_KEY = "comment_translate_button";

    static final String FAMILY = "comment translate button";

    /** The name TikTok gives a change made by tapping its Always translate comments toggle. */
    static final String TAP_SOURCE = "CLICK_COMMENT_TRANSLATION_TOGGLE";

    private static final Map<Class<?>, Constructor<?>> TAP_SOURCE_MAKERS = new ConcurrentHashMap<>();

    /** The last source {@link #headerSource} built, so its write still counts as the header's. */
    @Nullable
    private static volatile Object lastHeaderSource;

    private CommentTranslateButton() {
    }

    /** Whether the header builds TikTok's translate button. */
    public static boolean isOn() {
        return Utils.getContext() != null ? Settings.COMMENT_TRANSLATE_BUTTON.get() : EarlySwitch.isOn(SWITCH_KEY);
    }

    /**
     * Called as one of the comment header's translate buttons is about to write the toggle, with
     * the class TikTok takes a change's source as, and answers the source the write hands over
     * (#561).
     *
     * <p>The header hands TikTok no source. TikTok's newer comment translation keeps the toggle by
     * where a change came from, and stores nothing for a change with no source, so on an account in
     * it the buttons did nothing: no comment translated and the icon stayed as it was. The answer is
     * the source TikTok's own Always translate comments toggle (in its captions and translation
     * panel) hands over, a tap on the toggle, which TikTok stores and passes on to the comment list.
     * Every other way TikTok keeps the toggle never reads the source, so it changes nothing there.
     * Null, so TikTok gets what it always did, while Hushfeed is paused, for an erase, and when this
     * build's source class can't be built that way.
     */
    @Nullable
    public static Object headerSource(@Nullable Class<?> sourceClass, @Nullable Boolean value) {
        if (sourceClass == null || value == null || Utils.getContext() == null || HushfeedPause.isPaused()) return null;
        try {
            Constructor<?> maker = tapSourceMaker(sourceClass);
            if (maker == null) {
                HookStatus.missingMember(FAMILY, "constructor", sourceClass.getName(), TAP_SOURCE);
                return null;
            }
            Class<?>[] types = maker.getParameterTypes();
            Object[] arguments = new Object[types.length];
            arguments[0] = tapSource(types[0]);
            // The int is Kotlin's mask of the arguments left out; none are, they're just null.
            for (int index = 1; index < types.length; index++) {
                if (types[index] == int.class) arguments[index] = 0;
            }
            Object made = maker.newInstance(arguments);
            lastHeaderSource = made;
            HookStatus.bound(FAMILY, "header tap");
            Logger.printDebug(() -> "[Morphe CommentTranslateButton] header turned translation "
                    + (value ? "on" : "off") + ", handed to TikTok as a tap");
            return made;
        } catch (Throwable problem) {
            HookStatus.threw(FAMILY, "header tap", problem);
            Logger.printException(() -> "Comment translate button: could not hand the header's tap over", problem);
            return null;
        }
    }

    /**
     * The source class's constructor whose first parameter is the kind of change with a tap among
     * its values and whose others take a null or a zero, or null. Looked up once per class.
     */
    @Nullable
    static Constructor<?> tapSourceMaker(Class<?> sourceClass) {
        Constructor<?> cached = TAP_SOURCE_MAKERS.get(sourceClass);
        if (cached != null) return cached;
        for (Constructor<?> constructor : sourceClass.getDeclaredConstructors()) {
            Class<?>[] types = constructor.getParameterTypes();
            if (types.length == 0 || tapSource(types[0]) == null) continue;
            boolean fillable = true;
            for (int index = 1; index < types.length && fillable; index++) {
                fillable = !types[index].isPrimitive() || types[index] == int.class;
            }
            if (!fillable) continue;
            constructor.setAccessible(true);
            TAP_SOURCE_MAKERS.put(sourceClass, constructor);
            return constructor;
        }
        return null;
    }

    /**
     * The tap among the kinds of change, when {@code kind} has one: its static field of its own
     * type by that name. Read as a field, since R8 keeps an enum's field names but can drop the
     * values() an enum constant lookup asks.
     */
    @Nullable
    private static Object tapSource(Class<?> kind) {
        if (kind.isPrimitive() || kind.isArray()) return null;
        try {
            Field field = kind.getDeclaredField(TAP_SOURCE);
            if (field.getType() != kind || !Modifier.isStatic(field.getModifiers())) return null;
            field.setAccessible(true);
            return field.get(null);
        } catch (NoSuchFieldException | IllegalAccessException absent) {
            return null;
        }
    }

    /** Whether a write's source is the header's: none, or the tap {@link #headerSource} built. */
    private static boolean fromTheHeader(@Nullable Object source) {
        return source == null || source == lastHeaderSource;
    }

    /**
     * Called when TikTok is about to store the toggle, right after it read the toggle's state to
     * compare the stored one with. Reported after that read, so the answer TikTok compares against
     * is the one from before this write and a change here still refreshes the comment list.
     *
     * @param value  what the toggle is being set to; null erases it.
     * @param source where the change comes from. The header's buttons pass none, or the tap
     *               {@link #headerSource} built for them; TikTok's own changes pass one.
     */
    public static void onToggleWritten(@Nullable Boolean value, @Nullable Object source) {
        if (Utils.getContext() == null) return;
        try {
            boolean autoTranslating = Settings.COMMENT_BATCH_TRANSLATION.get();
            boolean header = fromTheHeader(source);
            boolean ours = header && Boolean.TRUE.equals(value) && (isOn() || autoTranslating);
            if (Settings.COMMENT_TRANSLATE_BUTTON_TURNED_ON.get() != ours) {
                Settings.COMMENT_TRANSLATE_BUTTON_TURNED_ON.save(ours);
            }
            // A null is TikTok erasing the toggle, which it does each time the comment page closes,
            // so it leaves the reader's off as it was.
            if (Boolean.TRUE.equals(value)) {
                // Saved whatever it reads: paused, the mark reads off while its stored value is on.
                Settings.COMMENT_TRANSLATION_TURNED_OFF.save(false);
            } else if (value != null && header && autoTranslating
                    && !Settings.COMMENT_TRANSLATION_TURNED_OFF.get()) {
                // Only the reader's own off counts. TikTok's (its server sync) leaves the mark as
                // it was, and so does any off while the switch is off or Hushfeed is paused.
                Settings.COMMENT_TRANSLATION_TURNED_OFF.save(true);
            }
        } catch (RuntimeException problem) {
            Logger.printException(() -> "Comment translate button: could not note the toggle", problem);
        }
    }

    /**
     * Auto translate comments was switched either way: a fresh start for comment translation,
     * so an off from the header's button before it no longer counts.
     */
    public static void onAutoTranslateChanged() {
        try {
            // Saved whatever it reads: paused, the mark reads off while its stored value is on.
            Settings.COMMENT_TRANSLATION_TURNED_OFF.save(false);
        } catch (RuntimeException problem) {
            Logger.printException(() -> "Comment translate button: could not clear the off choice", problem);
        }
    }

    /**
     * The toggle as TikTok's code sees it. On while Auto translate comments translates and off
     * while the reader has turned it off, since TikTok's erase leaves its default in its place.
     * Otherwise TikTok's own answer, except that a toggle Hushfeed turned on reads off while
     * neither the button's switch nor Auto translate comments is on, or Hushfeed is paused.
     */
    public static boolean toggleOn(boolean tiktoks) {
        if (Utils.getContext() == null) return tiktoks;
        try {
            if (CommentBatchTranslator.translatesComments()) return true;
            if (Settings.COMMENT_BATCH_TRANSLATION.get() && Settings.COMMENT_TRANSLATION_TURNED_OFF.get()) {
                return false;
            }
            if (!tiktoks) return false;
            if (isOn()) return true;
            return !Settings.COMMENT_TRANSLATE_BUTTON_TURNED_ON.get();
        } catch (RuntimeException problem) {
            Logger.printException(() -> "Comment translate button: could not read the toggle", problem);
            return tiktoks;
        }
    }
}
