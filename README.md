<div align="center">

# ADB Forward

从 SSH 服务器调试远端 Android 设备。可用 Mac 中转，也可由车机直接连接。

[![简体中文](https://img.shields.io/badge/%E6%96%87%E6%A1%A3-%E7%AE%80%E4%BD%93%E4%B8%AD%E6%96%87-0969DA?style=flat-square)](./README.md) [![English](https://img.shields.io/badge/Docs-English-57606A?style=flat-square)](./README.en.md)

![Swift](https://img.shields.io/badge/Swift-5-F05138?style=flat-square&logo=swift&logoColor=white)
![C](https://img.shields.io/badge/C-00599C?style=flat-square&logo=c&logoColor=white)
![Java](https://img.shields.io/badge/Java-17-437291?style=flat-square&logo=openjdk&logoColor=white)
![Go](https://img.shields.io/badge/Go-1.26.12-007D9C?style=flat-square&logo=go&logoColor=white)

[macOS](./macos/README.md) · [Android](./android/README.md)

**实测车机** · 领克 05 · 820A · 753 系统 · Android 9

<p align="center">
  <a href="./docs/screenshots/macos.png"><img src="./docs/screenshots/macos.png" width="37%" alt="macOS 菜单栏面板，SSH 正在转发到端口 35555"></a>
  <a href="./docs/screenshots/android.png"><img src="./docs/screenshots/android.png" width="58%" alt="Android 车机横屏界面，WireGuard 与 SSH 正在转发到端口 5678"></a>
</p>

<sub>示例数据 · macOS 菜单栏与 Android 9 模拟器 · 点击图片查看原图</sub>

</div>

> [!IMPORTANT]
> **平台版的 ADB 开启功能仅在领克 05（820A，753 系统，Android 9）上验证过。** 在应用内开启 USB 调试或网络调试需要与固件匹配的平台签名和系统权限。其他车型或系统版本尚未验证。
>
> **普通版和 macOS 客户端只能转发已有的 ADB 连接。** 请先通过设备支持的方式开启网络调试。如果车机厂商限制了 ADB，安装普通版无法解除该限制。

## 选择客户端

两个客户端都主动连接 SSH 服务器。在服务器本机使用 ADB，即可通过隧道访问设备。只需选择其中一种方式。

| | [macOS 菜单栏](./macos/README.md) | [Android 车机](./android/README.md) |
| --- | --- | --- |
| 适合场景 | Mac 能访问设备的 ADB 地址 | 车机有自己的网络，能连接 WireGuard 网关 |
| 运行环境 | macOS 14+，按本机架构构建 | 领克 05 · 820A · 753 系统 · Android 9（ARM64） |
| 连接方式 | 系统 OpenSSH | 应用内 WireGuard 和 SSH |
| 远端默认监听 | `127.0.0.1:35555` | `127.0.0.1:5678` |
| ADB 目标 | 自定义地址，默认端口 5555 | 设备本机 `127.0.0.1:5555` |
| 登录信息 | 沿用 SSH 配置，密码只保留在本次进程内 | 用 Android Keystore 加密保存账号和密码 |

## 工作原理

下图箭头表示 ADB 请求的流向。反向隧道由客户端发起，设备无需接受公网入站连接。

```mermaid
flowchart LR
    A["SSH 服务器上的 adb"] -->|127.0.0.1:35555| M["Mac · OpenSSH"]
    M --> D["目标设备 · adbd"]
    A -->|127.0.0.1:5678| C["车机 · SSH over WireGuard"]
    C --> L["本机 adbd · 5555"]
```

## 快速开始

1. 准备允许远端端口转发的 SSH 账号，在服务器上安装 Android Platform Tools。将远端监听限制在回环地址。
2. 选择一个客户端，按下方说明构建。仅在自己拥有或获授权的设备上开启网络调试。使用车机时请先停车。
3. 在 Mac 菜单栏填写 SSH 主机和设备地址。使用车机时，先导入独立的 WireGuard 配置，再填写隧道内的 SSH 地址和账号。
4. 开始转发，核对 SSH 主机指纹。服务器确认监听后，在 **SSH 服务器本机** 执行以下命令。

```sh
# 使用车机客户端
adb connect 127.0.0.1:5678
adb -s 127.0.0.1:5678 get-state
```

```sh
# 使用 Mac 客户端
adb connect 127.0.0.1:35555
adb -s 127.0.0.1:35555 get-state
```

出现 `device` 表示 ADB 已就绪。如出现 `unauthorized`，请在设备上核对调试授权。更改监听端口后，请同步修改命令。

## 从源码构建

从仓库根目录运行对应命令。两个客户端可以独立构建。

### macOS

安装 Xcode Command Line Tools，详见 [macOS 使用指南](./macos/README.md)。

```sh
bash macos/test.sh
bash macos/build.sh
open macos/build/ADBForward.app
```

### Android

构建脚本面向 macOS 主机，需 JDK 17、Go 1.26.12、Android SDK 和 NDK。版本、签名及模拟器测试见 [Android 使用指南](./android/README.md)。

```sh
bash android/tests/run.sh
(cd android/engine && go test -timeout 60s .)
bash android/build.sh
```

普通版输出到 `android/build/CarADBForward-1.3-arm64.apk`，不含网络预设。安装后可直接导入 WireGuard 配置。

## 断线与重连

- 两端都能在网络恢复后重试，间隔逐步增加到 30 秒。手动停止会取消重试。认证失败或主机指纹变化时，先检查凭据和服务器身份。
- Android 前台服务可在切换应用后维持连接。系统强制停止、深度休眠或断电可能中断服务，重启后需要手动开始转发。
- 突然断电时，SSH 服务器上的旧会话可能暂时占用端口。可由管理员按客户端来源设置 [OpenSSH 保活检查](https://man.openbsd.org/sshd_config#ClientAliveInterval)。隧道恢复后若 ADB 离线，请重新运行 `adb connect`。

## 安全与反馈

> [!WARNING]
> 不要向公网开放 ADB。停止隧道后，设备本身可能还在监听网络调试端口。请在设备上单独关闭网络调试。

将密钥、激活码、真实网络配置和签名材料保存在仓库外。反馈问题时，请提供客户端版本、系统版本、复现步骤和脱敏错误信息。

提交前运行 `git config --local core.hooksPath .githooks`。提交标题和正文使用英文，检查脚本需要 Python 3。
