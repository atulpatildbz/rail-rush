package com.railrush.app;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lightweight procedural 22050 Hz PCM synthesizer for Rail Rush sound cues.
 * Runs asynchronously on a single-thread executor using Android AudioTrack
 * (USAGE_GAME / CONTENT_TYPE_SONIFICATION) so GL rendering is never blocked.
 */
public final class AudioSynth {
    private static final int SAMPLE_RATE = 22050;
    private static final int MAX_VOICES = 12;
    private static final int CHUNK_FRAMES = 512;
    private static final float TWO_PI = 6.2831853f;

    // Pentatonic ascending pitch ratios for coin combo sequences
    private static final float[] PENTATONIC = {
            1.000f, 1.122f, 1.260f, 1.498f, 1.682f,
            2.000f, 2.245f, 2.520f, 2.997f, 3.364f
    };

    private static final class Voice {
        boolean active;
        int waveType; // 0=sine, 1=triangle, 2=square, 3=noise, 4=marimba/bell, 5=referee whistle
        float freqStart;
        float freqEnd;
        float phase;
        float phase2;
        float lfoPhase;
        float volume;
        float pan;
        int sampleIndex;
        int totalSamples;
    }

    private final Voice[] voices = new Voice[MAX_VOICES];
    private final Object voiceLock = new Object();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile boolean enabled = true;
    private volatile boolean running = true;
    private volatile boolean workerActive = false;

    public AudioSynth() {
        for (int i = 0; i < MAX_VOICES; i++) {
            voices[i] = new Voice();
        }
    }

    public void setEnabled(boolean on) {
        this.enabled = on;
    }

    public void trigger(int kind, int pitchStep, float volume, float pan) {
        if (!enabled || !running || kind <= 0) {
            return;
        }
        float vol = Math.max(0.05f, Math.min(1.0f, volume));
        float clampedPan = Math.max(-1.0f, Math.min(1.0f, pan));

        int wave = 0;
        float f0 = 440f;
        float f1 = 440f;
        float durSec = 0.08f;

        switch (kind) {
            case NativeBridge.SFX_SWIPE:
                wave = 1; f0 = 320f; f1 = 620f; durSec = 0.065f;
                break;
            case NativeBridge.SFX_JUMP:
                wave = 0; f0 = 260f; f1 = 640f; durSec = 0.12f;
                break;
            case NativeBridge.SFX_SUPER_JUMP:
                wave = 1; f0 = 340f; f1 = 1080f; durSec = 0.19f;
                break;
            case NativeBridge.SFX_LAND:
                wave = 3; f0 = 140f; f1 = 80f; durSec = 0.055f;
                break;
            case NativeBridge.SFX_ROLL:
                wave = 1; f0 = 380f; f1 = 150f; durSec = 0.10f;
                break;
            case NativeBridge.SFX_COIN: {
                int idx = Math.max(0, Math.min(PENTATONIC.length - 1, pitchStep));
                wave = 4; // Crisp bright marimba/bell chime
                f0 = 880f * PENTATONIC[idx];
                f1 = f0 * 1.015f;
                durSec = 0.135f;
                break;
            }
            case NativeBridge.SFX_POWER_UP:
                wave = 1; f0 = 440f; f1 = 1320f; durSec = 0.22f;
                break;
            case NativeBridge.SFX_POWER_DOWN:
                wave = 1; f0 = 720f; f1 = 220f; durSec = 0.18f;
                break;
            case NativeBridge.SFX_BOARD_ON:
                wave = 2; f0 = 240f; f1 = 760f; durSec = 0.15f;
                break;
            case NativeBridge.SFX_BOARD_BREAK:
                wave = 3; f0 = 520f; f1 = 90f; durSec = 0.20f;
                break;
            case NativeBridge.SFX_STUMBLE:
                if (pitchStep == 2) {
                    // Iconic Guard Referee Whistle blast at run start (~2900 Hz dual-tone, 32 Hz pea-trill)
                    wave = 5; f0 = 2860f; f1 = 2940f; durSec = 0.44f;
                    vol = Math.min(1.0f, vol * 1.15f);
                } else {
                    // Snappy Guard Whistle + subtle stumble thud
                    spawnVoice(1, 200f, 95f, 0.11f, vol * 0.28f, clampedPan);
                    wave = 5; f0 = 2780f; f1 = 2910f; durSec = 0.28f;
                }
                break;
            case NativeBridge.SFX_CRASH:
                wave = 3; f0 = 260f; f1 = 55f; durSec = 0.28f;
                break;
            case NativeBridge.SFX_REVIVE:
                wave = 0; f0 = 392f; f1 = 1174f; durSec = 0.26f;
                break;
            case NativeBridge.SFX_HEADSTART:
                wave = 2; f0 = 280f; f1 = 1240f; durSec = 0.25f;
                break;
            case NativeBridge.SFX_SCORE_BOOSTER:
                wave = 0; f0 = 523f; f1 = 1046f; durSec = 0.18f;
                break;
            case NativeBridge.SFX_TRAIN_PASS:
                wave = 3; f0 = 180f; f1 = 120f; durSec = 0.18f;
                break;
            case NativeBridge.SFX_MISSION_DONE:
            case NativeBridge.SFX_HIGH_SCORE:
            case NativeBridge.SFX_MYSTERY_BOX:
                wave = 0; f0 = 523f; f1 = 1568f; durSec = 0.28f;
                break;
            case NativeBridge.SFX_WORD_LETTER:
                wave = 1; f0 = 660f; f1 = 1320f; durSec = 0.14f;
                break;
            case NativeBridge.SFX_UI_TAP:
            default:
                wave = 0; f0 = 620f; f1 = 740f; durSec = 0.045f;
                break;
        }

        spawnVoice(wave, f0, f1, durSec, vol * 0.35f, clampedPan);
    }

    private void spawnVoice(int wave, float f0, float f1, float durSec, float gain, float clampedPan) {
        synchronized (voiceLock) {
            Voice slot = voices[0];
            for (int i = 0; i < MAX_VOICES; i++) {
                if (!voices[i].active) {
                    slot = voices[i];
                    break;
                }
                if (voices[i].sampleIndex > slot.sampleIndex) {
                    slot = voices[i];
                }
            }
            slot.active = true;
            slot.waveType = wave;
            slot.freqStart = f0;
            slot.freqEnd = f1;
            slot.phase = 0f;
            slot.phase2 = 0f;
            slot.lfoPhase = 0f;
            slot.volume = gain;
            slot.pan = clampedPan;
            slot.sampleIndex = 0;
            slot.totalSamples = Math.max(64, (int) (durSec * SAMPLE_RATE));

            if (!workerActive) {
                workerActive = true;
                executor.execute(this::mixLoop);
            }
        }
    }

    private void mixLoop() {
        int minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
        );
        int bufBytes = Math.max(minBuf, CHUNK_FRAMES * 4);

        AudioTrack track = null;
        try {
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build())
                    .setBufferSizeInBytes(bufBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();

            track.play();
            short[] pcm = new short[CHUNK_FRAMES * 2];
            int noiseSeed = 0x13579BDF;
            int idleChunks = 0;

            while (running) {
                boolean anyActive = false;
                for (int i = 0; i < pcm.length; i++) {
                    pcm[i] = 0;
                }

                synchronized (voiceLock) {
                    for (int s = 0; s < CHUNK_FRAMES; s++) {
                        float left = 0f;
                        float right = 0f;
                        for (int v = 0; v < MAX_VOICES; v++) {
                            Voice voice = voices[v];
                            if (!voice.active) continue;
                            anyActive = true;

                            float t = (float) voice.sampleIndex / (float) voice.totalSamples;
                            float freq = voice.freqStart + (voice.freqEnd - voice.freqStart) * t;
                            float env;
                            float sample;

                            if (voice.waveType == 4) {
                                // Bright marimba / bell chime: crisp 4ms attack + exponential decay + shimmering harmonics
                                float attack = (t < 0.03f) ? (t / 0.03f) : 1.0f;
                                env = attack * (float) Math.exp(-t * 5.2);
                                voice.phase += freq / (float) SAMPLE_RATE;
                                if (voice.phase >= 1.0f) voice.phase -= 1.0f;
                                voice.phase2 += (freq * 2.0f) / (float) SAMPLE_RATE;
                                if (voice.phase2 >= 1.0f) voice.phase2 -= 1.0f;
                                float fund = (float) Math.sin(voice.phase * TWO_PI);
                                float harm2 = (float) Math.sin(voice.phase2 * TWO_PI) * (float) Math.exp(-t * 9.0);
                                float harm3 = (float) Math.sin(voice.phase * 3.0f * TWO_PI) * (float) Math.exp(-t * 14.0);
                                sample = fund * 0.68f + harm2 * 0.24f + harm3 * 0.14f;
                            } else if (voice.waveType == 5) {
                                // Realistic Guard Referee Whistle: ~2900 Hz dual-tone with 32 Hz pea-trill + air breath
                                float attack = (t < 0.04f) ? (t / 0.04f) : 1.0f;
                                float release = (t > 0.84f) ? ((1.0f - t) / 0.16f) : 1.0f;
                                env = attack * Math.max(0f, release);

                                voice.lfoPhase += 32.0f / (float) SAMPLE_RATE;
                                if (voice.lfoPhase >= 1.0f) voice.lfoPhase -= 1.0f;
                                float trillWave = (float) Math.sin(voice.lfoPhase * TWO_PI);
                                float trillAmp = 0.66f + 0.34f * trillWave;
                                float f1Mod = freq + trillWave * 72.0f;
                                float f2Mod = freq * 1.076f - trillWave * 54.0f;

                                voice.phase += f1Mod / (float) SAMPLE_RATE;
                                if (voice.phase >= 1.0f) voice.phase -= 1.0f;
                                voice.phase2 += f2Mod / (float) SAMPLE_RATE;
                                if (voice.phase2 >= 1.0f) voice.phase2 -= 1.0f;

                                noiseSeed ^= (noiseSeed << 13);
                                noiseSeed ^= (noiseSeed >>> 17);
                                noiseSeed ^= (noiseSeed << 5);
                                float breath = (((noiseSeed & 0xFFFF) / 32768.0f) - 1.0f) * 0.10f;

                                float tone1 = (float) Math.sin(voice.phase * TWO_PI);
                                float tone2 = (float) Math.sin(voice.phase2 * TWO_PI);
                                sample = (tone1 * 0.56f + tone2 * 0.34f + breath) * trillAmp;
                            } else {
                                env = (t < 0.08f) ? (t / 0.08f) : (1.0f - (t - 0.08f) / 0.92f);
                                if (env < 0f) env = 0f;

                                voice.phase += freq / (float) SAMPLE_RATE;
                                if (voice.phase >= 1.0f) voice.phase -= 1.0f;

                                if (voice.waveType == 0) {
                                    sample = (float) Math.sin(voice.phase * TWO_PI);
                                } else if (voice.waveType == 1) {
                                    sample = 4.0f * Math.abs(voice.phase - 0.5f) - 1.0f;
                                } else if (voice.waveType == 2) {
                                    sample = voice.phase < 0.5f ? 0.7f : -0.7f;
                                } else {
                                    noiseSeed ^= (noiseSeed << 13);
                                    noiseSeed ^= (noiseSeed >>> 17);
                                    noiseSeed ^= (noiseSeed << 5);
                                    sample = ((noiseSeed & 0xFFFF) / 32768.0f) - 1.0f;
                                }
                            }

                            float amp = sample * env * voice.volume;
                            float panL = 0.5f * (1.0f - voice.pan);
                            float panR = 0.5f * (1.0f + voice.pan);
                            left += amp * (0.5f + panL * 0.5f);
                            right += amp * (0.5f + panR * 0.5f);

                            voice.sampleIndex++;
                            if (voice.sampleIndex >= voice.totalSamples) {
                                voice.active = false;
                            }
                        }
                        if (left > 1f) left = 1f;
                        if (left < -1f) left = -1f;
                        if (right > 1f) right = 1f;
                        if (right < -1f) right = -1f;
                        pcm[s * 2] = (short) (left * 32767f);
                        pcm[s * 2 + 1] = (short) (right * 32767f);
                    }
                }

                track.write(pcm, 0, pcm.length);

                if (!anyActive) {
                    idleChunks++;
                    if (idleChunks >= 6) {
                        synchronized (voiceLock) {
                            boolean stillIdle = true;
                            for (int v = 0; v < MAX_VOICES; v++) {
                                if (voices[v].active) {
                                    stillIdle = false;
                                    break;
                                }
                            }
                            if (stillIdle) {
                                workerActive = false;
                                break;
                            }
                        }
                    }
                } else {
                    idleChunks = 0;
                }
            }
        } catch (Throwable ignored) {
            synchronized (voiceLock) {
                workerActive = false;
            }
        } finally {
            if (track != null) {
                try {
                    track.stop();
                } catch (Throwable ignored) {}
                try {
                    track.release();
                } catch (Throwable ignored) {}
            }
        }
    }

    public void shutdown() {
        running = false;
        executor.shutdownNow();
    }
}
