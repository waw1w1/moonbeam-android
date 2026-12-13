package com.limelight.ui.stream

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import com.limelight.nvstream.jni.MoonBridge
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

// Independent WAV IMA blocks. Carry the step index forward, but include it in
// each packet so loss never corrupts the next block.
internal class ImaBlock {
    private val frame = ByteBuffer.allocate(168)
    private var index = 0

    fun encode(samples: ShortArray, sequence: Int): ByteArray {
        var predictor = samples[0].toInt()
        frame.clear()
        frame.order(ByteOrder.BIG_ENDIAN).putInt(sequence)
        frame.order(ByteOrder.LITTLE_ENDIAN).putShort(samples[0]).put(index.toByte()).put(0)
        var low = 0
        for (i in 1..319) {
            val difference = samples[i] - predictor
            val step = steps[index]
            var remainder = abs(difference)
            var delta = step shr 3
            var code = if (difference < 0) 8 else 0
            for (bit in 0..2) {
                val part = step shr bit
                if (remainder >= part) {
                    code = code or (4 shr bit)
                    remainder -= part
                    delta += part
                }
            }
            predictor = (predictor + if (difference < 0) -delta else delta).coerceIn(-32768, 32767)
            index = (index + adjustment[code and 7]).coerceIn(0, 88)
            if (i % 2 == 1) low = code else frame.put((low or (code shl 4)).toByte())
        }
        frame.put(low.toByte())
        return frame.array()
    }

    private companion object {
        val adjustment = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)
        val steps = intArrayOf(
            7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,
            88,97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,
            598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,
            3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,
            12635,13899,15289,16818,18500,20350,22385,24623,27086,29794,32767
        )
    }
}

internal class StreamMicrophone(
    private val started: (StreamMicrophone) -> Unit,
    private val failed: (StreamMicrophone) -> Unit
) : Thread("Stream microphone") {
    @Volatile private var closed = false

    // Never hold this lock across a blocking microphone read. On return no
    // sender can race native teardown or write into a subsequent session.
    @Synchronized fun close() { closed = true }

    @SuppressLint("MissingPermission")
    override fun run() {
        var recorder: AudioRecord? = null
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val mono = AudioFormat.CHANNEL_IN_MONO
            val pcm = AudioFormat.ENCODING_PCM_16BIT
            val minimum = AudioRecord.getMinBufferSize(16000, mono, pcm)
            if (closed || minimum <= 0) return
            recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, mono, pcm,
                maxOf(minimum, 2560))
            if (closed || recorder.state != AudioRecord.STATE_INITIALIZED) return
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) return
            val samples = ShortArray(320)
            val encoder = ImaBlock()
            var sequence = 0
            while (!closed) {
                var offset = 0
                while (offset < samples.size && !closed) {
                    val count = recorder.read(samples, offset, samples.size - offset)
                    if (count <= 0) return
                    offset += count
                }
                synchronized(this) {
                    if (closed || !MoonBridge.sendMicrophone(encoder.encode(samples, sequence++))) return
                    if (sequence == 1) started(this)
                }
            }
        } catch (_: RuntimeException) {
            // Permission revoked or audio device disconnected.
        } finally {
            recorder?.release()
            if (!closed) failed(this)
        }
    }
}
