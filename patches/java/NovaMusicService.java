/*
 * NovaLauncher music player: plays the songs already on the phone.
 * Copied into ZalithLauncher/src/main/java/com/movtery/zalithlauncher/nova/ by
 * patches/apply_novalauncher.py and declared in the manifest as a mediaPlayback service.
 * Licensed under GPL-3.0, like Zalith Launcher 2.
 *
 *  - Songs come from MediaStore.Audio (IS_MUSIC), read on a background thread. The Nova
 *    home asks for READ_MEDIA_AUDIO (READ_EXTERNAL_STORAGE before Android 13) only when
 *    the user opens the Music tab.
 *  - Playback is the platform MediaPlayer in the launcher's main process, prepared
 *    asynchronously. The game runs in its own process (":game"), so nothing here ever
 *    runs on the game's threads; while you play, the only work is MediaPlayer decoding.
 *  - A foreground service with a MediaSession and a media-style notification keeps the
 *    music going while the launcher's activity is gone (it finishes when the game starts)
 *    and gives lock-screen / headset / notification controls.
 *  - Nothing is streamed or downloaded: no radio, no third-party music services.
 */
package com.movtery.zalithlauncher.nova;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public final class NovaMusicService extends Service {
    private static final String TAG = "NovaMusic";
    static final String ACTION_PLAY = "com.novalauncher.music.PLAY";
    static final String ACTION_PAUSE = "com.novalauncher.music.PAUSE";
    static final String ACTION_TOGGLE = "com.novalauncher.music.TOGGLE";
    static final String ACTION_NEXT = "com.novalauncher.music.NEXT";
    static final String ACTION_PREV = "com.novalauncher.music.PREV";
    static final String ACTION_STOP = "com.novalauncher.music.STOP";
    private static final String CHANNEL = "nova_music";
    private static final int NOTIFICATION_ID = 0x4E0A;

    // ------------------------------------------------------------------
    // Library: the phone's songs (MediaStore), read off the main thread
    // ------------------------------------------------------------------
    public static final class Song {
        public final long id;
        public final String title, artist;
        public final long durationMs;
        public final Uri uri;

        Song(long id, String title, String artist, long durationMs) {
            this.id = id;
            this.title = title;
            this.artist = artist;
            this.durationMs = durationMs;
            this.uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
        }
    }

    public interface Listener { void onChanged(); }

    /** Process-wide player state. Main thread only (MediaPlayer callbacks arrive there too). */
    public static final class Player {
        private static final Handler main = new Handler(Looper.getMainLooper());
        private static final List<Listener> listeners = new ArrayList<>();
        private static final Random random = new Random();
        private static Context app;
        private static List<Song> library = new ArrayList<>();
        private static List<Integer> order = new ArrayList<>();   // play order (indices into library)
        private static int pos = -1;                               // position in order
        private static boolean shuffle = false;
        private static boolean loading = false, loaded = false;
        private static String loadError = null;
        private static MediaPlayer mp;
        private static boolean prepared = false, playing = false, wantPlay = false;

        private Player() {}

        public static void init(Context c) {
            if (app == null) app = c.getApplicationContext();
        }

        public static void addListener(Listener l) { if (!listeners.contains(l)) listeners.add(l); }
        public static void removeListener(Listener l) { listeners.remove(l); }

        static void changed() {
            for (Listener l : new ArrayList<>(listeners)) {
                try { l.onChanged(); } catch (Throwable t) { Log.w(TAG, "listener", t); }
            }
        }

        public static List<Song> songs() { return Collections.unmodifiableList(library); }
        public static boolean isLoading() { return loading; }
        public static boolean isLoaded() { return loaded; }
        public static String loadError() { return loadError; }
        public static boolean isPlaying() { return playing || (wantPlay && !prepared && mp != null); }
        public static boolean isShuffle() { return shuffle; }

        public static Song current() {
            if (pos < 0 || pos >= order.size()) return null;
            int i = order.get(pos);
            return i >= 0 && i < library.size() ? library.get(i) : null;
        }

        /** Reads the phone's songs on a background thread (caller has checked the permission). */
        public static void loadLibrary() {
            if (app == null || loading) return;
            loading = true;
            loadError = null;
            changed();
            Thread th = new Thread(() -> {
                List<Song> out = new ArrayList<>();
                String err = null;
                String[] cols = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
                        MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION};
                try (Cursor c = app.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols,
                        MediaStore.Audio.Media.IS_MUSIC + " != 0", null,
                        MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC")) {
                    if (c != null) {
                        while (c.moveToNext() && out.size() < 5000) {
                            String artist = c.getString(2);
                            if (artist == null || "<unknown>".equals(artist)) artist = "Unknown artist";
                            String title = c.getString(1);
                            out.add(new Song(c.getLong(0), title != null ? title : "Untitled", artist, c.getLong(3)));
                        }
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "MediaStore query failed", t);
                    err = "Couldn't read the music on this phone";
                }
                final String e = err;
                main.post(() -> {
                    Song cur = current();
                    library = out;
                    loading = false;
                    loaded = e == null;
                    loadError = e;
                    rebuildOrder(cur != null ? cur.id : -1);
                    changed();
                });
            }, "NovaMusicScan");
            th.setDaemon(true);
            th.start();
        }

        private static void rebuildOrder(long keepId) {
            order = new ArrayList<>();
            for (int i = 0; i < library.size(); i++) order.add(i);
            int keep = -1;
            for (int i = 0; i < library.size(); i++) if (library.get(i).id == keepId) keep = i;
            if (shuffle) {
                Collections.shuffle(order, random);
                if (keep >= 0) { order.remove(Integer.valueOf(keep)); order.add(0, keep); }
            }
            pos = keep >= 0 ? order.indexOf(keep) : (library.isEmpty() ? -1 : Math.min(Math.max(pos, 0), order.size() - 1));
            if (keep < 0 && mp != null) releasePlayer();
        }

        public static void setShuffle(boolean on) {
            if (shuffle == on) return;
            shuffle = on;
            Song cur = current();
            rebuildOrder(cur != null ? cur.id : -1);
            changed();
        }

        /** Plays the song at an index of songs(). */
        public static void playIndex(int libraryIndex) {
            if (libraryIndex < 0 || libraryIndex >= library.size()) return;
            pos = order.indexOf(libraryIndex);
            start(true);
        }

        public static void toggle() {
            if (isPlaying()) pause(); else play();
        }

        public static void play() {
            if (current() == null) {
                if (library.isEmpty()) return;
                pos = 0;
            }
            if (mp != null && prepared) {
                if (!Session.requestFocus()) return;
                mp.start();
                playing = true;
                wantPlay = true;
                Session.update();
                changed();
            } else {
                start(true);
            }
        }

        public static void pause() {
            wantPlay = false;
            if (mp != null && prepared && mp.isPlaying()) mp.pause();
            playing = false;
            Session.update();
            changed();
        }

        public static void next() { step(1); }
        public static void prev() {
            if (mp != null && prepared && mp.getCurrentPosition() > 3000) {
                mp.seekTo(0);
                return;
            }
            step(-1);
        }

        private static void step(int d) {
            if (order.isEmpty()) return;
            pos = ((pos < 0 ? 0 : pos) + d + order.size()) % order.size();
            start(wantPlay || playing);
        }

        public static void stop() {
            wantPlay = false;
            releasePlayer();
            Session.abandonFocus();
            changed();
            if (app != null) {
                try { app.stopService(new Intent(app, NovaMusicService.class)); } catch (Throwable ignored) {}
            }
        }

        private static void releasePlayer() {
            if (mp != null) {
                try { mp.release(); } catch (Throwable ignored) {}
            }
            mp = null;
            prepared = false;
            playing = false;
        }

        private static void start(boolean autoPlay) {
            Song s = current();
            if (s == null || app == null) return;
            releasePlayer();
            wantPlay = autoPlay;
            if (autoPlay && !Session.requestFocus()) {
                wantPlay = false;
                changed();
                return;
            }
            if (autoPlay) ensureService();
            final MediaPlayer p = new MediaPlayer();
            mp = p;
            try {
                p.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build());
                p.setDataSource(app, s.uri);
                p.setOnPreparedListener(x -> {
                    if (mp != x) return;
                    prepared = true;
                    if (wantPlay) {
                        x.start();
                        playing = true;
                    }
                    Session.update();
                    changed();
                });
                p.setOnCompletionListener(x -> {
                    if (mp != x) return;
                    playing = false;
                    step(1);
                });
                p.setOnErrorListener((x, what, extra) -> {
                    Log.w(TAG, "MediaPlayer error " + what + "/" + extra + " for " + s.title);
                    if (mp == x) {
                        releasePlayer();
                        changed();
                    }
                    return true;
                });
                p.prepareAsync();
            } catch (Throwable t) {
                Log.w(TAG, "Can't play " + s.title, t);
                releasePlayer();
            }
            Session.update();
            changed();
        }

        private static void ensureService() {
            try {
                Intent i = new Intent(app, NovaMusicService.class);
                if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i); else app.startService(i);
            } catch (Throwable t) {
                Log.w(TAG, "music service not started", t);
            }
        }

        /** Called by the audio-focus handler. */
        static void onFocusLost(boolean transientLoss) {
            boolean was = isPlaying();
            pause();
            Session.resumeOnGain = transientLoss && was;
        }
    }

    // ------------------------------------------------------------------
    // Audio focus + MediaSession + notification (owned by the running service)
    // ------------------------------------------------------------------
    static final class Session {
        static NovaMusicService service;
        static MediaSession session;
        static boolean resumeOnGain = false;
        private static AudioFocusRequest focusRequest;
        private static boolean hasFocus = false;

        private static final AudioManager.OnAudioFocusChangeListener focusListener = change -> {
            switch (change) {
                case AudioManager.AUDIOFOCUS_LOSS:
                    hasFocus = false;
                    Player.onFocusLost(false);
                    break;
                case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                    Player.onFocusLost(true);
                    break;
                case AudioManager.AUDIOFOCUS_GAIN:
                    hasFocus = true;
                    if (resumeOnGain) {
                        resumeOnGain = false;
                        Player.play();
                    }
                    break;
                default:
                    break;
            }
        };

        @SuppressWarnings("deprecation") // the listener form is the only one below API 26
        static boolean requestFocus() {
            if (hasFocus) return true;
            if (Player.app == null) return false;
            AudioManager am = (AudioManager) Player.app.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return true;
            int r;
            if (Build.VERSION.SDK_INT >= 26) {
                if (focusRequest == null) {
                    focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                            .setAudioAttributes(new AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                    .build())
                            .setOnAudioFocusChangeListener(focusListener, new Handler(Looper.getMainLooper()))
                            .setWillPauseWhenDucked(false)
                            .build();
                }
                r = am.requestAudioFocus(focusRequest);
            } else {
                r = am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            }
            hasFocus = r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            return hasFocus;
        }

        @SuppressWarnings("deprecation")
        static void abandonFocus() {
            if (!hasFocus || Player.app == null) return;
            AudioManager am = (AudioManager) Player.app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                if (Build.VERSION.SDK_INT >= 26 && focusRequest != null) am.abandonAudioFocusRequest(focusRequest);
                else am.abandonAudioFocus(focusListener);
            }
            hasFocus = false;
        }

        static void update() {
            if (service != null) service.publish();
        }
    }

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) Player.pause();
        }
    };
    private boolean noisyRegistered = false;
    private boolean inForeground = false;

    @Override
    public void onCreate() {
        super.onCreate();
        Player.init(this);
        Session.service = this;
        MediaSession s = new MediaSession(this, "NovaMusic");
        s.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { Player.play(); }
            @Override public void onPause() { Player.pause(); }
            @Override public void onSkipToNext() { Player.next(); }
            @Override public void onSkipToPrevious() { Player.prev(); }
            @Override public void onStop() { Player.stop(); }
        });
        s.setActive(true);
        Session.session = s;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "Music", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Controls for songs playing from NovaLauncher");
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Always enter the foreground first (required within a few seconds of startForegroundService).
        publish();
        String a = intent != null ? intent.getAction() : null;
        if (a != null) {
            switch (a) {
                case ACTION_PLAY: Player.play(); break;
                case ACTION_PAUSE: Player.pause(); break;
                case ACTION_TOGGLE: Player.toggle(); break;
                case ACTION_NEXT: Player.next(); break;
                case ACTION_PREV: Player.prev(); break;
                case ACTION_STOP: Player.stop(); break;
                default: break;
            }
        }
        return START_NOT_STICKY;
    }

    /** Pushes the current song and state to the session and the notification. */
    @SuppressWarnings("deprecation") // stopForeground(boolean) below API 24
    void publish() {
        MediaSession s = Session.session;
        Song song = Player.current();
        boolean playing = Player.isPlaying();
        if (s != null) {
            long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                    | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP;
            long position = 0;
            try {
                if (Player.mp != null && Player.prepared) position = Player.mp.getCurrentPosition();
            } catch (Throwable ignored) {}
            s.setPlaybackState(new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, position, playing ? 1f : 0f)
                    .build());
            if (song != null) {
                s.setMetadata(new MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, song.title)
                        .putString(MediaMetadata.METADATA_KEY_ARTIST, song.artist)
                        .putLong(MediaMetadata.METADATA_KEY_DURATION, song.durationMs)
                        .build());
            }
        }
        if (playing && !noisyRegistered) {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            }
            noisyRegistered = true;
        } else if (!playing && noisyRegistered) {
            try { unregisterReceiver(noisy); } catch (Throwable ignored) {}
            noisyRegistered = false;
        }

        Notification n = buildNotification(song, playing);
        if (playing || !inForeground) {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
            inForeground = true;
        }
        if (!playing && inForeground) {
            // Paused: the notification stays (swipe it away to stop), the service may be stopped.
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_DETACH); else stopForeground(false);
            inForeground = false;
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                try { nm.notify(NOTIFICATION_ID, n); } catch (Throwable ignored) {}
            }
        }
    }

    private PendingIntent action(String a, int code) {
        Intent i = new Intent(this, NovaMusicService.class).setAction(a);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @SuppressWarnings("deprecation") // Notification.Action.Builder(int, ...) is the form available since API 23
    private Notification buildNotification(Song song, boolean playing) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (open != null) {
            b.setContentIntent(PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }
        b.setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(song != null ? song.title : "NovaLauncher music")
                .setContentText(song != null ? song.artist : "")
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setDeleteIntent(action(ACTION_STOP, 6))
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_previous, "Previous", action(ACTION_PREV, 2)).build())
                .addAction(new Notification.Action.Builder(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        playing ? "Pause" : "Play", action(ACTION_TOGGLE, 3)).build())
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_next, "Next", action(ACTION_NEXT, 4)).build());
        Notification.MediaStyle style = new Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2);
        if (Session.session != null) style.setMediaSession(Session.session.getSessionToken());
        b.setStyle(style);
        b.setOngoing(playing);
        return b.build();
    }

    @Override
    public void onDestroy() {
        if (noisyRegistered) {
            try { unregisterReceiver(noisy); } catch (Throwable ignored) {}
            noisyRegistered = false;
        }
        if (Session.session != null) {
            Session.session.setActive(false);
            Session.session.release();
            Session.session = null;
        }
        Session.service = null;
        Player.wantPlay = false;
        Player.releasePlayer();
        Session.abandonFocus();
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(NOTIFICATION_ID);
        Player.changed();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
