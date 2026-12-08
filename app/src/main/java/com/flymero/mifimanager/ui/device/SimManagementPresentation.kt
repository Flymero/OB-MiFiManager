package com.flymero.mifimanager.ui.device

import com.flymero.mifimanager.data.model.SimCard
import com.flymero.mifimanager.data.model.SimInfo
import com.flymero.mifimanager.ui.util.carrierTypeOf
import com.flymero.mifimanager.ui.util.simCarrierName

// Existing router action ID: automatic selection, not a physical SIM slot.
internal const val SMART_SIM_SELECTION_ID = "4"

internal data class SimManagementSummary(
    val modeLabel: String,
    val currentSimLabel: String
)

internal data class SimSelectionOption(
    val id: String,
    val title: String,
    val subtitle: String,
    val iccid: String = "",
    val selected: Boolean,
    val available: Boolean
)

internal fun simManagementSummary(simInfo: SimInfo, networkName: String): SimManagementSummary {
    val currentIndex = simInfo.simList.indexOfFirst { it.isActiveIn(simInfo) }
    val currentSim = simInfo.simList.getOrNull(currentIndex)
    return SimManagementSummary(
        modeLabel = when (simInfo.switchMode) {
            "0" -> "智能选网"
            "1" -> "指定 SIM"
            else -> "--"
        },
        currentSimLabel = currentSim?.let {
            "${simSlotLabel(it, currentIndex)}（${simCarrierName(it, simInfo.currentSimId, networkName)}）"
        } ?: "--"
    )
}

internal fun simSelectionOptions(simInfo: SimInfo, networkName: String): List<SimSelectionOption> {
    val designatedSimId = simInfo.soleSimId.ifBlank { simInfo.currentSimId }
    return listOf(
        SimSelectionOption(
            id = SMART_SIM_SELECTION_ID,
            title = "智能选网",
            subtitle = "自动选择可用的 SIM 卡",
            selected = simInfo.switchMode == "0",
            available = true
        )
    ) + simInfo.simList.mapIndexed { index, sim ->
        val slotLabel = simSlotLabel(sim, index)
        val available = sim.simId.isNotBlank() && sim.simId != SMART_SIM_SELECTION_ID &&
            sim.isPresent() && !sim.isBanned()
        SimSelectionOption(
            id = sim.simId,
            title = if (sim.isPresent()) simCarrierName(sim, simInfo.currentSimId, networkName) else slotLabel,
            subtitle = when {
                !sim.isPresent() -> "未插入"
                sim.isBanned() -> "$slotLabel · 已禁用"
                sim.isActiveIn(simInfo) -> "$slotLabel · 使用中"
                else -> slotLabel
            },
            iccid = sim.simIccid.takeIf { sim.isPresent() }.orEmpty(),
            selected = available && simInfo.switchMode == "1" && sim.simId == designatedSimId &&
                !(sim.simId == simInfo.currentSimId && simInfo.currentSimBanned == "1"),
            available = available
        )
    }
}

private fun SimCard.isActiveIn(simInfo: SimInfo): Boolean =
    simId.isNotBlank() && simId == simInfo.currentSimId && simInfo.currentSimBanned != "1" &&
        isPresent() && !isBanned()

private fun simSlotLabel(sim: SimCard, index: Int): String {
    val backendName = sim.simName.trim()
    return if (backendName.isNotBlank() && carrierTypeOf(backendName) == null) {
        backendName
    } else {
        "SIM${index + 1}"
    }
}
