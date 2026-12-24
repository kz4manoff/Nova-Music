package com.novamusic.player.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Material AlertDialog with NOVA glass styling; behaviour (back, focus, keyboard) is unchanged. */
@Composable
fun NovaAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(28.dp)
    val blurred = rememberWindowBlurAvailable()
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            GlassWindowBlur()
            confirmButton()
        },
        modifier = modifier.border(1.dp, Color.White.copy(alpha = 0.18f), shape),
        dismissButton = dismissButton,
        title = title,
        text = text,
        shape = shape,
        containerColor = Color(0xFF17171A).copy(alpha = if (blurred) 0.72f else 0.98f),
        tonalElevation = 0.dp
    )
}
