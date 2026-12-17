#!/system/bin/sh
# Late-start service: enforce a single daemon instance, then exit immediately.
# Never block boot; every failure path ends with exit 0.

MODDIR=${0%/*}
[ -f "$MODDIR/disable" ] && exit 0

mkdir -p "$MODDIR/run" "$MODDIR/var/log" 2>/dev/null || exit 0
chmod 0700 "$MODDIR" "$MODDIR/run" "$MODDIR/var" "$MODDIR/var/log" 2>/dev/null

# Kill every previous instance, including ones whose module directory was replaced
# by an update (their cwd shows up as deleted and their cmdline is identical).
kill_existing() {
  for proc in /proc/[0-9]*; do
    pid=${proc#/proc/}
    [ "$pid" = "$$" ] && continue
    [ -r "$proc/cmdline" ] || continue
    cmd=$(tr '\0' ' ' < "$proc/cmdline" 2>/dev/null)
    case "$cmd" in
      *display.core.DaemonMain*)
        kill "$pid" 2>/dev/null
        ;;
    esac
  done
  # Give them a moment to release the socket, then force.
  sleep 1
  for proc in /proc/[0-9]*; do
    pid=${proc#/proc/}
    [ "$pid" = "$$" ] && continue
    [ -r "$proc/cmdline" ] || continue
    cmd=$(tr '\0' ' ' < "$proc/cmdline" 2>/dev/null)
    case "$cmd" in
      *display.core.DaemonMain*)
        kill -9 "$pid" 2>/dev/null
        ;;
    esac
  done
}

# If a healthy daemon of the current module directory already answers, keep it.
PIDFILE="$MODDIR/run/daemon.pid"
KEEP=0
if [ -f "$PIDFILE" ]; then
  oldpid=$(cat "$PIDFILE" 2>/dev/null)
  case "$oldpid" in
    ''|*[!0-9]*) ;;
    *)
      if [ -r "/proc/$oldpid/cmdline" ]; then
        oldcmd=$(tr '\0' ' ' < "/proc/$oldpid/cmdline" 2>/dev/null)
        oldcwd=$(readlink "/proc/$oldpid/cwd" 2>/dev/null)
        case "$oldcmd" in
          *display.core.DaemonMain*)
            [ "$oldcwd" = "$MODDIR" ] && KEEP=1
            ;;
        esac
      fi
      ;;
  esac
fi

if [ "$KEEP" = "1" ]; then
  exit 0
fi

kill_existing
rm -f "$MODDIR/run/daemon.sock" "$MODDIR/run/daemon.pid" 2>/dev/null

ENVSRC=""
spid=$(pidof system_server 2>/dev/null | tr ' ' '\n' | head -n 1)
if [ -n "$spid" ] && [ -r "/proc/$spid/environ" ]; then
  ENVSRC="/proc/$spid/environ"
elif [ -r /proc/1/environ ]; then
  ENVSRC=/proc/1/environ
fi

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