package com.uniqueroute.android.data

data class AppConfig(
    val selectedPackages: Set<String> = emptySet(),
    val enableTor: Boolean = true,
    val enableSocks5Feeds: Boolean = true,
    val enableHttpFeeds: Boolean = true,
    val socks5FeedUrls: List<String> = DEFAULT_SOCKS5_FEEDS,
    val httpFeedUrls: List<String> = DEFAULT_HTTP_FEEDS,
    val localSocksPort: Int = 10808,
    val torSocksPort: Int = 19050,
    val torControlPort: Int = 19051,
    val checkTimeoutSeconds: Int = 6,
    val maxConcurrentChecks: Int = 10,
    val warmPoolTarget: Int = 5,
    val maxAutoRetries: Int = 50,
    val lowRamMode: Boolean = true,
    val lastApiTestUrl: String = "https://api.ipify.org?format=json"
) {
    companion object {
        val DEFAULT_SOCKS5_FEEDS = listOf(
            "https://raw.githubusercontent.com/TheSpeedX/PROXY-List/master/socks5.txt",
            "https://raw.githubusercontent.com/monosans/proxy-list/main/proxies/socks5.txt",
            "https://raw.githubusercontent.com/hookzof/socks5_list/master/proxy.txt"
        )

        val DEFAULT_HTTP_FEEDS = listOf(
            "https://raw.githubusercontent.com/TheSpeedX/PROXY-List/master/http.txt",
            "https://raw.githubusercontent.com/monosans/proxy-list/main/proxies/http.txt"
        )

        val IP_ECHO_ENDPOINTS = listOf(
            "https://api.ipify.org",
            "https://ifconfig.me/ip",
            "https://icanhazip.com"
        )
    }
}
