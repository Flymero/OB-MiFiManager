package com.flymero.mifimanager.ui.signal

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.flymero.mifimanager.ui.theme.SheetSystemBarsEffect
import com.flymero.mifimanager.ui.components.PageActivityEffect

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignalBottomSheet(onDismiss: () -> Unit, viewModel: SignalViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val sheet = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    PageActivityEffect(onActive = viewModel::setActive)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        modifier = Modifier.fillMaxHeight(),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        SheetSystemBarsEffect(containerColor = MaterialTheme.colorScheme.surface)
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            Text("信号详情", style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) { SignalContent(state) }
        }
    }
}
