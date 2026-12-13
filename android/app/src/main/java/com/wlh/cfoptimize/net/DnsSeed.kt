package com.wlh.cfoptimize.net

import com.wlh.cfoptimize.core.Ip
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * 解析域名当前返回的 A 记录，作为「保底候选」。
 *
 * 只用来保证至少有几个确定可用的 IP 可测，**不用来限制搜索范围**：
 * 实测同一个 zone 的授权池远大于 DNS 返回的那两个 IP，
 * 按解析结果限范围会漏掉更快的高质量段。
 */
object DnsSeed {

    private const val MAX_SEEDS = 6

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()

    suspend fun resolve(domain: String): List<String> = withContext(Dispatchers.IO) {
        val out = LinkedHashSet<String>()

        // 系统解析器：受本地 DNS 影响，但一定能拿到当前实际使用的入口
        runCatching {
            InetAddress.getAllByName(domain).forEach { address ->
                if (address is Inet4Address) address.hostAddress?.let { out.add(it) }
            }
        }

        // DoH：能拿到更完整的 A 记录集合，且不受运营商 DNS 缓存影响
        runCatching { out.addAll(queryDoh(domain)) }

        out.filter { Ip.parseIp(it) != null }.take(MAX_SEEDS)
    }

    private fun queryDoh(domain: String): List<String> {
        val request = Request.Builder()
            .url("https://cloudflare-dns.com/dns-query?name=$domain&type=A")
            .header("accept", "application/dns-json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val text = response.body?.string() ?: return emptyList()
            val answers = JSONObject(text).optJSONArray("Answer") ?: return emptyList()
            val result = ArrayList<String>()
            for (i in 0 until answers.length()) {
                val item = answers.optJSONObject(i) ?: continue
                if (item.optInt("type") != 1) continue
                val data = item.optString("data")
                if (Ip.parseIp(data) != null) result.add(data)
            }
            return result
        }
    }
}
