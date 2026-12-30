#!/system/bin/sh
# Quick Portal status check & self-repair action
MODDIR=${0%/*}
PKG=cn.satinau.miwatchwifiportal
APK="$MODDIR/apk/WearCaptivePortalLogin.apk"
APK_STAGE=/data/local/tmp/WearCaptivePortalLogin.apk

echo "=== MiWatchWiFiPortal 状态 ==="

if ! pm path "$PKG" >/dev/null 2>&1 && [ -f "$APK" ]; then
  echo "- 检测到组件未安装，正在自动补装..."
  cp -f "$APK" "$APK_STAGE" 2>/dev/null && chmod 0644 "$APK_STAGE" 2>/dev/null
  pm install -r -g "$APK_STAGE" >/dev/null 2>&1
  rm -f "$APK_STAGE" 2>/dev/null
fi

MODE=$(settings get global captive_portal_mode 2>/dev/null)
if [ "$MODE" != "1" ]; then
  settings put global captive_portal_mode 1 2>/dev/null
  settings put global captive_portal_detection_enabled 1 2>/dev/null
  settings put global wifi_networks_available_notification_on 1 2>/dev/null
  MODE=$(settings get global captive_portal_mode 2>/dev/null)
fi

echo "captive_portal_mode: $MODE (期望: 1)"
echo "captive_portal_detection_enabled: $(settings get global captive_portal_detection_enabled 2>/dev/null)"
echo "wifi_networks_available_notification_on: $(settings get global wifi_networks_available_notification_on 2>/dev/null)"

echo -n "Portal 组件: "
if pm path "$PKG" >/dev/null 2>&1; then
  echo "已安装"
else
  echo "未安装"
fi

echo "Intent 解析:"
cmd package query-activities -a android.net.conn.CAPTIVE_PORTAL 2>&1 | cat | grep -E 'name=|No activities' | head -n 4

echo "浏览器检查:"
if pm path com.sec.android.app.sbrowser >/dev/null 2>&1; then
  echo "三星浏览器已就绪 (com.sec.android.app.sbrowser)"
else
  echo "未检测到三星浏览器，将自动回退系统默认浏览器"
fi
