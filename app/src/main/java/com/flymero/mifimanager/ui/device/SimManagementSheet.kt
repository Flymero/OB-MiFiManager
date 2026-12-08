package com.flymero.mifimanager.ui.device

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flymero.mifimanager.data.model.SimInfo
import com.flymero.mifimanager.ui.theme.SheetSystemBarsEffect
import com.flymero.mifimanager.ui.components.MiFiLoadingIndicator
import com.flymero.mifimanager.ui.theme.mifiFastEffectsSpec

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SimManagementSheet(
    simInfo: SimInfo,
    homepageNetworkName: String,
    enabled: Boolean,
    pendingSimId: String?,
    onDismissRequest: () -> Unit,
    onSwitchSim: (String) -> Unit
) {
    val options = simSelectionOptions(simInfo, homepageNetworkName)
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        )
    ) {
        SheetSystemBarsEffect()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "SIM 卡管理",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "选择智能选网或指定 SIM 卡",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                options.forEach { option ->
                    SimSelectionRow(
                        option = option,
                        enabled = enabled,
                        pending = pendingSimId == option.id,
                        onClick = { onSwitchSim(option.id) }
                    )
                }
            }
            if (simInfo.simList.isEmpty()) {
                Text(
                    text = "暂未读取到 SIM 卡信息",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = "切换 SIM 会短暂断网",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SimSelectionRow(
    option: SimSelectionOption,
    enabled: Boolean,
    pending: Boolean,
    onClick: () -> Unit
) {
    // Chinese status text has taller fallback metrics than a Latin slot name.
    // Reserve the same font-scaled subtitle height before and after a SIM becomes active.
    val subtitleMinHeight = with(LocalDensity.current) { 20.sp.toDp() }
    val containerColor by animateColorAsState(
        targetValue = if (option.selected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow,
        animationSpec = mifiFastEffectsSpec(),
        label = "sim-selection-container"
    )
    val contentColor = when {
        !option.available -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        option.selected -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = option.selected,
                enabled = enabled && option.available && !option.selected,
                role = Role.RadioButton,
                onClick = onClick
            )
            .semantics {
                if (pending) stateDescription = "正在切换"
            },
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        contentColor = contentColor
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 80.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = if (option.id == SMART_SIM_SELECTION_ID) Icons.Default.AutoMode else Icons.Default.SimCard,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = option.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = option.subtitle,
                    modifier = Modifier.heightIn(min = subtitleMinHeight),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (option.available) MaterialTheme.colorScheme.onSurfaceVariant else contentColor
                )
                if (option.iccid.isNotBlank()) {
                    Text(
                        text = "ICCID: ${option.iccid}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (option.available) MaterialTheme.colorScheme.onSurfaceVariant else contentColor
                    )
                }
            }
            // Keep an identical centered action slot for idle, pending and selected states.
            // No TextButton/Crossfade layout or font-weight changes when switching finishes.
            Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                when {
                    pending -> MiFiLoadingIndicator(modifier = Modifier.size(24.dp))
                    option.selected -> Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}
