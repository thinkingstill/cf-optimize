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
     * 劣质段判定：样本足够且一次都没成功过。
     * 阈值取 20，避免用一两条证据就把整段永久判死。
     */
    fun isLowQuality(probes: Int, ok: Int): Boolean = probes >= 20 && ok == 0
}
