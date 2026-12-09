package com.notsonata.comixium.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notsonata.comixium.ui.icons.Lucide
import com.notsonata.comixium.ui.theme.LocalComixColors
import com.notsonata.comixium.ui.theme.Poppins
import com.notsonata.comixium.web.Domains

/** Building blocks shared by the More and Settings screens. */

@Composable
internal fun Section(label: String, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalComixColors.current
    SectionLabel(label, Modifier.padding(start = 4.dp, top = 16.dp, bottom = 8.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surface), content = content)
}

@Composable
internal fun LinkRow(
    icon: ImageVector,
    label: String,
    subtitle: String? = null,
    accent: Boolean = false,
    danger: Boolean = false,
    chevron: Boolean = true,
    onClick: () -> Unit,
) {
    val c = LocalComixColors.current
    val tint = when {
        danger -> c.danger
        accent -> c.accent
        else -> c.text2
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, tint)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = TextStyle(fontFamily = Poppins, fontSize = 14.sp, fontWeight = FontWeight.Medium),
                color = if (danger) c.danger else if (accent) c.accent else c.textEmphasis,
            )
            if (subtitle != null) {
                Text(subtitle, style = TextStyle(fontFamily = Poppins, fontSize = 12.sp), color = c.text3)
            }
        }
        if (chevron) Icon(Lucide.ChevronRight, null, tint = c.text4, modifier = Modifier.size(16.dp))
    }
}

@Composable
internal fun ToggleRow(icon: ImageVector, label: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val c = LocalComixColors.current
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.alpha(if (enabled) 1f else 0.5f)
            .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, c.text2)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = TextStyle(fontFamily = Poppins, fontSize = 14.sp, fontWeight = FontWeight.Medium), color = c.textEmphasis)
            Text(subtitle, style = TextStyle(fontFamily = Poppins, fontSize = 12.sp), color = c.text3)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = c.accentInk,
                checkedTrackColor = c.accent,
                uncheckedThumbColor = c.text3,
                uncheckedTrackColor = c.surface2,
                uncheckedBorderColor = c.surface3,
            ),
        )
    }
}

/** What the domain picker shows (see [com.notsonata.comixium.web.Domains]). */
data class DomainChoices(
    val current: String,
    val active: List<String>,
    val reach: Map<String, Domains.Reach> = emptyMap(),
    /** When mycomix.info was last read; 0 = the list built into the app. */
    val checkedAt: Long = 0L,
    val checking: Boolean = false,
)

/** comix's domains to choose from, each with whether it answers. */
@Composable
internal fun DomainPicker(choices: DomainChoices, onDomain: (String) -> Unit, onCheck: () -> Unit) {
    val c = LocalComixColors.current
    val small = TextStyle(fontFamily = Poppins, fontSize = 12.sp)
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Lucide.Globe, c.text2)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Domain", style = TextStyle(fontFamily = Poppins, fontSize = 14.sp, fontWeight = FontWeight.Medium), color = c.textEmphasis)
                Text("The ones comix lists at mycomix.info. Your settings and history come along when you switch.", style = small, color = c.text3)
            }
        }
        Spacer(Modifier.height(6.dp))
        choices.active.forEach { d ->
            val on = d == choices.current
            val pick = { if (!on) onDomain(d) }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = pick)
                    .semantics { role = Role.RadioButton; selected = on }.heightIn(min = 44.dp).padding(start = 32.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = on, onClick = pick, colors = RadioButtonDefaults.colors(selectedColor = c.accent, unselectedColor = c.text3))
                Text(
                    d,
                    Modifier.weight(1f),
                    style = TextStyle(fontFamily = Poppins, fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (on) c.textEmphasis else c.text2,
                )
                reachText(choices.reach[d])?.let { (text, good) -> Text(text, style = small, color = if (good) c.text3 else c.danger) }
            }
        }
        Row(
            Modifier.padding(start = 44.dp, top = 2.dp).clip(RoundedCornerShape(6.dp))
                .clickable(enabled = !choices.checking, onClick = onCheck).padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Lucide.Refresh, null, tint = c.text3, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            val listAge = if (choices.checkedAt == 0L) "list from this version" else "list from ${ago(choices.checkedAt)}"
            Text(if (choices.checking) "Checking mycomix.info…" else "Check again · $listAge", style = small, color = c.text3)
        }
        Text(
            "comix may ask you to log in again on a domain you haven't used.",
            Modifier.padding(start = 48.dp, top = 2.dp),
            style = small, color = c.text3,
        )
    }
}

/** A domain's state for the picker: the text, and whether it's good news. */
private fun reachText(r: Domains.Reach?): Pair<String, Boolean>? = when (r) {
    null -> null
    Domains.Reach.Checking -> "Checking…" to true
    is Domains.Reach.Ok -> "Works · ${r.ms} ms" to true
    Domains.Reach.Moving -> "Being closed" to false
    Domains.Reach.Down -> "Not reachable" to false
}

private fun ago(at: Long): String {
    val min = ((System.currentTimeMillis() - at) / 60_000).coerceAtLeast(0)
    return when {
        min < 1 -> "just now"
        min < 60 -> "$min min ago"
        min < 48 * 60 -> "${min / 60} h ago"
        else -> "${min / (24 * 60)} days ago"
    }
}

@Composable
internal fun IconBadge(icon: ImageVector, tint: Color) {
    val c = LocalComixColors.current
    Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(c.surface2), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
    }
}
