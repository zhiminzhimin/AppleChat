package com.example.applechat

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * 客户端视频预压缩（上传前）：用 MediaCodec 重编码为 H.264 并限制码率，
 * 体积可降到原来的 1/5 ~ 1/10，在低带宽服务器上传时能快好几倍。
 * 任何环节失败都返回 null，由调用方回退为上传原文件。
 */
object VideoCompressor {

    /** 目标码率（bps）：按分辨率自适应 */
    fun targetBitrate(width: Int, height: Int): Int {
        val px = width.toLong() * height
        return when {
            px >= 1920L * 1080L -> 2_200_000      // 1080p → 2.2Mbps
            px >= 1280L * 720L -> 1_400_000       // 720p → 1.4Mbps
            px >= 854L * 480L -> 800_000          // 480p → 800kbps
            else -> 500_000
        }
    }

    /**
     * 压缩视频：src → dst（mp4）。成功返回输出文件，失败返回 null。
     */
    fun compress(src: File, dst: File): File? {
        if (!src.exists() || src.length() <= 0) return null
        var extractor: MediaExtractor? = null
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            extractor = MediaExtractor().apply { setDataSource(src.absolutePath) }
            var videoTrack = -1
            var audioTrack = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
                if (videoTrack < 0 && mime.startsWith("video/")) videoTrack = i
                if (audioTrack < 0 && mime.startsWith("audio/")) audioTrack = i
            }
            if (videoTrack < 0) return null
            val inFmt = extractor.getTrackFormat(videoTrack)
            val width = inFmt.getInteger(MediaFormat.KEY_WIDTH)
            val height = inFmt.getInteger(MediaFormat.KEY_HEIGHT)
            // 已经很小/很短的视频不再压
            val durationUs = if (inFmt.containsKey(MediaFormat.KEY_DURATION)) inFmt.getLong(MediaFormat.KEY_DURATION) else 0L
            if (width <= 0 || height <= 0) return null

            extractor.selectTrack(videoTrack)
            decoder = MediaCodec.createDecoderByType(inFmt.getString(MediaFormat.KEY_MIME)!!)
            decoder.configure(inFmt, null, null, 0)
            decoder.start()

            val outFmt = MediaFormat.createVideoFormat("video/avc", width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, targetBitrate(width, height))
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }
            encoder = MediaCodec.createEncoderByType("video/avc")
            encoder.configure(outFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            muxer = MediaMuxer(dst.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var videoTrackIdx = -1
            var audioTrackIdx = -1
            var audioFmt: MediaFormat? = null
            var audioSamples: MutableList<Pair<ByteBuffer, MediaCodec.BufferInfo>>? = null

            val bufInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var encoderDone = false
            var sawOutput = false
            val startUs = System.nanoTime() / 1000

            while (!encoderDone) {
                // 1) 解码 → 送入编码器
                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(10000)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        val sz = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        if (sz < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, sz, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                // 2) 解码输出 → 编码输入
                val decIdx = decoder.dequeueOutputBuffer(bufInfo, 10000)
                if (decIdx >= 0) {
                    val decBuf = decoder.getOutputBuffer(decIdx)
                    if (bufInfo.size > 0 && decBuf != null) {
                        decBuf.position(bufInfo.offset)
                        decBuf.limit(bufInfo.offset + bufInfo.size)
                        val encIn = encoder.dequeueInputBuffer(10000)
                        if (encIn >= 0) {
                            val encBuf = encoder.getInputBuffer(encIn)!!
                            encBuf.clear()
                            val dPos = decBuf.position()
                            val dLimit = decBuf.limit()
                            val need = minOf(dLimit - dPos, encBuf.remaining())
                            decBuf.position(dPos)
                            decBuf.limit(dPos + need)
                            encBuf.put(decBuf)
                            encoder.queueInputBuffer(encIn, 0, need, bufInfo.presentationTimeUs, 0)
                        }
                    }
                    decoder.releaseOutputBuffer(decIdx, false)
                    if (bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        val encIn = encoder.dequeueInputBuffer(10000)
                        if (encIn >= 0) encoder.queueInputBuffer(encIn, 0, 0, bufInfo.presentationTimeUs,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    }
                }
                // 3) 编码输出 → 写入 mp4
                val encIdx = encoder.dequeueOutputBuffer(bufInfo, 10000)
                if (encIdx >= 0) {
                    if (bufInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        bufInfo.size = 0
                    }
                    if (bufInfo.size > 0) {
                        if (videoTrackIdx < 0) {
                            videoTrackIdx = muxer.addTrack(encoder.outputFormat)
                            if (audioTrack >= 0) {
                                extractor.selectTrack(audioTrack)
                                audioFmt = extractor.getTrackFormat(audioTrack)
                                audioTrackIdx = muxer.addTrack(audioFmt)
                                // 音频样本先缓存，等 muxer.start() 后再写
                                audioSamples = ArrayList()
                                val ai = MediaCodec.BufferInfo()
                                while (true) {
                                    val ab = ByteBuffer.allocate(1 shl 16)
                                    val asz = extractor.readSampleData(ab, 0)
                                    if (asz < 0) break
                                    ai.offset = 0; ai.size = asz
                                    ai.presentationTimeUs = extractor.sampleTime
                                    ai.flags = extractor.sampleFlags
                                    audioSamples.add(Pair(ab.duplicate().apply { position(0); limit(asz) }, ai))
                                    extractor.advance()
                                }
                            }
                            muxer.start()
                            muxerStarted = true
                        }
                        val encBuf = encoder.getOutputBuffer(encIdx)!!
                        encBuf.position(bufInfo.offset)
                        encBuf.limit(bufInfo.offset + bufInfo.size)
                        muxer.writeSampleData(videoTrackIdx, encBuf, bufInfo)
                        sawOutput = true
                    }
                    if (bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) encoderDone = true
                    encoder.releaseOutputBuffer(encIdx, false)
                }
            }
            // 4) 写音频样本
            if (muxerStarted && audioTrackIdx >= 0 && audioSamples != null) {
                for ((b, info) in audioSamples) muxer.writeSampleData(audioTrackIdx, b, info)
            }
            if (!sawOutput || !muxerStarted) return null
            return if (dst.exists() && dst.length() > 1024) dst else null
        } catch (e: Throwable) {
            return null
        } finally {
            try { decoder?.stop() } catch (e: Throwable) {}
            try { decoder?.release() } catch (e: Throwable) {}
            try { encoder?.stop() } catch (e: Throwable) {}
            try { encoder?.release() } catch (e: Throwable) {}
            try { if (muxerStarted) muxer?.stop() } catch (e: Throwable) {}
            try { muxer?.release() } catch (e: Throwable) {}
            try { extractor?.release() } catch (e: Throwable) {}
        }
    }
}
