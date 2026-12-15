package com.flymero.mifimanager.ui.devices

import com.flymero.mifimanager.ui.theme.SheetSystemBarsEffect
import com.flymero.mifimanager.ui.components.ExpressiveRefreshBox
import com.flymero.mifimanager.ui.components.PageActivityEffect
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.flymero.mifimanager.data.model.ClientDevice
import com.flymero.mifimanager.ui.components.CardTitle
import com.flymero.mifimanager.ui.components.DeviceListItem
import com.flymero.mifimanager.ui.components.DeviceMenuItem
import com.flymero.mifimanager.ui.components.InfoRow
import com.flymero.mifimanager.ui.components.KeyValueRow
import com.flymero.mifimanager.ui.components.MiFiLoadingIndicator
import com.flymero.mifimanager.ui.components.SectionCard
import com.flymero.mifimanager.ui.components.ThemeModeButton
import com.flymero.mifimanager.ui.components.deviceDisplayName
import com.flymero.mifimanager.ui.theme.mifiDefaultSpatialSpec
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(
    openOnline: Boolean,
    onOnlineOpened: () -> Unit,
    onNavigateToAuth: () -> Unit = {},
    viewModel: DevicesViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    var selectedDevice by remember { mutableStateOf<ClientDevice?>(null) }
    val detailDevice = selectedDevice?.let { selected ->
        state.deviceInfo.clientList.firstOrNull { it.mac.equals(selected.mac, ignoreCase = true) }
    }?.takeIf { state.devicesReady }
    LaunchedEffect(selectedDevice?.mac, detailDevice) {
        if (selectedDevice != null && detailDevice == null) selectedDevice = null
    }
    PageActivityEffect(key = selectedDevice?.mac) { viewModel.setActive(it, selectedDevice != null) }
    val pagerState = rememberPagerState(initialPage = if (openOnline) 1 else 0, pageCount = { 4 })
    val scope = rememberCoroutineScope()

    LaunchedEffect(openOnline) {
        if (openOnline) {
            pagerState.requestScrollToPage(1)
            onOnlineOpened()
        }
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
    val offlineDevices = allClients.filter { it.status != "1" && it.status != "2" }
    val historyDevices = state.deviceInfo.knownDevicesList
        .filter { history -> allClients.none { it.mac.equals(history.mac, ignoreCase = true) } }

    val groups = listOf("在线" to onlineDevices, "已屏蔽" to blockedDevices, "离线" to offlineDevices)
    val tabs = listOf("全部" to (allClients.size + historyDevices.size)) + groups.map { it.first to it.second.size }
    ExpressiveRefreshBox(refreshing = state.isRefreshing, onRefresh = { viewModel.refresh() }, enabled = !state.isActing) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("设备管理", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                IconButton(shapes = IconButtonDefaults.shapes(), onClick = onNavigateToAuth) {
                    Icon(Icons.Default.Security, contentDescription = "上网认证")
                }
                ThemeModeButton()
            }
            val chipScroll = rememberLazyListState()
            LaunchedEffect(pagerState.currentPage) {
                val page = pagerState.currentPage
                val layout = chipScroll.layoutInfo
                val chip = layout.visibleItemsInfo.find { it.index == page }
                if (chip == null || chip.offset < layout.viewportStartOffset || chip.offset + chip.size > layout.viewportEndOffset) {
                    chipScroll.animateScrollToItem(page)
                }
            }
            LazyRow(state = chipScroll, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(tabs) { index, (label, count) ->
                    val spec = mifiDefaultSpatialSpec<Float>()
                    FilterChip(selected = pagerState.currentPage == index,
                        onClick = { scope.launch { pagerState.animateScrollToPage(index, animationSpec = spec) } },
                        label = { Text("$label ${if (state.devicesReady) count else "--"}") }, shape = CircleShape)
                }
            }
            HorizontalPager(state = pagerState, modifier = Modifier.weight(1f)) { page ->
                LazyColumn(Modifier.fillMaxSize()) {
                    val count = tabs[page].second
                    if (!state.devicesReady || count == 0) {
                        item {
                            val message = when {
                                !state.devicesReady -> "设备列表暂不可用"
                                page == 0 -> "暂无设备"
                                else -> "暂无${tabs[page].first}设备"
                            }
                            Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                                Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (!state.devicesReady) return@LazyColumn
                    groups.forEachIndexed { index, (title, clients) ->
                        if (clients.isEmpty() || (page != 0 && page != index + 1)) return@forEachIndexed
                        if (page == 0) item(key = title) { GroupTitle("${title}设备") }
                        itemsIndexed(clients, key = { _, device -> device.mac }) { i, device ->
                            ClientDeviceItem(device, i == 0, i == clients.lastIndex, currentDeviceMac, context, viewModel) {
                                selectedDevice = device
                            }
                        }
                    }
                    if (page == 0 && historyDevices.isNotEmpty()) {
                        item { GroupTitle("历史设备") }
                        itemsIndexed(historyDevices, key = { _, device -> "history:${device.mac}" }) { i, device ->
                            DeviceListItem(device.decodedName(), device.mac, device.ipAddress, online = false,
                                isCurrentDevice = false, isBlocked = false, first = i == 0, last = i == historyDevices.lastIndex)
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
private fun GroupTitle(label: String) {
    Text(label, Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun ClientDeviceItem(
    device: ClientDevice,
    first: Boolean,
    last: Boolean,
    currentDeviceMac: String,
    context: Context,
    viewModel: DevicesViewModel,
    onOpenDetails: () -> Unit
) {
    val state by viewModel.state.collectAsState()
    val canAct = state.devicesReady && state.macFiltersReady && currentDeviceMac.isNotBlank() &&
        !state.isActing && !state.isRefreshing
    val isCurrentDevice = currentDeviceMac.isNotBlank() && device.mac.trim().replace('-', ':').uppercase() == currentDeviceMac
    val isBlocked = device.status == "2"
    DeviceListItem(
        name = device.decodedName(),
        mac = device.mac,
        ip = device.ip,
        online = device.isOnline(),
        isCurrentDevice = isCurrentDevice,
        first = first,
        last = last,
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
            CardTitle(title = deviceDisplayName(device.decodedName(), device.mac))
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
