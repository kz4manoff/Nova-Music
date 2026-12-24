package com.novamusic.player.ui.components

import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider

/**
 * NOVA Liquid Glass.
 *
 * A [GlassBackdropState] records the content that sits behind floating glass. Each glass
 * surface redraws that recording, offset to its own position and blurred.
 * Live blur needs Android 12 (API 31). Older versions get a darker, near-opaque tint.
 *
 * A glass surface must never be a descendant of the source it samples.
 */
@Stable
class GlassBackdropState(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

val LocalGlassBackdrop = compositionLocalOf<GlassBackdropState?> { null }

private val supportsLiveBlur: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

private val GlassTint = Color(0xFF141416)

@Composable
fun rememberGlassBackdropState(): GlassBackdropState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdropState(layer) }
}

fun Modifier.glassBackdropSource(state: GlassBackdropState): Modifier =
    this
        .onGloballyPositioned { state.origin = it.positionInRoot() }
        .drawWithContent {
            if (supportsLiveBlur) {
                state.layer.record { this@drawWithContent.drawContent() }
                drawLayer(state.layer)
            } else {
                drawContent()
            }
        }

/** Layered glass material: shadows, live blur, dark tint, top reflection and white rim. */
@Composable
fun Modifier.novaGlass(
    shape: Shape,
    backdrop: GlassBackdropState? = LocalGlassBackdrop.current,
    tintAlpha: Float = 0.50f,
    elevation: Dp = 20.dp
): Modifier {
    val blurLayer = rememberGraphicsLayer()
    var origin by remember { mutableStateOf(Offset.Zero) }
    val radiusPx = with(LocalDensity.current) {
        (28.dp * LocalBlurIntensity.current.coerceIn(0.3f, 1.5f)).toPx()
    }
    val base = MaterialTheme.colorScheme.background
    val live = backdrop != null && supportsLiveBlur

    return this
        .shadow(elevation, shape, ambientColor = Color.Black, spotColor = Color.Black)
        .shadow(3.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
        .clip(shape)
        .onGloballyPositioned { origin = it.positionInRoot() }
        .drawBehind {
            if (backdrop != null && live) {
                val shift = backdrop.origin - origin
                blurLayer.renderEffect = BlurEffect(radiusPx, radiusPx, TileMode.Clamp)
                blurLayer.record {
                    drawRect(base)
                    translate(shift.x, shift.y) { drawLayer(backdrop.layer) }
                }
                drawLayer(blurLayer)
            }
            drawRect(GlassTint.copy(alpha = if (live) tintAlpha else 0.94f))
            drawRect(
                Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.14f), Color.Transparent),
                    startY = 0f,
                    endY = size.height * 0.45f
                )
            )
            drawRect(
                Brush.linearGradient(
                    colors = listOf(Color.White.copy(alpha = 0.08f), Color.Transparent),
                    start = Offset.Zero,
                    end = Offset(size.width * 0.55f, size.height)
                )
            )
        }
        .border(
            width = 1.dp,
            brush = Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = 0.34f),
                    Color.White.copy(alpha = 0.07f),
                    Color.White.copy(alpha = 0.16f)
                )
            ),
            shape = shape
        )
}

/** True when the system will blur behind a dialog window (it can be off, e.g. battery saver). */
@Composable
fun rememberWindowBlurAvailable(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true
    }
}

/** Call from inside dialog or sheet content to blur everything behind that window. */
@Composable
fun GlassWindowBlur(radius: Dp = 28.dp) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val view = LocalView.current
    val radiusPx = with(LocalDensity.current) { radius.roundToPx() }
    DisposableEffect(view, radiusPx) {
        var node: Any? = view
        while (node != null && node !is DialogWindowProvider) {
            node = (node as? View)?.parent
        }
        (node as? DialogWindowProvider)?.window?.let { window ->
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            val params = window.attributes
            params.blurBehindRadius = radiusPx
            window.attributes = params
        }
        onDispose { }
    }
}
