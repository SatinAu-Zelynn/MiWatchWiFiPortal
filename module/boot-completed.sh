#!/system/bin/sh
# Immediate enforcement on boot_completed
MODDIR=${0%/*}
PKG=cn.satinau.miwatchwifiportal
APK="$MODDIR/apk/WearCaptivePortalLogin.apk"
APK_STAGE=/data/local/tmp/WearCaptivePortalLogin.apk

settings put global captive_portal_mode 1 2>/dev/null
settings put global captive_portal_detection_enabled 1 2>/dev/null
settings put global wifi_networks_available_notification_on 1 2>/dev/null

if [ -f "$APK" ] && ! pm path "$PKG" >/dev/null 2>&1; then
  cp -f "$APK" "$APK_STAGE" 2>/dev/null && chmod 0644 "$APK_STAGE" 2>/dev/null
  pm install -r -g "$APK_STAGE" >/dev/null 2>&1
  rm -f "$APK_STAGE" 2>/dev/null
fi
