# ADB Forward for Android 1.3

[![简体中文](https://img.shields.io/badge/%E6%96%87%E6%A1%A3-%E7%AE%80%E4%BD%93%E4%B8%AD%E6%96%87-57606A?style=flat-square)](./README.md) [![English](https://img.shields.io/badge/Docs-English-0969DA?style=flat-square)](./README.en.md) · [ADB Forward](../README.en.md)

**Tested head unit** · Lynk & Co 05 · 820A · system version 753 · Android 9 · ARM64 · 1920 × 1080

> [!IMPORTANT]
> **The platform build's ADB controls have been tested only on the Lynk & Co 05 (820A, system version 753, Android 9).** Enabling USB or network debugging in the app requires a matching platform signature and system privileges. Other vehicles and firmware versions are unverified.
>
> **The standard Android build and the macOS client require network debugging to be enabled on the target device.** Use a method supported by the device. Installing the standard app cannot bypass manufacturer restrictions on ADB.

The app forwards the device's local TCP port 5555 to a loopback port on an SSH server, defaulting to 5678. An in-app WireGuard connection reaches the SSH server directly from the device. No Mac is required for forwarding.

[![Android head unit showing WireGuard and SSH forwarding on port 5678](../docs/screenshots/android.png)](../docs/screenshots/android.png)

*Standard build in the Android 9 emulator with demo data. The head unit was tested separately.*

## Choose a build

- **Standard** (`local.caradb.forward`). Recommended for general use. Enable network debugging in system settings and import your own WireGuard profile.
- **Platform** (`local.caradb.forward.vehicle`). For authorized firmware maintainers with the matching platform signing material. This variant requests the system shared UID. Firmware policies determine whether it can change debugging settings.

Do not run both builds with the same peer or listener port at the same time.

## Build on macOS

Install JDK 17, Go 1.26.12, Android SDK Platform 34, Build Tools 36.0.0, NDK 28.2.13676358 and zip. Put `go`, `java` and `javac` on PATH. Set `ANDROID_HOME` and `ANDROID_NDK_HOME` if you use custom SDK or NDK locations. The first build needs access to the Go modules in go.mod.

Run the following from the `android` directory. Set `SERIAL` to the target's ADB serial first. The standard build uses the Android debug keystore by default. If it is missing, build a debug app with Android Studio first or supply your own keystore via `CARADB_KEYSTORE` and `CARADB_STORE_PASS`. Keep the same signing key for upgrades.

```sh
bash build.sh
adb -s "$SERIAL" install -r build/CarADBForward-1.3-arm64.apk
```

Use an independent local connection for upgrades. Replacing the app can interrupt its own tunnel before ADB returns the installation result.

For a platform build, set `CARADB_PLATFORM_PK8` and `CARADB_PLATFORM_PEM` to files outside the repository. Alternatively, put the paths alone in `.private/signing/platform.pk8.path` and `.private/signing/platform.pem.path` at the repository root. Run `CARADB_VEHICLE=1 bash build.sh` to produce `build/CarADBForward-1.3-vehicle-arm64.apk`.

## Optional presets

Neither build bundles a preset by default. To include one in a private build, set `CARADB_PRESET` to an external JSON file. This requires Python 3. The accepted fields are `address` (device IPv4), `host` (SSH IPv4), `endpoint` (gateway host and UDP port), `gateway` (gateway public key) and `identity` (device public key). Anyone with the APK can read these values.

**激活预设** (Activate preset) requires a matching 26-character activation code. See [Preset.java](src/Preset.java) for key derivation and identity verification. Protect the code like a private key. Importing a standard WireGuard profile does not require an activation code.

## Upgrades

Upgrading from 1.2 preserves encrypted credentials. Earlier versions require entering the password once more. On first launch, the previous defaults 35555 and 6566 migrate to 5678. Other custom ports are preserved.

## Server and device setup

- Allocate a dedicated WireGuard key pair and unused IPv4 address. Register the device's public key and its /32 on the gateway. Check that the device can reach the gateway over UDP.
- If the gateway and SSH server are separate, allow routing and replies between the peer and the SSH port. The device only needs a route to the SSH host.
- Enable password authentication and reverse forwarding for the SSH account. Consider a dedicated account, `GatewayPorts no` and `PermitListen 127.0.0.1:5678`. Verify that the listener stays on loopback.
- Enable network debugging on a trusted network. The client connects to `127.0.0.1:5555` and leaves ADB authorization policy unchanged. Other devices on the network may also be able to reach the device's port.

## WireGuard example

The following addresses are reserved for documentation. Replace them with your values. Register the device on the gateway using its public key.

```ini
[Peer]
PublicKey = <device public key>
AllowedIPs = 192.0.2.42/32
```

Import only the client profile below on the device. Remove any unencrypted transfer copies when finished.

```ini
[Interface]
PrivateKey = <device private key>
Address = 192.0.2.42/32

[Peer]
PublicKey = <gateway public key>
Endpoint = vpn.example.org:51820
AllowedIPs = 192.0.2.20/32
PersistentKeepalive = 25
```

The app supports one peer, an IPv4 tunnel address and an optional matching preshared key. The endpoint may be a hostname or IP address. Client AllowedIPs must cover the SSH host. Even with a wider prefix, the client routes only the SSH destination through its tunnel. It does not start a system VPN, execute configuration scripts or replace system DNS.

## Start debugging

1. Park and confirm that adbd is running. Changing platform debugging settings can interrupt existing connections. If the firmware blocks port changes, use system settings.
2. Select **导入 .conf 文件** (Import .conf). If your device has no file picker, use **输入配置文本** (Enter configuration) and clear the clipboard afterward. The app encrypts the profile using Android Keystore.
3. Enter the SSH server's tunnel IPv4 address, SSH port (usually 22), username, password and remote listener port (default 5678). Select **开始转发** (Start forwarding). The app supports password authentication and a single password prompt.
4. Verify the SSH fingerprint on first use. For an Ed25519 host key, run `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub` on a trusted server console. Compare the key type actually negotiated. If the host key changes, verify the replacement before resetting trust.
5. Once the app shows **正在转发** (Forwarding), run the commands below on the SSH server. Verify any ADB authorization prompt on the device.

```sh
adb connect 127.0.0.1:5678
adb -s 127.0.0.1:5678 get-state
```

Credentials are encrypted with a separate Android Keystore key and saved automatically after edits. The app remembers **显示** (Show) across launches. Select **隐藏** (Hide) on shared devices. Clear a field to erase its saved value. Removing a WireGuard profile does not erase SSH credentials.

To finish, select **停止转发** (Stop forwarding) in the panel or notification. Then turn off network debugging on the device. **移除配置** (Remove profile) clears the local profile and trusted host fingerprint. Remove the peer from the gateway to revoke network access.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| ADB unavailable | Is adbd listening on local TCP port 5555? |
| No WireGuard handshake | Verify endpoint, UDP connectivity, peer and keys. |
| SSH unreachable | Check the tunnel address, routes, firewall and SSH port. |
| Listener rejected | Check port conflicts and remote forwarding permissions. |

The foreground service maintains the session while you use other apps. On network, handshake, forwarding or SSH failures, retry delays increase from 2 to 4, 8, 15 and 30 seconds, then stay at 30 seconds. A stable connection for 60 seconds resets the delay. Connection attempts time out after 40 seconds. SSH keepalives run every 15 seconds with a 45-second response deadline.

First-use verification requires confirmation. Authentication failure or a changed host key stops the session. After a force stop, deep sleep or power loss you may need to start forwarding manually. There is no automatic boot start. Reconnect ADB after a tunnel interruption if necessary. Redact logs before sharing them.

## Tests

Run the following from the `android` directory. The Java tests use simulated settings. The Go tests use isolated local WireGuard peers, an SSH server and echo traffic.

```sh
bash tests/run.sh
(cd engine && go test -timeout 60s .)
```

After building the standard debug-signed APK, use a dedicated empty Android 9 ARM64 emulator for the instrumentation tests. These clear test app data. Never run them on a real device. Replace the example serial with the emulator's actual serial.

```sh
bash smoke/build.sh
adb -s emulator-5554 install -r build/CarADBForward-1.3-arm64.apk
adb -s emulator-5554 install -r build/check.apk
adb -s emulator-5554 shell am instrument -w local.caradb.smoke/local.caradb.forward.Smoke
```

The optional `TestLiveHost` reads `CARADB_TEST_PROFILE`, `CARADB_TEST_HOST_PUB` and `CARADB_TEST_HOST` for the external client profile, trusted host public key file and server IPv4 address. It stops before authentication. Ensure no other device is using the same peer during this test.
