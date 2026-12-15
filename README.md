# OB MiFi Manager

Manage an LBF1A LTE hotspot from your Android phone. Check signal strength, see who's online, and change Wi-Fi settings without opening the router's web interface.

**[Download v2.6.5 (APK)](https://github.com/Flymero/OB-MiFiManager/releases/download/v2.6.5/MiFiManager-v2.6.5.apk)** · [Release notes](https://github.com/Flymero/OB-MiFiManager/releases/tag/v2.6.5) · Android 8.0+ · [MIT License](LICENSE)

## Get started

1. Install the APK and connect your phone to the hotspot's Wi-Fi.
2. Sign in with the router's **admin username and password**. The app connects to `192.168.1.1` over the local network.
3. Optional: enter a recharge number on the login screen to check your data balance, expiry date, and order history. These queries send the number to an external provider. Leave it blank to skip them.

Other hotspots running the same firmware may work. Available features depend on the firmware and data provider.

**Upgrading from v2.6.0?** The GitHub release APKs share the same signing certificate. Install v2.6.5 without uninstalling the previous version.

## Features

- **Dashboard:** Arrange cards for signal, battery, speed, and data usage. Tap the online device count to see who's connected.
- **Wi-Fi:** Change the network name, password, security mode, channel, and auto-off timer. Save or undo each section independently.
- **Devices:** View connection history, inspect a client's IP and MAC addresses, or block and unblock devices.
- **Settings:** Switch SIMs, manage DHCP, DNS, static IP bindings, and the MAC blacklist, or restart the hotspot.

Use the palette icon on the login or settings screen to preview light and dark themes, custom colors, or wallpaper colors on Android 12+.

## Build from source

Use JDK 17, Android SDK Platform 37.0, and Build Tools 36.0.0. Set `sdk.dir` in `local.properties`. On Windows, replace `./gradlew` with `.\gradlew.bat`.

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :app:lintDebug :app:lintRelease
./gradlew :app:assembleRelease
```

APKs are written to `app/build/outputs/apk/`. Release builds use R8, resource shrinking, and the Android debug signing configuration. A different signing key prevents an in-place update.

This unofficial, experimental project was developed with AI assistance. Use it at your own risk.
