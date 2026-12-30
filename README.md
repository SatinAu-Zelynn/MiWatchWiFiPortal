# MiWatchWiFiPortal

用于为 **Xiaomi Watch 6 (`M2609W1` / `lingxi`)** 提供 Portal 认证 WiFi 连接支持的 BakaSU / KernelSU 模块。

## 解决的问题
1. 原厂 `MiWearSettings.SettingsBootReceiver` 每次开机（`LOCKED_BOOT_COMPLETED`）强制写入 `captive_portal_mode=2`，导致连接需要网页认证的 WiFi 后被系统断开或回避。
2. 原厂精简了 `CaptivePortalLogin` 与系统 Android WebView，无法处理 `android.net.conn.CAPTIVE_PORTAL`。

## 模块功能与解决方案
- **系统参数设置与后台守护**：
  - 安装时及开机完成时（`boot-completed.sh`）设置 `captive_portal_mode=1`、`captive_portal_detection_enabled=1`、`wifi_networks_available_notification_on=1`。
  - `service.sh` 使用 PID 锁防止重复实例：开机完成后检查并补装缺失组件，前 2 分钟每 10 秒检查一次参数，随后每 5 分钟检查一次参数，防止被系统重置。
- **Portal 认证组件（`cn.satinau.miwatchwifiportal`）**：
  - 仅声明 `android.net.conn.CAPTIVE_PORTAL` 入口，并设置 `excludeFromRecents="true"`、`autoRemoveFromRecents="true"`。
  - 绑定待认证 WiFi 探测登录地址，默认探测 `http://connect.rom.miui.com/generate_204`，支持 HTTP `3xx`、`<meta http-equiv="refresh">` 及 JS 跳转（最多 4 跳）。
  - 系统具备 WebView 时使用内置 WebView 加载登录页；缺失 WebView 时自动唤起三星浏览器 `com.sec.android.app.sbrowser`（未安装则回退系统默认浏览器），并提供重开浏览器、手动重检、复制登录地址和忽略此网络功能。
  - 检测到非 WiFi 的已验证默认网络（如蓝牙代理 `bt-rpmsg`）时，提示临时断开手机蓝牙后重试。
  - 后台每 3 秒轮询认证状态（最多 60 次），收到 HTTP `204`（或空响应体 `200`）后调用 `reportCaptivePortalDismissed()` 并退出。
- **状态检查与修复**：在 BakaSU / KernelSU 中执行模块操作（`action.sh`），查看参数、组件状态、`CAPTIVE_PORTAL` Intent 解析结果和浏览器状态；若组件未安装或 `captive_portal_mode` 被重置会自动补装或恢复。
- **卸载与恢复**：`uninstall.sh` 停止后台守护、卸载组件、清理临时文件，并将系统参数恢复为 `captive_portal_mode=2`、`wifi_networks_available_notification_on=0`。

## 构建
```powershell
powershell -ExecutionPolicy Bypass -File .\build_all.ps1
```
产物：`releases\MiWatchWiFiPortal-0.0.1.zip`（可通过环境变量 `JAVA_HOME`、`ANDROID_HOME`、`ANDROID_BUILD_TOOLS`、`ANDROID_PLATFORM`、`KEYSTORE_PASSWORD`、`KEY_PASSWORD`、`KEY_ALIAS` 覆盖默认值）

## 目录
- `app/`：`cn.satinau.miwatchwifiportal` 源码（单 Activity）
- `module/`：BakaSU / KernelSU 模块脚本与 `module.prop`
- `build_all.ps1`：编译与打包脚本
- `COPYING.LESSER` / `COPYING`：LGPL-3.0 与所附带 GPL-3.0 许可证原文
- `.gitignore`：忽略签名密钥、构建缓存与发布产物

## 许可证
Copyright (C) 2026 SatinAu

本项目采用 GNU Lesser General Public License v3.0（LGPL-3.0）发布，详见 [COPYING.LESSER](COPYING.LESSER) 与 [COPYING](COPYING)。
