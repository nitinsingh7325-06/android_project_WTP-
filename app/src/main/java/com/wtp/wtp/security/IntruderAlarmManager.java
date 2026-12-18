package com.wtp.wtp.security;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

import java.io.IOException;

/**
 * Plays a looping high-priority alarm sound on Android's alarm audio stream
 * when unverified activity is detected, and stops only upon owner PIN verification
 * or explicit protection disarm.
 */
public final class IntruderAlarmManager {

    private static final long[] VIBRATION_PATTERN = new long[]{0L, 450L, 250L, 450L, 500L};

    private static MediaPlayer mediaPlayer;
    private static AudioTrack fallbackToneTrack;
    private static Thread fallbackToneThread;
    private static volatile boolean playing = false;
    private static int savedAlarmVolume = -1;

    private IntruderAlarmManager() {
    }

    public static synchronized boolean isPlaying() {
        return playing;
    }

    public static synchronized void startAlarm(Context context) {
        if (playing) {
            return;
        }
        Context appContext = context.getApplicationContext();
        playing = true;
        ensureAudibleAlarmVolume(appContext);
        startVibration(appContext);

        if (!startMediaPlayer(appContext)) {
            startSynthesizedFallbackAlarm();
        }
    }

    public static synchronized void stopAlarm(Context context) {
        playing = false;

        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) {
                    mediaPlayer.stop();
                }
            } catch (IllegalStateException ignored) {
                // Ignore if already stopped.
            }
            try {
                mediaPlayer.release();
            } catch (RuntimeException ignored) {
                // Ignore release errors.
            }
            mediaPlayer = null;
        }

        if (fallbackToneThread != null) {
            fallbackToneThread.interrupt();
            fallbackToneThread = null;
        }
        if (fallbackToneTrack != null) {
            try {
                fallbackToneTrack.stop();
            } catch (IllegalStateException ignored) {
                // Ignore.
            }
            try {
                fallbackToneTrack.release();
            } catch (RuntimeException ignored) {
                // Ignore.
            }
            fallbackToneTrack = null;
        }

        Context appContext = context.getApplicationContext();
        stopVibration(appContext);
        restoreAlarmVolume(appContext);
    }

    private static boolean startMediaPlayer(Context appContext) {
        Uri[] candidates = new Uri[]{
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        };

        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();

        for (Uri uri : candidates) {
            if (uri == null) {
                continue;
            }
            MediaPlayer player = new MediaPlayer();
            try {
                player.setAudioAttributes(attributes);
                player.setDataSource(appContext, uri);
                player.setLooping(true);
                player.prepare();
                player.start();
                mediaPlayer = player;
                return true;
            } catch (IOException | SecurityException | IllegalStateException | IllegalArgumentException e) {
                try {
                    player.release();
                } catch (RuntimeException ignored) {
                    // Ignore.
                }
            }
        }
        return false;
    }

    private static void startSynthesizedFallbackAlarm() {
        final int sampleRate = 16000;
        final int numSamples = sampleRate; // 1-second dual-tone buffer
        final short[] pcm = new short[numSamples];
        for (int i = 0; i < numSamples; i++) {
            double t = (double) i / sampleRate;
            double freq = (i < numSamples / 2) ? 920.0 : 680.0;
            pcm[i] = (short) (Math.sin(2.0 * Math.PI * freq * t) * 24000.0);
        }

        int minBuffer = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
        );
        int bufferBytes = Math.max(minBuffer, numSamples * 2);

        try {
            AudioTrack track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();

            track.play();
            fallbackToneTrack = track;
            fallbackToneThread = new Thread(() -> {
                while (playing && !Thread.currentThread().isInterrupted()) {
                    try {
                        int written = track.write(pcm, 0, pcm.length);
                        if (written < 0) {
                            break;
                        }
                    } catch (RuntimeException ignored) {
                        break;
                    }
                }
            }, "wtp-alarm-fallback");
            fallbackToneThread.start();
        } catch (RuntimeException ignored) {
            // Audio device unavailable.
        }
    }

    private static void ensureAudibleAlarmVolume(Context appContext) {
        AudioManager audioManager = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) {
            return;
        }
        try {
            int current = audioManager.getStreamVolume(AudioManager.STREAM_ALARM);
            int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM);
            int minAudible = Math.max(1, (int) Math.round(max * 0.75));
            if (current < minAudible) {
                savedAlarmVolume = current;
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, minAudible, 0);
            }
        } catch (SecurityException ignored) {
            // Do Not Disturb policy may prevent programmatic volume adjustment.
        }
    }

    private static void restoreAlarmVolume(Context appContext) {
        if (savedAlarmVolume < 0) {
            return;
        }
        AudioManager audioManager = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) {
            savedAlarmVolume = -1;
            return;
        }
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, savedAlarmVolume, 0);
        } catch (SecurityException ignored) {
            // Ignore DND restriction.
        } finally {
            savedAlarmVolume = -1;
        }
    }

    private static void startVibration(Context appContext) {
        Vibrator vibrator = getVibrator(appContext);
        if (vibrator == null || !vibrator.hasVibrator()) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(VIBRATION_PATTERN, 0));
            } else {
                //noinspection deprecation
                vibrator.vibrate(VIBRATION_PATTERN, 0);
            }
        } catch (SecurityException ignored) {
            // Ignore if vibration disallowed.
        }
    }

    private static void stopVibration(Context appContext) {
        Vibrator vibrator = getVibrator(appContext);
        if (vibrator != null) {
            try {
                vibrator.cancel();
            } catch (SecurityException ignored) {
                // Ignore.
            }
        }
    }

    private static Vibrator getVibrator(Context appContext) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = (VibratorManager) appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            return vm != null ? vm.getDefaultVibrator() : null;
        }
        //noinspection deprecation
        return (Vibrator) appContext.getSystemService(Context.VIBRATOR_SERVICE);
    }
}
