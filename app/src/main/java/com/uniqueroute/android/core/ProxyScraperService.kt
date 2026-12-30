package com.uniqueroute.android.core

import com.uniqueroute.android.data.LoggerStore
import com.uniqueroute.android.data.ProxyCandidate
import com.uniqueroute.android.data.ProxySource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

class ProxyScraperService(
    private val logger: LoggerStore
) {
    private val hostPortRegex = Regex("\\b((?:\\d{1,3}\\.){3}\\d{1,3}):(\\d{2,5})\\b")

    suspend fun fetchAllFeeds(
        socks5Urls: List<String>,
        httpUrls: List<String>,
        enableSocks5: Boolean,
        enableHttp: Boolean
    ): List<ProxyCandidate> = withContext(Dispatchers.IO) {
        coroutineScope {
            val jobs = mutableListOf<kotlinx.coroutines.Deferred<List<ProxyCandidate>>>()
            if (enableSocks5) {
                socks5Urls.forEach { url ->
                    jobs += async { fetchSingleFeed(url, ProxySource.SOCKS5) }
                }
            }
            if (enableHttp) {
                httpUrls.forEach { url ->
                    jobs += async { fetchSingleFeed(url, ProxySource.HTTP) }
                }
            }
            val combined = jobs.awaitAll().flatten()
            val dedup = LinkedHashMap<String, ProxyCandidate>(combined.size)
            for (c in combined) {
                dedup.putIfAbsent("${c.source.name}:${c.host}:${c.port}", c)
            }
            val list = dedup.values.toList().shuffled()
            logger.info("Scraper", "Fetched ${list.size} unique raw proxy candidates from ${jobs.size} feeds")
            list
        }
    }

    private fun fetchSingleFeed(urlStr: String, source: ProxySource): List<ProxyCandidate> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 10000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "UniqueRoute-Android/1.0")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                logger.warn("Scraper", "Feed HTTP $code: ${urlStr.takeLast(35)}")
                return emptyList()
            }
            val results = ArrayList<ProxyCandidate>()
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { br ->
                var line: String?
                while (br.readLine().also { line = it } != null && results.size < 3000) {
                    val m = hostPortRegex.find(line!!) ?: continue
                    val host = m.groupValues[1]
                    val port = m.groupValues[2].toIntOrNull() ?: continue
                    if (port in 1..65535) {
                        results.add(ProxyCandidate(host, port, source))
                    }
                }
            }
            logger.info("Scraper", "${source.label} feed +${results.size} from ${urlStr.substringAfterLast('/')}")
            results
        } catch (e: Exception) {
            logger.warn("Scraper", "Feed error (${urlStr.substringAfterLast('/')}): ${e.message}")
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }
}
