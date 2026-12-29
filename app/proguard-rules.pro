# 保留 Shizuku 跨进程防火墙服务与 AIDL 接口
-keep class com.notonline.android.core.ShizukuFirewallService {
    public <init>();
    public *;
}
-keep class com.notonline.android.IShizukuFirewallService { *; }
-keep class com.notonline.android.IShizukuFirewallService$Stub { *; }
-keep class com.notonline.android.IShizukuFirewallService$Stub$Proxy { *; }

# 保留 Shizuku 库
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**
