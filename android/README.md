# CF 优选（Android）

Cloudflare 边缘 IP 并发测速与优选。`cf-optimize.sh` 的原生 App 版本：探测在手机本地完成，
结果只反映本机当前网络出口的链路质量。

三个页面：**扫描**（参数与结果）、**历史**（每次登顶的 IP 与趋势）、**段**（/24 质量记忆）。

## 构建

```bash
export JAVA_HOME="<JDK 21+ 的路径>"      # macOS + Android Studio 通常是
                                        # /Applications/Android Studio.app/Contents/jbr/Contents/Home

cd android
./gradlew :app:assembleDebug        # 产物 app/build/outputs/apk/debug/
./gradlew :app:testDebugUnitTest    # 纯 JVM 单测，无需设备
```

> **Gradle 8.13 在 JDK 25 上会崩溃**，报错只有一行 `25.0.3`（`JavaVersion.parse` 认不出 25.x），
> 连 `gradle help` 都会失败。本工程用 Gradle 9.0.0，wrapper 已随仓库提供，直接 `./gradlew` 即可。

- compileSdk / targetSdk = 36，minSdk = 26（实测在 API 37 设备上可正常侧载）
- 首次构建需联网拉取 Compose / OkHttp（约 200 MB），之后可加 `--offline`
- 构建前需自建 `android/local.properties`，内容为 `sdk.dir=<你的 Android SDK 路径>`

## 安装

```bash
adb install -r app/build/outputs/apk/debug/CF优选-v0.3.3-debug.apk
```

> ColorOS / OxygenOS 会在安装前弹出"应用解析"安全检测，且**锁屏状态下会直接失败**
> （`adb install` 返回 `-99`，`pm install-commit` 长时间无响应）。请先解锁屏幕再安装。
>
> debug 包名带 `.debug` 后缀，可与 release 并存，且覆盖安装时保留本地历史。

## 使用

1. 点「开始优选」，填写节点域名（如 `node.example.com`）。
2. 按需调整参数（见下表），确认后再次点「开始优选」。
3. 扫描分两步：先解析域名的 A 记录做**保底候选**，再走**阶段一**全池粗扫；
   若开启了聚焦段数，还会对最优质的几个 /24 做**阶段二**整段复扫，卡片上会显示「阶段 2/2」。
4. 完成后任意结果行点按即可复制该 IP；导出 CSV、Clash hosts 片段在右下「导出」里。
5. 「历史」页累积每次的登顶结果，IP 榜与时间线同样点按复制。
6. 「段」页看每个 /24 的命中率、质量分布，以及会被跳过的受限段。

## 参数

| 参数 | 默认 | 说明 |
|---|---:|---|
| 候选数量 | 1000 | 抽样多少个 /24，每段取 1 个 IP |
| 重复次数 | 3 | 每个 IP 探测几次，取成功样本均值 |
| 并发数 | 100 | Wi-Fi 下 300 仍线性；蜂窝建议 30 |
| 单次超时 | 4 s | 超时直接判失败 |
| 聚焦段数 | 3 | 阶段二整段复扫的 /24 个数，0 为关闭（只跑阶段一） |
| 跳过历史劣质段 | 开 | 跳过已知受限/空段，省时间 |
| 受限判定阈值 | 2 | 连续 N 次 403 且从未成功即判该 /24 受限，范围 1–5 |

参数在**关闭参数面板时**即写入本地配置，参数卡与「段」页的判定口径随之更新；
「开始优选」使用面板里的当前值，不必先关面板再重开。

## 与脚本的差异

| 项 | 脚本 | App |
|---|---|---|
| 采样 | /24 内随机主机位 2..254 | 相同 |
| 成功判定 | TLS 握手完成 | 相同 |
| 计时口径 | `time_connect` / `time_appconnect` | 相同（`secureConnectStart` / `secureConnectEnd` 为边界） |
| 排序 | 失败率 → TLS | **2xx/3xx 优先** → 失败率 → TLS（脚本会把只返回 403 的 IP 排第一） |
| 轮次 | 单轮 | 两阶段 + 段记忆 |
| CSV 列名 | `IP,失败率(%),平均TLS握手(ms),平均TCP连接(ms),成功次数` | 相同 |

## 参数建议

实测（同一 Wi-Fi 出口，300 次探测）：

| 并发 | 吞吐 | TLS 中位 |
|---:|---:|---:|
| 20 | 7.4 次/s | 637 ms |
| 100 | 26.4 次/s | 681 ms |
| 300 | 63.8 次/s | 614 ms |

吞吐近似线性且时延不劣化，故默认 100；蜂窝网络建议降到 30（RRC 状态迁移会排队）。

阶段一的候选有效率**随线路波动较大**，近 5 轮真机记录为 16% / 23% / 26% / 37% / 40%，
参数面板按 28% 给预期值。开启阶段二后整体有效率会升到 67% 左右 —— 那是因为复扫的都是好段，
不代表候选池的真实比例。

## 结构

```
core/    CIDR 解析、无偏抽样、结果模型与排序、/24 段逻辑（Segments）
net/     Prober（自定义 Dns + EventListener 计时）、ScanEngine（并发）、
         RangeFetcher（网段）、DnsSeed（DNS 保底）
data/    Settings（DataStore）、HistoryStore（历史）、SegmentStore（段记忆）
export/  CSV / Clash hosts
ui/      ScanScreen、HistoryScreen、SegmentScreen 及各自 ViewModel、components
```
