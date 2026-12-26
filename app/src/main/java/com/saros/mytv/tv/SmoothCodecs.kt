package com.saros.mytv.tv

import android.content.Context
import android.util.Log
import android.view.Surface
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.video.PlaceholderSurface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val HOLD_MS = 1_500L      // nejdéle, jak starý dekodér čeká na první nový snímek
private const val SHOWN_MS = 600L       // než se odeslaný snímek opravdu objeví na obrazovce

// dočasně: průběh výměny dekodéru, čte se přes adb logcat -s myTV
private fun log(text: String) { Log.i("myTV", text) }

/**
 * Přepnutí mezi H.264 a H.265 bez černé obrazovky. Přehrávač při něm vymění dekodér a box s uvolněním
 * starého smaže i jeho poslední obraz. Starý dekodér se proto jen odpojí od obrazovky a uvolní se,
 * až když je na obrazovce nový.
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
            log("dva dekodéry najednou nejdou: $e / ${e.cause}")
            if (held == null) throw e
            dropHeld()
            default.createAdapter(configuration)
        }
        val name = configuration.codecInfo.name
        log("$name: spuštěn, starý ${if (held?.worker?.isAlive == true) "drží" else "není"}")
        return VideoCodec(codec, name, surface)
    }

    private fun dropHeld() {
        held?.run { drawn.countDown(); now.countDown(); worker.join() }
        held = null
    }

    /** Odložený dekodér. Uvolní se chvíli po prvním novém snímku ([drawn]) nebo hned, když je potřeba místo ([now]). */
    private class Held(codec: MediaCodecAdapter, name: String) {
        val drawn = CountDownLatch(1)
        val now = CountDownLatch(1)
        val worker = thread(name = "old-codec") {
            val shown = drawn.await(HOLD_MS, TimeUnit.MILLISECONDS)
            if (shown) now.await(SHOWN_MS, TimeUnit.MILLISECONDS)
            try { codec.release() } catch (e: RuntimeException) { }
            log("$name: uvolněn, ${if (shown) "nový už kreslí" else "vypršel čas"}")
        }
    }

    private inner class VideoCodec(
        private val codec: MediaCodecAdapter,
        private val name: String,
        private var surface: Surface
    ) : MediaCodecAdapter by codec {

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
            if (++frames == 1) {
                log("$name: první snímek")
                held?.drawn?.countDown()
            }
        }

        override fun release() {
            // bez vlastního obrazu na obrazovce není co držet
            if (frames == 0 || surface is PlaceholderSurface || !surface.isValid) {
                log("$name: uvolněn hned, snímků $frames, obrazovka ${surface.isValid}")
                codec.release()
                return
            }
            dropHeld()
            try {
                codec.setOutputSurface(aside)
            } catch (e: RuntimeException) {
                log("$name: nejde odpojit: $e")
                codec.release()
                return
            }
            held = Held(codec, name)
            log("$name: odpojen")
        }
    }
}
