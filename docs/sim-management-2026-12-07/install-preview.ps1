param(
    [string]$AndroidSdk = 'D:\Android\Sdk'
)
$ErrorActionPreference = 'Stop'
$expectedId = 'com.flymero.mifimanager.simpreview'
$apk = Join-Path $PSScriptRoot 'probe-build/outputs/apk/debug/app-debug.apk'
$metadata = Get-Content -LiteralPath (Join-Path (Split-Path $apk) 'output-metadata.json') -Raw | ConvertFrom-Json
if ($metadata.applicationId -ne $expectedId) { throw "Unexpected preview app ID: $($metadata.applicationId)" }
$aapt = Join-Path $AndroidSdk 'build-tools/36.0.0/aapt.exe'
$badging = & $aapt dump badging $apk
if ($LASTEXITCODE -ne 0) { throw 'Unable to inspect preview APK' }
if (-not ($badging | Where-Object { $_.StartsWith("package: name='$expectedId' ") })) {
    throw 'Actual APK package is not the isolated preview package'
}
if ($badging | Where-Object { $_ -match "uses-permission: name='android.permission.INTERNET'" }) {
    throw 'Offline preview unexpectedly contains network permission'
}
$adb = Join-Path $AndroidSdk 'platform-tools/adb.exe'
& $adb install -r $apk
if ($LASTEXITCODE -ne 0) { throw 'Preview installation failed' }
& $adb shell am start -S -n "$expectedId/com.flymero.mifimanager.ui.device.SimSheetProbeActivity"
if ($LASTEXITCODE -ne 0) { throw 'Preview launch failed' }
Start-Sleep -Seconds 2
& $adb shell pidof $expectedId
if ($LASTEXITCODE -ne 0) { throw 'Preview did not stay running' }
