package com.flymero.mifimanager.ui.wifi

import com.flymero.mifimanager.data.model.WlanInfo
import com.flymero.mifimanager.data.model.WlanSecurityInfo

/** Drafts are initialized/synchronized before controls are composed, never in a later effect. */
internal data class WifiSecurityDraft(
    val ssid: String, val password: String, val mode: String, val broadcast: Boolean
) {
    companion object {
        fun from(info: WlanSecurityInfo) = WifiSecurityDraft(
            info.decodedSsid(), info.currentKey(), info.mode, info.ssidBcast == "1"
        )
    }
}

internal data class WifiWlanDraft(
    val apIsolate: Boolean, val autoOff: Boolean, val autoOffMinutes: String,
    val autoChannel: Boolean, val channel: String, val bandwidth: String, val maxClients: String
) {
    companion object {
        fun from(info: WlanInfo) = WifiWlanDraft(
            info.apIsolate == "1", info.wifiSleepTime != "0",
            info.wifiSleepTime.takeUnless { it == "0" }.orEmpty(),
            info.bandwidthAcsOrDefault() == "1", info.channel, info.bandwidth, info.maxClients
        )
    }
}

internal data class WifiEditorPresentation(
    val security: WifiSecurityDraft, val wlan: WifiWlanDraft,
    val securityBaseline: WifiSecurityDraft, val wlanBaseline: WifiWlanDraft,
    val securityReady: Boolean, val wlanReady: Boolean,
    val securityReadRevision: Int = 0, val wlanReadRevision: Int = 0
) {
    fun sync(securityInfo: WlanSecurityInfo, wlanInfo: WlanInfo,
        securityReady: Boolean, wlanReady: Boolean): WifiEditorPresentation {
        val serverSecurity = WifiSecurityDraft.from(securityInfo)
        val serverWlan = WifiWlanDraft.from(wlanInfo)
        val nextSecurity = if (security == securityBaseline) serverSecurity else security
        val nextWlan = if (wlan == wlanBaseline) serverWlan else wlan
        return copy(
            security = nextSecurity, wlan = nextWlan,
            securityBaseline = serverSecurity, wlanBaseline = serverWlan,
            securityReady = securityReady, wlanReady = wlanReady,
            // Recreate Material controls only for external changes; local edits retain motion/focus.
            securityReadRevision = securityReadRevision +
                if (nextSecurity != security || securityReady != this.securityReady) 1 else 0,
            wlanReadRevision = wlanReadRevision +
                if (nextWlan != wlan || wlanReady != this.wlanReady) 1 else 0
        )
    }

    companion object {
        fun from(security: WlanSecurityInfo, wlan: WlanInfo, securityReady: Boolean, wlanReady: Boolean) =
            WifiEditorPresentation(WifiSecurityDraft.from(security), WifiWlanDraft.from(wlan),
                WifiSecurityDraft.from(security), WifiWlanDraft.from(wlan), securityReady, wlanReady)
    }
}

/** Server updates snap; a readback confirming the user's own toggle retains switch motion. */
internal data class WifiSwitchPresentation(
    val checked: Boolean, val ready: Boolean, val readRevision: Int = 0,
    val userTarget: Boolean? = null, val waitingForSaving: Boolean = false
) {
    fun request(target: Boolean) = copy(userTarget = target, waitingForSaving = true)

    fun sync(checked: Boolean, ready: Boolean, saving: Boolean,
        resultAvailable: Boolean = false): WifiSwitchPresentation {
        val animateConfirmation = ready && ready == this.ready && userTarget == checked
        val externalChange = (checked != this.checked && !animateConfirmation) || ready != this.ready
        // A click can recompose before the StateFlow's saving=true arrives. Keep its intent
        // through that frame, but clear it on confirmation, failure, or the end of observed saving.
        val finished = !ready || (!saving && (!waitingForSaving || resultAvailable || userTarget == checked))
        return copy(checked = checked, ready = ready,
            readRevision = readRevision + if (externalChange) 1 else 0,
            userTarget = userTarget.takeUnless { finished },
            waitingForSaving = waitingForSaving && !saving && !finished)
    }
}
