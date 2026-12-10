package com.notsonata.comixium.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notsonata.comixium.ui.icons.ComixiumWordmark
import com.notsonata.comixium.ui.icons.Lucide
import com.notsonata.comixium.ui.theme.LocalComixColors
import com.notsonata.comixium.ui.theme.Poppins
import com.notsonata.comixium.web.AuthState

/**
 * Native replacement for the site's sticky header: same height (56dp), colours and icon style,
 * but with Android back navigation and actions wired to native screens.
 */
@Composable
fun ComixTopBar(
    title: String,
    showBack: Boolean,
    showBrand: Boolean,
    auth: AuthState,
    onBack: () -> Unit,
    /** Null hides the search icon (e.g. on Browse, which has its own search box). */
    onSearch: (() -> Unit)?,
    onLogin: () -> Unit,
    onNotifications: () -> Unit,
    /** Shown on series pages. */
    onShare: (() -> Unit)? = null,
    /** Sections shown in place of the title (the Library tab: Library / Downloaded). */
    sections: List<String>? = null,
    selectedSection: Int = 0,
    onSection: (Int) -> Unit = {},
    /** Spice mode is on: a "Spice" tag beside the actions. */
    spiceOn: Boolean = false,
    /** Spice entries sync to MangaBaka by themselves: the tag says so. */
    spiceSync: Boolean = false,
    /** The top bar's spice switch (a spice setting), or null for none. */
    onSpiceToggle: (() -> Unit)? = null,
    /** False hides Log in, the bell and the account icon (spice mode's private reading). */
    accountControls: Boolean = true,
) {
    val c = LocalComixColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(c.bg)
            .windowInsetsPadding(WindowInsets.statusBars)
            .height(56.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showBack) {
            BarIcon(Lucide.ArrowLeft, "Back", onBack)
        } else {
            Spacer(Modifier.width(12.dp))
        }
        // Title changes crossfade quickly instead of popping.
        if (sections != null && !showBack) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                sections.forEachIndexed { i, label ->
                    val on = i == selectedSection
                    Box(
                        Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (on) c.surface2 else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable { onSection(i) }
                            .semantics { selected = on; role = Role.Tab }
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = TextStyle(fontFamily = Poppins, fontWeight = FontWeight.SemiBold, fontSize = if (on) 16.sp else 15.sp),
                            color = if (on) c.textEmphasis else c.text3,
                            maxLines = 1,
                        )
                    }
                }
            }
        } else AnimatedContent(
            targetState = if (showBrand && !showBack) null else title,
            transitionSpec = { fadeIn(tween(140, delayMillis = 40)) togetherWith fadeOut(tween(90)) },
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier.weight(1f),
            label = "top-bar-title",
        ) { shownTitle ->
            if (shownTitle == null) {
                ComixiumWordmark(height = 24.dp)
            } else {
                Text(
                    shownTitle,
                    style = TextStyle(fontFamily = Poppins, fontWeight = FontWeight.SemiBold, fontSize = 17.sp),
                    color = c.textEmphasis,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = if (showBack) 4.dp else 0.dp),
                )
            }
        }
        // The actions sit close together (compact 40dp buttons); the account is in More.
        Row(horizontalArrangement = Arrangement.spacedBy(0.dp), verticalAlignment = Alignment.CenterVertically) {
            if (spiceOn) SpiceTag(onSpiceToggle, syncing = spiceSync)
            else if (onSpiceToggle != null) ActionIcon(Lucide.Flame, "Turn on spice mode", onSpiceToggle)
            if (onSearch != null) ActionIcon(Lucide.Search, "Search", onSearch)
            if (onShare != null) ActionIcon(Lucide.Share, "Share", onShare)
            if (!accountControls) Spacer(Modifier.width(8.dp))
            else when (auth) {
                AuthState.LOGGED_IN -> {
                    ActionIcon(Lucide.Bell, "Notifications", onNotifications)
                    Spacer(Modifier.width(8.dp))
                }
                else -> {
                    Spacer(Modifier.width(4.dp))
                    Button(
                        onClick = onLogin,
                        shape = RoundedCornerShape(6.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.accentInk),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("Log in", style = TextStyle(fontFamily = Poppins, fontWeight = FontWeight.SemiBold, fontSize = 13.sp))
                    }
                    Spacer(Modifier.width(8.dp))
                }
            }
        }
    }
}

/** An action on the right of the top bar: a 40dp button, so the actions sit close together. */
@Composable
private fun ActionIcon(icon: ImageVector, description: String, onClick: () -> Unit) {
    val c = LocalComixColors.current
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = description; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = c.text2, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun BarIcon(icon: ImageVector, description: String, onClick: () -> Unit) {
    val c = LocalComixColors.current
    IconButton(onClick = onClick) {
        Icon(icon, contentDescription = description, tint = c.text2, modifier = Modifier.size(20.dp))
    }
}
