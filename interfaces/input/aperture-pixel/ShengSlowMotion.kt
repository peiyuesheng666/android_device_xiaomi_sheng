// SPDX-License-Identifier: Apache-2.0
package org.lineageos.aperture

import android.media.MediaCodec
import android.media.MediaFormat
import androidx.camera.video.internal.muxer.MediaMuxerImpl
import androidx.camera.video.internal.muxer.Muxer
import androidx.camera.video.internal.muxer.MuxerFactory
import java.nio.ByteBuffer

/** Snapshot the recording mode once, before the first sample is written. */
internal class ShengMuxerFactory : MuxerFactory {
    @Volatile var slowMotion = false

    override fun create(outputFormat: Int): Muxer {
        val output = ShengVideoMuxer(MediaMuxerImpl())
        return if (slowMotion) SlowMotionMuxer(output) else output
    }
}

private class ShengVideoMuxer(private val output: Muxer) : Muxer by output {
    override fun addTrack(format: MediaFormat): Int {
        if (format.getString(MediaFormat.KEY_MIME) != MediaFormat.MIMETYPE_VIDEO_HEVC ||
            format.getInteger(MediaFormat.KEY_COLOR_TRANSFER, -1) != MediaFormat.COLOR_TRANSFER_HLG ||
            format.getInteger(MediaFormat.KEY_COLOR_STANDARD, -1) != MediaFormat.COLOR_STANDARD_BT2020 ||
            format.getInteger(MediaFormat.KEY_PROFILE, -1) != android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
        ) return output.addTrack(format)
        val csd = format.getByteBuffer("csd-0")?.duplicate() ?: return output.addTrack(format)
        val bytes = ByteArray(csd.remaining()).also { csd.get(it) }
        // QTI Main10 SPS, VUI colour_description_present_flag followed by 9/0/9.
        // Preserve both the range flag and the neighbouring syntax bits.
        fun u(i: Int) = bytes[i].toInt() and 255
        val sps = (0 until bytes.size - 6).firstOrNull { i ->
            u(i)==0 && u(i+1)==0 && u(i+2)==1 && u(i+3)==0x42 && u(i+4)==1 &&
                (u(i+6) and 31)==2
        } ?: return output.addTrack(format)
        val end = (sps+7 until bytes.size-2).firstOrNull { i ->
            u(i)==0 && u(i+1)==0 && u(i+2)==1
        } ?: bytes.size
        // VUI alignment varies with the coded dimensions. Match video_format=5,
        // either range, colour description present and BT.2020/unspecified/BT.2020.
        fun bit(pos: Int) = (u(pos / 8) ushr (7 - pos % 8)) and 1
        val offset = ((sps+7)*8..end*8-29).singleOrNull { start ->
            var value = 0
            for (n in 0 until 29) value = (value shl 1) or bit(start+n)
            (value and 0x1dffffff) == 0x15090009
        } ?: return output.addTrack(format)
        for (pos in intArrayOf(offset+16, offset+19)) {
            bytes[pos/8] = (u(pos/8) or (128 ushr (pos%8))).toByte() // 18 = HLG
        }
        return output.addTrack(MediaFormat(format).apply { setByteBuffer("csd-0", ByteBuffer.wrap(bytes)) })
    }
}

private class SlowMotionMuxer(private val output: Muxer) : Muxer by output {
    private var originUs: Long? = null
    private val sample = MediaCodec.BufferInfo()

    override fun addTrack(format: MediaFormat): Int {
        require(format.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true)
        return output.addTrack(MediaFormat(format).apply {
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
        })
    }

    override fun writeSampleData(trackIndex: Int, byteBuffer: ByteBuffer, bufferInfo: MediaCodec.BufferInfo) {
        val pts = bufferInfo.presentationTimeUs
        val start = originUs ?: pts.also { originUs = it }
        // Keep the recorder's own buffer and time base untouched for pause/resume.
        sample.set(bufferInfo.offset, bufferInfo.size, (pts - start) * 2L, bufferInfo.flags)
        output.writeSampleData(trackIndex, byteBuffer, sample)
    }
}
