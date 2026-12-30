#!/system/bin/sh
# MiWatchWiFiPortal - Service daemon (v2.0.0)
MODDIR=${0%/*}
PKG=cn.satinau.miwatchwifiportal
APK="$MODDIR/apk/WearCaptivePortalLogin.apk"
APK_STAGE=/data/local/tmp/WearCaptivePortalLogin.apk
PIDFILE=/data/local/tmp/lingxi_portal.pid

# Stop previous watcher instance if restarting (e.g. soft-reboot)
if [ -f "$PIDFILE" ]; then
  OLD_PID=$(cat "$PIDFILE" 2>/dev/null)
  if [ -n "$OLD_PID" ] && [ -d "/proc/$OLD_PID" ]; then
    kill "$OLD_PID" 2>/dev/null
  fi
  rm -f "$PIDFILE"
fi

apply_portal_settings() {
  if [ "$(settings get global captive_portal_mode 2>/dev/null)" != "1" ]; then
    settings put global captive_portal_mode 1 2>/dev/null
  fi
  if [ "$(settings get global captive_portal_detection_enabled 2>/dev/null)" != "1" ]; then
    settings put global captive_portal_detection_enabled 1 2>/dev/null
  fi
  if [ "$(settings get global wifi_networks_available_notification_on 2>/dev/null)" != "1" ]; then
    settings put global wifi_networks_available_notification_on 1 2>/dev/null
  fi
}

ensure_portal_apk() {
  if [ ! -f "$APK" ]; then
    return
  fi
  if ! pm path "$PKG" >/dev/null 2>&1; then
    cp -f "$APK" "$APK_STAGE" 2>/dev/null || return
    chmod 0644 "$APK_STAGE" 2>/dev/null
    pm install -r -g "$APK_STAGE" >/dev/null 2>&1
    rm -f "$APK_STAGE" 2>/dev/null
  fi
}

(
  echo $$ > "$PIDFILE"

  # Wait for boot completion (works on cold boot and WearDirtyFrag soft-reboot)
  CNT=0
  while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$CNT" -lt 120 ]; do
    sleep 2
    CNT=$((CNT + 1))
  done
  sleep 2

  ensure_portal_apk
  apply_portal_settings

  # Guard against MiWearSettings.SettingsBootReceiver resetting captive_portal_mode=2
  i=0
  while [ "$i" -lt 12 ]; do
    sleep 10
    apply_portal_settings
    i=$((i + 1))
  done

  # Ongoing guard (every 5 minutes)
  while true; do
    sleep 300
    apply_portal_settings
  done
) &
