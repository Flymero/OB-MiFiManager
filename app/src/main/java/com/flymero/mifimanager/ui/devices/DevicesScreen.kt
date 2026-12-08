package com.flymero.mifimanager.ui.devices

import com.flymero.mifimanager.ui.theme.SheetSystemBarsEffect
import com.flymero.mifimanager.ui.components.ExpressiveRefreshBox
import com.flymero.mifimanager.ui.components.PageActivityEffect
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.flymero.mifimanager.data.model.ClientDevice
import com.flymero.mifimanager.data.model.ConnectedDevice
import com.flymero.mifimanager.ui.components.CardTitle
import com.flymero.mifimanager.ui.components.DeviceListItem
import com.flymero.mifimanager.ui.components.DeviceMenuItem
import com.flymero.mifimanager.ui.components.InfoRow
import com.flymero.mifimanager.ui.components.KeyValueRow
import com.flymero.mifimanager.ui.components.MiFiLoadingIndicator
import com.flymero.mifimanager.ui.components.SectionCard
import com.flymero.mifimanager.ui.theme.Success
import com.flymero.mifimanager.ui.theme.mifiDefaultSpatialSpec
import com.flymero.mifimanager.ui.theme.mifiFastEffectsSpec
import com.flymero.mifimanager.ui.theme.mifiFastSpatialSpec
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(
    onNavigateToAuth: () -> Unit = {},
    viewModel: DevicesViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedDevice by remember { mutableStateOf<ClientDevice?>(null) }
    val detailDevice = selectedDevice?.let { selected ->
        state.deviceInfo.clientList.firstOrNull { it.mac.equals(selected.mac, ignoreCase = true) }
    }?.takeIf { state.devicesReady }
    LaunchedEffect(selectedDevice?.mac, detailDevice) {
        if (selectedDevice != null && detailDevice == null) selectedDevice = null
    }
    PageActivityEffect(key = selectedDevice?.mac) { viewModel.setActive(it, selectedDevice != null) }
    val pagerState = rememberPagerState(pageCount = { 4 })
    val scope = rememberCoroutineScope()

    LaunchedEffect(pagerState.currentPage) {
        selectedTab = pagerState.currentPage
    }

    if (state.isLoading) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) { MiFiLoadingIndicator() }
        return
    }

    val currentDeviceMac = state.macFiltersInfo.normalizedCurrentDeviceMac()
    val allClients = state.deviceInfo.clientList
    val onlineDevices = allClients.filter { it.status == "1" }
    val blockedDevices = allClients.filter { it.status == "2" }
    val offlineDevices = allClients.filter { it.status == "0" }
    val historyDevices = state.deviceInfo.knownDevicesList
        .filter { history -> allClients.none { it.mac.equals(history.mac, ignoreCase = true) } }

    val tabTitles = listOf(
        "全部 ${if (state.devicesReady) allClients.size else "--"}",
        "在线设备 ${if (state.devicesReady) onlineDevices.size else "--"}",
        "已屏蔽 ${if (state.devicesReady) blockedDevices.size else "--"}",
        "离线设备 ${if (state.devicesReady) offlineDevices.size else "--"}"
    )

    ExpressiveRefreshBox(refreshing = state.isRefreshing, onRefresh = { viewModel.refresh() }, enabled = !state.isActing) {
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "设备管理", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(
                        shapes = IconButtonDefaults.shapes(),
                        onClick = onNavigateToAuth,
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
                        )
                    ) {
                        Icon(Icons.Default.Security, contentDescription = "上网认证")
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val pagerScrollSpec = mifiDefaultSpatialSpec<Float>()
                tabTitles.forEachIndexed { index, title ->
                    DeviceCategoryTab(
                        title = title,
                        selected = selectedTab == index,
                        onClick = {
                            selectedTab = index
                            scope.launch {
                                pagerState.animateScrollToPage(
                                    page = index,
                                    animationSpec = pagerScrollSpec
                                )
                            }
                        }
                    )
                }
            }

            val sectionTitle = when (selectedTab) {
                0 -> "全部设备"
                1 -> "在线设备"
                2 -> "已屏蔽设备"
                else -> "离线设备"
            }

            Text(
                text = sectionTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f)
            ) { page ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (page) {
                        0 -> {
                            items(onlineDevices, key = { it.mac }) { device ->
                                ClientDeviceItem(device, "在线", Success, false, currentDeviceMac, context, viewModel) {
                                    selectedDevice = device
                                }
                            }
                            items(blockedDevices, key = { it.mac }) { device ->
                                ClientDeviceItem(device, "已屏蔽", MaterialTheme.colorScheme.onErrorContainer, true, currentDeviceMac, context, viewModel) {
                                    selectedDevice = device
                                }
                            }
                            items(offlineDevices, key = { it.mac }) { device ->
                                ClientDeviceItem(device, "离线", MaterialTheme.colorScheme.onSurfaceVariant, false, currentDeviceMac, context, viewModel) {
                                    selectedDevice = device
                                }
                            }
                        }
                        1 -> items(onlineDevices, key = { it.mac }) { device ->
                            ClientDeviceItem(device, "在线", Success, false, currentDeviceMac, context, viewModel) {
                                selectedDevice = device
                            }
                        }
                        2 -> items(blockedDevices, key = { it.mac }) { device ->
                            ClientDeviceItem(device, "已屏蔽", MaterialTheme.colorScheme.onErrorContainer, true, currentDeviceMac, context, viewModel) {
                                selectedDevice = device
                            }
                        }
                        3 -> items(offlineDevices, key = { it.mac }) { device ->
                            ClientDeviceItem(device, "离线", MaterialTheme.colorScheme.onSurfaceVariant, false, currentDeviceMac, context, viewModel) {
                                selectedDevice = device
                            }
                        }
                    }

                    if (page == 0 && historyDevices.isNotEmpty()) {
                        item {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
                            ) {
                                Text(
                                    text = "历史设备",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "以下设备当前未在线，仅保留历史记录。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        items(historyDevices, key = { it.mac }) { device ->
                            HistoryDeviceItem(device)
                        }
                    }
                }
            }
        }
    }
    }

    detailDevice?.let { device ->
        ModalBottomSheet(onDismissRequest = { selectedDevice = null }) {
            SheetSystemBarsEffect()
            DeviceTrafficDetailSheet(device = device, context = context)
        }
    }
}

@Composable
private fun DeviceCategoryTab(
    title: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val textColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = mifiFastEffectsSpec(),
        label = "device-tab-text"
    )
    val indicatorColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        animationSpec = mifiFastEffectsSpec(),
        label = "device-tab-indicator-color"
    )
    val indicatorScale by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = mifiFastSpatialSpec(),
        label = "device-tab-indicator-scale"
    )
    Column(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor,
            maxLines = 1
        )
        Box(
            modifier = Modifier
                .height(3.dp)
                .fillMaxWidth()
                .graphicsLayer { scaleX = indicatorScale }
                .background(
                    color = indicatorColor,
                    shape = CircleShape
                )
        ) {
            if (!selected) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color.Transparent, CircleShape)
                )
            }
        }
    }
}

@Composable
private fun ClientDeviceItem(
    device: ClientDevice,
    statusText: String,
    statusColor: Color,
    isBlocked: Boolean,
    currentDeviceMac: String,
    context: Context,
    viewModel: DevicesViewModel,
    onOpenDetails: () -> Unit
) {
    val state by viewModel.state.collectAsState()
    val canAct = state.devicesReady && state.macFiltersReady && currentDeviceMac.isNotBlank() &&
        !state.isActing && !state.isRefreshing
    val isCurrentDevice = currentDeviceMac.isNotBlank() && device.mac.trim().replace('-', ':').uppercase() == currentDeviceMac
    DeviceListItem(
        name = device.decodedName(),
        mac = device.mac,
        ip = device.ip,
        statusText = statusText,
        statusColor = statusColor,
        isBlocked = isBlocked,
        onClick = onOpenDetails,
        menuItems = buildList {
            add(DeviceMenuItem("查看详情", onOpenDetails))
            add(DeviceMenuItem("复制 MAC", {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("mac", device.mac))
                Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
            }))
            if (isBlocked) {
                add(DeviceMenuItem("解除屏蔽", { viewModel.unblockDevice(device.mac) },
                    enabled = canAct, loading = state.isActing, dismissOnClick = false))
            } else {
                add(
                    DeviceMenuItem(
                        label = "屏蔽设备",
                        onClick = { viewModel.blockDevice(device.mac) },
                        enabled = !isCurrentDevice && canAct,
                        loading = state.isActing,
                        dismissOnClick = false
                    )
                )
            }
        }
    )
}

@Composable
private fun HistoryDeviceItem(device: ConnectedDevice) {
    DeviceListItem(
        name = device.decodedName(),
        mac = device.mac,
        ip = device.ipAddress,
        statusText = "历史",
        statusColor = MaterialTheme.colorScheme.onSurfaceVariant,
        isBlocked = false,
        menuItems = emptyList()
    )
}

@Composable
private fun DeviceTrafficDetailSheet(
    device: ClientDevice,
    context: Context
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SectionCard {
            CardTitle(title = device.decodedName())
            KeyValueRow(label = "状态", value = device.statusText())
            HorizontalDivider()
            KeyValueRow(label = "MAC", value = device.mac, onCopy = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("mac", device.mac))
                Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
            }, valueMaxLines = 2)
            HorizontalDivider()
            InfoRow(label = "IP", value = device.ip.takeUnless { it.isBlank() || it == "NA" } ?: "--")
            HorizontalDivider()
            InfoRow(label = "连接方式", value = device.connType.ifBlank { "--" })
            HorizontalDivider()
            InfoRow(label = "总连接时长", value = device.formattedConnectionDuration())
            HorizontalDivider()
            InfoRow(label = "首次连接", value = device.formattedTimeAdded())
            HorizontalDivider()
            InfoRow(label = "流量活动", value = device.trafficActivityText())
        }
    }
}
