# OB MiFi Manager

> **Disclaimer**: This project is developed with AI assistance for entertainment and experimental purposes. It is not an official router vendor product. Use at your own risk.

An Android management app for LTE portable WiFi hotspots, providing a native Material 3 Expressive interface for the router at `192.168.1.1`.

**Current release: [v2.6.5](https://github.com/Flymero/OB-MiFiManager/releases/tag/v2.6.5)** · **Android 8.0+** · **[MIT License](LICENSE)**

## Download and Get Started

1. Download [MiFiManager-v2.6.5.apk](https://github.com/Flymero/OB-MiFiManager/releases/download/v2.6.5/MiFiManager-v2.6.5.apk) or browse [all releases](https://github.com/Flymero/OB-MiFiManager/releases).
2. Connect your phone to the supported MiFi router's WiFi network.
3. Open the app and enter the router's admin username and password.
4. Optionally enter a recharge/query number to enable data plan and order queries.

**Upgrading from v2.6.0?** The two GitHub Release APKs share the same signing certificate. Install v2.6.5 over v2.6.0 without uninstalling the app.

Release APKs use the Android debug signing configuration with R8 code minification, obfuscation, and resource shrinking enabled. Local and CI debug keystores can differ, so APKs built in different environments may not install as updates to each other.

## Supported Devices

- LBF1A series LTE portable WiFi routers (and other devices running the same firmware)
- Router API address used by the app: `192.168.1.1`

Feature availability depends on the router firmware. Data plan queries support the providers built into the app; not every carrier or recharge portal is supported.

## Features

### Dashboard

- A compact status card shows signal strength, battery level, download and upload speeds, and the online device count
- Tap **Signal strength** to open the signal monitor or **Online devices** to go straight to the online list
- Customizable cards: add, remove, and reorder the dashboard layout
- Data plan usage progress bar; tap for details and the last successful update time
- Cellular network toggle
- Session / total traffic statistics
- Live uptime counter
- Router unreachable state detection and display

### Signal Monitor

- RSRP / SINR / RSRQ gauge charts
- Cell info: MCC, MNC, TAC, PCI, eNB ID, Cell ID
- Band, bandwidth, EARFCN, CQI, RSSI, TX power

### WiFi Settings

- Enable / disable WiFi, with confirmation before switching it off
- Change the WiFi name, password, and SSID visibility, with confirmation before hiding the SSID
- Choose from the router's supported security modes, with labels for recommended and insecure options
- Advanced settings: channel, bandwidth, maximum clients, and AP isolation
- WiFi auto-off timer (10-60 minutes)
- Save or undo network, advanced, and timer settings independently. Leaving the page with unsaved changes prompts for confirmation.
- WPS push-button and PIN pairing

### Device List

- Swipe between **All**, **Online**, **Blocked**, and **Offline**. The All tab groups devices by status and includes connection history.
- Tap a device to see its MAC and IP addresses, connection type, first connection time, total connected time, and traffic activity.
- Use the device menu to copy its MAC address or block and unblock it. You cannot block the device you are using.

### Device Management

- The device info card shows the model and firmware version. Open **Device details** for the full firmware and hardware versions, release date, and device and SIM identifiers.
- Copy the IMEI, MAC address, serial number, or ICCID directly from device details when available.
- SIM summary with the current mode and carrier; choose SIM 1, SIM 2, or automatic selection in a bottom sheet
- Network mode switching via bottom sheet (based on device capability)
- Local network card with DHCP details, automatic / custom DNS, and static IP bindings
- MAC blacklist management (add / remove / enable / disable)
- Local network and MAC blacklist summaries stay visible while their detail sheets refresh.
- Disconnect-aware blacklist operations with auto-refresh after reconnect
- Actions card with factory reset, admin password change, restart, and logout
- Material 3 Expressive confirmation dialogs for restart and factory reset

### Data Plan Query

- Query remaining data, expiry date, and balance
- User-provided recharge/query number with provider selection and caches isolated by number
- Order history sheet with pagination (10 per page, load more)
- Auto-redirect handling for plan API domain changes
- Last successful update time inside the plan details sheet
- Missing usage, balance, and order amounts are displayed separately from real zero values

### Internet Authentication

- SMS verification for device internet access
- Re-authentication confirmation dialog for already-authenticated devices
- Auto-refresh of authentication status after successful verification

## Appearance

- Tap the palette icon on the login or settings page to preview **System**, **Light**, and **Dark** modes side by side.
- Pick one of seven preset colors or enter a custom HEX value and adjust hue, saturation, and brightness. Compare nine palette styles using live color swatches.
- On Android 12 and newer, you can use the system wallpaper colors instead.
- Apply a theme to save it across restarts. Cancel or dismiss the picker to keep your current theme.
- System bars and the splash screen follow the selected appearance. The system gesture navigation indicator stays visible.
- Settings sheets, confirmations, and user interactions use Material 3 Expressive motion; initial WiFi data loading does not animate switches as if they were user actions.

## Refresh and Caching

Ordinary polling runs only while the relevant page or sheet is active in the foreground. Hidden pages stop their subscriptions. Shared router data blocks reuse cached results and in-flight requests rather than fetching every page's data together.

| Data | Normal refresh behavior |
|------|-------------------------|
| Dashboard status / speed | Every 2 seconds |
| Dashboard device / SIM summary | Every 15 seconds |
| Traffic statistics | Every 10 seconds while displayed |
| Dashboard network details | Every 30 seconds while its card is displayed |
| Signal monitor | Radio measurements every 3 seconds; connection details every 15 seconds |
| Connected devices | Every 15 seconds; blacklist every 60 seconds on the list page |
| WiFi configuration | Read on entry when the 30-second cache has expired; no periodic polling |
| Settings | Device / SIM summary every 15 seconds; other configuration loaded as needed |
| Data plan | One automatic query on first use in each app process or after changing the query number; subsequent queries on dashboard pull-to-refresh |
| Order history | Query only while open, when there is no cache or its 60-second lifetime has expired |

Pull-to-refresh immediately requests the relevant data, joining an existing request where possible. Dashboard pull-to-refresh also queries the plan and invalidates the order cache; closed order history waits until it is opened to query again. Changing the query number clears the previous number's plan, orders, and provider association.

Setting changes trigger targeted reads to confirm the result. These bounded operation checks can continue after leaving a page. Request failures use retry backoff, so the intervals above describe normal operation. Uptime counters advance locally between router reads.

## Login

- Enter the router admin username and password to log in
- "Remember password" saves credentials for auto-login; the password is encrypted using Android Keystore
- Logging out does not clear saved password (when remember is checked)
- Router management uses the local router API. Optional plan and order queries contact external provider services using the recharge/query number.

## Tech Stack

- **Language**: Kotlin
- **UI**: Jetpack Compose + Material 3 Expressive
- **Architecture**: MVVM + Hilt DI
- **Networking**: Retrofit2 + OkHttp + HTTP Digest Auth
- **Min SDK**: Android 8.0 (API 26)

## Build

Build requirements: JDK 17, Android SDK Platform 37.0, and Android SDK Build Tools 36.0.0. The Gradle Wrapper uses Gradle 9.3.1 with Android Gradle Plugin 9.1.1. Compose dependencies use BOM 2026.11.01, including Material 3 1.5.0.

Set `sdk.dir` in the untracked `local.properties` file to your Android SDK location. On Windows, use `gradlew.bat` in place of `./gradlew`.

Local build:

```bash
./gradlew :app:assembleDebug    # Debug build
./gradlew :app:assembleRelease  # Debug-signed release build (minified + shrunk)
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug :app:lintRelease
```

APK outputs:

- Debug: `app/build/outputs/apk/debug/app-debug.apk`
- Release: `app/build/outputs/apk/release/app-release.apk`

The [Build APK workflow](.github/workflows/build.yml) runs Debug Lint and builds a Release APK. Run it manually to get a workflow artifact, or push a new `v*` tag to create a GitHub Release. If a Release already exists for that tag, the workflow preserves its notes and APK instead of overwriting them.

Keep SDK paths, signing keys, credentials, screenshots, and local test data out of commits. The repository's [.gitignore](.gitignore) excludes local build outputs and development artifact directories.

## Permissions

| Permission | Purpose |
|------------|---------|
| `INTERNET` | Access router API and plan query service |
| `ACCESS_NETWORK_STATE` | Check network connectivity |
| `ACCESS_WIFI_STATE` | Check WiFi connection status |

## License

This project is licensed under the [MIT License](LICENSE).

Copyright (c) 2026 Flymero.
