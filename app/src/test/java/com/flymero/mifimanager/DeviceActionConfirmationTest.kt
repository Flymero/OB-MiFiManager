package com.flymero.mifimanager

import com.flymero.mifimanager.ui.device.DeviceConfirmationAction
import com.flymero.mifimanager.ui.device.DeviceState
import com.flymero.mifimanager.ui.device.canConfirmDeviceAction
import com.flymero.mifimanager.ui.device.resolveDeviceActionConfirmation
import org.junit.Assert.*
import org.junit.Test

class DeviceActionConfirmationTest {
    private val ready = DeviceState(isLoading = false, routerReachable = true)

    @Test fun onlyAnExplicitConfirmationReturnsTheSelectedDeviceAction() {
        DeviceConfirmationAction.entries.forEach { action ->
            assertEquals(action, resolveDeviceActionConfirmation(action, confirmed = true, state = ready))
            assertNull(resolveDeviceActionConfirmation(action, confirmed = false, state = ready))
        }
    }

    @Test fun cancellationCannotAlterRouterStateOrRequestAnOperation() {
        val state = ready.copy(hasLoadedRouter = true)
        val dispatched = mutableListOf<DeviceConfirmationAction>()
        DeviceConfirmationAction.entries.forEach { action ->
            resolveDeviceActionConfirmation(action, confirmed = false, state = state)?.let(dispatched::add)
        }
        assertTrue(dispatched.isEmpty())
        assertTrue(state.routerReachable)
        assertFalse(state.operationInProgress)
        assertFalse(state.isLoggedOut)
    }

    @Test fun aStaleConfirmationCannotApplyDuringRefreshLogoutOrAnotherOperation() {
        val unavailable = listOf(
            ready.copy(routerReachable = false),
            ready.copy(isRefreshing = true),
            ready.copy(operationInProgress = true),
            ready.copy(isLoggingOut = true),
            ready.copy(isLoggedOut = true)
        )
        unavailable.forEach { state ->
            assertFalse(state.canConfirmDeviceAction)
            DeviceConfirmationAction.entries.forEach { action ->
                assertNull(resolveDeviceActionConfirmation(action, confirmed = true, state = state))
            }
        }
    }

    @Test fun partialUnrelatedConfigurationReadsDoNotDisableReachableDeviceOperations() {
        assertFalse(ready.wanReady)
        assertFalse(ready.dhcpReady)
        assertFalse(ready.simReady)
        assertTrue(ready.canConfirmDeviceAction)
    }

    @Test fun onlyFactoryResetUsesDestructiveStyling() {
        assertFalse(DeviceConfirmationAction.Restart.destructive)
        assertTrue(DeviceConfirmationAction.FactoryReset.destructive)
    }

    @Test fun rebootCopyExplainsTemporaryDisconnectionWithoutDataLossWarnings() {
        val action = DeviceConfirmationAction.Restart
        assertTrue(action.explanation.contains("暂时断开"))
        assertFalse(action.explanation.contains("清除"))
        assertFalse(action.explanation.contains("不可撤销"))
        assertEquals("重启设备", action.confirmLabel)
    }

    @Test fun factoryResetCopyClearlyIdentifiesTheIrreversibleAction() {
        val action = DeviceConfirmationAction.FactoryReset
        assertTrue(action.explanation.contains("清除所有配置"))
        assertTrue(action.explanation.contains("不可撤销"))
        assertTrue(action.explanation.contains("重新连接 WiFi"))
        assertEquals("恢复出厂设置", action.confirmLabel)
    }
}
