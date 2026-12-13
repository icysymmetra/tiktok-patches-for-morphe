/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.privacy;

import android.hardware.Sensor;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.SystemClock;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.EarlySwitch;
import app.morphe.extension.tiktok.follow.VerifyTraffic;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * Motion sensor registrations refused while the switch is on.
 *
 * <p>Six sensor types are refused: the ones an app reads to fingerprint a phone or to track how
 * it is being held, none of which a feed needs. Every other sensor, and every registration while
 * the switch is off, goes through to the real manager, and so does one TikTok's puzzle check
 * makes while it is open (#612). A registration before the settings context exists takes the
 * switch straight from the saved file.
 */
@SuppressWarnings("unused")
public final class ResourceBatteryGovernor {
    /** {@link Settings#BLOCK_MOTION_SENSORS}'s key, for the read before the settings context. */
    static final String SWITCH_KEY = "block_motion_sensors";

    private static boolean blocks(Sensor sensor) {
        if (sensor == null) return false;
        int type = sensor.getType();
        boolean motion = type == Sensor.TYPE_ACCELEROMETER || type == Sensor.TYPE_GYROSCOPE
                || type == Sensor.TYPE_MAGNETIC_FIELD || type == Sensor.TYPE_ROTATION_VECTOR
                || type == Sensor.TYPE_LINEAR_ACCELERATION || type == Sensor.TYPE_GRAVITY;
        if (!motion) return false;
        boolean on = Utils.getContext() != null ? Settings.BLOCK_MOTION_SENSORS.get() : EarlySwitch.isOn(SWITCH_KEY);
        if (!on) return false;
        if (puzzleOpen()) {
            VerifyTraffic.letThrough("Block motion sensors let motion sensors through while the puzzle was open");
            return false;
        }
        Logger.printInfo(() -> "Resource governor: blocked sensor registration for type " + type);
        return true;
    }

    /**
     * When TikTok's puzzle check last asked for the motion sensors, on
     * {@link SystemClock#elapsedRealtime()}, or 0 once it let them go (#612). The puzzle reads how
     * the phone moves while it's being solved, and one that gets nothing reads like a bot's, so
     * it comes back however many times it's solved. Its sensors, and any asked for while it is
     * open, go through.
     */
    private static volatile long puzzleOpenedAt;
    /** How long an open puzzle lets sensors through, should TikTok never say it let them go. */
    static final long PUZZLE_WINDOW_MS = 120_000L;

    /** From just before TikTok's puzzle check registers its sensors. */
    public static void puzzleSensorsNext() {
        puzzleOpenedAt = Math.max(1L, SystemClock.elapsedRealtime());
    }

    /** From just before TikTok's puzzle check unregisters them. */
    public static void puzzleSensorsDone() {
        puzzleOpenedAt = 0L;
    }

    private static boolean puzzleOpen() {
        long at = puzzleOpenedAt;
        return at != 0L && SystemClock.elapsedRealtime() - at < PUZZLE_WINDOW_MS;
    }

    public static boolean interceptSensorRegistration(
            SensorManager manager, SensorEventListener listener, Sensor sensor, int delay) {
        if (blocks(sensor)) return false;
        return manager.registerListener(listener, sensor, delay);
    }

    public static boolean interceptSensorRegistration(
            SensorManager manager, SensorEventListener listener, Sensor sensor, int delay, Handler handler) {
        if (blocks(sensor)) return false;
        return manager.registerListener(listener, sensor, delay, handler);
    }

    public static boolean interceptSensorRegistration(
            SensorManager manager, SensorEventListener listener, Sensor sensor, int delay, int maxLatency) {
        if (blocks(sensor)) return false;
        return manager.registerListener(listener, sensor, delay, maxLatency);
    }

    private ResourceBatteryGovernor() {}
}
