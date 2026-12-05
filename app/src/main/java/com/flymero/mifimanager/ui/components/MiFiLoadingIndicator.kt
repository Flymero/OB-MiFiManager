package com.flymero.mifimanager.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Keeps the existing page loader footprint while using the official expressive animation. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MiFiLoadingIndicator(modifier: Modifier = Modifier) {
    LoadingIndicator(
        modifier = modifier
            .size(40.dp)
            .semantics { contentDescription = "正在加载" }
    )
}
