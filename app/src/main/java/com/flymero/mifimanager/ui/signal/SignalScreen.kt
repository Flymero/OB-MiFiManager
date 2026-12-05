package com.flymero.mifimanager.ui.signal

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.flymero.mifimanager.data.model.LteInfo
import com.flymero.mifimanager.data.model.withRouterUnit
import com.flymero.mifimanager.data.model.routerValueOrDash
import com.flymero.mifimanager.ui.components.CardTitle
import com.flymero.mifimanager.ui.components.KeyValueRow
import com.flymero.mifimanager.ui.components.MiFiLoadingIndicator
import com.flymero.mifimanager.ui.components.SectionCard
import com.flymero.mifimanager.ui.components.SectionDivider
import com.flymero.mifimanager.ui.theme.SignalExcellent
import com.flymero.mifimanager.ui.theme.AppColors
import com.flymero.mifimanager.ui.theme.Warning
import com.flymero.mifimanager.ui.theme.mifiFastEffectsSpec
import com.flymero.mifimanager.ui.theme.mifiSlowSpatialSpec
import com.flymero.mifimanager.ui.util.formatCarrierName

@Composable
fun SignalScreen(viewModel: SignalViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()

    if (state.isLoading) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) { MiFiLoadingIndicator() }
        return
    }

    val hasLteData = state.engineeringInfo.sysMode == "17" && state.engineeringInfo.lte != null
    val lte = state.engineeringInfo.lte?.takeIf { hasLteData } ?: LteInfo()
    val measuredScore = if (hasLteData) lte.signalScore() else null
    val score = measuredScore ?: 0
    val qualityText = measuredScore?.let { lte.qualityText(it) } ?: "暂无信号数据"
    val qualityColor = if (score >= 75) SignalExcellent else Warning
    val qualityContainer = if (score >= 75) AppColors.successContainer() else AppColors.warningContainer()
    val animatedScoreProgress by animateFloatAsState(
        targetValue = score / 100f,
        animationSpec = mifiSlowSpatialSpec(),
        label = "signal-score"
    )
    val animatedQualityColor by animateColorAsState(
        targetValue = qualityColor,
        animationSpec = mifiFastEffectsSpec(),
        label = "signal-quality-color"
    )
    val animatedQualityContainer by animateColorAsState(
        targetValue = qualityContainer,
        animationSpec = mifiFastEffectsSpec(),
        label = "signal-quality-container"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "信号详情",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold
        )

        state.error?.let { message ->
            Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }

        SectionCard {
            CardTitle("信号质量")
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = qualityText,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = animatedQualityColor
                )
                Text(
                    text = "参考评分：${measuredScore?.toString() ?: "--"}/100",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LinearProgressIndicator(
                    progress = { animatedScoreProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                    color = animatedQualityColor,
                    trackColor = MaterialTheme.colorScheme.outlineVariant
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SignalMetricCard(
                    label = "RSRP",
                    value = lte.rsrpDbm().withRouterUnit("dBm"),
                    valueColor = SignalExcellent,
                    modifier = Modifier.weight(1f)
                )
                SignalMetricCard(
                    label = "SINR",
                    value = lte.sinrDb().withRouterUnit("dB"),
                    valueColor = SignalExcellent,
                    containerColor = animatedQualityContainer,
                    borderColor = animatedQualityContainer,
                    modifier = Modifier.weight(1f)
                )
                SignalMetricCard(
                    label = "RSRQ",
                    value = lte.rsrqDb().withRouterUnit("dB"),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        SectionCard {
            CardTitle("基站信息")
            KeyValueRow("MCC", lte.mcc.orDash())
            SectionDivider()
            KeyValueRow("MNC", lte.formattedMnc())
            SectionDivider()
            KeyValueRow("TAC", lte.tac.orDash())
            SectionDivider()
            KeyValueRow("PCI", lte.phyCellId.orDash())
            SectionDivider()
            KeyValueRow("eNB ID", lte.enbId.orDash())
            SectionDivider()
            KeyValueRow("Cell ID", lte.cellId.orDash())
            SectionDivider()
            KeyValueRow("ECGI", lte.ecgi.orDash())
        }

        SectionCard {
            CardTitle("频段信息")
            KeyValueRow("频段", lte.band.toBandText())
            SectionDivider()
            KeyValueRow("下行 EARFCN", lte.dlEuArfcn.orDash())
            SectionDivider()
            KeyValueRow("上行 EARFCN", lte.ulEuArfcn.orDash())
            SectionDivider()
            KeyValueRow("CQI", lte.cqi.orDash())
            SectionDivider()
            KeyValueRow("RSSI", lte.rssiDbm().withRouterUnit("dBm"))
            SectionDivider()
            KeyValueRow("发射功率", lte.txPower.withUnit("dBm"))

        }

        state.pdpContext?.let { pdp ->
            SectionCard {
                CardTitle("网络详情")
                if (state.networkName.isNotBlank()) {
                    KeyValueRow("运营商", formatCarrierName(state.networkName))
                    SectionDivider()
                }
                KeyValueRow("WAN IP", pdp.ipv4.ifBlank { "--" })
                SectionDivider()
                KeyValueRow("网关", pdp.gateway.ifBlank { "--" })
                SectionDivider()
                KeyValueRow("DNS 1", pdp.dns1.ifBlank { "--" })
                SectionDivider()
                KeyValueRow("DNS 2", pdp.dns2.ifBlank { "--" })
                SectionDivider()
                KeyValueRow("本次连接", formatDuration(state.localCurrentConnSeconds))
                SectionDivider()
                KeyValueRow("累计在线", formatDuration(state.localTotalConnSeconds))
            }
        }
    }
}

@Composable
private fun SignalMetricCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                textAlign = TextAlign.Center
            )
        }
    }
}

private fun LteInfo.qualityText(score: Int): String = when {
    score >= 80 -> "优秀"
    score >= 65 -> "良好"
    score >= 45 -> "一般"
    else -> "较弱"
}

private fun String.orDash(): String = routerValueOrDash()

private fun String.withUnit(unit: String): String =
    ifBlank { "--" }.let { value -> if (value == "--") value else "$value $unit" }

private fun String.withSuffix(suffix: String): String =
    ifBlank { "--" }.let { value -> if (value == "--") value else "$value$suffix" }

private fun String.toBandText(): String =
    ifBlank { "--" }.let { value -> if (value == "--") value else "Band $value" }

private fun formatDuration(seconds: Long): String {
    if (seconds <= 0) return "--"
    val days = seconds / 86400
    val hours = (seconds % 86400) / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    return buildList {
        if (days > 0) add("${days}天")
        if (hours > 0 || days > 0) add("${hours}小时")
        if (minutes > 0 || hours > 0 || days > 0) add("${minutes}分钟")
        add("${secs}秒")
    }.joinToString("")
}
