package com.flymero.mifimanager.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription

/** Uses the Material switch's state, touch target and motion with a consistent thumb. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MiFiSwitch(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled && !loading,
        modifier = modifier.semantics {
            contentDescription = label
            if (loading) {
                stateDescription = "正在处理"
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            }
        },
        thumbContent = {
            if (loading) {
                LoadingIndicator(
                    modifier = Modifier.size(SwitchDefaults.IconSize).clearAndSetSemantics { },
                    color = LocalContentColor.current
                )
            } else {
                Icon(
                    imageVector = if (checked) Icons.Default.Check else Icons.Default.Close,
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize)
                )
            }
        }
    )
}
