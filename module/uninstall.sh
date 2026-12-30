#!/system/bin/sh
# Cleanly uninstall helper APK and restore stock Xiaomi Watch 6 defaults
PIDFILE=/data/local/tmp/lingxi_portal.pid
if [ -f "$PIDFILE" ]; then
  OLD_PID=$(cat "$PIDFILE" 2>/dev/null)
  if [ -n "$OLD_PID" ] && [ -d "/proc/$OLD_PID" ]; then
    kill "$OLD_PID" 2>/dev/null
  fi
  rm -f "$PIDFILE"
fi

pm uninstall cn.satinau.miwatchwifiportal >/dev/null 2>&1
settings put global captive_portal_mode 2 2>/dev/null
settings put global wifi_networks_available_notification_on 0 2>/dev/null
rm -f /data/local/tmp/WearCaptivePortalLogin.apk
