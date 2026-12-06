package com.limelight.ui.library

import android.content.Intent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.ui.glass.LocalBackdrop
import com.limelight.ui.glass.libraryGlass
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Springs
import com.limelight.ui.theme.Type

/** What the library asks of its activity. */
interface LibraryActions {
    fun launch(intent: Intent)
    fun launchPreparedStream(intent: Intent)
    fun openSettings()
    fun openHelp()
    fun openEolFaq()
    fun onSearchInputFocused()
}

/** The hint bar: 48 dp glass at the top centre, gone after 2.4 s. */
@Composable
internal fun HintBar(text: String?, insetTop: Dp) {
    val motion = LocalMotion.current
    val backdrop = LocalBackdrop.current
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    val v by animateFloatAsState(if (text != null) 1f else 0f, motion.spring(Springs.CoverLift), label = "hint")
    if (v < 0.01f && text == null) return
    Box(Modifier.fillMaxWidth().padding(top = insetTop + 26.dp), contentAlignment = Alignment.TopCenter) {
        Box(
            Modifier
                .graphicsLayer {
                    alpha = v.coerceIn(0f, 1f)
                    translationY = (1f - v) * -14.dp.toPx()
                    scaleX = 0.94f + 0.06f * v
                    scaleY = scaleX
                }
                .height(48.dp)
                .libraryGlass(backdrop, radius = { 24.dp })
                .padding(horizontal = 22.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(last, style = Type.style(15.sp, androidx.compose.ui.text.font.FontWeight.Medium, onGlass = true), maxLines = 2)
        }
    }
}
