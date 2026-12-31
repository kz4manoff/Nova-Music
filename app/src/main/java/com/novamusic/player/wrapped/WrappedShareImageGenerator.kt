package com.novamusic.player.wrapped

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Generates high-resolution 1080×1920 Instagram-Stories-grade NOVA WRAPPED posters.
 *
 * Privacy guarantee: NEVER renders email addresses, Firebase UIDs, or private account identifiers.
 * Branding guarantee: Pure obsidian + NOVA signature crimson visual identity.
 */
object WrappedShareImageGenerator {

    private const val WIDTH = 1080
    private const val HEIGHT = 1920
    private const val NOVA_RED = 0xFFFF1744.toInt()
    private const val NOVA_CRIMSON = 0xFFD50032.toInt()
    private const val NOVA_GLOW = 0xFFFF4D6D.toInt()
    private const val OBSIDIAN = 0xFF030305.toInt()

    suspend fun createShareUri(
        context: Context,
        stats: WrappedSummaryStats,
        cardType: WrappedShareCardType = WrappedShareCardType.SUMMARY
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val bitmap = renderPosterBitmap(context, stats, cardType)
            try {
                val wrappedDir = File(context.cacheDir, "wrapped").apply { mkdirs() }
                wrappedDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(3)?.forEach {
                    runCatching { it.delete() }
                }
                val file = File(
                    wrappedDir,
                    "nova_wrapped_${cardType.name.lowercase()}_${stats.periodRange.period.name.lowercase()}_${System.currentTimeMillis()}.png"
                )
                FileOutputStream(file).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }

    fun launchShareSheet(context: Context, imageUri: Uri, periodTitle: String) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, imageUri)
            putExtra(Intent.EXTRA_SUBJECT, "My NOVA WRAPPED — $periodTitle")
            putExtra(Intent.EXTRA_TEXT, "My $periodTitle soundtrack on NOVA MUSIC.")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share NOVA WRAPPED").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    suspend fun savePosterToPictures(
        context: Context,
        stats: WrappedSummaryStats,
        cardType: WrappedShareCardType = WrappedShareCardType.SUMMARY
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val bitmap = renderPosterBitmap(context, stats, cardType)
            try {
                val fileName = "NOVA_WRAPPED_${cardType.name}_${System.currentTimeMillis()}.png"
                val resolver = context.contentResolver
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/NOVA MUSIC")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("Unable to create MediaStore image entry")
                    try {
                        resolver.openOutputStream(uri)?.use { out ->
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                        } ?: throw IllegalStateException("Unable to open image output stream")
                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                        "Saved to Pictures/NOVA MUSIC"
                    } catch (t: Throwable) {
                        runCatching { resolver.delete(uri, null, null) }
                        throw t
                    }
                } else {
                    @Suppress("DEPRECATION")
                    val inserted = MediaStore.Images.Media.insertImage(
                        resolver,
                        bitmap,
                        fileName,
                        "NOVA MUSIC Wrapped Story"
                    ) ?: throw IllegalStateException("Unable to save image to Pictures")
                    if (inserted.isNotBlank()) "Saved to Pictures" else "Saved"
                }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }

    private fun renderPosterBitmap(
        context: Context,
        stats: WrappedSummaryStats,
        cardType: WrappedShareCardType
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // 1. Deep Obsidian + Atmospheric Crimson Wash
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(),
                intArrayOf(OBSIDIAN, 0xFF170309.toInt(), OBSIDIAN),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), bgPaint)
        drawRadialBloom(canvas, WIDTH * 0.18f, HEIGHT * 0.18f, 760f, withAlpha(NOVA_RED, 108))
        drawRadialBloom(canvas, WIDTH * 0.86f, HEIGHT * 0.72f, 680f, withAlpha(NOVA_CRIMSON, 78))

        // Subtle giant year watermark
        val yearLabel = extractYear(stats.periodRange)
        val watermarkPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x0CFFFFFF
            textSize = 360f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(yearLabel, WIDTH / 2f, HEIGHT * 0.56f, watermarkPaint)

        // 2. Editorial Header
        val brandPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = NOVA_GLOW
            textSize = 30f
            letterSpacing = 0.24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("NOVA MUSIC", 92f, 152f, brandPaint)

        val yearPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xB8FFFFFF.toInt()
            textSize = 28f
            letterSpacing = 0.18f
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("WRAPPED $yearLabel", WIDTH - 92f, 152f, yearPaint)

        val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x26FFFFFF
            strokeWidth = 2f
        }
        canvas.drawLine(92f, 186f, WIDTH - 92f, 186f, rulePaint)

        // 3. Card-specific Editorial Composition
        when (cardType) {
            WrappedShareCardType.SUMMARY -> drawSummaryBody(context, canvas, stats)
            WrappedShareCardType.TOP_ARTISTS -> drawTopArtistsBody(context, canvas, stats)
            WrappedShareCardType.TOP_TRACKS -> drawTopTracksBody(context, canvas, stats)
            WrappedShareCardType.PERSONALITY -> drawPersonalityBody(canvas, stats)
        }

        // 4. Clean Privacy-Safe Brand Footer (NO email, NO UID)
        canvas.drawLine(92f, 1770f, WIDTH - 92f, 1770f, rulePaint)
        val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x88FFFFFF.toInt()
            textSize = 24f
            letterSpacing = 0.18f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("NOVA WRAPPED  •  ${stats.periodRange.displayTitle.uppercase()}", WIDTH / 2f, 1824f, footerPaint)

        return bitmap
    }

    private fun drawSummaryBody(context: Context, canvas: Canvas, stats: WrappedSummaryStats) {
        val artUri = stats.primaryArtworkUri.takeIf { it.isNotBlank() }?.let(Uri::parse)
        val artBmp = artUri?.let { decodeSquareArtwork(context, it, 520) }

        val artSize = 420f
        val artRect = RectF(92f, 250f, 92f + artSize, 250f + artSize)
        if (artBmp != null) {
            drawRoundedBitmap(canvas, artBmp, artRect, 42f)
            if (!artBmp.isRecycled) artBmp.recycle()
        } else {
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(NOVA_RED, 64) }
            canvas.drawRoundRect(artRect, 42f, 42f, fill)
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = withAlpha(NOVA_GLOW, 160)
        }
        canvas.drawRoundRect(artRect, 42f, 42f, stroke)

        val eyebrowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = NOVA_GLOW
            textSize = 24f
            letterSpacing = 0.18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val heroMins = max(0L, stats.totalListeningMs / 60_000L)
        val bigNumPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = if (heroMins >= 10_000L) 132f else 156f
            letterSpacing = -0.04f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("TOTAL MINUTES", 92f, 780f, eyebrowPaint)
        canvas.drawText(String.format(Locale.US, "%,d", heroMins), 92f, 932f, bigNumPaint)

        val hrs = stats.totalListeningMs / 3_600_000.0
        val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFFFFFF.toInt()
            textSize = 36f
        }
        val hrsText = if (hrs >= 1.0) String.format(Locale.US, "%.1f hours of real playback", hrs) else "Just getting started"
        canvas.drawText(hrsText, 92f, 992f, subPaint)

        // Two-column editorial stats
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x22FFFFFF; strokeWidth = 2f }
        canvas.drawLine(92f, 1068f, WIDTH - 92f, 1068f, linePaint)

        val artistTitle = TextUtils.ellipsize(
            stats.topArtist?.name ?: "Your Library",
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 52f; typeface = Typeface.DEFAULT_BOLD },
            WIDTH - 184f,
            TextUtils.TruncateAt.END
        ).toString()
        val valuePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 52f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("TOP ARTIST", 92f, 1138f, eyebrowPaint)
        canvas.drawText(artistTitle, 92f, 1200f, valuePaint)

        val songTitle = TextUtils.ellipsize(
            stats.topSongs.firstOrNull()?.title ?: "${stats.uniqueTracks} unique tracks",
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 46f; typeface = Typeface.DEFAULT_BOLD },
            WIDTH - 184f,
            TextUtils.TruncateAt.END
        ).toString()
        canvas.drawText("TOP TRACK", 92f, 1296f, eyebrowPaint)
        canvas.drawText(songTitle, 92f, 1354f, TextPaint(valuePaint).apply { textSize = 46f })

        canvas.drawLine(92f, 1420f, WIDTH - 92f, 1420f, linePaint)

        drawFooterMetric(canvas, 92f, 1492f, "PLAYS", "${stats.totalPlays}")
        drawFooterMetric(canvas, 412f, 1492f, "TOP GENRE", stats.topGenres.firstOrNull()?.name ?: "Mixed")
        drawFooterMetric(canvas, 760f, 1492f, "STREAK", "${stats.longestStreakDays}d")

        stats.personality?.let { persona ->
            canvas.drawText("MUSIC PERSONALITY", 92f, 1648f, eyebrowPaint)
            canvas.drawText(persona.archetypeTitle, 92f, 1712f, TextPaint(valuePaint).apply { textSize = 50f })
        }
    }

    private fun drawTopArtistsBody(context: Context, canvas: Canvas, stats: WrappedSummaryStats) {
        val eyebrowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = NOVA_GLOW
            textSize = 26f
            letterSpacing = 0.2f
            typeface = Typeface.DEFAULT_BOLD
        }
        val headingPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 82f
            typeface = Typeface.DEFAULT_BOLD
        }
        canvas.drawText("YOUR LINEUP", 92f, 270f, eyebrowPaint)
        canvas.drawText("TOP ARTISTS", 92f, 360f, headingPaint)

        val artists = if (stats.topArtists.isNotEmpty()) stats.topArtists.take(5) else listOfNotNull(stats.topArtist)
        val maxMs = (artists.firstOrNull()?.totalListeningMs ?: 1L).coerceAtLeast(1L)

        var y = 480f
        artists.forEachIndexed { idx, artist ->
            val circleSize = if (idx == 0) 172f else 116f
            val artRect = RectF(92f, y, 92f + circleSize, y + circleSize)
            val bmp = artist.artworkUri.takeIf { it.isNotBlank() }?.let { decodeSquareArtwork(context, Uri.parse(it), 220) }
            if (bmp != null) {
                drawRoundedBitmap(canvas, bmp, artRect, circleSize / 2f)
                if (!bmp.isRecycled) bmp.recycle()
            } else {
                canvas.drawCircle(artRect.centerX(), artRect.centerY(), circleSize / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = withAlpha(NOVA_RED, if (idx == 0) 120 else 65)
                })
            }

            val textX = artRect.right + 34f
            val maxW = WIDTH - 92f - textX
            val rankPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (idx == 0) NOVA_GLOW else 0x80FFFFFF.toInt()
                textSize = 28f
                letterSpacing = 0.14f
                typeface = Typeface.DEFAULT_BOLD
            }
            val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = if (idx == 0) 56f else 42f
                typeface = Typeface.DEFAULT_BOLD
            }
            val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xB8FFFFFF.toInt()
                textSize = 26f
            }
            canvas.drawText("0${idx + 1}", textX, y + 36f, rankPaint)
            val clipped = TextUtils.ellipsize(artist.name, namePaint, maxW, TextUtils.TruncateAt.END).toString()
            canvas.drawText(clipped, textX, y + if (idx == 0) 98f else 82f, namePaint)
            canvas.drawText("${formatDuration(artist.totalListeningMs)} • ${artist.playCount} plays", textX, y + if (idx == 0) 138f else 116f, metaPaint)

            // Share bar
            val barTop = artRect.bottom + 20f
            val barW = WIDTH - 184f
            canvas.drawRoundRect(RectF(92f, barTop, 92f + barW, barTop + 8f), 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1FFFFFFF })
            val fillFrac = (artist.totalListeningMs.toFloat() / maxMs.toFloat()).coerceIn(0.12f, 1f)
            canvas.drawRoundRect(
                RectF(92f, barTop, 92f + barW * fillFrac, barTop + 8f),
                4f, 4f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (idx == 0) NOVA_RED else NOVA_GLOW }
            )

            y += if (idx == 0) 270f else 210f
        }
    }

    private fun drawTopTracksBody(context: Context, canvas: Canvas, stats: WrappedSummaryStats) {
        val eyebrowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = NOVA_GLOW
            textSize = 26f
            letterSpacing = 0.2f
            typeface = Typeface.DEFAULT_BOLD
        }
        val headingPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 82f
            typeface = Typeface.DEFAULT_BOLD
        }
        canvas.drawText("ON HEAVY ROTATION", 92f, 270f, eyebrowPaint)
        canvas.drawText("TOP TRACKS", 92f, 360f, headingPaint)

        var y = 470f
        stats.topSongs.take(5).forEachIndexed { idx, song ->
            val size = if (idx == 0) 178f else 122f
            val artRect = RectF(92f, y, 92f + size, y + size)
            val bmp = song.artworkUri.takeIf { it.isNotBlank() }?.let { decodeSquareArtwork(context, Uri.parse(it), 220) }
            if (bmp != null) {
                drawRoundedBitmap(canvas, bmp, artRect, 22f)
                if (!bmp.isRecycled) bmp.recycle()
            } else {
                canvas.drawRoundRect(artRect, 22f, 22f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = withAlpha(NOVA_RED, if (idx == 0) 120 else 65)
                })
            }

            val textX = artRect.right + 32f
            val maxW = WIDTH - 190f - textX
            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = if (idx == 0) 48f else 38f
                typeface = Typeface.DEFAULT_BOLD
            }
            val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xB8FFFFFF.toInt()
                textSize = 28f
            }
            val playPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = NOVA_GLOW
                textSize = 36f
                textAlign = Paint.Align.RIGHT
                typeface = Typeface.DEFAULT_BOLD
            }
            canvas.drawText(
                TextUtils.ellipsize(song.title, titlePaint, maxW, TextUtils.TruncateAt.END).toString(),
                textX, y + size * 0.44f, titlePaint
            )
            canvas.drawText(
                TextUtils.ellipsize(song.artist, artistPaint, maxW, TextUtils.TruncateAt.END).toString(),
                textX, y + size * 0.72f, artistPaint
            )
            canvas.drawText("${song.playCount}x", WIDTH - 92f, y + size * 0.56f, playPaint)

            y += if (idx == 0) 246f else 192f
        }
    }

    private fun drawPersonalityBody(canvas: Canvas, stats: WrappedSummaryStats) {
        val persona = stats.personality
        val cx = WIDTH / 2f
        val cy = 670f
        val r = 240f

        drawRadialBloom(canvas, cx, cy, 420f, withAlpha(NOVA_RED, 130))
        for (i in 0..4) {
            canvas.drawCircle(cx, cy, r * (0.35f + i * 0.2f), Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = if (i == 0) 8f else 4f
                color = withAlpha(if (i % 2 == 0) NOVA_RED else Color.WHITE, (210 - i * 36).coerceAtLeast(40))
            })
        }
        val starPath = Path().apply {
            for (i in 0..7) {
                val angle = i * PI / 4.0
                val rr = if (i % 2 == 0) 110f else 46f
                val px = cx + (cos(angle) * rr).toFloat()
                val py = cy + (sin(angle) * rr).toFloat()
                if (i == 0) moveTo(px, py) else lineTo(px, py)
            }
            close()
        }
        canvas.drawPath(starPath, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })

        val badgePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = NOVA_GLOW
            textSize = 28f
            letterSpacing = 0.28f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        canvas.drawText(persona?.badgeLabel ?: "SIGNATURE PULSE", cx, 1080f, badgePaint)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 84f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        canvas.drawText(persona?.archetypeTitle ?: "The Rhythm Purist", cx, 1184f, titlePaint)

        val descPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xD0FFFFFF.toInt()
            textSize = 36f
            textAlign = Paint.Align.CENTER
        }
        val descLines = wrapText(persona?.description.orEmpty(), descPaint, WIDTH - 200f)
        var dy = 1272f
        descLines.take(4).forEach { line ->
            canvas.drawText(line, cx, dy, descPaint)
            dy += 52f
        }

        var hy = 1520f
        val hlPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xB8FFFFFF.toInt()
            textSize = 30f
            textAlign = Paint.Align.CENTER
        }
        persona?.highlights?.take(3)?.forEach { h ->
            canvas.drawText(TextUtils.ellipsize(h, hlPaint, WIDTH - 180f, TextUtils.TruncateAt.END).toString(), cx, hy, hlPaint)
            hy += 50f
        }
    }

    private fun drawFooterMetric(canvas: Canvas, x: Float, y: Float, label: String, value: String) {
        val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x99FFFFFF.toInt()
            textSize = 22f
            letterSpacing = 0.14f
            typeface = Typeface.DEFAULT_BOLD
        }
        val valuePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 46f
            typeface = Typeface.DEFAULT_BOLD
        }
        canvas.drawText(value, x, y, valuePaint)
        canvas.drawText(label, x, y + 36f, labelPaint)
    }

    private fun drawRadialBloom(canvas: Canvas, cx: Float, cy: Float, radius: Float, centerColor: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(centerColor, 0x00000000),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, paint)
    }

    private fun decodeSquareArtwork(context: Context, uri: Uri, targetPx: Int): Bitmap? =
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val maxDim = max(bounds.outWidth, bounds.outHeight)
            var sample = 1
            if (maxDim > targetPx) {
                while ((maxDim / (sample * 2)) >= targetPx) sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull()

    private fun drawRoundedBitmap(canvas: Canvas, source: Bitmap, destRect: RectF, radius: Float) {
        val srcW = source.width.toFloat().coerceAtLeast(1f)
        val srcH = source.height.toFloat().coerceAtLeast(1f)
        val scale = max(destRect.width() / srcW, destRect.height() / srcH)
        val dx = destRect.left + (destRect.width() - srcW * scale) * 0.5f
        val dy = destRect.top + (destRect.height() - srcH * scale) * 0.5f
        val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        shader.setLocalMatrix(Matrix().apply { setScale(scale, scale); postTranslate(dx, dy) })
        canvas.drawRoundRect(destRect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader })
    }

    private fun wrapText(text: String, paint: TextPaint, maxWidth: Float): List<String> {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        val lines = mutableListOf<String>()
        var current = ""
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth) {
                current = candidate
            } else {
                if (current.isNotEmpty()) lines.add(current)
                current = word
            }
        }
        if (current.isNotEmpty()) lines.add(current)
        return lines
    }

    private fun extractYear(range: WrappedPeriodRange): String =
        Regex("(20\\d{2})").find(range.displayTitle)?.value
            ?: Regex("(20\\d{2})").find(range.subtitle)?.value
            ?: java.time.LocalDate.now().year.toString()

    private fun formatDuration(ms: Long): String {
        val mins = ms / 60_000L
        return if (mins >= 60L) {
            val h = mins / 60L
            val m = mins % 60L
            if (m > 0L) "${h}h ${m}m" else "${h}h"
        } else {
            "${max(1L, mins)}m"
        }
    }

    private fun withAlpha(argb: Int, alpha: Int): Int =
        (argb and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)
}
