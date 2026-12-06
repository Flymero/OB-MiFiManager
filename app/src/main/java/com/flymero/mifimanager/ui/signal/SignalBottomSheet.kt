package com.flymero.mifimanager.ui.signal

import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.flymero.mifimanager.ui.components.ExpressiveRefreshBox
import com.flymero.mifimanager.ui.components.PageActivityEffect
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SignalBottomSheet(onDismiss: () -> Unit, viewModel: SignalViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val sheet = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    val scope = rememberCoroutineScope()
    PageActivityEffect(onActive = viewModel::setActive)
    val close: () -> Unit = { scope.launch { sheet.hide(); onDismiss() } }
    val expanded = sheet.currentValue == SheetValue.Expanded
    val dragThreshold = with(LocalDensity.current) { 30.dp.toPx() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        modifier = Modifier.fillMaxHeight(),
        containerColor = MaterialTheme.colorScheme.surface,
        // Content pulls refresh ONLY at full expansion. The handle owns collapse in that state.
        sheetGesturesEnabled = !expanded,
        dragHandle = {
            Box(
                Modifier.fillMaxWidth().height(48.dp).semantics {
                    contentDescription = "信号详情拖动把手"
                    if (expanded) collapse("收起信号详情") { scope.launch { sheet.partialExpand() }; true }
                    else expand("展开信号详情") { scope.launch { sheet.expand() }; true }
                    dismiss("关闭信号详情") { close(); true }
                }.pointerInput(sheet, dragThreshold) {
                    var distance = 0f
                    detectVerticalDragGestures(
                        onDragStart = { distance = 0f },
                        onVerticalDrag = { change, amount -> change.consume(); distance += amount },
                        onDragEnd = {
                            scope.launch {
                                when {
                                    distance < -dragThreshold -> sheet.expand()
                                    distance > dragThreshold && sheet.currentValue == SheetValue.Expanded -> sheet.partialExpand()
                                    distance > dragThreshold -> { sheet.hide(); onDismiss() }
                                }
                            }
                        }
                    )
                }, contentAlignment = Alignment.Center
            ) { BottomSheetDefaults.DragHandle() }
        }
    ) {
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("信号详情", style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = close, shapes = IconButtonDefaults.shapes()) {
                    Icon(Icons.Default.Close, contentDescription = "关闭信号详情")
                }
            }
            ExpressiveRefreshBox(
                refreshing = state.isRefreshing,
                onRefresh = viewModel::refresh,
                enabled = expanded,
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) { SignalContent(state) }
        }
    }
}
