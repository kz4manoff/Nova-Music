package com.novamusic.player.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Immutable
data class ArtworkPalette(
    val primary: Color,
    val secondary: Color,
    val glow: Color,
    val deepTint: Color,
    val brandAccent: Color = NovaRedPrimary
)

val LocalArtworkPalette = staticCompositionLocalOf {
    ArtworkPalette(
        primary = NovaRedPrimary,
        secondary = NovaRedSecondary,
        glow = NovaRedGlow,
        deepTint = NovaCrimsonTint,
        brandAccent = NovaRedPrimary
    )
}

/**
 * Pure JVM-testable HSV color extraction engine supporting the full visible spectrum
 * (red, orange, yellow, green, teal, blue, purple, magenta, and neutral fallback).
 */
object ArtworkColorExtractor {
    private val cache = LruCache<String, ArtworkPalette>(64)
    private const val HUE_BUCKET_COUNT = 24 // 15° per bucket across 360°

    suspend fun extract(
        context: Context,
        artworkUri: Uri?,
        fallbackAccent: Color
    ): ArtworkPalette {
        if (artworkUri == null) {
            return defaultPalette(fallbackAccent)
        }
        val cacheKey = "${artworkUri}_${fallbackAccent.toArgb()}"
        cache.get(cacheKey)?.let { return it }

        val extracted = withContext(Dispatchers.IO) {
            val bitmap = decodeSampledBitmap(context, artworkUri)
            if (bitmap == null) {
                defaultPalette(fallbackAccent)
            } else {
                try {
                    analyzeBitmap(bitmap, fallbackAccent)
                } finally {
                    if (!bitmap.isRecycled) {
                        bitmap.recycle()
                    }
                }
            }
        }
        cache.put(cacheKey, extracted)
        return extracted
    }

    fun defaultPalette(fallbackAccent: Color): ArtworkPalette {
        return ArtworkPalette(
            primary = fallbackAccent,
            secondary = lerp(fallbackAccent, Color(0xFF14161D), 0.48f),
            glow = lerp(fallbackAccent, Color.White, 0.22f),
            deepTint = lerp(Color(0xFF06070B), fallbackAccent, 0.16f),
            brandAccent = NovaRedPrimary
        )
    }

    private fun decodeSampledBitmap(context: Context, uri: Uri): Bitmap? {
        return runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val maxDim = max(boundsOpts.outWidth, boundsOpts.outHeight)
            val sampleSize = if (maxDim > 64) {
                Integer.highestOneBit((maxDim / 48).coerceAtLeast(1)).coerceAtLeast(1)
            } else {
                1
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        }.getOrNull()
    }

    private fun analyzeBitmap(bitmap: Bitmap, fallbackAccent: Color): ArtworkPalette {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return defaultPalette(fallbackAccent)

        val stepX = max(1, width / 18)
        val stepY = max(1, height / 18)
        val rgbSamples = ArrayList<Int>(400)

        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                val pixel = bitmap.getPixel(x, y)
                if (android.graphics.Color.alpha(pixel) >= 160) {
                    rgbSamples.add(pixel)
                }
                x += stepX
            }
            y += stepY
        }

        return analyzeRgbSamples(rgbSamples, fallbackAccent)
    }

    /**
     * Pure Kotlin ARGB pixel analyzer — extracts the dominant and secondary chromatic hues
     * from album artwork without clamping hues to red/crimson. Works identically in JVM unit tests.
     */
    fun analyzeRgbSamples(argbPixels: List<Int>, fallbackAccent: Color): ArtworkPalette {
        if (argbPixels.isEmpty()) return defaultPalette(fallbackAccent)

        val bucketWeights = DoubleArray(HUE_BUCKET_COUNT)
        val bucketSatSum = DoubleArray(HUE_BUCKET_COUNT)
        val bucketValSum = DoubleArray(HUE_BUCKET_COUNT)
        val bucketHueCos = DoubleArray(HUE_BUCKET_COUNT)
        val bucketHueSin = DoubleArray(HUE_BUCKET_COUNT)

        var totalR = 0.0
        var totalG = 0.0
        var totalB = 0.0
        var chromaticWeight = 0.0

        val hsv = FloatArray(3)
        for (pixel in argbPixels) {
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            totalR += r
            totalG += g
            totalB += b

            rgbToHsvPure(r, g, b, hsv)
            val hue = hsv[0]
            val sat = hsv[1]
            val value = hsv[2]

            // Down-weight near-black shadows, pure white highlights, and desaturated grays
            if (value < 0.08f || (sat < 0.14f)) continue

            val bucket = ((hue / (360f / HUE_BUCKET_COUNT)).toInt()).coerceIn(0, HUE_BUCKET_COUNT - 1)
            val weight = (sat.toDouble() * sat.toDouble()) * (0.35 + value.toDouble() * 0.65)
            val rad = Math.toRadians(hue.toDouble())

            bucketWeights[bucket] += weight
            bucketSatSum[bucket] += sat * weight
            bucketValSum[bucket] += value * weight
            bucketHueCos[bucket] += kotlin.math.cos(rad) * weight
            bucketHueSin[bucket] += kotlin.math.sin(rad) * weight
            chromaticWeight += weight
        }

        // Monochrome/neutral artwork fallback: derive tinted charcoal from average luminance
        if (chromaticWeight < 0.5) {
            val avgR = (totalR / argbPixels.size / 255.0).toFloat().coerceIn(0.18f, 0.72f)
            val avgG = (totalG / argbPixels.size / 255.0).toFloat().coerceIn(0.18f, 0.72f)
            val avgB = (totalB / argbPixels.size / 255.0).toFloat().coerceIn(0.18f, 0.72f)
            val neutral = Color(avgR, avgG, avgB)
            return ArtworkPalette(
                primary = lerp(neutral, fallbackAccent, 0.18f),
                secondary = lerp(Color(0xFF151820), neutral, 0.45f),
                glow = lerp(neutral, Color.White, 0.25f),
                deepTint = Color(0xFF0A0B0F),
                brandAccent = NovaRedPrimary
            )
        }

        // Find dominant bucket
        var domBucket = 0
        for (i in 1 until HUE_BUCKET_COUNT) {
            if (bucketWeights[i] > bucketWeights[domBucket]) {
                domBucket = i
            }
        }

        // Find secondary bucket with meaningful hue separation (>= 30°)
        var secBucket = -1
        var secScore = 0.0
        for (i in 0 until HUE_BUCKET_COUNT) {
            val distance = min(abs(i - domBucket), HUE_BUCKET_COUNT - abs(i - domBucket))
            if (distance >= 2 && bucketWeights[i] > secScore) {
                secScore = bucketWeights[i]
                secBucket = i
            }
        }

        val domHue = bucketMeanHue(bucketHueCos[domBucket], bucketHueSin[domBucket])
        val domSat = (bucketSatSum[domBucket] / bucketWeights[domBucket]).toFloat().coerceIn(0.38f, 0.88f)
        val domVal = (bucketValSum[domBucket] / bucketWeights[domBucket]).toFloat().coerceIn(0.55f, 0.94f)

        val primaryColor = hsvToColorPure(domHue, domSat, domVal)

        val secondaryColor = if (secBucket >= 0 && secScore > bucketWeights[domBucket] * 0.12) {
            val secHue = bucketMeanHue(bucketHueCos[secBucket], bucketHueSin[secBucket])
            val secSat = (bucketSatSum[secBucket] / bucketWeights[secBucket]).toFloat().coerceIn(0.32f, 0.80f)
            val secVal = (bucketValSum[secBucket] / bucketWeights[secBucket]).toFloat().coerceIn(0.35f, 0.72f)
            hsvToColorPure(secHue, secSat, secVal)
        } else {
            // Analogous shifted hue for rich depth when artwork is single-hue
            hsvToColorPure((domHue + 28f) % 360f, (domSat * 0.86f).coerceIn(0.28f, 0.78f), (domVal * 0.66f).coerceIn(0.30f, 0.68f))
        }

        val glowColor = hsvToColorPure(domHue, (domSat * 0.82f).coerceIn(0.35f, 0.82f), max(domVal, 0.84f).coerceAtMost(0.98f))
        val deepTintColor = hsvToColorPure(domHue, (domSat * 0.65f).coerceIn(0.24f, 0.62f), 0.11f)

        return ArtworkPalette(
            primary = primaryColor,
            secondary = secondaryColor,
            glow = glowColor,
            deepTint = deepTintColor,
            brandAccent = NovaRedPrimary
        )
    }

    private fun bucketMeanHue(cosSum: Double, sinSum: Double): Float {
        var deg = Math.toDegrees(kotlin.math.atan2(sinSum, cosSum)).toFloat()
        if (deg < 0f) deg += 360f
        return deg
    }

    internal fun rgbToHsvPure(r: Int, g: Int, b: Int, out: FloatArray) {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val maxC = max(rf, max(gf, bf))
        val minC = min(rf, min(gf, bf))
        val delta = maxC - minC

        val h = when {
            delta == 0f -> 0f
            maxC == rf -> 60f * (((gf - bf) / delta) % 6f)
            maxC == gf -> 60f * (((bf - rf) / delta) + 2f)
            else -> 60f * (((rf - gf) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val s = if (maxC == 0f) 0f else delta / maxC
        out[0] = h
        out[1] = s
        out[2] = maxC
    }

    internal fun hsvToColorPure(h: Float, s: Float, v: Float): Color {
        val hh = ((h % 360f) + 360f) % 360f
        val c = v * s
        val x = c * (1f - abs((hh / 60f) % 2f - 1f))
        val m = v - c
        val (r1, g1, b1) = when {
            hh < 60f -> Triple(c, x, 0f)
            hh < 120f -> Triple(x, c, 0f)
            hh < 180f -> Triple(0f, c, x)
            hh < 240f -> Triple(0f, x, c)
            hh < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Color(
            red = (r1 + m).coerceIn(0f, 1f),
            green = (g1 + m).coerceIn(0f, 1f),
            blue = (b1 + m).coerceIn(0f, 1f),
            alpha = 1f
        )
    }
}

@Composable
fun rememberArtworkPalette(
    artworkUri: Uri?,
    fallbackAccent: Color
): ArtworkPalette {
    val context = LocalContext.current
    var targetPalette by remember(fallbackAccent) {
        mutableStateOf(ArtworkColorExtractor.defaultPalette(fallbackAccent))
    }

    LaunchedEffect(artworkUri, fallbackAccent) {
        targetPalette = ArtworkColorExtractor.extract(context, artworkUri, fallbackAccent)
    }

    val animSpec = tween<Color>(durationMillis = 780, easing = FastOutSlowInEasing)
    val animatedPrimary by animateColorAsState(targetPalette.primary, animSpec, label = "art_primary")
    val animatedSecondary by animateColorAsState(targetPalette.secondary, animSpec, label = "art_secondary")
    val animatedGlow by animateColorAsState(targetPalette.glow, animSpec, label = "art_glow")
    val animatedDeep by animateColorAsState(targetPalette.deepTint, animSpec, label = "art_deep")

    return ArtworkPalette(
        primary = animatedPrimary,
        secondary = animatedSecondary,
        glow = animatedGlow,
        deepTint = animatedDeep,
        brandAccent = NovaRedPrimary
    )
}
