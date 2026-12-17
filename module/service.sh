#!/system/bin/sh
# Late-start service: start the daemon and exit immediately. Never block boot.

MODDIR=${0%/*}
[ -f "$MODDIR/disable" ] && exit 0

mkdir -p "$MODDIR/run" "$MODDIR/var/log" 2>/dev/null || exit 0
chmod 0700 "$MODDIR" "$MODDIR/run" "$MODDIR/var" "$MODDIR/var/log" 2>/dev/null

PIDFILE="$MODDIR/run/daemon.pid"
if [ -f "$PIDFILE" ]; then
  oldpid=$(cat "$PIDFILE" 2>/dev/null)
  case "$oldpid" in
    ''|*[!0-9]*) ;;
    *)
      if [ -r "/proc/$oldpid/cmdline" ]; then
        oldcmd=$(tr '\0' ' ' < "/proc/$oldpid/cmdline" 2>/dev/null)
        case "$oldcmd" in
          *display.core.DaemonMain*) exit 0 ;;
        esac
      fi
      ;;
  esac
fi

rm -f "$MODDIR/run/daemon.sock" 2>/dev/null

ENVSRC=""
spid=$(pidof system_server 2>/dev/null | tr ' ' '\n' | head -n 1)
for candidate in "/proc/$spid/environ" /proc/1/environ; do
  if [ -n "$spid" ] || [ "$candidate" != "/proc/$spid/environ" ]; then
    if [ -r "$candidate" ]; then
      ENVSRC="$candidate"
      break
    fi
  fi
done

if [ -z "$ENVSRC" ]; then
  echo "ENV_MISSING no readable process environ" >> "$MODDIR/var/log/start.log" 2>/dev/null
  exit 0
fi

for name in ANDROID_ROOT ANDROID_DATA ANDROID_ART_ROOT ANDROID_I18N_ROOT ANDROID_TZDATA_ROOT ANDROID_STORAGE BOOTCLASSPATH DEX2OATBOOTCLASSPATH; do
  val=$(tr '\0' '\n' < "$ENVSRC" 2>/dev/null | sed -n "s/^${name}=//p" | head -n 1)
  [ -n "$val" ] && export "$name=$val"
done

# Fail-open defaults if one environment variable is absent.
[ -z "$ANDROID_ROOT" ] && export ANDROID_ROOT=/system
[ -z "$ANDROID_DATA" ] && export ANDROID_DATA=/data

DEX="$MODDIR/payload/daemon.dex"
if [ ! -r "$DEX" ]; then
  echo "PAYLOAD_MISSING $DEX" >> "$MODDIR/var/log/start.log" 2>/dev/null
  exit 0
fi

CLASSPATH="$DEX:/system/framework/uiautomator.jar"
export CLASSPATH

# Background only; the shell must return to init immediately.
nohup app_process "$MODDIR/payload" display.core.DaemonMain "$MODDIR" >> "$MODDIR/var/log/start.log" 2>&1 &
exit 0
