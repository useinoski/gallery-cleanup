package com.useinoski.gallerycleanup.scan

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.core.net.toUri
import com.useinoski.gallerycleanup.detection.music.MusicMath
import java.nio.ByteOrder

/**
 * Which parts of a sound track the music check listens to.
 *
 * A short file (up to [WHOLE_FILE_LIMIT_US]) is heard whole. A longer one
 * is heard in [POSITIONS].size clips of [CLIP_US] spread over its length,
 * so an hour-long lecture costs the same as a two-minute song.
 */
internal object AudioClips {
    data class Clip(val startUs: Long, val lengthUs: Long)

    const val CLIP_US = 4_000_000L
    const val WHOLE_FILE_LIMIT_US = 30_000_000L

    /** Clip centres as fractions of the duration. Skips the very start and end (intros, silence). */
    val POSITIONS: List<Double> = listOf(0.06, 0.18, 0.30, 0.42, 0.54, 0.66, 0.78, 0.90)

    /** An unknown duration (0 or less) listens to the first [WHOLE_FILE_LIMIT_US]. */
    fun plan(durationUs: Long): List<Clip> {
        if (durationUs <= 0L) return listOf(Clip(0L, WHOLE_FILE_LIMIT_US))
        if (durationUs <= WHOLE_FILE_LIMIT_US) return listOf(Clip(0L, durationUs))
        return POSITIONS.map { fraction ->
            val centre = (durationUs * fraction).toLong()
            Clip((centre - CLIP_US / 2).coerceIn(0L, durationUs - CLIP_US), CLIP_US)
        }
    }
}

/**
 * Decodes the planned [AudioClips] of a video or audio file to mono 16 kHz
 * floats, ready for [com.useinoski.gallerycleanup.detection.music.MusicDetector].
 *
 * Uses the phone's own decoders ([MediaExtractor] and [MediaCodec]); nothing
 * is written to disk. A file with no sound track returns no clips, which
 * the detector scores as no music. A track the phone cannot decode throws,
 * and the caller treats that as a failed music check, not as clean.
 *
 * Blocking: call it off the main thread.
 */
internal class ContentUriAudioClipReader(context: Context) {
    private val appContext = context.applicationContext

    fun read(uri: String): List<FloatArray> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(appContext, uri.toUri(), null)
            val track = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return emptyList()
            val format = extractor.getTrackFormat(track)
            val mime = checkNotNull(format.getString(MediaFormat.KEY_MIME))
            extractor.selectTrack(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }
            val codec = MediaCodec.createDecoderByType(mime)
            try {
                return AudioClips.plan(durationUs).mapNotNull { clip ->
                    decodeClip(extractor, codec, format, clip).takeIf { samples -> samples.isNotEmpty() }
                }
            } finally {
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    /**
     * One clip. The codec is configured fresh for each clip: a flush right
     * after a seek can lose the codec's setup data on some phones, and a
     * new configure costs a few milliseconds.
     */
    private fun decodeClip(
        extractor: MediaExtractor,
        codec: MediaCodec,
        format: MediaFormat,
        clip: AudioClips.Clip,
    ): FloatArray {
        extractor.seekTo(clip.startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        codec.configure(format, null, null, 0)
        codec.start()
        try {
            var rate = format.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, MusicMath.SAMPLE_RATE)
            var channels = format.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, 1)
            var floatPcm = false
            val endUs = clip.startUs + clip.lengthUs
            val mono = GrowableFloats()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            val deadline = System.nanoTime() + DECODE_TIMEOUT_NS
            while (System.nanoTime() < deadline) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val buffer = checkNotNull(codec.getInputBuffer(inIndex))
                        val size = extractor.readSampleData(buffer, 0)
                        val time = extractor.sampleTime
                        if (size < 0 || time > endUs) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, time, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val out = codec.outputFormat
                    val newRate = out.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, rate)
                    val newChannels = out.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, channels)
                    // Samples already kept were at the old rate; mixing rates would garble them.
                    if (mono.size > 0 && (newRate != rate || newChannels != channels)) mono.clear()
                    rate = newRate
                    channels = newChannels
                    floatPcm = out.getIntegerOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) ==
                        AudioFormat.ENCODING_PCM_FLOAT
                } else if (outIndex >= 0) {
                    val ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (info.size > 0 && info.presentationTimeUs >= clip.startUs - SEEK_SLACK_US) {
                        val buffer = checkNotNull(codec.getOutputBuffer(outIndex))
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val ordered = buffer.slice().order(ByteOrder.nativeOrder())
                        val samples = if (floatPcm) {
                            val pcm = FloatArray(info.size / Float.SIZE_BYTES)
                            ordered.asFloatBuffer().get(pcm)
                            MusicMath.monoFromFloat(pcm, pcm.size, channels)
                        } else {
                            val pcm = ShortArray(info.size / Short.SIZE_BYTES)
                            ordered.asShortBuffer().get(pcm)
                            MusicMath.monoFromPcm16(pcm, pcm.size, channels)
                        }
                        mono.add(samples)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    val enough = mono.size >= rate.toLong() * clip.lengthUs / 1_000_000L
                    if (ended || enough) break
                }
            }
            return MusicMath.resample(mono.toArray(), rate)
        } finally {
            codec.stop()
        }
    }

    private fun MediaFormat.getIntegerOr(key: String, fallback: Int): Int =
        if (containsKey(key)) getInteger(key) else fallback

    private companion object {
        const val TIMEOUT_US = 10_000L

        /** A seek lands on the frame before the clip start; keep a little of it. */
        const val SEEK_SLACK_US = 100_000L

        /** A broken file must not hold the scan forever. */
        const val DECODE_TIMEOUT_NS = 10_000_000_000L
    }
}

/** A FloatArray that grows, so a clip's samples are not boxed one by one. */
internal class GrowableFloats {
    private var data = FloatArray(16_384)
    var size = 0
        private set

    fun add(values: FloatArray) {
        if (size + values.size > data.size) {
            data = data.copyOf(maxOf(data.size * 2, size + values.size))
        }
        System.arraycopy(values, 0, data, size, values.size)
        size += values.size
    }

    fun clear() {
        size = 0
    }

    fun toArray(): FloatArray = data.copyOf(size)
}
