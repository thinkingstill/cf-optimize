# Cloudflare 优选工具

从 Cloudflare 官方 IPv4 网段随机抽样，逐个做 TCP + TLS 握手，按「正常响应优先 → 失败率 → TLS 时延」排序，
挑出当前网络下最快**且真正可用**的边缘 IP。

同一套测量口径，两个交付物：

| 形态 | 实现 | 适用场景 |
|---|---|---|
| **CLI** | `cf-optimize.sh`（bash + curl + perl + awk） | 路由器旁的 Mac / Linux / NAS，可挂 cron |
| **Android** | 原生 App（Kotlin + Compose） | 手机直接测；结果落库，可观察多次优选的变化 |

## 为什么需要它

Cloudflare 的边缘 IP 是 anycast：同一个域名在不同运营商、不同地区会被调度到不同机房，
握手时延能差出几倍。把域名的 DNS 解析固定到一个更近的 IP，可以明显降低首包与 TLS 握手时间。

但"哪个 IP 更快"没有通用答案 —— 它取决于你的出口线路。所以必须在**你自己的网络里**测。

## 实测数据

测试条件：Wi-Fi 接入，`www.cloudflare.com`，HTTP/1.1，超时 4 s，每 IP 1 次，共 300 次探测。

| 并发 | 耗时 | 吞吐 | TLS 中位 | TLS p90 |
|---:|---:|---:|---:|---:|
| 20 | 40.3 s | 7.4 次/s | 637 ms | 1594 ms |
| 50 | 18.3 s | 16.4 次/s | 635 ms | 1572 ms |
| 100 | 11.4 s | 26.4 次/s | 681 ms | 971 ms |
| 150 | 8.2 s | 36.7 次/s | 655 ms | 1285 ms |
| 300 | 4.7 s | 63.8 次/s | 614 ms | 912 ms |

吞吐近似线性、时延不因排队而劣化，说明瓶颈不在协议栈。1000 候选 × 3 次重复，
并发 100 下约 25 秒完成。

**有效率约 34%。** 串行（并发=1）测 40 个 IP 仍有 21 个超时，历史结果也吻合：
800 个候选只有 269 个完成握手，零丢包仅 45 个。原因是 Cloudflare 网段内并非每个
/24 的每个主机位都有监听。所以默认候选数取 1000，预期约 340 个可用。
（这是 CLI 在 Mac 上的测量。App 在手机上实测偏低，近 5 轮为 16%–40%，
参数面板按 28% 给预期值。）

## CLI

```bash
# 基本用法
./cf-optimize.sh your.domain.com

# 指定候选数 / 重复次数 / 并发
SAMPLE=1000 REPEAT=3 PARALLEL=25 ./cf-optimize.sh your.domain.com
```

依赖：`curl`、`perl`、`awk`、`sort`、`xargs`。

输出 `cf-ip-result.csv`：

```
IP,失败率(%),平均TLS握手(ms),平均TCP连接(ms),成功次数
104.17.153.99,0.0,364.70,179.51,3
```

## Android

源码在 [`android/`](android/)，构建与使用见 [android/README.md](android/README.md)。

- 候选数可调，默认 1000
- 扫描过程有实时进度：已测/总数、有效、零丢包、速率、剩余时间
- 任意结果行点按即可复制该 IP；另有导出 CSV、生成 Clash `hosts` 片段
- 「历史」页累积每次的登顶结果，IP 榜与时间线同样点按复制
- 「段」页展示每个 /24 的命中率、质量分布，以及会被跳过的受限段

## 扫描策略（Android 版）

CLI 只做一轮全池抽样；App 做两轮，因为单轮抽样在一件事上是浪费的：**它会在一段 100% 可用的 /24 里只摸一个 IP**。

1. **DNS 保底**：先解析域名当前的 A 记录（系统 DNS + Cloudflare DoH 取并集），放进候选队首一起测。
   它只保证"至少有几个确定可用的结果"，**不用来限制搜索范围**（原因见下）。
2. **阶段一**：从 5,956 个 /24 中抽 `sample` 个，每段取 1 个 IP。
3. **阶段二**：挑出命中最快、响应正常的 N 个 /24（默认 3），**整段 253 个 IP 复扫**。
4. **段记忆**：每个 /24 的探测数、2xx 命中数、403 次数落到 `segments.json`。
   连续 N 次 403（N 默认 2，可在参数面板调成 1–5）或整段复扫后零命中，下次直接跳过。
   「段」页可以看每个 /24 的命中率、分布与将跳过名单；参数面板底部可重置。

实测效果（500 候选 · 聚焦 3 段）：阶段二选中的三个段命中率分别为 **97%、100%、100%**，
最终最优 IP 正是从这些整段复扫里产生的，全程 1,258 次探测、16.7 秒。

**为什么不用"按 DNS 结果限范围"**：实测同一 zone 的授权池远大于解析结果。
域名只解析出 2 个 IP，而 `162.159.160.0/24` 整段可用、TLS 中位 330 ms，
比 DNS 那两个 IP 所在的 /24（982 ms / 1610 ms）快 3 倍。按 DNS 限范围会主动放弃这种段。

## 测量口径

三件事决定了结果是否可信：

1. **按 /24 抽样**。官方网段展开成 5956 个 /24 块，全量洗牌后取前 N 个，每块内随机主机位 `2..254`。
2. **SNI 保持原域名**。CLI 用 `curl --resolve 域名:443:IP`；Android 用 OkHttp 自定义 `Dns` 把域名解析固定到目标 IP。
   两者都保证 TLS 的 SNI、HTTP 的 `Host`、证书校验看到的仍是原域名 —— 否则握手会被服务端直接拒绝。
3. **计时从请求开始算**。`tls = secureConnectEnd - callStart`、`tcp = secureConnectStart - callStart`，
   与 curl 的 `time_appconnect` / `time_connect` 语义一致。
   注意别用 `connectEnd` 当 TCP 边界 —— OkHttp 4.12 的 `connectEnd` 在 TLS **之后**才触发，
   用它算 TCP 会得到与 TLS 完全相等的值（这个坑实测踩过，详见 `docs/DESIGN.md` 第 17 节）。

成功判定是**TLS 握手完成**，不要求 HTTP 2xx，与脚本一致；但 App 会额外记录状态码：
Cloudflare 网段里存在大量「握手成功却返回 403」的 IP（不服务你的域名），
所以排序把 2xx/3xx 的 IP 排在前面，「最优」也只从正常响应里挑。
脚本没有这一步，直接取它排第一的 IP 有可能打不开站点。

## 目录

```
.
├── cf-optimize.sh          命令行版本
├── docs/
│   └── DESIGN.md           Android 版设计方案（含实测与取舍）
└── android/                Android 工程
    ├── app/src/main/java/com/wlh/cfoptimize/
    │   ├── core/           CIDR 解析、无偏抽样、结果模型与排序、/24 段逻辑
    │   ├── net/            Prober（Listener 计时）、ScanEngine、RangeFetcher、DnsSeed
    │   ├── data/           Settings（DataStore）、HistoryStore、SegmentStore
    │   ├── export/         CSV / Clash hosts
    │   └── ui/             Compose 界面与 ViewModel（扫描 / 历史 / 段）
    └── app/src/test/       21 个纯 JVM 单测（无需设备）
```

## 注意

- **结果只对测量时的网络出口有效。** 手机用蜂窝网络测出的结果，填到家里路由器上是错的。
- 候选 IP 的有效率随线路波动较大，手机 Wi-Fi 实测 16%–40%，测出几百个可用 IP 属正常。
- 排序把不可用 IP 放在末尾并标注失败原因（超时 / 拒绝 / TLS 失败）。
- 请遵守所在地区的法律法规与网络服务商条款。

## License

[MIT](LICENSE) © 2026 thinkingstill
