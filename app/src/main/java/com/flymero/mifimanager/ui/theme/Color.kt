package com.flymero.mifimanager.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val PrimaryLight = Color(0xFF2F5DA8)
val OnPrimaryLight = Color(0xFFFFFFFF)
val PrimaryContainerLight = Color(0xFFD9E3FF)
val OnPrimaryContainerLight = Color(0xFF16325F)
val SecondaryContainerLight = Color(0xFFE4EBFF)
val SurfaceLight = Color(0xFFFFFFFF)
val BackgroundLight = Color(0xFFF7F8FC)
val SurfaceContainerLight = Color(0xFFFFFFFF)
val SurfaceContainerLowLight = Color(0xFFFDFDFF)
val SurfaceVariantLight = Color(0xFFF1F4FA)
val OutlineVariantLight = Color(0xFFE1E5EF)
val TextPrimaryLight = Color(0xFF111827)
val TextSecondaryLight = Color(0xFF5F6673)
val TextTertiaryLight = Color(0xFF8A90A0)

val PrimaryDark = Color(0xFFB3C7FF)
val OnPrimaryDark = Color(0xFF002B6B)
val PrimaryContainerDark = Color(0xFF16325F)
val OnPrimaryContainerDark = Color(0xFFD9E3FF)
val SecondaryContainerDark = Color(0xFF24324D)
val SurfaceDark = Color(0xFF11131A)
val BackgroundDark = Color(0xFF0D0F14)
val SurfaceContainerDark = Color(0xFF171A22)
val SurfaceContainerLowDark = Color(0xFF141821)
val SurfaceVariantDark = Color(0xFF222734)
val OutlineVariantDark = Color(0xFF3B4252)
val TextPrimaryDark = Color(0xFFF3F4F6)
val TextSecondaryDark = Color(0xFFB4BCCB)
val TextTertiaryDark = Color(0xFF8A94A6)

val Success @Composable get() = if (LocalIsDarkTheme.current) Color(0xFF87DBAB) else Color(0xFF11633D)
val SuccessContainer = Color(0xFFE6F4EA)
val SuccessContainerDark = Color(0xFF0F2E1A)
val Warning @Composable get() = if (LocalIsDarkTheme.current) Color(0xFFFFD075) else Color(0xFF774900)
val WarningContainer = Color(0xFFFFF4E1)
val WarningContainerDark = Color(0xFF2E2008)
val ErrorLight = Color(0xFFD93025)
val ErrorContainerLight = Color(0xFFFDECEA)
val ErrorContainerDark = Color(0xFF3D1410)

val SignalExcellent @Composable get() = Success
val SignalGood @Composable get() = if (LocalIsDarkTheme.current) Color(0xFFB0D78B) else Color(0xFF416522)
val SignalFair @Composable get() = Warning
val SignalPoor @Composable get() = if (LocalIsDarkTheme.current) Color(0xFFFFB783) else Color(0xFF8B4000)
val SignalBad @Composable get() = MaterialTheme.colorScheme.error

val BatteryMedium @Composable get() = Warning
val BatteryLow @Composable get() = MaterialTheme.colorScheme.error

val SpeedUpload = PrimaryLight
val SpeedDownload @Composable get() = Success
