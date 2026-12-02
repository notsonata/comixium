package com.notsonata.comixium.ui

import android.graphics.BitmapFactory
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notsonata.comixium.ui.icons.Lucide
import com.notsonata.comixium.ui.theme.LocalComixColors
import com.notsonata.comixium.ui.theme.Poppins
import com.notsonata.comixium.web.Downloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the viewer shows: an image's address, what it's of, and the cookies to fetch it with. */
data class ImageView(val url: String, val title: String, val caption: String, val cookies: String?)

private class Loaded(val bitmap: ImageBitmap, val bytes: ByteArray, val mime: String)

/**
 * A series cover full size, over everything: pinch or double tap to zoom, drag to look around,
 * tap to hide the bars; Save and Share. Drawn in the app's own window (not a dialog), so spice
 * mode's screenshot blocking covers it too.
 */
@Composable
fun ImageViewer(view: ImageView, userAgent: String?, onClose: () -> Unit) {
    val c = LocalComixColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onClose)

    val loaded by produceState<Result<Loaded>?>(null, view.url) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val (bytes, mime) = Downloads.fetch(view.url, userAgent, view.cookies)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?: error("not an image")
                Loaded(bmp.asImageBitmap(), bytes, mime)
            }
        }
    }
    var chrome by remember { mutableStateOf(true) }
    val baseName = listOf(view.title, view.caption).filter { it.isNotBlank() }.joinToString(" ")
        .replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().take(60).ifBlank { "comixium-cover" }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            // Touches stay in the viewer (nothing reaches the page underneath).
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        val result = loaded
        val image = result?.getOrNull()
        when {
            result == null -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), color = c.accent, strokeWidth = 2.dp)
            image == null -> Text(
                "Couldn't load the image",
                style = TextStyle(fontFamily = Poppins, fontSize = 14.sp), color = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.align(Alignment.Center),
            )
            else -> ZoomableImage(image.bitmap, onTap = { chrome = !chrome })
        }

        AnimatedVisibility(chrome, enter = fadeIn(tween(120)), exit = fadeOut(tween(120)), modifier = Modifier.align(Alignment.TopCenter)) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).windowInsetsPadding(WindowInsets.systemBars)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) { Icon(Lucide.X, "Close", tint = Color.White, modifier = Modifier.size(22.dp)) }
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    if (view.title.isNotBlank()) Text(
                        view.title, style = TextStyle(fontFamily = Poppins, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                        color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (view.caption.isNotBlank()) Text(
                        view.caption, style = TextStyle(fontFamily = Poppins, fontSize = 12.sp),
                        color = Color.White.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (image != null) {
            AnimatedVisibility(chrome, enter = fadeIn(tween(120)), exit = fadeOut(tween(120)), modifier = Modifier.align(Alignment.BottomCenter)) {
                Row(
                    Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).windowInsetsPadding(WindowInsets.systemBars)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                ) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ViewerButton(Lucide.Download, "Save") {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { Downloads.saveImage(context, image.bytes, image.mime, baseName) }
                                Toast.makeText(context, if (ok) "Saved to Pictures/Comixium" else "Couldn't save the image", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    ViewerButton(Lucide.Share, "Share") { Downloads.shareImage(context, image.bytes, image.mime, baseName) }
                }
            }
        }
    }
}

@Composable
private fun ViewerButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.14f)).clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = TextStyle(fontFamily = Poppins, fontSize = 14.sp, fontWeight = FontWeight.Medium), color = Color.White)
    }
}

/** The image fitted to the screen; pinch (1x to 5x) and double tap zoom about the fingers, drag pans within its edges. */
@Composable
private fun ZoomableImage(bitmap: ImageBitmap, onTap: () -> Unit) {
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val fit = minOf(w / bitmap.width, h / bitmap.height)
        val fitW = bitmap.width * fit
        val fitH = bitmap.height * fit
        val center = Offset(w / 2, h / 2)
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        val anim = remember { Animatable(0f) }

        fun clamp(o: Offset, s: Float): Offset {
            val mx = ((fitW * s - w) / 2).coerceAtLeast(0f)
            val my = ((fitH * s - h) / 2).coerceAtLeast(0f)
            return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
        }
        // Zooming by [z] about the point [at] keeps the spot under it in place.
        fun zoomAbout(at: Offset, z: Float, from: Offset, fromScale: Float): Pair<Float, Offset> {
            val s = (fromScale * z).coerceIn(1f, 5f)
            val k = s / fromScale
            return s to clamp((at - center) * (1 - k) + from * k, s)
        }

        Image(
            bitmap, null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = { p ->
                            val startScale = scale
                            val startOffset = offset
                            val (endScale, endOffset) = if (startScale > 1.05f) 1f to Offset.Zero else zoomAbout(p, 2.5f, Offset.Zero, 1f)
                            scope.launch {
                                anim.snapTo(0f)
                                anim.animateTo(1f, tween(200)) {
                                    scale = startScale + (endScale - startScale) * value
                                    offset = startOffset + (endOffset - startOffset) * value
                                }
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val (s, o) = zoomAbout(centroid, zoom, offset, scale)
                        scale = s
                        offset = clamp(o + pan, s)
                    }
                }
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        )
    }
}
