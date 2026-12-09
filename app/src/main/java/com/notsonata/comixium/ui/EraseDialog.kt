package com.notsonata.comixium.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notsonata.comixium.ui.icons.Lucide
import com.notsonata.comixium.ui.theme.LocalComixColors
import com.notsonata.comixium.ui.theme.Poppins
import kotlin.math.roundToInt

/**
 * "Are you sure?" for erasing what can't be had back (spice data, downloads): what goes, then a
 * slider dragged all the way across to go ahead, so a stray tap can't do it. Cancel, Back or a tap
 * outside leave everything as it is.
 */
@Composable
internal fun EraseDialog(title: String, text: String, slideLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val c = LocalComixColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = { Text(title, style = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = c.textEmphasis) },
        text = { EraseBody(text, slideLabel) { onDismiss(); onConfirm() } },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = c.text2) } },
    )
}

@Composable
internal fun EraseBody(text: String, slideLabel: String, onConfirm: () -> Unit) {
    val c = LocalComixColors.current
    Column {
        Text(text, style = TextStyle(fontFamily = Poppins, fontSize = 13.sp), color = c.text2)
        Spacer(Modifier.height(18.dp))
        SlideToConfirm(slideLabel, onConfirm)
    }
}

/**
 * A track with a handle: dragged to the end, [onConfirm] runs (once); let go before, it slides back.
 * For TalkBack, the track is one control that does it on a double tap ([slideLabel] names it).
 */
@Composable
internal fun SlideToConfirm(slideLabel: String, onConfirm: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalComixColors.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val height = 52.dp
    val handle = 44.dp
    val handlePx = with(density) { handle.toPx() }
    val inset = with(density) { 4.dp.toPx() }
    var widthPx by remember { mutableIntStateOf(0) }
    val travel = (widthPx - handlePx - 2 * inset).coerceAtLeast(1f)
    // Where the handle is: moved with the finger as it goes (not later), so letting go sees the
    // last move; only the slide back (or the last bit to the end) is animated.
    var pos by remember { mutableFloatStateOf(0f) }
    var done by remember { mutableStateOf(false) }
    val finish = {
        if (!done) {
            done = true
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onConfirm()
        }
    }
    val progress = (pos / travel).coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(c.surface2)
            .onSizeChanged { widthPx = it.width }
            .testTag("slide-to-confirm")
            .semantics(mergeDescendants = true) {
                contentDescription = slideLabel
                onClick(label = slideLabel) { finish(); true }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // The part slid over fills in.
        Box(
            Modifier.fillMaxHeight()
                .width(with(density) { (pos + handlePx + 2 * inset).toDp() })
                .clip(RoundedCornerShape(height / 2))
                .background(c.danger.copy(alpha = 0.18f + 0.22f * progress)),
        )
        Text(
            slideLabel,
            Modifier.fillMaxWidth().padding(start = handle + 12.dp, end = 12.dp).alpha(1f - progress),
            style = TextStyle(fontFamily = Poppins, fontSize = 14.sp, fontWeight = FontWeight.Medium),
            color = c.text2,
            textAlign = TextAlign.Center,
        )
        Box(
            Modifier
                .offset { IntOffset((inset + pos).roundToInt(), 0) }
                .size(handle)
                .clip(CircleShape)
                .background(c.danger)
                .draggable(
                    orientation = Orientation.Horizontal,
                    enabled = !done,
                    state = rememberDraggableState { delta -> if (!done) pos = (pos + delta).coerceIn(0f, travel) },
                    onDragStopped = {
                        if (pos >= travel * 0.92f) {
                            finish()
                            animate(pos, travel, animationSpec = tween(90)) { v, _ -> pos = v }
                        } else {
                            animate(pos, 0f, animationSpec = tween(220)) { v, _ -> pos = v }
                        }
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (progress > 0.92f) Lucide.Trash else Lucide.ChevronRight, null, tint = c.bg, modifier = Modifier.size(20.dp))
        }
    }
}
