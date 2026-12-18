# ADB Forward · Android 1.3

[![简体中文](https://img.shields.io/badge/%E6%96%87%E6%A1%A3-%E7%AE%80%E4%BD%93%E4%B8%AD%E6%96%87-0969DA?style=flat-square)](./README.md) [![English](https://img.shields.io/badge/Docs-English-57606A?style=flat-square)](./README.en.md) · [ADB Forward](../README.md)

**实测车机** · 领克 05 · 820A · 753 系统 · Android 9 · ARM64 · 1920 × 1080

> [!IMPORTANT]
> **平台版的 ADB 开启功能仅在领克 05（820A，753 系统，Android 9）上验证过。** 在应用内开启 USB 调试或网络调试需要与固件匹配的平台签名和系统权限。其他车型或系统版本尚未验证。
>
> **普通版和 macOS 客户端只能转发已有的 ADB 连接。** 请先通过设备支持的方式开启网络调试。如果车机厂商限制了 ADB，安装普通版无法解除该限制。

应用把设备本机的 TCP 5555 转发到 SSH 服务器的回环地址，默认端口 5678。设备通过应用内 WireGuard 连接服务器，不需要 Mac 在旁边转发。

[![Android 车机横屏界面，WireGuard 与 SSH 正在转发到端口 5678](../docs/screenshots/android.png)](../docs/screenshots/android.png)

*普通版应用截图，使用 Android 9 横屏模拟器和示例数据。*

## 选择构建版本

- **普通版** `local.caradb.forward`。适合大多数使用者。请在设备系统设置中手动开启网络调试。首次使用可直接导入自己的 WireGuard 配置。
- **平台版** `local.caradb.forward.vehicle`。仅适用于拥有固件签名权限的设备维护者。该版本声明系统共享 UID，需匹配固件的签名和权限策略。调试开关是否生效由系统决定。两个版本不要同时使用同一 Peer 或监听端口。

## 在 macOS 上构建

准备 JDK 17、Go 1.26.12、Android SDK Platform 34、Build Tools 36.0.0、NDK 28.2.13676358 和 zip。确保 `go`、`java`、`javac` 在 PATH 中。脚本默认使用用户目录下的 Android SDK，可设置 `ANDROID_HOME` 和 `ANDROID_NDK_HOME`。首次构建需要下载 go.mod 指定的模块。

在本目录执行以下命令。普通版默认使用 Android 开发环境的调试证书。如果尚无调试证书，可先在 Android Studio 构建一个调试应用，或通过 `CARADB_KEYSTORE` 和 `CARADB_STORE_PASS` 指定自有签名。升级时请沿用同一签名。

```sh
bash build.sh
adb -s "$SERIAL" install -r build/CarADBForward-1.3-arm64.apk
```

请先将环境变量 `SERIAL` 设为实际设备序列号。通过本应用的转发连接升级自身会中断当前通道，建议使用独立的本地连接。

平台版需要通过环境变量 `CARADB_PLATFORM_PK8`、`CARADB_PLATFORM_PEM` 指定仓库外的密钥和证书文件。也可在仓库根目录被忽略的 `.private/signing/` 下使用 `platform.pk8.path` 和 `platform.pem.path`，两个文件分别只写路径。执行 `CARADB_VEHICLE=1 bash build.sh`，生成 `build/CarADBForward-1.3-vehicle-arm64.apk`。

## 可选预设

两种版本都默认不包含网络预设。自用构建可通过 `CARADB_PRESET` 指定外部 JSON 文件，需要 Python 3。只接受 `address`（设备 IPv4）、`host`（SSH IPv4）、`endpoint`（网关域名与 UDP 端口）、`gateway`（网关公钥）和 `identity`（设备公钥）。预设里的地址和公钥对拿到安装包的人可见。

「激活预设」需要与设备公钥配对的 26 位激活码。密钥派生和公钥校验见 [Preset.java](src/Preset.java)。请按私钥保管激活码。普通 WireGuard 配置直接通过文件导入，无需激活码。

## 升级

从 1.2 升级会保留加密登录信息。从更早版本升级需重新输入一次密码。首次打开时，旧默认监听端口 35555 或 6566 会调整为 5678，其他自定义值保持不变。

## 服务器和车机准备

- 给车机分配独立的 WireGuard 密钥对和未占用的隧道 IPv4。不要复用 Mac 或手机的 Peer。服务端登记车机**公钥**，该 Peer 的 AllowedIPs 填车机地址 /32。确保服务端 UDP 入口可以从车机蜂窝网络访问。
- 如果 WireGuard 网关和 SSH 主机是两台机器，需允许车机 Peer 到 SSH 主机 TCP 端口的路由、回程和防火墙放行。车机无需通过 VPN 访问整个局域网。
- SSH 服务器需要允许密码认证和远端端口转发。建议使用独立调试账户、GatewayPorts no，并限制 PermitListen 到 127.0.0.1:5678。务必确认该端口只监听在回环地址上。不要将 ADB 端口映射到公网。
- 使用前在可信网络中开启车机的网络调试（TCP 5555）。转发引擎仅连接本机 127.0.0.1:5555，不修改系统的 ADB 授权策略。开启系统网络调试可能让同一局域网的其他设备也能访问该端口。

## 车机配置示例

下列地址是文档示例。请替换为实际值。假设车机分配到 192.0.2.42、SSH 主机为 192.0.2.20，服务端记录如下。

```ini
[Peer]
PublicKey = <车机公钥>
AllowedIPs = 192.0.2.42/32
```

只将下面这份客户端文件导入车机。推荐使用可信介质导入专用 .conf，导入后移除明文副本。不要把私钥发到聊天中。

```ini
[Interface]
PrivateKey = <车机私钥>
Address = 192.0.2.42/32

[Peer]
PublicKey = <WireGuard 网关公钥>
Endpoint = vpn.example.org:51820
AllowedIPs = 192.0.2.20/32
PersistentKeepalive = 25
```

支持单个 Peer、IPv4 隧道地址和可选 PresharedKey。若启用预共享密钥，两端应一致。入口可填可解析的域名或 IP，需要车机现有网络能够访问。客户端 AllowedIPs 必须包含 SSH 主机，即使填入更大范围，应用也只将该 SSH 地址送入 WireGuard。不会启用 Android 系统 VPN，不执行配置脚本，不修改系统 DNS。

## 开始调试

- 在车机上确认 adbd 正在运行。平台版切换调试开关时可能中断已有调试连接。若系统拒绝写入端口，请改用系统提供的调试设置。
- 未使用预设时，在车机点「导入 .conf 文件」。没有文件选择器时，可用「输入配置文本」，随后清理剪贴板。应用用 Android Keystore 中的 AES 密钥加密保存配置，原文件由你保管。
- 分别填写 SSH 隧道内 IPv4、端口（通常 22）、用户名、密码和远端监听端口（默认 5678）。点「开始转发」。本版支持密码或单次密码式交互认证。账号密码用独立的 Android Keystore 密钥加密，编辑后自动保存，停止和重新打开均保留。点「显示」后会记住明文显示偏好，共用车机请点「隐藏」。删除输入框内容可清除对应记录。移除 WireGuard 配置不清除登录信息。
- 首次连接时核对 SSH 主机 SHA256 指纹。可在可信的服务器控制台通过 `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub` 查看 Ed25519 指纹，实际密钥类型应与服务器协商结果一致。确认匹配后再信任。已保存指纹变更会阻止登录，核实变更原因后才能重置。
- 看到「正在转发」后，在 **SSH 服务器本机** 执行下列命令。如车机弹出授权框，请核对后再允许。若修改监听端口，请相应修改命令。

```sh
adb connect 127.0.0.1:5678
adb -s 127.0.0.1:5678 get-state
```

- 结束时点车机面板或常驻通知中的「停止转发」，并关闭车机网络调试。可通过「移除配置」清除本机导入的 WireGuard 配置和主机指纹。需要撤销设备访问时，在网关上同时移除车机 Peer。

## 运行与排查

- 前台服务运行时可切换到其他应用。网络、握手超时、远端监听失败及 SSH 断开按 2、4、8、15、30 秒退避，之后每 30 秒重试，稳定运行 60 秒后重置。连接阶段最多等待 40 秒，SSH 每 15 秒保活，保活回复超过 45 秒视为故障。手动停止立即取消重试。
- 等待首次信任时需人工核对。认证失败或主机密钥变更会停止本次会话，避免反复提交错误口令。系统强制停止、深度休眠、断电或重启后不保证继续运行，恢复后需手动开启。没有开机自启。
- 「ADB 未就绪」先核对车机 TCP 调试开关和本机回环可达性。「WireGuard 握手未完成」检查入口、UDP 出网、Peer 和密钥。「SSH 不可达」检查隧道地址、转发路径和端口。「监听失败」检查远端端口占用和 SSH 转发权限。
- 反向端口只接受 SSH 服务器本机来源。隧道恢复后，原先的 ADB 连接可能需要重新执行 adb connect。分享诊断前请检查网络地址。不要发送密钥或密码。

## 测试

在本目录运行以下命令。Java 测试使用模拟设置，Go 测试使用本机隔离的 WireGuard 节点、SSH 服务和回显流量。

```sh
bash tests/run.sh
(cd engine && go test -timeout 60s .)
```

普通调试签名版构建完成后，可在空白 Android 9 ARM64 模拟器上验证加密回填、后台重试和停止行为。测试会清理测试应用的数据，切勿在真实设备上运行。将下列序列号换成专用模拟器的实际序列号。

```sh
bash smoke/build.sh
adb -s emulator-5554 install -r build/CarADBForward-1.3-arm64.apk
adb -s emulator-5554 install -r build/check.apk
adb -s emulator-5554 shell am instrument -w local.caradb.smoke/local.caradb.forward.Smoke
```

可选的 `TestLiveHost` 读取 `CARADB_TEST_PROFILE`、`CARADB_TEST_HOST_PUB` 和 `CARADB_TEST_HOST`，分别为仓库外的客户端配置路径、可信 SSH 主机公钥文件路径和服务器 IPv4。该测试在认证前终止。请先确认同一 Peer 未在其他设备运行。
