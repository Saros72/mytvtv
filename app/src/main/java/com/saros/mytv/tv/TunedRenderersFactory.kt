package com.saros.mytv.tv

import android.content.Context
import android.os.Handler
import androidx.media3.common.Format
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * Výchozí přehrávání, jen s vlastním rozhodnutím, kdy obraz potřebuje nový dekodér, s měřením obrazu
 * a s hlasitostí pro sloupce u rádia.
 */
class TunedRenderersFactory(
    context: Context,
    private val levels: AudioLevels,
    private val meter: VideoMeter
) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink? =
        super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)?.let { LevelsAudioSink(it, levels) }

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>
    ) {
        out.add(TunedVideoRenderer(
            MediaCodecVideoRenderer.Builder(context)
                .setCodecAdapterFactory(getCodecAdapterFactory())
                .setMediaCodecSelector(mediaCodecSelector)
                .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                .setEnableDecoderFallback(enableDecoderFallback)
                .setEventHandler(eventHandler)
                .setEventListener(eventListener)
                .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY),
            meter
        ))
    }
}

/**
 * Mezi kanály se stejným kodekem nechává přehrávač stejný dekodér. Když se liší parametry obrazu, některé TV pak
 * kostičkují (H.265 na MediaTeku) nebo se zasekávají (H.264 na Amlogicu), proto takový kanál dostane nový.
 * Změna kvality uvnitř kanálu ho nepotřebuje.
 */
private class TunedVideoRenderer(builder: Builder, private val meter: VideoMeter) : MediaCodecVideoRenderer(builder) {
    private var newChannel = false

    override fun onEnabled(joining: Boolean, mayRenderStartOfStream: Boolean) {
        super.onEnabled(joining, mayRenderStartOfStream)
        newChannel = true
        meter.reset()
    }

    override fun onQueueInputBuffer(buffer: DecoderInputBuffer) {
        super.onQueueInputBuffer(buffer)
        meter.add(buffer.timeUs, buffer.data?.limit() ?: 0)
    }

    override fun onInputFormatChanged(formatHolder: FormatHolder): DecoderReuseEvaluation? {
        val result = super.onInputFormatChanged(formatHolder)
        newChannel = false
        return result
    }

    override fun canReuseCodec(codecInfo: MediaCodecInfo, oldFormat: Format, newFormat: Format): DecoderReuseEvaluation {
        val result = super.canReuseCodec(codecInfo, oldFormat, newFormat)
        val same = oldFormat.initializationDataEquals(newFormat)
        val fresh = newChannel && !same && result.result != DecoderReuseEvaluation.REUSE_RESULT_NO
        if (!fresh) return result
        return DecoderReuseEvaluation(codecInfo.name, oldFormat, newFormat,
            DecoderReuseEvaluation.REUSE_RESULT_NO, DecoderReuseEvaluation.DISCARD_REASON_APP_OVERRIDE)
    }
}
