package com.wlh.cfoptimize.core

/**
 * /24 段的纯逻辑：归属判定、整段展开、优质段挑选、劣质段判定。
 * 不依赖 Android，便于单测。
 */
object Segments {

    /** "104.21.6.203" -> "104.21.6.0" */
    fun baseOf(ip: String): String {
        val v = Ip.parseIp(ip) ?: return ""
        return Ip.format(v and 0xFFFFFF00L)
    }

    /** 整段可用主机位 2..254，排除网络地址与广播地址。 */
    fun expand24(base: String): List<String> {
        val v = Ip.parseIp(base) ?: return emptyList()
        val network = v and 0xFFFFFF00L
        return (2..254).map { Ip.format(network + it) }
    }

    /**
     * 从阶段一结果里挑出 K 个值得整段复扫的 /24。
     * 优先取"握手成功且 2xx/3xx"的 IP 所在段；若一个都没有，退回按 TLS 排序的可用段。
     */
    fun pickTop(results: List<IpResult>, k: Int): List<String> {
        if (k <= 0) return emptyList()
        val preferred = results.filter { it.usable && it.httpOk }
        val fallback = results.filter { it.usable }
        for (pool in listOf(preferred, fallback)) {
            val seen = LinkedHashSet<String>()
            pool.sortedWith(ResultOrder).forEach { r ->
                val base = baseOf(r.ip)
                if (base.isNotEmpty()) seen.add(base)
                if (seen.size >= k) return seen.toList()
            }
            if (seen.isNotEmpty()) return seen.toList()
        }
        return emptyList()
    }

    /**
     * 受限段判定：403 是**段级**证据 —— 整个 /24 都不服务该域名（Cloudflare 的 EIV 保护段）。
     * 从未成功、且累计 403 达到阈值即可判定。
     *
     * 与之相对，超时是**主机级**噪声：某个 /24 内可能只有部分主机位有监听，
     * 单次超时不能说明整段有问题，所以不参与这里的判定。
     *
     * @param threshold 403 次数阈值，1 最激进（一次即判），调高更保守
     */
    fun isRestricted(ok: Int, blocked: Int, threshold: Int): Boolean =
        ok == 0 && blocked >= threshold.coerceAtLeast(1)

    /**
     * 是否跳过该段。
     * 两条满足其一：已判定受限（403 段），或整段复扫过（样本充足）却零命中。
     */
    fun shouldSkip(probes: Int, ok: Int, blocked: Int, threshold: Int): Boolean =
        isRestricted(ok, blocked, threshold) || (probes >= 20 && ok == 0)
}
