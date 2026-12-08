package com.flymero.mifimanager.ui.auth

import com.flymero.mifimanager.ui.theme.DialogSystemBarsEffect
import com.flymero.mifimanager.ui.components.PageActivityEffect
import com.flymero.mifimanager.ui.components.ExpressiveRefreshBox
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.flymero.mifimanager.ui.theme.mifiFastEffectsSpec
import com.flymero.mifimanager.ui.theme.mifiFastSpatialSpec
import com.flymero.mifimanager.ui.components.MiFiLoadingIndicator
import com.flymero.mifimanager.ui.components.MiFiActionContent
import com.flymero.mifimanager.ui.components.LocalAppToast

@Composable
fun InternetAuthScreen(
    onNavigateBack: () -> Unit,
    viewModel: InternetAuthViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    PageActivityEffect(onActive = viewModel::setActive)
    val appToast = LocalAppToast.current

    LaunchedEffect(state.actionResult) {
        state.actionResult?.let {
            appToast.show(it)
            viewModel.clearResult()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onNavigateBack,
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回设备页"
                )
            }
            Text(
                text = "上网认证",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (state.isLoading) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) { MiFiLoadingIndicator() }
        } else {
            ExpressiveRefreshBox(
                refreshing = state.isRefreshing,
                onRefresh = viewModel::refresh,
                modifier = Modifier.weight(1f),
                enabled = !state.smsSent && !state.isSendingSms && !state.isVerifyingCode
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "通过短信验证码认证设备上网权限",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (state.terminals.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (state.ready) Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = if (state.ready) "暂无需要认证的设备" else "--",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(state.terminals, key = { it.terminalMac }) { terminal ->
                                AuthTerminalCard(
                                    terminal = terminal,
                                    enabled = state.ready && !state.isRefreshing,
                                    isVerifying = state.verifyingMac == terminal.terminalMac,
                                    smsSent = state.smsSent && state.verifyingMac == terminal.terminalMac,
                                    isSendingSms = state.isSendingSms && state.verifyingMac == terminal.terminalMac,
                                    isVerifyingCode = state.isVerifyingCode && state.verifyingMac == terminal.terminalMac,
                                    onSendSms = { phoneNum ->
                                        viewModel.sendSms(phoneNum, terminal.terminalMac)
                                    },
                                    onVerify = { code ->
                                        viewModel.verifyCode(terminal.terminalMac, code)
                                    },
                                    onCancel = { viewModel.cancelVerify() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthTerminalCard(
    terminal: com.flymero.mifimanager.data.model.SmsAuthTerminal,
    enabled: Boolean,
    isVerifying: Boolean,
    smsSent: Boolean,
    isSendingSms: Boolean,
    isVerifyingCode: Boolean,
    onSendSms: (String) -> Unit,
    onVerify: (String) -> Unit,
    onCancel: () -> Unit
) {
    var phoneNum by remember { mutableStateOf("") }
    var verifyCode by remember { mutableStateOf("") }
    var showReauthConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(smsSent) { if (!smsSent) verifyCode = "" }

    val isAuth = terminal.isAuthenticated()
    val cardBorderColor by animateColorAsState(
        targetValue = if (isAuth) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
        },
        animationSpec = mifiFastEffectsSpec(),
        label = "auth-card-border"
    )
    val statusColor by animateColorAsState(
        targetValue = if (isAuth) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        animationSpec = mifiFastEffectsSpec(),
        label = "auth-status-color"
    )

    if (showReauthConfirm) {
        AlertDialog(
            onDismissRequest = { showReauthConfirm = false },
            title = { Text("重新认证") },
            text = {
                DialogSystemBarsEffect()
                Text("该设备已通过认证，确认要重新认证吗？")
            },
            confirmButton = {
                TextButton(enabled = enabled, shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.TextButtonContentPadding, onClick = {
                    showReauthConfirm = false
                    onSendSms("")
                }) { Text("确认") }
            },
            dismissButton = {
                TextButton(shapes = ButtonDefaults.shapes(), contentPadding = ButtonDefaults.TextButtonContentPadding, onClick = { showReauthConfirm = false }) { Text("取消") }
            }
        )
    }

    androidx.compose.material3.Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = if (isAuth) MaterialTheme.colorScheme.surfaceContainerLow
        else MaterialTheme.colorScheme.surfaceContainerLow,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            cardBorderColor
        )
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    Icons.Default.PhoneAndroid,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = terminal.name.ifEmpty { terminal.terminalMac },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = terminal.terminalMac,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Crossfade(targetState = isAuth, animationSpec = mifiFastEffectsSpec(), label = "auth-status-icon") { authenticated ->
                    Icon(
                        imageVector = if (authenticated) Icons.Default.Check else Icons.Default.Close,
                        contentDescription = if (authenticated) "已认证" else "未认证",
                        tint = statusColor
                    )
                }
            }

            if (terminal.expireTime.isNotEmpty()) {
                val remaining = terminal.remainingTime()
                Text(
                    text = "过期：${terminal.expireTime}（$remaining）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(
                visible = !isAuth || isVerifying,
                enter = fadeIn(mifiFastEffectsSpec()) + expandVertically(mifiFastSpatialSpec()),
                exit = fadeOut(mifiFastEffectsSpec()) + shrinkVertically(mifiFastSpatialSpec())
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalDivider()

                    Crossfade(targetState = isVerifying && isAuth, animationSpec = mifiFastEffectsSpec(), label = "auth-form-title") { reauth ->
                        Text(
                            text = if (reauth) "重新认证" else "需要认证",
                            style = if (reauth) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
                            color = if (reauth) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            fontWeight = if (reauth) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }

                    Crossfade(targetState = smsSent, animationSpec = mifiFastEffectsSpec(), label = "auth-form-step") { sent ->
                        if (!sent) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = phoneNum,
                                    onValueChange = { phoneNum = it },
                                    label = { Text("手机号码") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    enabled = enabled && !isSendingSms,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone)
                                )
                                Button(
                                    contentPadding = ButtonDefaults.ContentPadding,
                                    onClick = { onSendSms(phoneNum) },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = enabled && !isSendingSms && phoneNum.trim().length >= 11,
                                    shapes = ButtonDefaults.shapes(shape = MaterialTheme.shapes.large)
                                ) {
                                    MiFiActionContent(loading = isSendingSms) { Text("发送验证码") }
                                }
                                if (isVerifying) {
                                    TextButton(
                                        onClick = onCancel,
                                        modifier = Modifier.fillMaxWidth(),
                                        shapes = ButtonDefaults.shapes(),
                                        contentPadding = ButtonDefaults.TextButtonContentPadding
                                    ) { Text("取消") }
                                }
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = verifyCode,
                                    onValueChange = { verifyCode = it },
                                    label = { Text("短信验证码") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    enabled = enabled && !isVerifyingCode,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        contentPadding = ButtonDefaults.ContentPadding,
                                        onClick = onCancel,
                                        modifier = Modifier.weight(1f),
                                        shapes = ButtonDefaults.shapes(shape = MaterialTheme.shapes.large)
                                    ) { Text("取消") }
                                    Button(
                                        contentPadding = ButtonDefaults.ContentPadding,
                                        onClick = { onVerify(verifyCode) },
                                        modifier = Modifier.weight(1f),
                                        enabled = enabled && !isVerifyingCode && verifyCode.isNotBlank(),
                                        shapes = ButtonDefaults.shapes(shape = MaterialTheme.shapes.large)
                                    ) {
                                        MiFiActionContent(loading = isVerifyingCode) { Text("验证") }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = isAuth && !isVerifying,
                enter = fadeIn(mifiFastEffectsSpec()) + expandVertically(mifiFastSpatialSpec()),
                exit = fadeOut(mifiFastEffectsSpec()) + shrinkVertically(mifiFastSpatialSpec())
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalDivider()
                    OutlinedButton(
                        contentPadding = ButtonDefaults.ContentPadding,
                        onClick = { showReauthConfirm = true },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = enabled,
                        shapes = ButtonDefaults.shapes(shape = MaterialTheme.shapes.large)
                    ) {
                        Text("重新认证")
                    }
                }
            }
        }
    }
}
