param([string]$AndroidSdk = 'D:\Android\Sdk')
$ErrorActionPreference = 'Stop'
$adb = Join-Path $AndroidSdk 'platform-tools/adb.exe'
$component = 'com.flymero.mifimanager.simpreview/com.flymero.mifimanager.ui.device.SimSheetProbeActivity'
function Capture-Preview([string]$name) {
    Start-Sleep -Seconds 3
    & $adb shell uiautomator dump /sdcard/sim-preview-capture.xml
    & $adb pull /sdcard/sim-preview-capture.xml (Join-Path $PSScriptRoot "$name.xml")
    [xml]$tree = Get-Content -LiteralPath (Join-Path $PSScriptRoot "$name.xml") -Raw
    if ($tree.SelectNodes('//node[@package="com.flymero.mifimanager.simpreview"]').Count -eq 0) {
        throw 'Preview is not visible; refusing to capture another app'
    }
    & $adb shell screencap -p /sdcard/sim-preview-capture.png
    & $adb pull /sdcard/sim-preview-capture.png (Join-Path $PSScriptRoot "$name.png")
}
function Tap-Label([string]$file, [string]$text) {
    [xml]$tree = Get-Content -LiteralPath (Join-Path $PSScriptRoot "$file.xml") -Raw
    $node = $tree.SelectNodes('//node') | Where-Object { $_.text -eq $text } | Select-Object -First 1
    if (!$node) { throw "Label not found: $text" }
    $coords = [regex]::Matches($node.ParentNode.bounds, '\d+') | ForEach-Object { [int]$_.Value }
    $x = [int](($coords[0] + $coords[2])/2)
    $y = [int](($coords[1] + $coords[3])/2)
    & $adb shell input tap $x $y
}
& (Join-Path $PSScriptRoot 'install-preview.ps1') -AndroidSdk $AndroidSdk
Capture-Preview 'sheet-manual'
& $adb shell am start -S -n $component --es pending 1
Capture-Preview 'sheet-pending'
& $adb shell am start -S -n $component
Start-Sleep -Seconds 3
Tap-Label 'sheet-manual' '中国电信'
Start-Sleep -Seconds 3
Capture-Preview 'sheet-switched'
& $adb shell am start -S -n $component --ez automatic true
Capture-Preview 'sheet-automatic'
Tap-Label 'sheet-automatic' '中国移动'
Start-Sleep -Seconds 3
Capture-Preview 'sheet-auto-to-manual'
& $adb shell am start -S -n $component --ef fontScale 1.5 --ez dark false
Capture-Preview 'sheet-large-font'
& $adb shell am start -S -n $component --ez sheet false
Capture-Preview 'compact-card'