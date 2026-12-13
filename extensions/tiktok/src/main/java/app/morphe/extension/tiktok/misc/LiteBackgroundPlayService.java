/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.misc;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.tiktok.settings.L10n;

/**
 * The media notification for a TikTok Lite video playing in the background (#611). Android keeps
 * an app that plays sound with none of its screens showing only while it runs a foreground service
 * of type mediaPlayback, so this is that service, declared in the manifest by the patch. Its
 * notification and media session carry Pause or Play, and Close, which pauses the video and takes
 * the notification away. Coming back to Lite closes it too.
 */
public final class LiteBackgroundPlayService extends Service {
    static final String ACTION_SHOW = "app.morphe.extension.tiktok.misc.LITE_BACKGROUND_PLAY_SHOW";
    static final String ACTION_TOGGLE = "app.morphe.extension.tiktok.misc.LITE_BACKGROUND_PLAY_TOGGLE";
    static final String ACTION_CLOSE = "app.morphe.extension.tiktok.misc.LITE_BACKGROUND_PLAY_CLOSE";
    static final String EXTRA_PLAYING = "hushfeed_playing";
    static final String CHANNEL = "hushfeed_lite_background_play";
    static final int NOTIFICATION_ID = 3702;
    /** ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, API 29. */
    private static final int TYPE_MEDIA_PLAYBACK = 2;
    private static final long ACTIONS = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
            | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP;

    private MediaSession session;

    /**
     * A start asked for that hasn't reached the foreground yet. Android ends the app when a
     * service started for the foreground stops before it gets there, so until then the start
     * itself takes the notification down, and only once it has does a stop.
     */
    static boolean starting;

    /** Starts the service, or brings its notification up to date. */
    static void show(Context context, boolean playing) {
        Intent start = new Intent(context, LiteBackgroundPlayService.class)
                .setAction(ACTION_SHOW)
                .putExtra(EXTRA_PLAYING, playing);
        try {
            starting = true;
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(start);
            else context.startService(start);
        } catch (RuntimeException refused) {
            starting = false;
            // Android 12 and later refuse a start it doesn't allow from the background. The video
            // still plays; it just has no notification.
            Logger.printException(() -> "Lite background play: could not show the notification", refused);
        }
    }

    static void hide(Context context) {
        // The start still on its way sees nothing left to play and stops right after it shows.
        if (starting) return;
        try {
            context.stopService(new Intent(context, LiteBackgroundPlayService.class));
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Lite background play: could not close the notification", failure);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        try {
            if (ACTION_TOGGLE.equals(action)) {
                if (!LiteBackgroundPlay.toggle()) stopSelf();
                return START_NOT_STICKY;
            }
            if (ACTION_CLOSE.equals(action)) {
                LiteBackgroundPlay.close();
                stopSelf();
                return START_NOT_STICKY;
            }
            boolean playing = intent == null || intent.getBooleanExtra(EXTRA_PLAYING, true);
            // A start from startForegroundService has to reach the foreground even when it ends
            // straight away, or Android stops the app.
            try {
                startAsForeground(playing);
            } finally {
                starting = false;
            }
            if (intent == null || LiteBackgroundPlay.away == null) stopSelf();
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Lite background play: the notification failed", failure);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void startAsForeground(boolean playing) {
        Notification notification = notification(playing);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private Notification notification(boolean playing) {
        MediaSession media = session();
        media.setPlaybackState(new PlaybackState.Builder()
                .setActions(ACTIONS)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN, playing ? 1f : 0f)
                .build());

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) {
                NotificationChannel channel = new NotificationChannel(CHANNEL,
                        L10n.t(this, "Keep playing in the background"), NotificationManager.IMPORTANCE_LOW);
                channel.setShowBadge(false);
                manager.createNotificationChannel(channel);
            }
            builder = new Notification.Builder(this, CHANNEL);
        } else {
            builder = new Notification.Builder(this);
        }
        builder.setSmallIcon(getApplicationInfo().icon)
                .setContentTitle(getApplicationInfo().loadLabel(getPackageManager()))
                .setContentText(L10n.t(this, playing ? "Playing in the background" : "Paused"))
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(playing)
                .setDeleteIntent(service(ACTION_CLOSE, 2))
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource("android",
                                playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play),
                        L10n.t(this, playing ? "Pause" : "Play"), service(ACTION_TOGGLE, 1)).build())
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource("android", android.R.drawable.ic_menu_close_clear_cancel),
                        L10n.t(this, "Close"), service(ACTION_CLOSE, 2)).build())
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(media.getSessionToken())
                        .setShowActionsInCompactView(0, 1));
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (open != null) {
            builder.setContentIntent(PendingIntent.getActivity(this, 0, open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }
        return builder.build();
    }

    private PendingIntent service(String action, int request) {
        return PendingIntent.getService(this, request,
                new Intent(this, LiteBackgroundPlayService.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** The session headphones, the lock screen and the media controls send Play and Pause to. */
    private MediaSession session() {
        if (session != null) return session;
        session = new MediaSession(this, "HushfeedLiteBackgroundPlay");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() {
                if (!LiteBackgroundPlay.awayPlaying) LiteBackgroundPlay.toggle();
            }

            @Override public void onPause() {
                if (LiteBackgroundPlay.awayPlaying) LiteBackgroundPlay.toggle();
            }

            @Override public void onStop() {
                LiteBackgroundPlay.close();
            }
        });
        session.setActive(true);
        return session;
    }

    @Override
    public void onDestroy() {
        if (session != null) {
            session.setActive(false);
            session.release();
            session = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
