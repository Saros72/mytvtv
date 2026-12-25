package com.saros.mytv.tv

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory

/** Převzato z myTV: HLS s tolerantním čtením TS, ostatní přes výchozí továrnu. */
@UnstableApi
class TunedMediaSourceFactory(context: Context) : MediaSource.Factory {

    private val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
    private val data = DefaultDataSource.Factory(context, http)
    private val default = DefaultMediaSourceFactory(data)
    private val hls = HlsMediaSource.Factory(data)
        .setExtractorFactory(
            DefaultHlsExtractorFactory(
                DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS or
                    DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES,
                false
            )
        )

    /** Hlavičky z playlistu pro právě spouštěný kanál. */
    fun setHeaders(headers: Map<String, String>) { http.setDefaultRequestProperties(headers) }

    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory {
        default.setDrmSessionManagerProvider(provider)
        hls.setDrmSessionManagerProvider(provider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory {
        default.setLoadErrorHandlingPolicy(policy)
        hls.setLoadErrorHandlingPolicy(policy)
        return this
    }

    override fun getSupportedTypes(): IntArray = default.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource =
        if (mediaItem.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8)
            hls.createMediaSource(mediaItem)
        else default.createMediaSource(mediaItem)
}
