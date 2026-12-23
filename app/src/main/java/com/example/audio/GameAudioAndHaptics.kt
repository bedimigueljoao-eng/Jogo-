package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Generates crisp sci-fi sound effects directly in memory (zero external audio files needed)
 * and manages device haptic feedback with API 24+ compatibility.
 */
class GameAudioAndHaptics(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var isSoundEnabled: Boolean = true

    private val sampleRate = 22050

    private val laserPcm: ShortArray by lazy { synthLaser() }
    private val hitPcm: ShortArray by lazy { synthHit() }
    private val explosionPcm: ShortArray by lazy { synthExplosion() }
    private val enemyLaserPcm: ShortArray by lazy { synthEnemyLaser() }
    private val reloadPcm: ShortArray by lazy { synthReload() }
    private val wavePcm: ShortArray by lazy { synthWaveChime() }
    private val damagePcm: ShortArray by lazy { synthDamage() }
    private val gameOverPcm: ShortArray by lazy { synthGameOver() }

    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    fun playLaserShot() {
        playBuffer(laserPcm, volume = 0.55f)
        vibratePulse(durationMs = 24L, amplitude = 110)
    }

    fun playHit() {
        playBuffer(hitPcm, volume = 0.65f)
        vibratePulse(durationMs = 35L, amplitude = 155)
    }

    fun playExplosion() {
        playBuffer(explosionPcm, volume = 0.85f)
        vibrateDoublePulse()
    }

    fun playEnemyLaser() {
        playBuffer(enemyLaserPcm, volume = 0.5f)
    }

    fun playReload() {
        playBuffer(reloadPcm, volume = 0.5f)
        vibratePulse(durationMs = 20L, amplitude = 80)
    }

    fun playTargetLockPulse() {
        vibratePulse(durationMs = 18L, amplitude = 65)
    }

    fun playWaveStart() {
        playBuffer(wavePcm, volume = 0.5f)
    }

    fun playPlayerDamage() {
        playBuffer(damagePcm, volume = 0.8f)
        vibratePulse(durationMs = 110L, amplitude = 230)
    }

    fun playGameOver() {
        playBuffer(gameOverPcm, volume = 0.7f)
        vibratePulse(durationMs = 260L, amplitude = 220)
    }

    private fun playBuffer(pcm: ShortArray, volume: Float) {
        if (!isSoundEnabled) return
        scope.launch {
            var track: AudioTrack? = null
            try {
                val byteSize = pcm.size * 2
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(byteSize.coerceAtLeast(1024))
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(pcm, 0, pcm.size)
                track.setVolume(volume.coerceIn(0f, 1f))
                track.play()
                val durationMs = (pcm.size * 1000L / sampleRate) + 40L
                Thread.sleep(durationMs)
            } catch (_: Throwable) {
                // Gracefully ignore audio failures on headless devices
            } finally {
                try {
                    track?.stop()
                    track?.release()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun vibratePulse(durationMs: Long, amplitude: Int) {
        try {
            val vib = vibrator ?: return
            if (!vib.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(
                    VibrationEffect.createOneShot(
                        durationMs,
                        amplitude.coerceIn(1, 255),
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(durationMs)
            }
        } catch (_: Throwable) {
        }
    }

    private fun vibrateDoublePulse() {
        try {
            val vib = vibrator ?: return
            if (!vib.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val timings = longArrayOf(0L, 45L, 35L, 85L)
                val amplitudes = intArrayOf(0, 200, 0, 255)
                vib.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(longArrayOf(0L, 50L, 35L, 85L), -1)
            }
        } catch (_: Throwable) {
        }
    }

    private fun synthLaser(): ShortArray {
        val count = (sampleRate * 0.12f).toInt()
        var phase = 0.0
        return ShortArray(count) { i ->
            val t = i.toFloat() / count
            val freq = 1480.0 * exp(-t * 2.4) + 210.0
            phase += 2.0 * PI * freq / sampleRate
            val env = (1f - t) * (1f - t)
            val wave = sin(phase) * 0.72 + sin(phase * 2.0) * 0.28
            (wave * env * 22000).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun synthHit(): ShortArray {
        val count = (sampleRate * 0.09f).toInt()
        var phase = 0.0
        return ShortArray(count) { i ->
            val t = i.toFloat() / count
            val freq = 960.0 + 420.0 * (1f - t)
            phase += 2.0 * PI * freq / sampleRate
            val env = exp(-t * 6.5)
            val noise = (Random.nextFloat() * 2f - 1f) * 0.35
            val sample = (sin(phase) * 0.65 + noise) * env
            (sample * 24000).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun synthExplosion(): ShortArray {
        val count = (sampleRate * 0.34f).toInt()
        var phase = 0.0
        var lastNoise = 0.0
        return ShortArray(count) { i ->
            val t = i.toFloat() / count
            val freq = 140.0 * exp(-t * 3.0) + 38.0
            phase += 2.0 * PI * freq / sampleRate
            val rawNoise = Random.nextDouble() * 2.0 - 1.0
            // Simple low-pass filter for punchy bass boom
            lastNoise = lastNoise * 0.72 + rawNoise * 0.28
            val env = exp(-t * 3.8)
            val sample = (sin(phase) * 0.52 + lastNoise * 0.95) * env
            (sample * 28000).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun synthEnemyLaser(): ShortArray {
        val count = (sampleRate * 0.16f).toInt()
        var phase = 0.0
        return ShortArray(count) { i ->
            val t = i.toFloat() / count
            val freq = 520.0 - 300.0 * t
            phase += 2.0 * PI * freq / sampleRate
            val env = (1f - t) * exp(-t * 2.0)
            val square = if (sin(phase) >= 0.0) 0.6 else -0.6
            ((square * 0.5 + sin(phase) * 0.5) * env * 19000).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun synthReload(): ShortArray {
        val count = (sampleRate * 0.22f).toInt()
        return ShortArray(count) { i ->
            val t = i.toFloat() / count
            val sample = when {
                t < 0.22f -> sin(2.0 * PI * 420.0 * i / sampleRate) * exp(-t * 18.0)
                t in 0.45f..0.78f -> {
                    val lt = (t - 0.45f)
                    sin(2.0 * PI * 760.0 * i / sampleRate) * exp(-lt * 14.0)
                }
                else -> 0.0
            }
            (sample * 18000).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun synthWaveChime(): ShortArray {
        val count = (sampleRate * 0.45f).toInt()
        val notes = doubleArrayOf(523.25, 659.25, 783.99, 1046.50)
        return ShortArray(count) { i ->
            val t = i.toFloat() / count
            val idx = (t * notes.size).toInt().coerceIn(0, notes.lastIndex)
            val localT = (t * notes.size) - idx
            val env = exp(-localT * 3.5) * (1f - t * 0.25f)
            val sample = sin(2.0 * PI * notes[idx] * i / sampleRate) * env
            (sample * 19000).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun synthDamage(): ShortArray {
        val count = (sampleRate * 0.24f).toInt()
        var phase = 0.0
        return ShortArray(count) { i ->
            val t = i.toFloat() / count
            val freq = 155.0 - 75.0 * t
            phase += 2.0 * PI * freq / sampleRate
            val env = exp(-t * 4.5)
            val buzz = if (sin(phase * 1.5) > 0) 0.4 else -0.4
            ((sin(phase) * 0.65 + buzz * 0.35) * env * 27000).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    private fun synthGameOver(): ShortArray {
        val count = (sampleRate * 0.58f).toInt()
        val notes = doubleArrayOf(392.0, 329.63, 261.63, 196.0)
        return ShortArray(count) { i ->
            val t = i.toFloat() / count
            val idx = (t * notes.size).toInt().coerceIn(0, notes.lastIndex)
            val localT = (t * notes.size) - idx
            val env = exp(-localT * 2.8)
            val sample = sin(2.0 * PI * notes[idx] * i / sampleRate) * env
            (sample * 21000).toInt().coerceIn(-32767, 32767).toShort()
        }
    }
}
