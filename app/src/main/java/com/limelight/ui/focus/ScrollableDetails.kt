package com.limelight.ui.focus

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** A long description is a D-pad stop only while it has more than one screen of text. */
@Composable
fun Modifier.scrollableDetails(hub: FocusHub, key: String, scope: String): Modifier {
    val scroll = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    return focusTarget(hub, key, scope, radius = 12.dp, role = null, clickable = false,
        enabled = scroll.canScrollForward || scroll.canScrollBackward,
        override = { nav ->
            val direction = when {
                nav == Nav.Up && scroll.canScrollBackward -> -1
                nav == Nav.Down && scroll.canScrollForward -> 1
                else -> 0
            }
            if (direction == 0) null else {
                coroutineScope.launch { scroll.scrollBy(direction * scroll.viewportSize * .75f) }
                key
            }
        }) {}.verticalScroll(scroll)
}
