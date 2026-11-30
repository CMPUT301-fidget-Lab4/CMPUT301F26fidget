package com.example.myapplication.frontEnd.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shares spacing and width constraints across adaptive Compose screens.
 *
 * @property FormWidth Maximum width for single-form content.
 * @property TwoColumnWidth Width at which supported layouts can render two columns.
 * @property ContentWidth Default maximum reading width for [AdaptiveContent].
 */
internal object AppLayout {
    val Small = 8.dp
    val Medium = 16.dp
    val Large = 24.dp
    val FormWidth = 560.dp
    val TwoColumnWidth = 600.dp
    val ContentWidth = 720.dp
}

/**
 * Centers screen content horizontally at a shared maximum reading width.
 *
 * @param modifier Constraints and insets applied to the outer container.
 * @param maxWidth Width cap for the centered content. The caller owns scrolling.
 */
@Composable
internal fun AdaptiveContent(
    modifier: Modifier = Modifier,
    maxWidth: Dp = AppLayout.ContentWidth,
    content: @Composable () -> Unit
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = maxWidth).fillMaxSize()) {
            content()
        }
    }
}
