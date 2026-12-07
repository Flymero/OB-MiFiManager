package com.flymero.mifimanager.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/** Keeps each action's size and accessible label while its request is being confirmed. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MiFiActionContent(
    loading: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    Box(
        modifier = modifier.semantics {
            if (loading) {
                stateDescription = "正在处理"
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            }
        },
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.heightIn(min = 24.dp).alpha(if (loading) 0f else 1f),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
        if (loading) {
            LoadingIndicator(
                modifier = Modifier.size(24.dp).clearAndSetSemantics { },
                color = LocalContentColor.current
            )
        }
    }
}

/** A switch keeps its footprint and checked state while showing pending work. */
@Composable
fun MiFiActionSwitch(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    loading: Boolean,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    MiFiSwitch(
        label = label,
        checked = checked,
        onCheckedChange = onCheckedChange,
        loading = loading,
        enabled = enabled,
        modifier = modifier
    )
}
