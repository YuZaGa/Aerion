package app.aerion.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.aerion.ui.theme.AerionColors

/**
 * Constrains secondary screens to a comfortable reading width on tablets and
 * desktop-class devices while keeping the same gutter on phones.
 */
@Composable
fun AerionPageFrame(
    maxWidth: Dp = 980.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AerionColors.Background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = maxWidth)
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            content = content
        )
    }
}

/** Vertically scrolling page with the standard Aerion width and card spacing. */
@Composable
fun AerionScrollPage(
    maxWidth: Dp = 980.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    AerionPageFrame(maxWidth = maxWidth) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content
        )
    }
}
