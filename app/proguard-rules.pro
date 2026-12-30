# Keep hev-socks5-tunnel JNI entrypoints intact
-keep class hev.htproxy.TProxyService { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep UniqueRoute models & services
-keep class com.uniqueroute.android.vpn.** { *; }
-keep class com.uniqueroute.android.data.** { *; }
