<div align="center">

# ADB Forward

Reach an Android device from your SSH server over a reverse tunnel.

[![简体中文](https://img.shields.io/badge/%E6%96%87%E6%A1%A3-%E7%AE%80%E4%BD%93%E4%B8%AD%E6%96%87-57606A?style=flat-square)](./README.md) [![English](https://img.shields.io/badge/Docs-English-0969DA?style=flat-square)](./README.en.md)

![Swift](https://img.shields.io/badge/Swift-5-F05138?style=flat-square&logo=swift&logoColor=white)
![C](https://img.shields.io/badge/C-00599C?style=flat-square&logo=c&logoColor=white)
![Java](https://img.shields.io/badge/Java-17-437291?style=flat-square&logo=openjdk&logoColor=white)
![Go](https://img.shields.io/badge/Go-1.26.12-007D9C?style=flat-square&logo=go&logoColor=white)

[macOS](./macos/README.en.md) · [Android](./android/README.en.md)

**Tested head unit** · Lynk & Co 05 · 820A · system version 753 · Android 9

<p align="center">
  <a href="./docs/screenshots/macos.png"><img src="./docs/screenshots/macos.png" width="37%" alt="macOS menu bar panel showing an active SSH tunnel on port 35555"></a>
  <a href="./docs/screenshots/android.png"><img src="./docs/screenshots/android.png" width="58%" alt="Android head unit showing WireGuard and SSH forwarding on port 5678"></a>
</p>

<sub>Demo data · macOS menu bar and Android 9 emulator · Click an image to enlarge</sub>

</div>

> [!IMPORTANT]
> **The platform build's ADB controls have been tested only on the Lynk & Co 05 (820A, system version 753, Android 9).** Enabling USB or network debugging in the app requires a matching platform signature and system privileges. Other vehicles and firmware versions are unverified.
>
> **The standard Android build and the macOS client require network debugging to be enabled on the target device.** Use a method supported by the device. Installing the standard app cannot bypass manufacturer restrictions on ADB.

## Choose a client

Both clients open an outbound connection to an SSH server. Run ADB on that server to reach the device through the tunnel. Choose one client for each connection.

| | [macOS menu bar](./macos/README.en.md) | [Android head unit](./android/README.en.md) |
| --- | --- | --- |
| Use when | A Mac can reach the device over ADB | The head unit has its own network and can reach a WireGuard gateway |
| Runtime | macOS 14+, built for the host architecture | Lynk & Co 05 · 820A · 753 · Android 9 (ARM64) |
| Transport | System OpenSSH | In-app WireGuard and SSH |
| Default server listener | `127.0.0.1:35555` | `127.0.0.1:5678` |
| ADB target | Configurable host, port 5555 by default | On-device `127.0.0.1:5555` |
| Credentials | Uses SSH settings and keeps passwords in memory while running | Encrypts the username and password with an Android Keystore key |

## How it works

The arrows show the path of an ADB request. The client initiates the reverse tunnel, so the device does not need a public inbound connection.

```mermaid
flowchart LR
    A["adb on the SSH server"] -->|127.0.0.1:35555| M["Mac · OpenSSH"]
    M --> D["Target device · adbd"]
    A -->|127.0.0.1:5678| C["Head unit · SSH over WireGuard"]
    C --> L["Local adbd · 5555"]
```

## Quick start

1. Use an SSH account that allows remote forwarding. Install Android Platform Tools on the server and restrict the listener to loopback.
2. Build one client using the instructions below. Enable network debugging only on a device you own or have permission to debug. Park before operating a head unit.
3. On macOS, enter the SSH host and device address. On Android, import a dedicated WireGuard profile and enter the SSH host's tunnel address and account details.
4. Start forwarding and verify the SSH host fingerprint. Once the listener is ready, run the matching commands **on the SSH server**.

```sh
# Android client
adb connect 127.0.0.1:5678
adb -s 127.0.0.1:5678 get-state
```

```sh
# macOS client
adb connect 127.0.0.1:35555
adb -s 127.0.0.1:35555 get-state
```

A response of `device` means ADB is ready. For `unauthorized`, check the authorization prompt on the device. Substitute your chosen listener port if you changed the default.

## Build from source

Run the commands for your client from the repository root. The two builds are independent.

### macOS

Install Xcode Command Line Tools. See the [macOS guide](./macos/README.en.md) for setup and troubleshooting.

```sh
bash macos/test.sh
bash macos/build.sh
open macos/build/ADBForward.app
```

### Android

The build scripts target a macOS host with JDK 17, Go 1.26.12, the Android SDK and the NDK. See the [Android guide](./android/README.en.md) for versions, signing and emulator tests.

```sh
bash android/tests/run.sh
(cd android/engine && go test -timeout 60s .)
bash android/build.sh
```

The standard APK is written to `android/build/CarADBForward-1.3-arm64.apk`. It ships without a network preset. Import a WireGuard profile after installation.

## Reconnection

- Both clients retry network failures with increasing delays up to 30 seconds. Stopping a session cancels retries. Check credentials and server identity after an authentication error or host key change.
- The Android foreground service can stay connected while you use other apps. A force stop, deep sleep or power loss may interrupt it. Start forwarding manually after a reboot.
- A stale SSH session can hold the port after sudden power loss. Administrators can configure [OpenSSH client liveness checks](https://man.openbsd.org/sshd_config#ClientAliveInterval) for the client address. Run `adb connect` again if ADB stays offline after the tunnel recovers.

## Security and feedback

> [!WARNING]
> Keep ADB off the public internet. Stopping the tunnel may leave the device's network debugging port open. Turn off network debugging on the device separately.

Keep keys, activation codes, live profiles and signing material outside this repository. Include client and OS versions, reproduction steps and redacted errors in issue reports.

Before committing, run `git config --local core.hooksPath .githooks`. Use English for commit subjects and bodies. The hook requires Python 3.
