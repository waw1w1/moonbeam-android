package com.limelight.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.ui.focus.FocusHub
import com.limelight.ui.focus.focusTarget
import com.limelight.ui.focus.scrollableDetails
import com.limelight.ui.glass.Icon
import com.limelight.ui.glass.LineIcon
import com.limelight.ui.theme.pageTransition
import com.limelight.ui.theme.Palette
import com.limelight.ui.theme.Type

@Composable
fun SettleIn(key: Any, order: Int, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.pageTransition(key, order), content = content)
}

/** Title line of a panel page, with a back button on sub-pages. */
@Composable
fun PanelHeader(
    hub: FocusHub,
    scope: String,
    title: String,
    subtitle: String?,
    backKey: Any?,
    backLabel: String,
    onBack: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = if (backKey != null) 0.dp else 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (backKey != null) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .focusTarget(hub, backKey, scope, radius = 24.dp, onActivate = onBack)
                    .semantics { contentDescription = backLabel },
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Icon.ChevronLeft, color = Palette.Ink)
            }
        }
        Column(Modifier.padding(vertical = 6.dp)) {
            BasicText(title, style = Type.style(17.sp, FontWeight.Bold, onGlass = true), maxLines = 2)
            if (subtitle != null) BasicText(subtitle, style = Type.Small, maxLines = 2)
        }
    }
}

/** Section title inside a panel (e.g.「即时生效」). */
@Composable
fun PanelSection(text: String) {
    BasicText(text, style = Type.style(15.sp, FontWeight.Bold), modifier = Modifier.padding(start = 8.dp, top = 10.dp, bottom = 2.dp))
}

/** Free text inside a panel, such as host details or a test result. */
@Composable
fun PanelText(text: String, hub: FocusHub, scope: String, mono: Boolean = false, maxHeight: Dp = 360.dp) {
    BasicText(
        text.trim(),
        style = Type.style(if (mono) 13.sp else 14.sp, color = Palette.Ink2, lineHeight = 20.sp, tabular = true)
            .let { if (mono) it.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace) else it },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .scrollableDetails(hub, "$scope:detailText", scope)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

@Composable
fun PanelSpacer(h: Dp = 4.dp) = Spacer(Modifier.height(h).width(1.dp))
