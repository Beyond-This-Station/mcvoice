# 内置语音 · Voice Chat

> Minecraft **1.21.1 / NeoForge 21.1.x（Java 21）** 的近距离语音聊天模组：**音量按玩家之间的真实距离衰减**，带左右声像定位和隔墙衰减；还能**用数据线把手机当麦克风**——手机上不用装任何 App。

[特性](#特性) · [安装](#安装) · [按键](#按键) · [距离衰减](#距离衰减) · [手机当麦克风](#用-usb-把手机当麦克风) · [配置](#配置) · [自测](#怎么验证真的能听到) · [自己编译](#自己编译) · [实现要点](#实现要点)

---

## 特性

- 🔊 **距离衰减**：2 格内 100% 音量，8 格 72%，16 格 39%，32 格静音，滑条实时可调。
- 🎧 **左右定位**：按对方相对你的方位分到左右声道，背后来人也能听出方向。
- 🧱 **隔墙变闷**：中间隔着方块时额外压低到约 55%（可关）。
- 📱 **手机当麦克风**：内置网页 + `adb reverse`，USB 插上手机、Chrome 打开一个 localhost 地址就能开麦。
- 🚫 **不用开端口**：语音走原版 Minecraft 的自定义数据包（同一条 TCP 连接），不需要端口转发、不需要内网穿透。
- 📦 **零依赖**：纯 Java，音频编码/重采样/混音全部自己实现，不依赖任何原生库。
- 🖥️ **HUD**：左下角显示谁在说话、距离多远；自己开麦时有绿色指示灯。
- 🎛️ **游戏内设置**：`B` 键打开，麦克风设备、增益、静音阈值、听距、曲线等全部可视化调。

## 安装

1. 下载 `mcvoice-1.21.1-1.0.0.jar`，放进 `mods/` 目录。
2. **联机时服务端也必须装同一个 jar**（单机 / 局域网开房时主机就是服务端，装了就行）。
3. 启动游戏，进世界后按 `B` 检查设置，按 `V`（或直接说话）试试。

> 需要 Minecraft 1.21.1 + NeoForge 21.1.x 和 Java 21（本模组在 NeoForge 21.1.219 上构建）。

## 按键

| 按键 | 作用 |
|---|---|
| `B` | 语音设置 |
| `M` | 麦克风静音 / 取消静音 |
| `V` | 按住说话（需先把「触发方式」切成「按键说话」） |

按键可在 `选项 → 控制 → 按键绑定 → 语音聊天` 里改。

## 距离衰减

每个人听到的音量由双方距离决定：

```
d ≤ 全音量距离            → 100%
全音量距离 < d < 最大听距  → (1 - (d-全音量距离)/(最大听距-全音量距离)) ^ 衰减曲线
d ≥ 最大听距              → 0（完全听不到）
```

默认参数（全音量距离 2 格、最大听距 32 格、曲线 1.5）下的实际音量：

| 距离 | 2 | 8 | 16 | 24 | 32 |
|---|---|---|---|---|---|
| 音量 | 100% | 72% | 39% | 14% | 0% |

服务端还有一个硬上限 `mcvoice-server.json → maxRange`（默认 48 格），超出范围的包根本不会转发，用来控制带宽。

## 用 USB 把手机当麦克风

手机端**不需要安装 App**，也不需要 root。

**为什么必须用 localhost**：浏览器只允许在「安全来源」（https 或 localhost）下调用麦克风。模组把网页挂在电脑的 `127.0.0.1` 上，再用 `adb reverse` 把它映射到手机的 localhost，于是手机打开的是 `http://localhost:8765/`——属于安全来源，麦克风才能用。

### 步骤

1. **打开手机的 USB 调试**：设置 → 关于手机 → 连点「版本号」7 次 → 开发者选项 → 打开「USB 调试」。
2. **数据线连接电脑**，手机上弹「允许 USB 调试吗？」→ 允许。
3. 游戏里按 `B` → 点 **「启动手机麦克风」**
   - 没找到 adb 时按钮会变成 **「下载 adb (约 7MB)」**，点一下自动装好；
   - 也可以自己装 platform-tools，或把 `adb.exe` 放到 `config/mcvoice/adb/adb.exe`。
   - 成功后聊天栏会提示：`USB 已转发。请在手机 Chrome 打开 http://localhost:8765/`
4. **手机 Chrome 打开该地址** → 点「开始说话」→ 允许麦克风。
5. 设置里的「输入」会自动切到 **手机(USB)**，状态行显示 `手机在线` 就说明声音已经进游戏了。

> - 手机页面要保持在前台，**锁屏会暂停**麦克风（安卓的限制）。
> - 换回电脑麦克风：设置里把「输入」切回「本机麦克风」。

## 配置

首次运行在 `config/` 下生成两个文件。

**`config/mcvoice.json`（客户端）**

| 字段 | 默认 | 说明 |
|---|---|---|
| `enabled` | true | 麦克风总开关 |
| `muted` | false | 是否静音 |
| `pushToTalk` | false | true = 按住 `V` 才说话 |
| `audioInput` | `"mic"` | `mic` 本机麦克风 / `phone` 手机 |
| `phonePort` | 8765 | 手机网页用的本地端口 |
| `micDevice` | `""` | 采集设备名，空 = 系统默认 |
| `micGain` | 1.0 | 麦克风增益（0.25 ~ 6） |
| `vadThresholdDb` | -45 | 低于这个电平算静音（-70 ~ -20 dBFS） |
| `packetMs` | 40 | 每个包装多长音频（20/40/60/80），越小延迟越低 |
| `voiceVolume` | 1.0 | 语音总音量（再乘游戏「主音量」） |
| `maxDistance` | 32 | 最大听距（格） |
| `referenceDistance` | 2 | 全音量距离（格） |
| `falloff` | 1.5 | 衰减曲线，1 = 线性，越大越「近才听得清」 |
| `occlusion` / `occlusionFactor` | true / 0.55 | 隔墙衰减开关与倍数 |
| `showHud` / `hudRadius` | true / 0 | 左下角说话列表 |

**`config/mcvoice-server.json`（服务端）**

| 字段 | 默认 | 说明 |
|---|---|---|
| `maxRange` | 48 | 服务端最大转发半径（格） |
| `enabled` | true | 服务端语音总开关 |
| `maxPacketsPerSecond` | 60 | 单玩家限流 |
| `echoToSender` | false | 把自己的声音回传给自己，用于单人自测 |

## 怎么验证真的能听到

- **单人自测**：把 `config/mcvoice-server.json` 里的 `echoToSender` 改成 `true`，进游戏说话就能听见自己的声音绕一圈回来——说明采集、编码、转发、播放整条链路都通。测完改回 `false`。
- **两人验证**：主机开「对局域网开放」，朋友用局域网 IP 加入（两端都装了模组）。走远/靠近，音量应平滑变化，32 格外完全听不见。

## 常见问题

| 现象 | 处理 |
|---|---|
| 「无法打开麦克风」 | Windows 设置 → 隐私 → 麦克风，允许桌面应用访问；确认设备没被别的软件占用 |
| 自己有绿灯但别人听不到 | 服务端没装模组（聊天栏会提示），或对方超出听距 |
| 声音闷 / 杂音 | 调低麦克风增益（0.5~1.5），或把静音阈值调到 -40 左右 |
| 延迟大 | `packetMs` 调成 20；检查网络（TCP 转发，弱网不如 UDP 方案） |
| 手机打不开 `http://localhost:8765` | 没点「启动手机麦克风」/ adb reverse 失败 / 手机没允许 USB 调试 |
| 手机提示麦克风被拒 | 确认地址是 `localhost` 而不是手机 IP，并允许了麦克风权限 |

## 自己编译

需要 JDK 21 + Gradle 8.10.2（ModDevGradle 2.0.107）：

```bash
# 在本目录用 mc 目录里的 Gradle 8.10.2（build\port\gradle-8.10.2）
gradle build
# 产物: build/libs/mcvoice-1.21.1-1.0.0.jar
```

> 本机网络把 `maven.neoforged.net` 换成了 `neoforged.forgecdn.net` 镜像，并因 NeoFormRuntime 在
> 本机 JDK 21 上编译 Minecraft 源码失败而暂时跳过 `createMinecraftArtifacts`（改用已编好的产物）。
> 详细步骤和注意事项见 mc 目录下的 `mcvoice-使用说明.md`。

## 实现要点

```
麦克风 → 增益/噪声门 → 47 阶 FIR 抗混叠 → 重采样到 16 kHz
       → IMA ADPCM 4bit（20 ms = 320 采样 = 160 字节，64 kbps）
       → 自定义数据包（NeoForge CustomPacketPayload，可选通道，走原版 TCP）
服务端 → 按 maxRange 中继给附近玩家
客户端 → 解码 → 重采样到声卡采样率 → 每个说话者一条环形缓冲
       → 按距离算增益 + 左右声像 → 混音 → SourceDataLine 输出
```

- 音频全部在独立线程，主线程每 tick 只做一次距离/声像计算。
- 距离/隔墙判定在客户端做（用真实玩家坐标 + 射线检测），服务端只负责范围过滤和限流。
- 手机麦克风：内置 HTTP + WebSocket 服务（手写帧解析），网页用 AudioWorklet（不支持时退回 ScriptProcessor）采集并以 PCM16 推流。

## 项目结构

```
src/main/java/com/mcvoice/
  McVoice.java              模组入口
  VoiceConfig.java          客户端配置
  audio/    AdpcmCodec StreamResampler LowPassFir FloatRing
            AudioCapture(采集+编码)  AudioPlayback(混音+衰减)  MicDevices
  net/      VoiceChannel VoiceUpPacket VoiceDownPacket
  server/   ServerRelay(距离中继+限流)  ServerConfig
  client/   ClientVoice ClientKeys VoiceHud VoiceSettingsScreen ClientPackets
  phone/    PhoneMicServer(HTTP+WebSocket)  AdbHelper
src/main/resources/assets/mcvoice/phone/mic.html   手机端网页
```

## License

[MIT](LICENSE)
