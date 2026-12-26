package com.saros.mytv.tv

import android.content.Context
import android.view.Surface
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.video.PlaceholderSurface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val HOLD_MS = 1_500L      // nejdéle, jak starý dekodér čeká na nový obraz
private const val NEW_FRAMES = 3        // po kolika snímcích nového kanálu se starý dekodér uvolní

/**
 * Přepnutí mezi H.264 a H.265 bez černé obrazovky. Přehrávač při něm vymění dekodér a box s uvolněním
 * starého smaže i jeho poslední obraz. Starý dekodér se proto jen odpojí od obrazovky a uvolní se,
 * až když kreslí nový.
 */
class SmoothRenderersFactory(private val context: Context) : DefaultRenderersFactory(context) {
    override fun getCodecAdapterFactory(): MediaCodecAdapter.Factory =
        SmoothCodecs(context, super.getCodecAdapterFactory())
}

private class SmoothCodecs(context: Context, private val default: MediaCodecAdapter.Factory) : MediaCodecAdapter.Factory {

    private val aside by lazy { PlaceholderSurface.newInstance(context, false) }
    private var held: Held? = null

    override fun createAdapter(configuration: MediaCodecAdapter.Configuration): MediaCodecAdapter {
        val surface = configuration.surface ?: return default.createAdapter(configuration)      // zvuk
        val codec = try {
            default.createAdapter(configuration)
        } catch (e: Exception) {
            // box neutáhne dva dekodéry najednou: uvolnit starý a zkusit to znovu
            if (held == null) throw e
            dropHeld()
            default.createAdapter(configuration)
        }
        return VideoCodec(codec, surface)
    }

    private fun dropHeld() {
        held?.run { done.countDown(); worker.join() }
        held = null
    }

    /** Odložený dekodér, uvolní se po [done] nebo po [HOLD_MS]. */
    private class Held(codec: MediaCodecAdapter) {
        val done = CountDownLatch(1)
        val worker = thread(name = "old-codec") {
            done.await(HOLD_MS, TimeUnit.MILLISECONDS)
            try { codec.release() } catch (e: RuntimeException) { }
        }
    }

    private inner class VideoCodec(private val codec: MediaCodecAdapter, private var surface: Surface) :
        MediaCodecAdapter by codec {

        private var frames = 0

        // výchozí metody z Javy Kotlin sám nepředává
        override fun registerOnBufferAvailableListener(listener: MediaCodecAdapter.OnBufferAvailableListener) =
            codec.registerOnBufferAvailableListener(listener)

        override fun setOutputSurface(surface: Surface) {
            codec.setOutputSurface(surface)
            this.surface = surface
        }

        override fun releaseOutputBuffer(index: Int, renderTimeStampNs: Long) {
            codec.releaseOutputBuffer(index, renderTimeStampNs)
            if (++frames == NEW_FRAMES) held?.done?.countDown()
        }

        override fun release() {
            // bez vlastního obrazu na obrazovce není co držet
            if (frames == 0 || surface is PlaceholderSurface || !surface.isValid) {
                codec.release()
                return
            }
            dropHeld()
            try {
                codec.setOutputSurface(aside)
            } catch (e: RuntimeException) {
                codec.release()
                return
            }
            held = Held(codec)
        }
    }
}
