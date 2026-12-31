package com.novamusic.player.ui.wrapped

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.novamusic.player.wrapped.WrappedPeriodRange
import java.util.Locale
import kotlin.math.max

/**
 * Exclusive visual identity tokens for the redesigned NOVA WRAPPED story experience.
 * Deep obsidian blacks paired with NOVA signature crimson and chapter-specific atmospheric washes.
 */
object NovaWrappedPalette {
    val Obsidian = Color(0xFF030305)
    val DeepVoid = Color(0xFF08080D)
    val CharcoalGlass = Color(0xFF121219)
    val NovaRed = Color(0xFFFF1744)
    val NovaCrimson = Color(0xFFD50032)
    val NovaRedGlow = Color(0xFFFF4D6D)
    val NovaEmber = Color(0xFFFF6B4A)
    val NovaRose = Color(0xFFFF2E63)
    val NovaBurgundy = Color(0xFF5C061B)
    val InkPrimary = Color(0xFFFFFFFF)
    val InkSecondary = Color(0xB8FFFFFF)
    val InkMuted = Color(0x70FFFFFF)
    val Hairline = Color(0x1EFFFFFF)
}

@Immutable
data class ChapterAtmosphere(
    val primaryGlow: Color,
    val secondaryGlow: Color,
    val deepTint: Color,
    val accent: Color = NovaWrappedPalette.NovaRed
)

enum class PersonalityMotif {
    CRESCENT_WAVES,
    DAWN_HORIZON,
    DEVOTION_RINGS,
    SONAR_DEPTH,
    INFINITE_LOOP,
    STAR_COMPASS,
    PULSE_WAVE,
    QUIET_HALO
}

@Immutable
data class PersonalityVisualIdentity(
    val primary: Color,
    val secondary: Color,
    val deepBg: Color,
    val motif: PersonalityMotif,
    val shortCode: String
)

object WrappedVisualResolver {

    fun atmosphereForChapter(chapterIndex: Int, personalityTitle: String? = null): ChapterAtmosphere =
        when (chapterIndex) {
            0 -> ChapterAtmosphere(
                primaryGlow = Color(0xFFFF1744),
                secondaryGlow = Color(0xFF7A0724),
                deepTint = Color(0xFF180308),
                accent = NovaWrappedPalette.NovaRed
            )
            1 -> ChapterAtmosphere(
                primaryGlow = Color(0xFFFF2E55),
                secondaryGlow = Color(0xFFB3002B),
                deepTint = Color(0xFF150408),
                accent = NovaWrappedPalette.NovaRedGlow
            )
            2 -> ChapterAtmosphere(
                primaryGlow = Color(0xFFFF1744),
                secondaryGlow = Color(0xFFFF6B4A),
                deepTint = Color(0xFF140507),
                accent = NovaWrappedPalette.NovaRed
            )
            3 -> ChapterAtmosphere(
                primaryGlow = Color(0xFFE50938),
                secondaryGlow = Color(0xFF4A0D25),
                deepTint = Color(0xFF120409),
                accent = NovaWrappedPalette.NovaRedGlow
            )
            4 -> {
                val id = personalityIdentity(personalityTitle)
                ChapterAtmosphere(
                    primaryGlow = id.primary,
                    secondaryGlow = id.secondary,
                    deepTint = id.deepBg,
                    accent = id.primary
                )
            }
            5 -> ChapterAtmosphere(
                primaryGlow = Color(0xFFFF1F5A),
                secondaryGlow = Color(0xFF6B1D3B),
                deepTint = Color(0xFF11040B),
                accent = NovaWrappedPalette.NovaRose
            )
            6 -> ChapterAtmosphere(
                primaryGlow = Color(0xFFD50032),
                secondaryGlow = Color(0xFFFF5252),
                deepTint = Color(0xFF0E0407),
                accent = NovaWrappedPalette.NovaRed
            )
            else -> ChapterAtmosphere(
                primaryGlow = Color(0xFFFF1744),
                secondaryGlow = Color(0xFF8A0A26),
                deepTint = Color(0xFF140308),
                accent = NovaWrappedPalette.NovaRed
            )
        }

    fun personalityIdentity(title: String?): PersonalityVisualIdentity =
        when (title?.trim()) {
            "The Night Owl" -> PersonalityVisualIdentity(
                primary = Color(0xFFFF1744),
                secondary = Color(0xFF3F1D6B),
                deepBg = Color(0xFF0A0314),
                motif = PersonalityMotif.CRESCENT_WAVES,
                shortCode = "NOCTURNE"
            )
            "The Dawn Chaser" -> PersonalityVisualIdentity(
                primary = Color(0xFFFF5E45),
                secondary = Color(0xFFFF1744),
                deepBg = Color(0xFF1B0705),
                motif = PersonalityMotif.DAWN_HORIZON,
                shortCode = "SOLSTICE"
            )
            "The Devotee" -> PersonalityVisualIdentity(
                primary = Color(0xFFFF1744),
                secondary = Color(0xFFFF4081),
                deepBg = Color(0xFF18030A),
                motif = PersonalityMotif.DEVOTION_RINGS,
                shortCode = "DEVOTION"
            )
            "The Deep Diver" -> PersonalityVisualIdentity(
                primary = Color(0xFFFF2E63),
                secondary = Color(0xFF1E3A5F),
                deepBg = Color(0xFF040914),
                motif = PersonalityMotif.SONAR_DEPTH,
                shortCode = "SUBMERGED"
            )
            "The Replay Architect" -> PersonalityVisualIdentity(
                primary = Color(0xFFFF1744),
                secondary = Color(0xFFB71C1C),
                deepBg = Color(0xFF160404),
                motif = PersonalityMotif.INFINITE_LOOP,
                shortCode = "ON REPEAT"
            )
            "The Sonic Explorer" -> PersonalityVisualIdentity(
                primary = Color(0xFFFF3366),
                secondary = Color(0xFF880E4F),
                deepBg = Color(0xFF12030D),
                motif = PersonalityMotif.STAR_COMPASS,
                shortCode = "ODYSSEY"
            )
            "The Rhythm Purist" -> PersonalityVisualIdentity(
                primary = Color(0xFFFF1744),
                secondary = Color(0xFF7F0000),
                deepBg = Color(0xFF130306),
                motif = PersonalityMotif.PULSE_WAVE,
                shortCode = "PULSE"
            )
            else -> PersonalityVisualIdentity(
                primary = Color(0xFFFF1744),
                secondary = Color(0xFF5C061B),
                deepBg = Color(0xFF0F0407),
                motif = PersonalityMotif.QUIET_HALO,
                shortCode = "ORIGIN"
            )
        }
}

object WrappedFormatter {
    fun extractYear(range: WrappedPeriodRange): String {
        val match = Regex("(20\\d{2})").find(range.displayTitle)
            ?: Regex("(20\\d{2})").find(range.subtitle)
        return match?.value ?: java.time.LocalDate.now().year.toString()
    }

    fun formatComma(value: Long): String = String.format(Locale.US, "%,d", max(0L, value))

    fun formatComma(value: Int): String = String.format(Locale.US, "%,d", max(0, value))

    fun formatEquivalentHours(totalMs: Long): String {
        val hours = totalMs.coerceAtLeast(0L) / 3_600_000.0
        return when {
            hours >= 100.0 -> String.format(Locale.US, "%,.0f hrs", hours)
            hours >= 1.0 -> String.format(Locale.US, "%.1f hrs", hours)
            else -> {
                val mins = max(1L, totalMs / 60_000L)
                "$mins min"
            }
        }
    }

    fun formatCompactDuration(ms: Long): String {
        val totalMinutes = ms.coerceAtLeast(0L) / 60_000L
        return when {
            totalMinutes >= 60L -> {
                val h = totalMinutes / 60L
                val m = totalMinutes % 60L
                if (m > 0L) "${h}h ${m}m" else "${h}h"
            }
            totalMinutes >= 1L -> "${totalMinutes}m"
            else -> "${max(1L, ms / 1_000L)}s"
        }
    }
}
