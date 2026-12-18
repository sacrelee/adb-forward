# ADB Forward for macOS

[![简体中文](https://img.shields.io/badge/%E6%96%87%E6%A1%A3-%E7%AE%80%E4%BD%93%E4%B8%AD%E6%96%87-57606A?style=flat-square)](./README.md) [![English](https://img.shields.io/badge/Docs-English-0969DA?style=flat-square)](./README.en.md) · [ADB Forward](../README.en.md)

A menu bar app for macOS 14 and later. It uses the system OpenSSH client to route a remote port to an ADB host reachable from your Mac. The interface is in Chinese.

<p align="center">
  <a href="../docs/screenshots/macos.png"><img src="../docs/screenshots/macos.png" width="402" alt="macOS menu bar panel showing an active SSH tunnel on port 35555"></a>
</p>

<p align="center"><em>The menu bar panel with demo data and automatic reconnection enabled.</em></p>

## Build and run

Install Xcode Command Line Tools and run these commands from the `macos` directory.

```sh
bash test.sh
bash build.sh
open build/ADBForward.app
```

The script builds for the Mac's native architecture and uses an ad hoc signature. Arrange distribution signing and notarization before distributing the app.

## Configure a tunnel

1. Click the menu bar icon and select **编辑配置** (Edit configuration). Enter the SSH server, remote listener port, ADB host and device port. The server field accepts a host, `user@host` or SSH config alias.
2. Save and start forwarding. The SSH server must permit remote forwarding. Check its `GatewayPorts` policy and confirm the port is reachable only on the server's loopback interface.
3. For a new server, compare the fingerprint with a trusted copy before selecting **信任并连接** (Trust and connect). A changed key will block login.

The app uses the system SSH configuration and available keys. It prompts for a password when needed, keeps it in memory and clears it when you change the SSH destination or quit. For encrypted private keys, load the key into your SSH agent first. Multi-step authentication and key passphrase prompts are unsupported.

## Connect from the SSH server

The remote listener defaults to 35555 and the device port to 5555. Adjust the commands if you change the listener.

```sh
adb connect 127.0.0.1:35555
adb -s 127.0.0.1:35555 get-state
```

## Menu bar status

| Indicator | Meaning |
| --- | --- |
| Green check | SSH confirmed the listener. Check ADB separately. |
| Orange arrow | Connecting or waiting to retry. |
| Red exclamation | Connection failed with automatic retries disabled. |
| Gray minus | Forwarding is stopped. |

Automatic reconnection is enabled by default. Delays increase from 2 to 4, 8, 15 and 30 seconds, then stay at 30 seconds. A connection lasting 60 seconds resets the delay. The connection timeout is 25 seconds. SSH sends keepalives at 15-second intervals and treats three unanswered checks as a disconnect.

While waiting for a password, the app continues noninteractive attempts. It does not repeatedly submit a rejected password. The × button closes the panel. Turning off forwarding cancels retries. **退出** (Quit) closes the tunnel and app. Forwarding starts disabled the next time you open it.

## Diagnostics and tests

The panel shows the time, exit status or signal, a short explanation and recent SSH errors. **展开详情** expands the report. **复制错误** copies it. If SSH returns no error text, the app says so.

Each report keeps the last eight error lines in memory, with up to 512 characters per line. Reports survive retries and manual stops. A successful connection, configuration change, fingerprint confirmation or password submission clears the report. Review addresses and account details before sharing logs.

The tests use a simulated SSH process and isolated preferences. They cover retry limits, password prompts, rejected credentials, timeouts, stopping and quitting without a physical device.
