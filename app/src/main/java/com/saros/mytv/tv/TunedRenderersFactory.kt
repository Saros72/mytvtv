package com.saros.mytv.tv

import android.content.Context
import android.os.Handler
import android.util.Log
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/** Výchozí přehrávání, jen s vlastním rozhodnutím, kdy obraz potřebuje nový dekodér. */
class TunedRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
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
                .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY)
        ))
    }
}

/**
 * Při přepnutí mezi dvěma H.265 kanály nechává přehrávač stejný dekodér. Když se liší parametry obrazu,
 * některé TV pak kostičkují, proto takový kanál dostane nový. Změna kvality uvnitř kanálu ho nepotřebuje.
 */
private class TunedVideoRenderer(builder: Builder) : MediaCodecVideoRenderer(builder) {
    private var newChannel = false

    override fun onEnabled(joining: Boolean, mayRenderStartOfStream: Boolean) {
        super.onEnabled(joining, mayRenderStartOfStream)
        newChannel = true
    }

    // dočasně, čte se přes adb logcat -s myTV
    override fun onPositionReset(positionUs: Long, joining: Boolean) {
        Log.i("myTV", "obraz: vyprázdnění dekodéru")
        super.onPositionReset(positionUs, joining)
    }

    override fun onStarted() {
        Log.i("myTV", "obraz: běží")
        super.onStarted()
    }

    override fun onStopped() {
        Log.i("myTV", "obraz: stojí")
        super.onStopped()
    }

    override fun onInputFormatChanged(formatHolder: FormatHolder): DecoderReuseEvaluation? {
        val result = super.onInputFormatChanged(formatHolder)
        newChannel = false
        return result
    }

    override fun canReuseCodec(codecInfo: MediaCodecInfo, oldFormat: Format, newFormat: Format): DecoderReuseEvaluation {
        val result = super.canReuseCodec(codecInfo, oldFormat, newFormat)
        val same = oldFormat.initializationDataEquals(newFormat)
        val fresh = newChannel && !same && newFormat.sampleMimeType == MimeTypes.VIDEO_H265 &&
            result.result != DecoderReuseEvaluation.REUSE_RESULT_NO
        // dočasně, čte se přes adb logcat -s myTV
        Log.i("myTV", "${describe(oldFormat)} -> ${describe(newFormat)}: kanál $newChannel, stejné parametry $same, " +
            if (fresh || result.result == DecoderReuseEvaluation.REUSE_RESULT_NO) "nový dekodér" else "stejný dekodér")
        if (!fresh) return result
        return DecoderReuseEvaluation(codecInfo.name, oldFormat, newFormat,
            DecoderReuseEvaluation.REUSE_RESULT_NO, DecoderReuseEvaluation.DISCARD_REASON_APP_OVERRIDE)
    }

    private fun describe(f: Format) = "${f.sampleMimeType} ${f.codecs} ${f.width}x${f.height} ${f.frameRate} fps ${f.colorInfo}"
}
