#!/system/bin/sh
# MiWatchWiFiPortal - Installer (0.0.1)

PKG=cn.satinau.miwatchwifiportal
APK_STAGE=/data/local/tmp/WearCaptivePortalLogin.apk

ui_print "- MiWatchWiFiPortal 0.0.1"

set_perm "$MODPATH/action.sh" 0 0 0755
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/boot-completed.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755
if [ -f "$MODPATH/apk/WearCaptivePortalLogin.apk" ]; then
  set_perm "$MODPATH/apk/WearCaptivePortalLogin.apk" 0 0 0644
fi

install_apk() {
  cp -f "$MODPATH/apk/WearCaptivePortalLogin.apk" "$APK_STAGE" || return 1
  chmod 0644 "$APK_STAGE"
  if pm install -r -d -g "$APK_STAGE" >/dev/null 2>&1; then
    rm -f "$APK_STAGE"
    return 0
  fi
  if pm uninstall "$PKG" >/dev/null 2>&1 && pm install -r -g "$APK_STAGE" >/dev/null 2>&1; then
    rm -f "$APK_STAGE"
    return 0
  fi
  rm -f "$APK_STAGE"
  return 1
}

if [ -f "$MODPATH/apk/WearCaptivePortalLogin.apk" ]; then
  if install_apk; then
    ui_print "- Portal 登录组件已安装"
  else
    ui_print "! 组件安装暂时失败，将在开机后由 service.sh 自动重试"
  fi
fi

# Apply portal settings during installation
settings put global captive_portal_mode 1 2>/dev/null
settings put global captive_portal_detection_enabled 1 2>/dev/null
settings put global wifi_networks_available_notification_on 1 2>/dev/null

ui_print "- 已启用 captive_portal_mode=1"
ui_print "- 建议软重启/重启一次以启动开机守护"
