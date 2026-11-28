#!/bin/sh
# Install the patched Aerial Views build on the frame, keeping all settings.
# Usage: ./install-on-frame.sh [frame-ip]   (default 192.168.1.60)
set -e

FRAME="${1:-192.168.1.60}:5555"
PKG=com.neilturner.aerialviews
PREFS=/data/data/$PKG/shared_prefs/${PKG}_preferences.xml
BACKUP=/data/local/tmp/aerial_prefs_install.bak
DREAM=$PKG/$PKG.ui.screensaver.DreamActivity

cd "$(dirname "$0")"
APK=$(ls app/build/outputs/apk/fdroid/release/*.apk | head -1)
[ -f "$APK" ] || { echo "No APK found. Build first: ./gradlew :app:assembleFdroidRelease"; exit 1; }

adb connect "$FRAME" >/dev/null
export ANDROID_SERIAL="$FRAME"

echo "Backing up settings..."
adb shell "[ -f $PREFS ] && cp $PREFS $BACKUP && echo saved || echo 'no existing settings'"

echo "Installing $APK ..."
if ! adb install -r "$APK" 2>/tmp/frame-install.err; then
  if grep -q "INSTALL_FAILED_UPDATE_INCOMPATIBLE" /tmp/frame-install.err; then
    echo "Different signature installed (e.g. official app): replacing it."
    adb shell am force-stop $PKG
    adb uninstall $PKG >/dev/null
    adb install "$APK"
  else
    cat /tmp/frame-install.err; exit 1
  fi
fi

echo "Restoring settings..."
adb shell "am start -W -n $PKG/.ui.MainActivity >/dev/null; sleep 2; am force-stop $PKG
  if [ -f $BACKUP ]; then
    U=\$(stat -c %u /data/data/$PKG)
    mkdir -p /data/data/$PKG/shared_prefs
    cat $BACKUP > $PREFS
    chown \$U:\$U /data/data/$PKG/shared_prefs $PREFS
    chmod 660 $PREFS
    restorecon -R /data/data/$PKG/shared_prefs
  fi"

echo "Re-enabling as screensaver..."
adb shell "settings put secure screensaver_enabled 1
  settings put secure screensaver_components $DREAM
  am start -W -n $PKG/.ui.MainActivity >/dev/null; sleep 2; input keyevent KEYCODE_HOME"

echo "Done. Installed: $(adb shell dumpsys package $PKG | grep -m1 versionName | tr -d ' ')"
