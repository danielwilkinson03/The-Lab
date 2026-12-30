package com.thelab.workouts.session

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin

private const val RATE = 44_100
private const val MILLIS = 500

/** One tone of the clunk: how high, how loud, and after how many seconds it is gone. */
private class Tone(val hertz: Double, val volume: Double, val seconds: Double)

private val TONES = listOf(Tone(92.0, 0.5, 0.22), Tone(311.0, 0.22, 0.3), Tone(743.0, 0.12, 0.45), Tone(1187.0, 0.06, 0.35))

/** A plate going on the bar. Worked out instead of recorded, so that there is no file and nobody else's rights in it. */
internal fun clunk(): ShortArray = ShortArray(RATE * MILLIS / 1000) { i ->
    val t = i.toDouble() / RATE
    val sum = TONES.sumOf { tone ->
        val wave = sin(2 * PI * tone.hertz * t)
        // The higher tones are rougher, like metal.
        val shape = if (tone.hertz < 100) wave else asin(wave) * 2 / PI
        if (t > tone.seconds) 0.0 else shape * tone.volume * exp(ln(0.001) * t / tone.seconds)
    }
    // A thousandth of a second to start, so that it doesn't crackle.
    (sum * min(1.0, t * 1000) * Short.MAX_VALUE).toInt().toShort()
}

/** Plays over the owner's music without stopping it, at the volume the music has. Stays silent when the phone can't play it. */
internal suspend fun playClunk() = withContext(Dispatchers.Default) {
    val samples = clunk()
    var track: AudioTrack? = null
    try {
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * Short.SIZE_BYTES)
            .build()
        track.write(samples, 0, samples.size)
        track.play()
        delay(MILLIS + 200L)
    } catch (_: IllegalStateException) {
    } catch (_: UnsupportedOperationException) {
    } finally {
        track?.release()
    }
}
