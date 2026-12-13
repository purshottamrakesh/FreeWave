package com.freewave.app.playback.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.sin

/**
 * Loads embedded/remote track artwork via Media3's [DataSourceBitmapLoader] and synthesizes a
 * sleek dark-glass soundwave cover bitmap when artwork is unavailable so lock-screen and system
 * media cards never appear blank.
 */
@OptIn(UnstableApi::class)
class FreeWaveBitmapLoader(
    context: Context,
) : BitmapLoader {

    private val delegate = DataSourceBitmapLoader.Builder(context.applicationContext).build()
    private val renderExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    override fun supportsMimeType(mimeType: String): Boolean = delegate.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = delegate.decodeBitmap(data)

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = delegate.loadBitmap(uri)

    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap> {
        val artworkData = metadata.artworkData
        if (artworkData != null) {
            return wrapWithProceduralFallback(delegate.decodeBitmap(artworkData), metadata)
        }
        val artworkUri = metadata.artworkUri
        if (artworkUri != null) {
            return wrapWithProceduralFallback(delegate.loadBitmap(artworkUri), metadata)
        }
        return renderProceduralCoverAsync(metadata)
    }

    private fun wrapWithProceduralFallback(
        upstream: ListenableFuture<Bitmap>,
        metadata: MediaMetadata,
    ): ListenableFuture<Bitmap> {
        val result = SettableFuture.create<Bitmap>()
        upstream.addListener(
            {
                try {
                    result.set(upstream.get())
                } catch (_: Throwable) {
                    result.set(renderProceduralCover(metadata))
                }
            },
            renderExecutor,
        )
        return result
    }

    private fun renderProceduralCoverAsync(metadata: MediaMetadata): ListenableFuture<Bitmap> {
        val result = SettableFuture.create<Bitmap>()
        renderExecutor.execute {
            runCatching { renderProceduralCover(metadata) }
                .onSuccess { result.set(it) }
                .onFailure { result.setException(it) }
        }
        return result
    }

    private fun renderProceduralCover(metadata: MediaMetadata): Bitmap {
        val size = 384
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val seed = ((metadata.title?.toString().orEmpty()) + "|" + (metadata.artist?.toString().orEmpty())).hashCode()
        val accents = listOf(
            0xFF38BDF8.toInt() to 0xFF818CF8.toInt(),
            0xFF2DD4BF.toInt() to 0xFF38BDF8.toInt(),
            0xFFA78BFA.toInt() to 0xFFF472B6.toInt(),
            0xFF34D399.toInt() to 0xFF60A5FA.toInt(),
        )
        val (primaryAccent, secondaryAccent) = accents[abs(seed) % accents.size]

        // Deep obsidian backdrop
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                0f,
                size.toFloat(),
                size.toFloat(),
                0xFF060911.toInt(),
                0xFF0F172A.toInt(),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)

        // Glowing ambient orb
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                size * 0.5f,
                size * 0.48f,
                size * 0.45f,
                intArrayOf(
                    Color.argb(95, Color.red(primaryAccent), Color.green(primaryAccent), Color.blue(primaryAccent)),
                    Color.argb(38, Color.red(secondaryAccent), Color.green(secondaryAccent), Color.blue(secondaryAccent)),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(size * 0.5f, size * 0.48f, size * 0.45f, glowPaint)

        // Subtle glass ring
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = Color.argb(72, Color.red(primaryAccent), Color.green(primaryAccent), Color.blue(primaryAccent))
        }
        canvas.drawCircle(size * 0.5f, size * 0.5f, size * 0.34f, ringPaint)

        // Stylized symmetrical waveform bars inspired by Dynamic Island audio meters
        val barCount = 13
        val barWidth = 12f
        val spacing = 10f
        val totalWidth = barCount * barWidth + (barCount - 1) * spacing
        val startX = (size - totalWidth) / 2f
        val centerY = size * 0.5f

        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                startX,
                0f,
                startX + totalWidth,
                0f,
                primaryAccent,
                secondaryAccent,
                Shader.TileMode.CLAMP,
            )
        }

        for (i in 0 until barCount) {
            val distFromCenter = abs(i - (barCount - 1) / 2f) / ((barCount - 1) / 2f)
            val wave = 0.45f + 0.55f * abs(sin((seed + i * 1.13f).toDouble())).toFloat()
            val height = (size * 0.38f) * (1f - 0.52f * distFromCenter) * wave
            val left = startX + i * (barWidth + spacing)
            val rect = RectF(left, centerY - height / 2f, left + barWidth, centerY + height / 2f)
            canvas.drawRoundRect(rect, barWidth / 2f, barWidth / 2f, barPaint)
        }

        return bitmap
    }
}
