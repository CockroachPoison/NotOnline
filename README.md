<div align="center">

# 我没有联网 · NotOnline

**「真的没有联网。」**

一个系统应用联网防火墙：默认禁止全部系统应用联网，按需白名单放行。

![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square)
![Size](https://img.shields.io/badge/Size-~1.1%20MB-22C55E?style=flat-square)
![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)

</div>

---

## 解决什么问题

- **系统自带应用数量多**。挨个点进详情页关联网，关完一遍系统更新又多出几个。
- **挂着代理时普通拦截规则失效**。流量走本地回环绕过了单表规则。
- **白天要用的软件，半夜不该自己醒来**。手动开关总会忘。

于是 **我没有联网** 诞生了。

---

## 功能

### 1. 三种拦截方式
- **Root**：调用 `iptables` / `ip6tables` 的 `filter` 与 `mangle` 双表创建独立链 `NOTONLINE_OUT` 按 UID 拦截出站流量，并联动 Android 13+ 系统 `chain3`；Root 下同时读取底层完整包清单，避免应用层隐藏漏拦。
- **Shizuku（Android 13+）**：调用系统 `cmd connectivity` 的 `chain3` 规则按包名限制联网，免 Root 且不占 VPN 槽位。
- **VPN**：通过本地 `VpnService` 空路由黑洞拦截被禁用应用的流量，检测其他应用的「始终开启的 VPN」冲突并引导跳转系统 VPN 设置。

### 2. 默认全禁 + 白名单
- **系统应用**：默认全部禁网（默认开启关键系统 UID 保护，避免断网或影响基础服务），需要联网的手动加入白名单。
- **用户应用**：默认放行，可按需手动断网。
- 按 UID 聚合展示共享进程，支持搜索、按状态筛选、以及仅显示申请了联网权限的应用。

### 3. 定时规则
- 按时段自动 **禁网** 或 **放行** 指定应用（系统应用、用户应用均可），同一应用命中多条生效规则时禁网优先。
- 支持 **跨午夜时段**（如 `23:00–07:00`）、自定义重复星期（含 `每天` / `工作日` / `周末` 预设）。
- 支持从「应用」列表点每行右侧时钟按钮快速建/改定时。
- 选择目标应用弹窗支持 **全选**、**全不选** 和 **长按滑动多选**（拖到顶部或底部边缘自动滚动）。
- Root / Shizuku 模式通过独立定时守护进程按周表自动切换规则，清理后台后仍准时生效；VPN 模式内置定时循环并在定时页提示锁定后台卡片或开启「始终开启的 VPN」，同时结合 `AlarmManager` 监听开机、应用更新与系统时间/时区变化自动重排。

### 4. 控制中心与日常稳定
- 支持一键添加下拉控制中心快捷磁贴，无后台冷启动点击可直接开启或关闭拦截。
- 支持 **隐藏桌面图标**，隐藏后长按控制中心磁贴即可重新打开设置。
- Root / Shizuku 模式下支持开机自动恢复规则。
- 内置忽略电池优化与系统 VPN 设置入口（VPN 模式可开启「始终开启的 VPN」）。
- 支持跟随系统 / 简体中文 / English 实时切换。

---

## 目录结构

```text
NotOnline/
├── README.md
├── LICENSE
├── build.gradle.kts
└── app/
    ├── src/main/aidl/                  # Shizuku 跨进程接口
    ├── src/main/java/com/notonline/android/
    │   ├── core/                       # 防火墙控制、规则策略、脚本生成、定时引擎与图标控制
    │   ├── data/                       # 本地设置存储、应用列表与 Root 包清单读取
    │   ├── i18n/                       # 中英文文案
    │   ├── model/                      # 数据模型
    │   ├── service/                    # VPN 黑洞、前台切换服务、快捷磁贴、开机与定时接收器
    │   ├── theme/                      # 配色与样式计算
    │   └── ui/                         # 引导页、主页、应用页、定时页、设置页
    └── src/test/                       # 单元测试
```

---

## 本地构建与测试

环境要求：JDK 17 / 21 + Android SDK（`compileSdk 34`, `build-tools 34.0.0`）。

```powershell
# 运行单元测试并打包 Release APK
.\gradlew.bat testDebugUnitTest assembleRelease
```

产物位于：`app\build\outputs\apk\release\app-release.apk`。

---

## 致谢

- [RikkaApps/Shizuku-API](https://github.com/RikkaApps/Shizuku-API)（Apache-2.0 License）

## 开源协议

[MIT License](LICENSE)
