package com.novamusic.player.ui.components

import android.graphics.RenderEffect
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.novamusic.player.data.model.AudioOutputDevice
import com.novamusic.player.data.model.NavBarAppearance
import com.novamusic.player.data.model.PlaybackMode
import com.novamusic.player.data.model.PlayerAnimationStyle
import com.novamusic.player.data.model.PlayerUiState
import com.novamusic.player.ui.theme.LocalArtworkPalette
import com.novamusic.player.ui.theme.LocalNovaColors
import com.novamusic.player.ui.theme.NovaBackgroundPrimary
import com.novamusic.player.ui.theme.NovaBorderSubtle
import com.novamusic.player.ui.theme.NovaCrimsonTint
import com.novamusic.player.ui.theme.NovaRedGlow
import com.novamusic.player.ui.theme.NovaRedMist
import com.novamusic.player.ui.theme.NovaRedPrimary
import com.novamusic.player.ui.theme.NovaRedSecondary
import com.novamusic.player.utils.FormatUtils
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

val LocalReducedMotion = compositionLocalOf { false }
val LocalHapticEnabled = compositionLocalOf { true }
val LocalBlurIntensity = compositionLocalOf { 1.0f }
val LocalPlayerAnimationStyle = compositionLocalOf { PlayerAnimationStyle.FLUID }
val LocalNavBarAppearance = compositionLocalOf { NavBarAppearance.FLOATING_GLASS }

@Composable
fun rememberNovaHaptic(): () -> Unit {
    val enabled = LocalHapticEnabled.current
    val haptic = LocalHapticFeedback.current
    return remember(enabled, haptic) {
        {
            if (enabled) {
                runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
            }
        }
    }
}

@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
}

data class LiquidGlassNavTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val hasBadge: Boolean = false
)

/**
 * Full-bleed Dynamic Artwork-Reactive Atmospheric Backdrop:
 * - Permanent deep black canvas base with crisp readability vignette
 * - Optional blurred album artwork layer (hardware RenderEffect on API 31+, soft tint fallback below)
 * - Slow-drifting ambient light orbs driven by the active track's extracted dominant colors
 *   (blue, green, purple, yellow, red, etc.) with subtle NOVA red brand continuity
 * - Lifecycle-aware (pauses in background), reduced-motion aware, and zero-recomposition in Canvas
 */
@Composable
fun LiquidGlassBackdrop(
    artworkUri: Uri?,
    isPlaying: Boolean,
    intensity: Float = 1f,
    modifier: Modifier = Modifier
) {
    val novaColors = LocalNovaColors.current
    val palette = LocalArtworkPalette.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val systemReducedMotion = rememberReducedMotion()
    val reducedMotion = LocalReducedMotion.current || systemReducedMotion

    // Continuous time phase in [0f, 180f) — LCM of 12s, 15s, 18s, 20s guarantees seamless infinite loops.
    val phaseState = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(lifecycleOwner, reducedMotion) {
        if (reducedMotion) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var lastNanos = 0L
            while (true) {
                withInfiniteAnimationFrameNanos { frameNanos ->
                    if (lastNanos != 0L) {
                        val dt = ((frameNanos - lastNanos).coerceIn(0L, 100_000_000L)) / 1_000_000_000f
                        phaseState.floatValue = (phaseState.floatValue + dt) % 180f
                    }
                    lastNanos = frameNanos
                }
            }
        }
    }

    val baseBlack = if (novaColors.isAmoled) Color.Black else NovaBackgroundPrimary
    val clampedIntensity = intensity.coerceIn(0.45f, 1.45f)
    val playBoost = if (isPlaying) 1.18f else 0.94f

    // Full-spectrum extracted artwork colors with a very subtle NOVA red brand thread (~10%)
    val orbPrimary = lerp(palette.primary, palette.brandAccent, 0.10f)
    val orbSecondary = palette.secondary
    val orbGlow = lerp(palette.glow, palette.primary, 0.25f)
    val deepTint = palette.deepTint

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBlack)
    ) {
        if (artworkUri != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            coil.compose.AsyncImage(
                model = artworkUri,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = (0.24f * clampedIntensity).coerceIn(0.10f, 0.34f)
                        renderEffect = android.graphics.RenderEffect.createBlurEffect(
                            92f,
                            92f,
                            android.graphics.Shader.TileMode.CLAMP
                        ).asComposeRenderEffect()
                    }
            )
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas

            val t = phaseState.floatValue
            val tau = (2.0 * PI).toFloat()

            val a1 = (t / 15f) * tau
            val a2 = (t / 18f) * tau
            val a3 = (t / 20f) * tau
            val wavePhase = (t / 12f) * tau

            // 1. Large upper-left / top-center dominant artwork color ambient orb
            val orb1Center = Offset(
                x = w * (0.24f + 0.18f * cos(a1)),
                y = h * (0.16f + 0.09f * sin(a1))
            )
            val orb1Radius = w * 0.96f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        orbPrimary.copy(alpha = (0.25f * playBoost * clampedIntensity).coerceAtMost(0.42f)),
                        orbSecondary.copy(alpha = (0.11f * playBoost * clampedIntensity).coerceAtMost(0.20f)),
                        Color.Transparent
                    ),
                    center = orb1Center,
                    radius = orb1Radius
                ),
                radius = orb1Radius,
                center = orb1Center
            )

            // 2. Large lower-right secondary artwork color orb orbiting counter-phase
            val orb2Center = Offset(
                x = w * (0.78f + 0.18f * sin(a2)),
                y = h * (0.72f + 0.11f * cos(a2))
            )
            val orb2Radius = w * 0.98f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        orbSecondary.copy(alpha = (0.26f * clampedIntensity).coerceAtMost(0.40f)),
                        deepTint.copy(alpha = (0.20f * clampedIntensity).coerceAtMost(0.32f)),
                        Color.Transparent
                    ),
                    center = orb2Center,
                    radius = orb2Radius
                ),
                radius = orb2Radius,
                center = orb2Center
            )

            // 3. Soft center-mid glow breathing subtly with track accent
            val breathe = 0.88f + 0.12f * sin(a3)
            val orb3Center = Offset(
                x = w * (0.50f + 0.14f * cos(a3 * 1f)),
                y = h * (0.43f + 0.06f * sin(a1))
            )
            val orb3Radius = w * 0.72f * breathe
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        orbGlow.copy(alpha = (0.15f * playBoost * clampedIntensity).coerceAtMost(0.26f)),
                        Color.Transparent
                    ),
                    center = orb3Center,
                    radius = orb3Radius
                ),
                radius = orb3Radius,
                center = orb3Center
            )

            // 4. Flowing chromatic light mist wave across mid-frame
            val waveBaseY = h * 0.36f
            val waveAmp = h * 0.055f
            val waveBandH = h * 0.26f
            val steps = 8
            val wavePath = Path().apply {
                for (i in 0..steps) {
                    val f = i.toFloat() / steps
                    val x = f * w
                    val y = waveBaseY + sin(wavePhase + f * 3.4f) * waveAmp
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                for (i in steps downTo 0) {
                    val f = i.toFloat() / steps
                    val x = f * w
                    val y = waveBaseY + waveBandH + cos(wavePhase * 1f + f * 2.8f) * (waveAmp * 0.85f)
                    lineTo(x, y)
                }
                close()
            }
            drawPath(
                path = wavePath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        orbPrimary.copy(alpha = (0.06f * playBoost * clampedIntensity).coerceAtMost(0.12f)),
                        orbSecondary.copy(alpha = (0.04f * clampedIntensity).coerceAtMost(0.09f)),
                        Color.Transparent
                    ),
                    startY = waveBaseY - waveAmp,
                    endY = waveBaseY + waveBandH + waveAmp
                )
            )

            // 5. Crisp deep-black atmospheric vignette preserving razor-sharp contrast
            drawRect(
                brush = Brush.verticalGradient(
                    colors = if (novaColors.isAmoled) {
                        listOf(
                            Color(0x66000000),
                            Color(0x99030102),
                            Color(0xEB000000)
                        )
                    } else {
                        listOf(
                            Color(0x52050505),
                            Color(0x88050505),
                            Color(0xE0050505)
                        )
                    }
                )
            )
        }
    }
}

/**
 * Core iOS 26 Optical Liquid Glass Material:
 * - Multi-layered translucency tinted softly with the active artwork's extracted glow
 * - Dynamic position-reactive specular refraction sweep via onGloballyPositioned
 * - Subtle top & bottom inner bevel shadows for physical lens thickness
 * - Ultra-thin variable-alpha luminous rim (no heavy boxy borders or neon outlines)
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(26.dp),
    accentTint: Color? = null,
    highlighted: Boolean = false,
    elevation: Dp = 14.dp,
    glassOpacity: Float = 1f,
    opaqueSurface: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val novaColors = LocalNovaColors.current
    val palette = LocalArtworkPalette.current
    val accent = accentTint ?: MaterialTheme.colorScheme.primary
    val isLight = novaColors.isLight
    val api31Boost = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 1f else 1.15f
    val hapticEnabled = LocalHapticEnabled.current
    val haptic = LocalHapticFeedback.current

    var rootPos by remember { mutableFloatStateOf(0f) }
    var rootX by remember { mutableFloatStateOf(0f) }

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val hasInteraction = onClick != null || onLongClick != null
    val pressScale by animateFloatAsState(
        targetValue = if (hasInteraction && isPressed) 0.968f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "lg_surface_scale"
    )

    val topLayerAlpha = (if (isLight) 0.80f else 0.14f) * glassOpacity * api31Boost
    val midLayerAlpha = (if (isLight) 0.62f else 0.08f) * glassOpacity * api31Boost

    val baseBrush = if (opaqueSurface) {
        val solidBase = lerp(
            novaColors.elevatedSurface,
            palette.deepTint,
            if (isLight) 0.04f else 0.16f
        ).copy(alpha = 0.98f)
        val topTint = if (highlighted) {
            lerp(solidBase, accent, if (isLight) 0.10f else 0.14f)
        } else {
            lerp(solidBase, Color.White, if (isLight) 0.45f else 0.06f)
        }
        val bottomTint = lerp(solidBase, Color.Black, 0.22f)
        Brush.verticalGradient(colors = listOf(topTint, solidBase, bottomTint))
    } else {
        Brush.verticalGradient(
            colors = listOf(
                if (highlighted) lerp(Color.White, accent, 0.24f).copy(alpha = (topLayerAlpha + 0.08f).coerceAtMost(0.96f))
                else Color.White.copy(alpha = topLayerAlpha.coerceAtMost(0.95f)),
                if (highlighted) accent.copy(alpha = (midLayerAlpha + 0.10f).coerceAtMost(0.88f))
                else lerp(novaColors.glassSurface, palette.deepTint, if (isLight) 0.06f else 0.35f)
                    .copy(alpha = (if (isLight) 0.66f else 0.36f * glassOpacity).coerceAtMost(0.94f)),
                lerp(novaColors.glassSurface, Color.Black, if (isLight) 0.03f else 0.40f)
                    .copy(alpha = (if (isLight) 0.74f else 0.44f * glassOpacity).coerceAtMost(0.95f))
            )
        )
    }

    val rimTop = if (highlighted) lerp(Color.White, accent, 0.35f).copy(alpha = 0.62f) else novaColors.glassBorderTop
    val rimBottom = if (highlighted) accent.copy(alpha = 0.26f) else novaColors.glassBorderBottom

    val rimBrush = Brush.linearGradient(
        colors = listOf(
            rimTop,
            if (isLight) Color.White.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.08f),
            rimBottom
        )
    )

    val clickableMod = when {
        onLongClick != null -> Modifier.combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = { onClick?.invoke() },
            onLongClick = {
                if (hapticEnabled) {
                    runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                }
                onLongClick()
            }
        )
        onClick != null -> Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
        )
        else -> Modifier
    }

    val baseModifier = modifier
        .onGloballyPositioned { coords ->
            val pos = coords.positionInRoot()
            rootPos = pos.y
            rootX = pos.x
        }
        .scale(pressScale)
        .let { mod ->
            // On Android, elevation shadows render underneath semi-transparent fills and bleed
            // through dark-mode translucent glass as a dark rectangle. Only apply hardware shadow
            // on opaque surfaces or light mode; dark translucent glass uses layered tint + rim.
            if (elevation > 0.dp && (opaqueSurface || isLight)) {
                mod.shadow(
                    elevation = elevation,
                    shape = shape,
                    ambientColor = if (highlighted) palette.glow.copy(alpha = 0.55f) else novaColors.glassShadow,
                    spotColor = if (highlighted) accent.copy(alpha = 0.65f) else novaColors.glassShadow
                )
            } else {
                mod
            }
        }
        .clip(shape)
        .background(baseBrush, shape)
        .drawWithContent {
            // Paint optical glass specular refraction & inner bevels behind content so they
            // never cast a rectangular dark band over track artwork, text, or icons.
            val shiftPhase = ((rootPos + rootX) * 0.0008f) % 1f
            val specularStart = Offset(size.width * (0.05f + shiftPhase * 0.25f), 0f)
            val specularEnd = Offset(size.width * (0.72f + shiftPhase * 0.18f), size.height * 0.78f)
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (isLight) 0.34f else 0.11f),
                        Color.White.copy(alpha = if (isLight) 0.10f else 0.025f),
                        Color.Transparent
                    ),
                    start = specularStart,
                    end = specularEnd
                )
            )

            // Soft upper internal lip highlight
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        novaColors.innerShadowTop,
                        Color.Transparent
                    ),
                    startY = 0f,
                    endY = (size.height * 0.16f).coerceAtMost(28f)
                )
            )

            // Subtle lower internal depth bevel (kept very light in dark mode)
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        novaColors.innerShadowBottom.copy(
                            alpha = novaColors.innerShadowBottom.alpha * (if (isLight) 0.50f else 0.28f)
                        )
                    ),
                    startY = (size.height * 0.80f).coerceAtLeast(size.height - 28f),
                    endY = size.height
                )
            )

            drawContent()
        }
        .border(width = 0.75.dp, brush = rimBrush, shape = shape)
        .then(clickableMod)
        .padding(contentPadding)

    Box(
        modifier = baseModifier,
        content = content
    )
}

/**
 * Compatibility wrapper preserving existing references while upgrading all surfaces
 * to the multi-layer optical LiquidGlassSurface shader.
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    accentTint: Color? = null,
    highlighted: Boolean = false,
    elevation: Dp = 12.dp,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    LiquidGlassSurface(
        modifier = modifier,
        shape = shape,
        accentTint = accentTint,
        highlighted = highlighted,
        elevation = elevation,
        contentPadding = contentPadding,
        onClick = onClick,
        onLongClick = onLongClick,
        content = content
    )
}

/**
 * Tactile iOS 26 Liquid Glass Pill Button with spring bounce and luminous gradient lens.
 */
@Composable
fun LiquidGlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    shape: Shape = RoundedCornerShape(22.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
    content: @Composable () -> Unit
) {
    val novaColors = LocalNovaColors.current
    val palette = LocalArtworkPalette.current
    val accent = MaterialTheme.colorScheme.primary
    val isLight = novaColors.isLight
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.93f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "lg_btn_scale"
    )

    val bgBrush = if (highlighted) {
        Brush.linearGradient(
            colors = listOf(
                lerp(accent, Color.White, 0.24f).copy(alpha = if (enabled) 0.96f else 0.42f),
                accent.copy(alpha = if (enabled) 0.96f else 0.42f),
                lerp(accent, MaterialTheme.colorScheme.secondary, 0.28f).copy(alpha = if (enabled) 0.96f else 0.42f)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = if (isLight) 0.88f else 0.16f),
                novaColors.glassSurface.copy(alpha = if (isLight) 0.72f else 0.30f)
            )
        )
    }

    val borderBrush = Brush.linearGradient(
        colors = listOf(
            if (highlighted) Color.White.copy(alpha = 0.68f) else novaColors.glassBorderTop,
            if (highlighted) accent.copy(alpha = 0.28f) else novaColors.glassBorderBottom
        )
    )

    Box(
        modifier = modifier
            .scale(scale)
            .shadow(
                elevation = if (highlighted) 16.dp else 8.dp,
                shape = shape,
                ambientColor = if (highlighted) accent.copy(alpha = 0.65f) else novaColors.glassShadow,
                spotColor = if (highlighted) accent.copy(alpha = 0.65f) else novaColors.glassShadow
            )
            .clip(shape)
            .background(bgBrush)
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (highlighted) 0.26f else 0.12f),
                            Color.Transparent
                        ),
                        startY = 0f,
                        endY = size.height * 0.45f
                    )
                )
            }
            .border(0.8.dp, borderBrush, shape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(contentPadding),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

/**
 * Circular Optical Liquid Glass Lens Icon Button with spring press rebound.
 */
@Composable
fun LiquidGlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    iconSize: Dp = 20.dp,
    active: Boolean = false,
    showDotWhenActive: Boolean = false,
    tint: Color? = null
) {
    val novaColors = LocalNovaColors.current
    val accent = MaterialTheme.colorScheme.primary
    val isLight = novaColors.isLight
    val reducedMotion = LocalReducedMotion.current
    val performHaptic = rememberNovaHaptic()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.88f else 1f,
        animationSpec = if (reducedMotion) snap() else spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "lg_icon_scale"
    )
    val activeFraction by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(220, easing = FastOutSlowInEasing),
        label = "lg_icon_active"
    )
    val resolvedTint by animateColorAsState(
        targetValue = tint ?: if (active) accent else MaterialTheme.colorScheme.onBackground,
        animationSpec = if (reducedMotion) snap() else tween(200),
        label = "lg_icon_tint"
    )

    val bgBrush = Brush.verticalGradient(
        colors = listOf(
            lerp(
                Color.White.copy(alpha = if (isLight) 0.90f else 0.16f),
                accent.copy(alpha = 0.34f),
                activeFraction
            ),
            lerp(
                novaColors.glassSurface.copy(alpha = if (isLight) 0.66f else 0.24f),
                accent.copy(alpha = 0.14f),
                activeFraction
            )
        )
    )

    val borderBrush = Brush.linearGradient(
        colors = listOf(
            lerp(novaColors.glassBorderTop, accent.copy(alpha = 0.78f), activeFraction),
            lerp(novaColors.glassBorderBottom, accent.copy(alpha = 0.22f), activeFraction)
        )
    )

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = if (active) 12.dp else 6.dp,
                shape = CircleShape,
                ambientColor = if (active) accent.copy(alpha = 0.55f) else novaColors.glassShadow,
                spotColor = if (active) accent.copy(alpha = 0.55f) else novaColors.glassShadow
            )
            .clip(CircleShape)
            .background(bgBrush)
            .border(0.75.dp, borderBrush, CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    performHaptic()
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = resolvedTint,
            modifier = Modifier.size(iconSize)
        )
        if (showDotWhenActive && activeFraction > 0.05f) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(6.dp)
                    .graphicsLayer {
                        scaleX = activeFraction
                        scaleY = activeFraction
                        alpha = activeFraction
                    }
                    .clip(CircleShape)
                    .background(accent)
            )
        }
    }
}

/**
 * Floating iOS 26 Liquid Glass Top Bar — airy, unboxed floating orbs flanking crisp title/subtitle.
 */
@Composable
fun LiquidGlassTopBar(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    leadingAction: (@Composable () -> Unit)? = null,
    trailingActions: (@Composable RowScope.() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leadingAction != null) {
            leadingAction()
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailingActions != null) {
            Spacer(modifier = Modifier.width(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = trailingActions
            )
        }
    }
}

/**
 * Floating Optical Liquid Glass Frosted Bar container shared between the Mini-Player Pill
 * and Bottom Navigation Bar with authentic dark charcoal (#181818) translucency, subtle
 * crimson ambient depth, specular top catchlight, and thin semi-transparent border.
 */
@Composable
private fun FloatingFrostedGlassContainer(
    modifier: Modifier = Modifier,
    shape: Shape,
    elevation: Dp = 20.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (onClick != null && isPressed) 0.978f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "fg_glass_scale"
    )

    val glassFill = Brush.verticalGradient(
        colors = listOf(
            Color(0xE31C1C1C),
            Color(0xEB151515),
            Color(0xF50E0E0E)
        )
    )

    val borderBrush = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.24f),
            NovaBorderSubtle,
            NovaRedPrimary.copy(alpha = 0.26f)
        )
    )

    val clickableModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .scale(pressScale)
            .shadow(
                elevation = elevation,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.72f),
                spotColor = NovaRedSecondary.copy(alpha = 0.28f)
            )
            .clip(shape)
            .background(glassFill)
            .then(clickableModifier)
    ) {
        // Subtle lightweight crimson & specular reflection layer
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                NovaRedPrimary.copy(alpha = 0.12f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.16f, size.height * 0.14f),
                            radius = size.width * 0.52f
                        ),
                        radius = size.width * 0.52f,
                        center = Offset(size.width * 0.16f, size.height * 0.14f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                NovaRedSecondary.copy(alpha = 0.14f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.85f, size.height * 0.86f),
                            radius = size.width * 0.48f
                        ),
                        radius = size.width * 0.48f,
                        center = Offset(size.width * 0.85f, size.height * 0.86f)
                    )
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.11f),
                                Color.White.copy(alpha = 0.025f),
                                Color.Transparent
                            ),
                            startY = 0f,
                            endY = size.height * 0.48f
                        )
                    )
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.28f)
                            ),
                            startY = size.height * 0.68f,
                            endY = size.height
                        )
                    )
                }
                .border(width = 0.85.dp, brush = borderBrush, shape = shape)
        )

        content()
    }
}

/**
 * Dedicated Apple-inspired Liquid Glass capsule container for the bottom navigation bar.
 * Features controlled frosted background blur diffusion, deep translucent obsidian tint,
 * thin semi-transparent white borders, convex specular glass reflections, and reactive
 * crimson ambient depth that follows the active navigation orb without altering layout bounds.
 */
@Composable
private fun AppleLiquidGlassNavBarContainer(
    activeSlotFraction: () -> Float,
    shape: Shape,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val supportsHardwareBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val blurRadiusPx = with(LocalDensity.current) { 22.dp.toPx() }

    val glassBase = Brush.verticalGradient(
        colors = listOf(
            Color(0xA6161616),
            Color(0xBC0C0C0C),
            Color(0xD2060606)
        )
    )

    val rimBorder = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.42f),
            Color.White.copy(alpha = 0.14f),
            NovaRedGlow.copy(alpha = 0.24f),
            Color.White.copy(alpha = 0.20f)
        )
    )

    Box(
        modifier = modifier
            .shadow(
                elevation = 24.dp,
                shape = shape,
                ambientColor = NovaRedPrimary.copy(alpha = 0.28f),
                spotColor = Color.Black.copy(alpha = 0.88f)
            )
            .clip(shape)
            .background(glassBase)
    ) {
        // Controlled frosted internal glass refraction & reactive ambient crimson lighting
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    if (supportsHardwareBlur) {
                        renderEffect = RenderEffect
                            .createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP)
                            .asComposeRenderEffect()
                    }
                }
                .drawBehind {
                    val f = activeSlotFraction().coerceIn(0f, 1f)
                    val activeCenterX = size.width * f

                    // Subtle crimson refraction pool drifting smoothly beneath the active glass circle
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                NovaRedPrimary.copy(alpha = if (supportsHardwareBlur) 0.24f else 0.16f),
                                NovaRedSecondary.copy(alpha = if (supportsHardwareBlur) 0.12f else 0.08f),
                                Color.Transparent
                            ),
                            center = Offset(activeCenterX, size.height * 0.56f),
                            radius = size.height * 1.65f
                        ),
                        radius = size.height * 1.65f,
                        center = Offset(activeCenterX, size.height * 0.56f)
                    )

                    // Subtle cool-white & crimson opposing ambient depth across bar edges
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (supportsHardwareBlur) 0.10f else 0.06f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.16f, size.height * 0.10f),
                            radius = size.width * 0.38f
                        ),
                        radius = size.width * 0.38f,
                        center = Offset(size.width * 0.16f, size.height * 0.10f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                NovaRedMist.copy(alpha = if (supportsHardwareBlur) 0.22f else 0.14f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.86f, size.height * 0.88f),
                            radius = size.width * 0.42f
                        ),
                        radius = size.width * 0.42f,
                        center = Offset(size.width * 0.86f, size.height * 0.88f)
                    )
                }
        )

        // Crisp convex optical specular reflections, glass thickness bevel, and semi-transparent border
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    val f = activeSlotFraction().coerceIn(0f, 1f)

                    // Top convex Liquid Glass catchlight
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.22f),
                                Color.White.copy(alpha = 0.055f),
                                Color.Transparent
                            ),
                            startY = 0f,
                            endY = size.height * 0.38f
                        )
                    )

                    // Subtle traveling glossy refraction sheen linked to active orb motion
                    val sweepCenterX = size.width * (0.20f + 0.60f * f)
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = 0.06f),
                                Color.Transparent
                            ),
                            start = Offset(sweepCenterX - size.width * 0.28f, 0f),
                            end = Offset(sweepCenterX + size.width * 0.28f, size.height)
                        )
                    )

                    // Bottom inner glass shadow & subtle crimson bounce reflection
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                NovaRedPrimary.copy(alpha = 0.07f),
                                Color.Black.copy(alpha = 0.36f)
                            ),
                            startY = size.height * 0.60f,
                            endY = size.height
                        )
                    )
                }
                .border(width = 0.9.dp, brush = rimBorder, shape = shape)
        )

        content()
    }
}

/**
 * Floating Apple-inspired Liquid Glass Bottom Navigation Bar adapted to NOVA MUSIC's Red & Black theme:
 * - Translucent frosted pill container with controlled blur, specular highlights, and thin white rim
 * - Floating circular glass lens surrounding the active navigation icon with crimson/dark-red reflections
 * - Fluid liquid deformation, gentle icon scaling, and finger-tracking horizontal swipe & tap support
 * - Strictly preserves all existing navigation items, icons, labels, routes, and click actions
 */
@Composable
fun LiquidGlassTabBar(
    tabs: List<LiquidGlassNavTab>,
    currentRoute: String,
    onSelectTab: (LiquidGlassNavTab) -> Unit,
    modifier: Modifier = Modifier,
    externalSlotProvider: (() -> Float?)? = null
) {
    val reducedMotion = LocalReducedMotion.current
    val animStyle = LocalPlayerAnimationStyle.current
    val navBarAppearance = LocalNavBarAppearance.current
    val performHaptic = rememberNovaHaptic()
    val density = LocalDensity.current
    val latestTabs by rememberUpdatedState(tabs)
    val latestOnSelectTab by rememberUpdatedState(onSelectTab)

    var lastValidIndex by remember { mutableIntStateOf(0) }
    val resolvedIndex = remember(currentRoute, tabs) {
        val direct = tabs.indexOfFirst { currentRoute.startsWith(it.route) }
        when {
            direct >= 0 -> direct
            currentRoute.startsWith("playlist") || currentRoute == "favorites" ->
                tabs.indexOfFirst { it.route == "playlists" }.takeIf { it >= 0 }
            currentRoute.startsWith("album") ||
                currentRoute.startsWith("artist") ||
                currentRoute.startsWith("folder") ||
                currentRoute.startsWith("genre") ->
                tabs.indexOfFirst { it.route == "library" }.takeIf { it >= 0 }
            else -> null
        }
    }
    if (resolvedIndex != null) {
        lastValidIndex = resolvedIndex
    }
    val selectedIndex = (resolvedIndex ?: lastValidIndex).coerceIn(0, (tabs.size - 1).coerceAtLeast(0))

    var dragSlot by remember { mutableStateOf<Float?>(null) }
    var dragVelocityX by remember { mutableFloatStateOf(0f) }
    var isTouchingBar by remember { mutableStateOf(false) }

    val externalSlot = if (dragSlot == null) externalSlotProvider?.invoke() else null

    val indicatorSlot by animateFloatAsState(
        targetValue = dragSlot ?: externalSlot ?: selectedIndex.toFloat(),
        animationSpec = when {
            dragSlot != null || externalSlot != null || reducedMotion -> snap()
            animStyle == PlayerAnimationStyle.MINIMAL -> tween(180, easing = FastOutSlowInEasing)
            else -> spring(dampingRatio = 0.72f, stiffness = 360f)
        },
        label = "lg_pill_indicator_slot"
    )

    val animatedVelocityX by animateFloatAsState(
        targetValue = dragVelocityX,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.76f, stiffness = 460f),
        label = "lg_pill_vel_stretch"
    )

    val touchLensBoost by animateFloatAsState(
        targetValue = if (isTouchingBar && !reducedMotion) 1.06f else 1f,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.65f, stiffness = 440f),
        label = "lg_lens_touch_scale"
    )

    val barHeight = when (navBarAppearance) {
        NavBarAppearance.FLOATING_GLASS -> 62.dp
        NavBarAppearance.COMPACT -> 58.dp
        NavBarAppearance.MINIMAL_PILL -> 54.dp
    }
    val barShape = RoundedCornerShape(50)
    val horizontalInset = 16.dp
    val tabCount = tabs.size.coerceAtLeast(1)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalInset)
            .padding(bottom = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        AppleLiquidGlassNavBarContainer(
            activeSlotFraction = { (indicatorSlot + 0.5f) / tabCount.toFloat() },
            shape = barShape,
            modifier = Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth()
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(barHeight)
                    .padding(horizontal = 6.dp, vertical = 5.dp)
            ) {
                val count = tabs.size.coerceAtLeast(1)
                val tabWidth = maxWidth / count
                val tabWidthPx = with(density) { tabWidth.toPx() }.coerceAtLeast(1f)
                val innerPadPx = with(density) { 6.dp.toPx() }

                // Elongated horizontal Liquid Glass capsule proportioned to the navbar & comfortably framing the tab item
                val capsuleHeight = (maxHeight - 4.dp).coerceIn(36.dp, 46.dp)
                val capsuleWidth = (tabWidth - 6.dp).coerceAtLeast(44.dp)
                val capsuleWidthPx = with(density) { capsuleWidth.toPx() }
                val capsuleShape = RoundedCornerShape(50)
                val supportsHardwareBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                val capsuleBlurPx = with(density) { 14.dp.toPx() }

                val isDragging = dragSlot != null || externalSlot != null
                val travelDelta = if (reducedMotion || animStyle == PlayerAnimationStyle.MINIMAL) {
                    0f
                } else {
                    val settleDist = if (isDragging) 0f else abs(selectedIndex.toFloat() - indicatorSlot)
                    val velStretch = (abs(animatedVelocityX) / 1600f).coerceIn(0f, 0.85f)
                    val midSwipeStretch = if (externalSlot != null) {
                        abs(externalSlot - externalSlot.roundToInt()) * 0.55f
                    } else {
                        0f
                    }
                    (settleDist * 0.42f + velStretch * 0.48f + midSwipeStretch).coerceIn(0f, 0.85f)
                }
                // Subtle volume-conserving liquid morphing during horizontal transitions
                val lensScaleX = (1f + travelDelta * 0.18f) * touchLensBoost
                val lensScaleY = (1f - travelDelta * 0.08f) * touchLensBoost
                val indicatorX = indicatorSlot * tabWidthPx + (tabWidthPx - capsuleWidthPx) / 2f

                // Elongated Horizontal Liquid Glass Capsule Indicator
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(capsuleWidth)
                        .height(capsuleHeight)
                        .graphicsLayer {
                            translationX = indicatorX
                            scaleX = lensScaleX
                            scaleY = lensScaleY
                        }
                        .shadow(
                            elevation = 14.dp,
                            shape = capsuleShape,
                            ambientColor = NovaRedPrimary.copy(alpha = 0.36f),
                            spotColor = Color.Black.copy(alpha = 0.78f)
                        )
                        .clip(capsuleShape)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color(0xB818181D),
                                    Color(0xCC0A0A0D),
                                    Color(0xD8050508)
                                )
                            )
                        )
                ) {
                    // Internal frosted blur diffusion & subtle red/pink ambient glow
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .graphicsLayer {
                                if (supportsHardwareBlur) {
                                    renderEffect = RenderEffect
                                        .createBlurEffect(capsuleBlurPx, capsuleBlurPx, Shader.TileMode.CLAMP)
                                        .asComposeRenderEffect()
                                }
                            }
                            .drawBehind {
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            NovaRedPrimary.copy(alpha = 0.24f),
                                            NovaRedGlow.copy(alpha = 0.14f),
                                            Color.Transparent
                                        ),
                                        center = Offset(size.width * 0.50f, size.height * 0.72f),
                                        radius = size.width * 0.58f
                                    ),
                                    radius = size.width * 0.58f,
                                    center = Offset(size.width * 0.50f, size.height * 0.72f)
                                )
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = 0.18f),
                                            Color.Transparent
                                        ),
                                        center = Offset(size.width * 0.28f, size.height * 0.16f),
                                        radius = size.width * 0.42f
                                    ),
                                    radius = size.width * 0.42f,
                                    center = Offset(size.width * 0.28f, size.height * 0.16f)
                                )
                            }
                    )

                    // Glossy specular glass reflections, inner highlights, and thin semi-transparent white border
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .drawBehind {
                                // Top glossy catchlight sheen
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = 0.26f),
                                            Color.White.copy(alpha = 0.06f),
                                            Color.Transparent
                                        ),
                                        startY = 0f,
                                        endY = size.height * 0.48f
                                    )
                                )
                                // Subtle bottom inner shadow + crimson bounce highlight
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            NovaRedPrimary.copy(alpha = 0.10f),
                                            Color.Black.copy(alpha = 0.30f)
                                        ),
                                        startY = size.height * 0.58f,
                                        endY = size.height
                                    )
                                )
                                // Crisp upper horizontal inner specular highlight line
                                val insetY = 2.dp.toPx()
                                val insetX = size.height * 0.28f
                                drawLine(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            Color.White.copy(alpha = 0.36f),
                                            Color.Transparent
                                        ),
                                        startX = insetX,
                                        endX = size.width - insetX
                                    ),
                                    start = Offset(insetX, insetY),
                                    end = Offset(size.width - insetX, insetY),
                                    strokeWidth = 1.dp.toPx(),
                                    cap = StrokeCap.Round
                                )
                            }
                            .border(
                                width = 0.9.dp,
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.50f),
                                        NovaRedGlow.copy(alpha = 0.24f),
                                        Color.White.copy(alpha = 0.16f),
                                        NovaRedPrimary.copy(alpha = 0.28f)
                                    )
                                ),
                                shape = capsuleShape
                            )
                    )
                }

                // Gesture overlay preserving exact tap & continuous horizontal finger-following swipe
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(count, tabWidthPx) {
                            val touchSlop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
                                isTouchingBar = true
                                val velocityTracker = VelocityTracker()
                                velocityTracker.addPosition(down.uptimeMillis, down.position)
                                var isHorizontalTracking = false
                                var lastHoveredIdx = nearestSlotIndex(
                                    clampFingerSlot(down.position.x, size.width.toFloat(), innerPadPx, count),
                                    count
                                )
                                var pointerId = down.id

                                try {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        val change = event.changes.firstOrNull { it.id == pointerId }
                                            ?: event.changes.firstOrNull { it.pressed }
                                            ?: break
                                        pointerId = change.id

                                        if (change.isConsumed && !isHorizontalTracking) {
                                            dragSlot = null
                                            dragVelocityX = 0f
                                            return@awaitEachGesture
                                        }

                                        if (!change.pressed) {
                                            val finalTabs = latestTabs
                                            if (isHorizontalTracking) {
                                                val activeSlot = dragSlot ?: clampFingerSlot(
                                                    change.position.x,
                                                    size.width.toFloat(),
                                                    innerPadPx,
                                                    finalTabs.size
                                                )
                                                val snappedIdx = nearestSlotIndex(activeSlot, finalTabs.size)
                                                dragSlot = null
                                                dragVelocityX = 0f
                                                if (finalTabs.isNotEmpty()) {
                                                    performHaptic()
                                                    latestOnSelectTab(finalTabs[snappedIdx])
                                                }
                                            } else {
                                                val tappedSlot = clampFingerSlot(
                                                    down.position.x,
                                                    size.width.toFloat(),
                                                    innerPadPx,
                                                    finalTabs.size
                                                )
                                                val tappedIdx = nearestSlotIndex(tappedSlot, finalTabs.size)
                                                dragSlot = null
                                                dragVelocityX = 0f
                                                if (finalTabs.isNotEmpty()) {
                                                    performHaptic()
                                                    latestOnSelectTab(finalTabs[tappedIdx])
                                                }
                                            }
                                            return@awaitEachGesture
                                        }

                                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                                        val totalDx = change.position.x - down.position.x
                                        val totalDy = change.position.y - down.position.y

                                        if (!isHorizontalTracking) {
                                            if (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx) * 1.25f) {
                                                dragSlot = null
                                                dragVelocityX = 0f
                                                return@awaitEachGesture
                                            }
                                            if (abs(totalDx) > touchSlop * 0.55f && abs(totalDx) > abs(totalDy) * 1.1f) {
                                                isHorizontalTracking = true
                                                change.consume()
                                            }
                                        }

                                        if (isHorizontalTracking) {
                                            change.consume()
                                            val rawSlot = clampFingerSlot(
                                                pointerX = change.position.x,
                                                containerWidthPx = size.width.toFloat(),
                                                horizontalPaddingPx = innerPadPx,
                                                tabCount = count
                                            )
                                            dragSlot = applyMagneticSlotPull(rawSlot)
                                            val instVelX = velocityTracker.calculateVelocity().x
                                            dragVelocityX = dragVelocityX * 0.55f + instVelX * 0.45f

                                            val hoveredNow = nearestSlotIndex(rawSlot, count)
                                            if (hoveredNow != lastHoveredIdx) {
                                                lastHoveredIdx = hoveredNow
                                                performHaptic()
                                            }
                                        }
                                    }
                                } finally {
                                    isTouchingBar = false
                                }

                                dragSlot = null
                                dragVelocityX = 0f
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    tabs.forEachIndexed { index, tab ->
                        val proximity = iconProximityWeight(indicatorSlot, index)
                        val isSelected = index == selectedIndex
                        val iconScale = if (reducedMotion) {
                            if (isSelected) 1.07f else 1f
                        } else {
                            1f + proximity * 0.10f
                        }
                        val iconTint = Color.White.copy(alpha = 0.58f + proximity * 0.42f)

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(contentAlignment = Alignment.TopEnd) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label,
                                    tint = iconTint,
                                    modifier = Modifier
                                        .size(22.dp)
                                        .graphicsLayer {
                                            scaleX = iconScale
                                            scaleY = iconScale
                                        }
                                )
                                if (tab.hasBadge) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.5.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary)
                                            .border(0.8.dp, Color.Black.copy(alpha = 0.65f), CircleShape)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Multi-layered Liquid Glass Album Artwork with realistic colored ambient shadow,
 * subtle optical inner bevel rim, and optional breathing scale when playing.
 */
@Composable
fun LiquidGlassArtwork(
    artworkUri: Uri?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    shadowElevation: Dp = 28.dp,
    glowTint: Color? = null,
    highRes: Boolean = true,
    fallbackIcon: ImageVector = Icons.Rounded.MusicNote
) {
    val context = LocalContext.current
    val palette = LocalArtworkPalette.current
    val novaColors = LocalNovaColors.current
    val shadowHue = glowTint ?: palette.glow

    Box(
        modifier = modifier
            .let { mod ->
                if (shadowElevation > 0.dp) {
                    mod.shadow(
                        elevation = shadowElevation,
                        shape = shape,
                        ambientColor = shadowHue.copy(alpha = 0.72f),
                        spotColor = palette.primary.copy(alpha = 0.85f)
                    )
                } else {
                    mod
                }
            }
            .clip(shape)
            .background(
                Brush.radialGradient(
                    colors = listOf(palette.primary.copy(alpha = 0.30f), Color(0xFF181818), Color(0xFF050505))
                ),
                shape
            ),
        contentAlignment = Alignment.Center
    ) {
        if (artworkUri != null) {
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(context)
                    .data(artworkUri)
                    .crossfade(350)
                    .apply {
                        if (!highRes) size(256)
                    }
                    .build(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                error = {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = fallbackIcon,
                            contentDescription = null,
                            tint = palette.primary.copy(alpha = 0.85f),
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }
            )
        } else {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = null,
                tint = palette.primary.copy(alpha = 0.85f),
                modifier = Modifier.size(34.dp)
            )
        }

        // Delicate top-left optical glass specular edge catchlight
        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(
                    width = 0.75.dp,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (novaColors.isLight) 0.75f else 0.38f),
                            Color.Transparent,
                            Color.White.copy(alpha = 0.12f)
                        )
                    ),
                    shape = shape
                )
        )
    }
}

/**
 * Floating iOS Liquid Glass Horizontal Pill Mini-Player sitting smoothly above the Bottom Navigation Bar:
 * - Capsule pill shape with dark frosted glass, backdrop blur depth, subtle white border & glass reflections
 * - Track artwork thumbnail & track title/artist on the left
 * - Minimalist white Play/Pause and Next track buttons aligned to the right
 * - Preserves tap-to-open Now Playing and directional swipe gestures
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiquidGlassMiniPlayer(
    playerState: PlayerUiState,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    modifier: Modifier = Modifier,
    onDismissMiniPlayer: (() -> Unit)? = null,
    activeOutputDevice: AudioOutputDevice? = null,
    onOpenAudioOutput: (() -> Unit)? = null
) {
    val song = playerState.currentSong
    val reducedMotion = LocalReducedMotion.current
    val animStyle = LocalPlayerAnimationStyle.current
    val performHaptic = rememberNovaHaptic()
    val gestureConfig = DefaultNovaGestureConfig

    AnimatedVisibility(
        visible = song != null,
        enter = when {
            reducedMotion -> fadeIn(tween(100))
            animStyle == PlayerAnimationStyle.MINIMAL -> fadeIn(tween(180))
            else -> slideInVertically(
                animationSpec = spring(
                    dampingRatio = if (animStyle == PlayerAnimationStyle.FLUID) 0.78f else 0.88f,
                    stiffness = 360f
                ),
                initialOffsetY = { it }
            ) + fadeIn(tween(240))
        },
        exit = if (reducedMotion) fadeOut(tween(100)) else slideOutVertically(
            animationSpec = tween(220),
            targetOffsetY = { it }
        ) + fadeOut(tween(180)),
        modifier = modifier
    ) {
        if (song != null) {
            val isLight = LocalNovaColors.current.isLight
            val density = LocalDensity.current
            val rawProgress = if (playerState.durationMs > 0L) {
                (playerState.positionMs.toFloat() / playerState.durationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            val smoothProgress by animateFloatAsState(
                targetValue = rawProgress,
                animationSpec = if (reducedMotion) snap() else tween(durationMillis = 180, easing = LinearEasing),
                label = "lg_mini_progress"
            )

            // Subtle breathing lift while playing
            val floatTransition = rememberInfiniteTransition(label = "lg_mini_float")
            val breathingRaw by floatTransition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 3800, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "lg_mini_float_phase"
            )
            val floatingYPx = if (playerState.isPlaying && !reducedMotion && animStyle != PlayerAnimationStyle.MINIMAL) {
                with(density) { (-1.2f * breathingRaw).dp.toPx() }
            } else {
                0f
            }

            val miniMaxPullUpPx = with(density) { 80.dp.toPx() }
            val miniMaxPullDownPx = with(density) { 96.dp.toPx() }
            val miniExpandThresholdPx = with(density) { gestureConfig.miniPlayerExpandDistanceDp.toPx() }
            val miniDismissThresholdPx = with(density) { gestureConfig.miniPlayerDismissDistanceDp.toPx() }
            val miniSwipeHorizThresholdPx = with(density) { 54.dp.toPx() }
            val miniHorizVelPx = with(density) { gestureConfig.horizontalSwipeVelocityDpPerSec.dp.toPx() }
            val miniVertVelPx = with(density) { gestureConfig.miniPlayerSwipeVelocityDpPerSec.dp.toPx() }

            var dragX by remember(song.id) { mutableFloatStateOf(0f) }
            var dragY by remember(song.id) { mutableFloatStateOf(0f) }
            val animatedDragX by animateFloatAsState(
                targetValue = dragX * 0.34f,
                animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.76f, stiffness = 420f),
                label = "lg_mini_drag_x"
            )
            val animatedDragY by animateFloatAsState(
                targetValue = dragY * 0.42f,
                animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.76f, stiffness = 420f),
                label = "lg_mini_drag_y"
            )
            val verticalDragFraction = if (animatedDragY > 0f) {
                (animatedDragY / (miniMaxPullDownPx * 0.42f)).coerceIn(0f, 1f)
            } else {
                0f
            }
            val expandLiftFraction = if (animatedDragY < 0f) {
                (-animatedDragY / (miniMaxPullUpPx * 0.42f)).coerceIn(0f, 1f)
            } else {
                0f
            }
            val miniGestureScale = if (reducedMotion) 1f else {
                1f + expandLiftFraction * 0.022f - verticalDragFraction * 0.045f
            }
            val miniGestureAlpha = (1f - verticalDragFraction * 0.45f).coerceIn(0.45f, 1f)

            val pillShape = RoundedCornerShape(50)
            val primaryInk = Color.White
            val secondaryInk = Color(0xFFA0A0A0)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                FloatingFrostedGlassContainer(
                    modifier = Modifier
                        .widthIn(max = 440.dp)
                        .fillMaxWidth()
                        .graphicsLayer {
                            translationX = animatedDragX
                            translationY = animatedDragY + floatingYPx
                            scaleX = miniGestureScale
                            scaleY = miniGestureScale
                            alpha = miniGestureAlpha
                        }
                        .novaDirectionalDrag(
                            key = song.id,
                            enableHorizontal = true,
                            enableVertical = true,
                            edgeExclusionDp = gestureConfig.edgeExclusionDp,
                            directionLockRatio = gestureConfig.directionLockRatio,
                            onHorizontalDrag = { deltaX ->
                                dragX = (dragX + deltaX).coerceIn(-miniSwipeHorizThresholdPx * 2.2f, miniSwipeHorizThresholdPx * 2.2f)
                            },
                            onHorizontalEnd = { velocityX ->
                                when (resolveHorizontalTrackAction(dragX, velocityX, miniSwipeHorizThresholdPx, miniHorizVelPx)) {
                                    SwipeDirection.NEXT -> {
                                        performHaptic()
                                        onNext()
                                    }
                                    SwipeDirection.PREVIOUS -> {
                                        performHaptic()
                                        onPrevious()
                                    }
                                    SwipeDirection.NONE -> Unit
                                }
                                dragX = 0f
                            },
                            onHorizontalCancel = { dragX = 0f },
                            onVerticalDrag = { deltaY ->
                                val maxDown = if (onDismissMiniPlayer != null) miniMaxPullDownPx else 24f
                                dragY = (dragY + deltaY).coerceIn(-miniMaxPullUpPx, maxDown)
                            },
                            onVerticalEnd = { velocityY ->
                                when {
                                    shouldTriggerMiniPlayerExpand(dragY, velocityY, miniExpandThresholdPx, miniVertVelPx) -> {
                                        performHaptic()
                                        onOpenNowPlaying()
                                    }
                                    onDismissMiniPlayer != null &&
                                        shouldTriggerVerticalDismiss(dragY, velocityY, miniDismissThresholdPx, miniVertVelPx) -> {
                                        performHaptic()
                                        onDismissMiniPlayer()
                                    }
                                }
                                dragY = 0f
                            },
                            onVerticalCancel = { dragY = 0f }
                        ),
                    shape = pillShape,
                    elevation = 20.dp,
                    onClick = {
                        performHaptic()
                        onOpenNowPlaying()
                    }
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 8.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AnimatedContent(
                                targetState = song.artworkUri,
                                transitionSpec = {
                                    if (reducedMotion) {
                                        fadeIn(tween(80)) togetherWith fadeOut(tween(80))
                                    } else {
                                        (fadeIn(tween(300, easing = FastOutSlowInEasing)) + scaleIn(
                                            initialScale = 0.88f,
                                            animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f)
                                        )) togetherWith (fadeOut(tween(180)) + scaleOut(
                                            targetScale = 0.94f,
                                            animationSpec = tween(180)
                                        ))
                                    }
                                },
                                label = "lg_mini_art_crossfade"
                            ) { targetArtwork ->
                                Box(contentAlignment = Alignment.Center) {
                                    LiquidGlassArtwork(
                                        artworkUri = targetArtwork,
                                        contentDescription = song.album,
                                        modifier = Modifier.size(44.dp),
                                        shape = CircleShape,
                                        shadowElevation = 8.dp
                                    )
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = playerState.isBuffering || playerState.isPlaying,
                                        enter = fadeIn(tween(180)),
                                        exit = fadeOut(tween(160))
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.36f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (playerState.isBuffering) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(18.dp),
                                                    strokeWidth = 2.dp,
                                                    color = Color.White
                                                )
                                            } else {
                                                AnimatedEqualizerBars(isPlaying = true, color = Color.White)
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.width(11.dp))

                            AnimatedContent(
                                targetState = song,
                                transitionSpec = {
                                    if (reducedMotion) {
                                        fadeIn(tween(80)) togetherWith fadeOut(tween(80))
                                    } else {
                                        (fadeIn(tween(260, easing = FastOutSlowInEasing)) + slideInHorizontally(
                                            tween(260, easing = FastOutSlowInEasing)
                                        ) { it / 8 }) togetherWith
                                            (fadeOut(tween(160)) + slideOutHorizontally(
                                                tween(170, easing = FastOutSlowInEasing)
                                            ) { -it / 8 })
                                    }
                                },
                                contentKey = { it.id },
                                label = "lg_mini_track_info",
                                modifier = Modifier.weight(1f)
                            ) { targetSong ->
                                Column(verticalArrangement = Arrangement.Center) {
                                    Text(
                                        text = targetSong.title,
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = primaryInk,
                                        maxLines = 1,
                                        modifier = Modifier.basicMarquee()
                                    )
                                    val sourcePrefix = when {
                                        playerState.isBuffering -> "Buffering • "
                                        targetSong.isOnline && targetSong.isDownloaded -> "Offline • "
                                        targetSong.isOnline -> "Online • "
                                        else -> ""
                                    }
                                    Text(
                                        text = "$sourcePrefix${targetSong.artist} • ${FormatUtils.formatDuration(playerState.positionMs)}",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                                        color = secondaryInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            // Right-aligned minimalist Play/Pause pill button
                            val playInteraction = remember { MutableInteractionSource() }
                            val isPlayPressed by playInteraction.collectIsPressedAsState()
                            val playBtnScale by animateFloatAsState(
                                targetValue = if (isPlayPressed) 0.86f else 1f,
                                animationSpec = if (reducedMotion) snap() else spring(
                                    dampingRatio = Spring.DampingRatioLowBouncy,
                                    stiffness = Spring.StiffnessMedium
                                ),
                                label = "lg_mini_play_scale"
                            )
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .graphicsLayer {
                                        scaleX = playBtnScale
                                        scaleY = playBtnScale
                                    }
                                    .clip(CircleShape)
                                    .background(
                                        if (playerState.isPlaying) {
                                            NovaRedPrimary.copy(alpha = 0.26f)
                                        } else {
                                            Color.White.copy(alpha = 0.12f)
                                        }
                                    )
                                    .border(
                                        width = 0.75.dp,
                                        color = if (playerState.isPlaying) {
                                            NovaRedGlow.copy(alpha = 0.56f)
                                        } else {
                                            Color.White.copy(alpha = 0.22f)
                                        },
                                        shape = CircleShape
                                    )
                                    .clickable(
                                        interactionSource = playInteraction,
                                        indication = null,
                                        onClick = {
                                            performHaptic()
                                            onTogglePlayPause()
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                AnimatedContent(
                                    targetState = playerState.isPlaying,
                                    transitionSpec = {
                                        (fadeIn(tween(150)) + scaleIn(initialScale = 0.72f, animationSpec = tween(150))) togetherWith
                                            (fadeOut(tween(110)) + scaleOut(targetScale = 0.72f, animationSpec = tween(110)))
                                    },
                                    label = "lg_mini_play_morph"
                                ) { playing ->
                                    Icon(
                                        imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = if (playing) "Pause" else "Play",
                                        tint = primaryInk,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(6.dp))

                            // Right-aligned Next Track button beside Play/Pause
                            val nextInteraction = remember { MutableInteractionSource() }
                            val isNextPressed by nextInteraction.collectIsPressedAsState()
                            val nextBtnScale by animateFloatAsState(
                                targetValue = if (isNextPressed) 0.86f else 1f,
                                animationSpec = if (reducedMotion) snap() else spring(
                                    dampingRatio = Spring.DampingRatioLowBouncy,
                                    stiffness = Spring.StiffnessMedium
                                ),
                                label = "lg_mini_next_scale"
                            )
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .graphicsLayer {
                                        scaleX = nextBtnScale
                                        scaleY = nextBtnScale
                                    }
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.10f))
                                    .border(
                                        width = 0.65.dp,
                                        color = Color.White.copy(alpha = 0.20f),
                                        shape = CircleShape
                                    )
                                    .clickable(
                                        interactionSource = nextInteraction,
                                        indication = null,
                                        onClick = {
                                            performHaptic()
                                            onNext()
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SkipNext,
                                    contentDescription = "Next",
                                    tint = primaryInk,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        // Subtle inset progress filament along the bottom of the pill
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp)
                                .height(2.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.12f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(smoothProgress)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(50))
                                    .background(
                                        Brush.horizontalGradient(
                                            colors = listOf(
                                                NovaRedSecondary,
                                                NovaRedPrimary,
                                                NovaRedGlow
                                            )
                                        )
                                    )
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Minimal Apple Music–style Liquid Glass Seek Bar that expands smoothly under touch.
 */
@Composable
fun LiquidGlassSeekBar(
    progress: Float,
    isScrubbing: Boolean,
    onScrub: (Float) -> Unit,
    onScrubFinished: (Float) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = LocalArtworkPalette.current.glow
) {
    val novaColors = LocalNovaColors.current
    val reducedMotion = LocalReducedMotion.current
    val latestOnScrub by rememberUpdatedState(onScrub)
    val latestOnFinished by rememberUpdatedState(onScrubFinished)
    var lastFraction by remember { mutableFloatStateOf(progress.coerceIn(0f, 1f)) }
    val clampedProgress = progress.coerceIn(0f, 1f)

    val trackHeight by animateDpAsState(
        targetValue = if (isScrubbing) 10.dp else 5.5.dp,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.65f, stiffness = 420f),
        label = "lg_seek_height"
    )
    val thumbRadiusDp by animateDpAsState(
        targetValue = if (isScrubbing) 9.5.dp else 5.5.dp,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.65f, stiffness = 420f),
        label = "lg_seek_thumb_radius"
    )
    val thumbAlpha by animateFloatAsState(
        targetValue = if (isScrubbing) 1f else 0.76f,
        animationSpec = if (reducedMotion) snap() else tween(180),
        label = "lg_seek_thumb_alpha"
    )
    val haloAlpha by animateFloatAsState(
        targetValue = if (isScrubbing) 0.36f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(200),
        label = "lg_seek_halo_alpha"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(30.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val f = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    latestOnFinished(f)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val f = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        lastFraction = f
                        latestOnScrub(f)
                    },
                    onDragEnd = { latestOnFinished(lastFraction) },
                    onDragCancel = { latestOnFinished(lastFraction) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val f = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        lastFraction = f
                        latestOnScrub(f)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val h = trackHeight.toPx()
            val y = (size.height - h) / 2f
            val corner = CornerRadius(h / 2f, h / 2f)

            drawRoundRect(
                color = Color.White.copy(alpha = 0.18f),
                topLeft = Offset(0f, y),
                size = Size(size.width, h),
                cornerRadius = corner
            )

            val fillWidth = (clampedProgress * size.width).coerceAtLeast(h)
            if (clampedProgress > 0f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            NovaRedSecondary,
                            accentColor,
                            NovaRedGlow
                        )
                    ),
                    topLeft = Offset(0f, y),
                    size = Size(fillWidth.coerceAtMost(size.width), h),
                    cornerRadius = corner
                )
            }

            val thumbRadius = thumbRadiusDp.toPx()
            val thumbX = (clampedProgress * size.width).coerceIn(thumbRadius, size.width - thumbRadius)
            if (haloAlpha > 0.01f) {
                drawCircle(
                    color = accentColor.copy(alpha = haloAlpha),
                    radius = thumbRadius + 5.dp.toPx(),
                    center = Offset(thumbX, size.height / 2f)
                )
            }
            drawCircle(
                color = Color.White.copy(alpha = thumbAlpha),
                radius = thumbRadius,
                center = Offset(thumbX, size.height / 2f)
            )
        }
    }
}

/**
 * Translucent Frosted Optical Liquid Glass Modal Sheet with rounded glass crown and grabber pill.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiquidGlassSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalArtworkPalette.current
    val containerTint = lerp(Color(0xFA101010), palette.deepTint, 0.24f)
    val scrimTint = Color.Black.copy(alpha = 0.68f)

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = containerTint,
        scrimColor = scrimTint,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(42.dp)
                    .height(4.5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.White.copy(alpha = 0.34f))
            )
        },
        modifier = modifier,
        content = content
    )
}

/**
 * Unified Optical Liquid Glass Playback Mode Button cycling:
 * Normal (Repeat Off) -> Shuffle -> Repeat All -> Repeat One -> Smart Shuffle -> Normal.
 * Fixed outer bounds and centered icon container ensure zero layout shift or button movement across all states.
 */
@Composable
fun LiquidGlassPlaybackModeButton(
    playbackMode: PlaybackMode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp
) {
    val novaColors = LocalNovaColors.current
    val accent = MaterialTheme.colorScheme.primary
    val isLight = novaColors.isLight
    val reducedMotion = LocalReducedMotion.current
    val performHaptic = rememberNovaHaptic()
    val isActive = playbackMode.isActiveMode

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val activeFraction by animateFloatAsState(
        targetValue = if (isActive) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(220, easing = FastOutSlowInEasing),
        label = "lg_mode_active"
    )
    val pressHighlightAlpha by animateFloatAsState(
        targetValue = if (isPressed) 0.14f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(120),
        label = "lg_mode_press_alpha"
    )
    val resolvedTint by animateColorAsState(
        targetValue = when {
            playbackMode == PlaybackMode.SMART_SHUFFLE -> lerp(accent, NovaRedGlow, 0.38f)
            isActive -> lerp(accent, NovaRedGlow, 0.22f)
            else -> Color.White.copy(alpha = 0.66f)
        },
        animationSpec = if (reducedMotion) snap() else tween(200),
        label = "lg_mode_tint"
    )

    val activeTopColor = lerp(accent, NovaRedPrimary, 0.45f)
    val activeBottomColor = lerp(accent, NovaRedSecondary, 0.55f)

    val bgBrush = Brush.verticalGradient(
        colors = listOf(
            lerp(
                Color.White.copy(alpha = 0.14f),
                activeTopColor.copy(alpha = if (playbackMode == PlaybackMode.SMART_SHUFFLE) 0.38f else 0.30f),
                activeFraction
            ),
            lerp(
                novaColors.glassSurface.copy(alpha = 0.36f),
                activeBottomColor.copy(alpha = 0.24f),
                activeFraction
            )
        )
    )

    val borderBrush = Brush.linearGradient(
        colors = listOf(
            lerp(novaColors.glassBorderTop, activeTopColor.copy(alpha = 0.88f), activeFraction),
            lerp(novaColors.glassBorderBottom, activeBottomColor.copy(alpha = 0.42f), activeFraction)
        )
    )

    val animatedShadowColor by animateColorAsState(
        targetValue = if (isActive) activeTopColor.copy(alpha = 0.55f) else novaColors.glassShadow,
        animationSpec = if (reducedMotion) snap() else tween(220),
        label = "lg_mode_shadow"
    )

    // Strictly fixed-size circular glass button; only icon appearance transitions inside.
    Box(
        modifier = modifier
            .size(size)
            .shadow(
                elevation = 10.dp,
                shape = CircleShape,
                ambientColor = animatedShadowColor,
                spotColor = animatedShadowColor
            )
            .clip(CircleShape)
            .background(bgBrush)
            .drawWithContent {
                drawContent()
                if (pressHighlightAlpha > 0.005f) {
                    drawRect(Color.White.copy(alpha = pressHighlightAlpha))
                }
            }
            .border(0.85.dp, borderBrush, CircleShape)
            .semantics {
                stateDescription = playbackMode.label
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    performHaptic()
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = playbackMode,
            contentAlignment = Alignment.Center,
            transitionSpec = {
                if (reducedMotion) {
                    fadeIn(tween(80)) togetherWith fadeOut(tween(80))
                } else {
                    (fadeIn(tween(180, easing = FastOutSlowInEasing)) + scaleIn(
                        initialScale = 0.78f,
                        animationSpec = tween(180, easing = FastOutSlowInEasing)
                    )) togetherWith (fadeOut(tween(120)) + scaleOut(
                        targetScale = 0.78f,
                        animationSpec = tween(120)
                    ))
                }
            },
            label = "lg_playback_mode_icon",
            modifier = Modifier.size(24.dp)
        ) { mode ->
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                when (mode) {
                    PlaybackMode.NORMAL -> {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .drawWithContent {
                                    drawContent()
                                    val strokePx = 1.6.dp.toPx()
                                    val canvasSize = this@drawWithContent.size
                                    drawLine(
                                        color = resolvedTint,
                                        start = Offset(canvasSize.width * 0.14f, canvasSize.height * 0.16f),
                                        end = Offset(canvasSize.width * 0.86f, canvasSize.height * 0.84f),
                                        strokeWidth = strokePx,
                                        cap = androidx.compose.ui.graphics.StrokeCap.Round
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Repeat,
                                contentDescription = "Playback mode: Normal (Repeat Off)",
                                tint = resolvedTint,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    PlaybackMode.SHUFFLE -> Icon(
                        imageVector = Icons.Rounded.Shuffle,
                        contentDescription = "Playback mode: Shuffle",
                        tint = resolvedTint,
                        modifier = Modifier.size(20.dp)
                    )

                    PlaybackMode.REPEAT_ALL -> Icon(
                        imageVector = Icons.Rounded.Repeat,
                        contentDescription = "Playback mode: Repeat All",
                        tint = resolvedTint,
                        modifier = Modifier.size(20.dp)
                    )

                    PlaybackMode.REPEAT_ONE -> Icon(
                        imageVector = Icons.Rounded.RepeatOne,
                        contentDescription = "Playback mode: Repeat One",
                        tint = resolvedTint,
                        modifier = Modifier.size(20.dp)
                    )

                    PlaybackMode.SMART_SHUFFLE -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shuffle,
                            contentDescription = "Playback mode: Smart Shuffle",
                            tint = resolvedTint,
                            modifier = Modifier.size(19.dp)
                        )
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = lerp(NovaRedGlow, Color.White, 0.36f),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(10.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Floating Optical Liquid Glass Transport Controls for NowPlayingScreen.
 */
@Composable
fun LiquidGlassPlayerControls(
    isPlaying: Boolean,
    playbackMode: PlaybackMode,
    onCyclePlaybackMode: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleShuffle: (() -> Unit)? = null,
    onCycleRepeat: (() -> Unit)? = null
) {
    val accent = MaterialTheme.colorScheme.primary
    val shuffleActive = playbackMode == PlaybackMode.SHUFFLE || playbackMode == PlaybackMode.SMART_SHUFFLE
    val repeatActive = playbackMode == PlaybackMode.REPEAT_ALL || playbackMode == PlaybackMode.REPEAT_ONE
    val repeatIcon = if (playbackMode == PlaybackMode.REPEAT_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat

    val playInteraction = remember { MutableInteractionSource() }
    val isPlayPressed by playInteraction.collectIsPressedAsState()
    val playScale by animateFloatAsState(
        targetValue = if (isPlayPressed) 0.90f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "lg_play_lens_scale"
    )

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        LiquidGlassIconButton(
            icon = Icons.Rounded.Shuffle,
            contentDescription = if (playbackMode == PlaybackMode.SMART_SHUFFLE) {
                "Smart Shuffle On"
            } else if (shuffleActive) {
                "Shuffle On"
            } else {
                "Shuffle Off"
            },
            size = 44.dp,
            iconSize = 21.dp,
            active = shuffleActive,
            showDotWhenActive = true,
            onClick = onToggleShuffle ?: onCyclePlaybackMode
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            LiquidGlassIconButton(
                icon = Icons.Rounded.SkipPrevious,
                contentDescription = "Previous",
                size = 56.dp,
                iconSize = 32.dp,
                onClick = onPrevious
            )

            // Large Floating Optical Liquid Glass Play/Pause Lens
            Box(
                modifier = Modifier
                    .size(78.dp)
                    .scale(playScale)
                    .shadow(
                        elevation = 24.dp,
                        shape = CircleShape,
                        ambientColor = NovaRedPrimary.copy(alpha = 0.65f),
                        spotColor = NovaRedGlow.copy(alpha = 0.72f)
                    )
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                lerp(Color(0xFF242424), accent, 0.34f).copy(alpha = 0.94f),
                                lerp(Color(0xFF181818), NovaRedPrimary, 0.28f).copy(alpha = 0.92f),
                                lerp(Color(0xFF0C0C0C), NovaRedSecondary, 0.22f).copy(alpha = 0.95f)
                            )
                        )
                    )
                    .border(
                        width = 1.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.52f),
                                NovaRedPrimary.copy(alpha = 0.58f),
                                NovaRedSecondary.copy(alpha = 0.36f)
                            )
                        ),
                        shape = CircleShape
                    )
                    .clickable(
                        interactionSource = playInteraction,
                        indication = null,
                        onClick = onTogglePlayPause
                    ),
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                    targetState = isPlaying,
                    transitionSpec = {
                        (fadeIn(tween(160)) + scaleIn(initialScale = 0.72f, animationSpec = tween(160))) togetherWith
                            (fadeOut(tween(120)) + scaleOut(targetScale = 0.72f, animationSpec = tween(120)))
                    },
                    label = "lg_play_pause_morph"
                ) { playing ->
                    Icon(
                        imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playing) "Pause" else "Play",
                        tint = Color.White,
                        modifier = Modifier.size(42.dp)
                    )
                }
            }

            LiquidGlassIconButton(
                icon = Icons.Rounded.SkipNext,
                contentDescription = "Next",
                size = 56.dp,
                iconSize = 32.dp,
                onClick = onNext
            )
        }

        LiquidGlassIconButton(
            icon = repeatIcon,
            contentDescription = when (playbackMode) {
                PlaybackMode.REPEAT_ONE -> "Repeat One"
                PlaybackMode.REPEAT_ALL -> "Repeat All"
                else -> "Repeat Off"
            },
            size = 44.dp,
            iconSize = 21.dp,
            active = repeatActive,
            showDotWhenActive = true,
            onClick = onCycleRepeat ?: onCyclePlaybackMode
        )
    }
}

/**
 * Frosted Liquid Glass Search Bar supporting both interactive text entry and launcher mode.
 */
@Composable
fun LiquidGlassSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String = "Search songs, albums, artists...",
    modifier: Modifier = Modifier,
    readOnlyOnClick: (() -> Unit)? = null
) {
    val accent = MaterialTheme.colorScheme.primary
    val textColor = MaterialTheme.colorScheme.onSurface
    val hintColor = MaterialTheme.colorScheme.onSurfaceVariant

    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        elevation = 10.dp,
        highlighted = query.isNotEmpty(),
        onClick = readOnlyOnClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = "Search",
                tint = accent,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (readOnlyOnClick != null) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = hintColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = MaterialTheme.typography.bodyLarge,
                            color = hintColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = textColor),
                        cursorBrush = SolidColor(accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions.Default,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            if (readOnlyOnClick == null && query.isNotEmpty()) {
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
                        .clickable { onQueryChange("") },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Clear,
                        contentDescription = "Clear",
                        tint = textColor,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}
