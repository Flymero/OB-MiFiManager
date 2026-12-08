package com.flymero.mifimanager.ui.device

import android.content.res.Configuration
import android.content.res.Resources
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.flymero.mifimanager.data.model.SimCard
import com.flymero.mifimanager.data.model.SimInfo
import com.flymero.mifimanager.ui.theme.MiFiManagerTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Offline UI probe. Uses a separate application ID and never calls router APIs. */
class SimSheetProbeActivity : ComponentActivity() {
    private var previewResources: Resources? = null
    override fun getResources(): Resources = previewResources ?: super.getResources()

    override fun onCreate(savedInstanceState: Bundle?) {
        val configuration = Configuration(super.getResources().configuration).apply {
            fontScale = intent.getFloatExtra("fontScale", 1f)
        }
        previewResources = baseContext.createConfigurationContext(configuration).resources
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val showSheetInitially = intent.getBooleanExtra("sheet", true)
        val automatic = intent.getBooleanExtra("automatic", false)
        val startPending = intent.getStringExtra("pending")
        val fontScale = intent.getFloatExtra("fontScale", 1f)
        val dark = intent.getBooleanExtra("dark", true)
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MiFiManagerTheme(darkTheme = dark) {
                    var showSheet by remember { mutableStateOf(showSheetInitially) }
                    var pending by remember { mutableStateOf(startPending) }
                    var simInfo by remember {
                        mutableStateOf(SimInfo(
                            switchMode = if (automatic) "0" else "1",
                            currentSimId = "0",
                            soleSimId = "0",
                            simList = listOf(
                                SimCard(simId = "0", simName = "eSIM1", simPresent = "1", simIccid = "89860800000000000000"),
                                SimCard(simId = "1", simName = "eSIM2", simPresent = "1", simIccid = "89861100000000000000"),
                                SimCard(simId = "2", simName = "USIM")
                            )
                        ))
                    }
                    val scope = rememberCoroutineScope()
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("设置", style = MaterialTheme.typography.headlineMedium)
                            SimManagementCard(
                                loading = pending != null,
                                enabled = pending == null,
                                simInfo = simInfo,
                                homepageNetworkName = "",
                                onOpenSimSheet = { showSheet = true }
                            )
                        }
                    }
                    if (showSheet) {
                        SimManagementSheet(
                            simInfo = simInfo,
                            homepageNetworkName = "",
                            enabled = pending == null,
                            pendingSimId = pending,
                            onDismissRequest = { showSheet = false },
                            onSwitchSim = { target ->
                                pending = target
                                scope.launch {
                                    delay(2500)
                                    simInfo = if (target == SMART_SIM_SELECTION_ID) simInfo.copy(switchMode = "0")
                                        else simInfo.copy(switchMode = "1", soleSimId = target, currentSimId = target)
                                    pending = null
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}