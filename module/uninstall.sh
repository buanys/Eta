#!/system/bin/sh
# Uninstall hook: kill only our own daemon (verify cmdline), then clean volatile files.

MODDIR=${0%/*}
PIDFILE="$MODDIR/run/daemon.pid"

if [ -f "$PIDFILE" ]; then
  pid=$(cat "$PIDFILE" 2>/dev/null)
  case "$pid" in
    ''|*[!0-9]*) ;;
    *)
      if [ -r "/proc/$pid/cmdline" ]; then
        cmd=$(tr '\0' ' ' < "/proc/$pid/cmdline" 2>/dev/null)
        case "$cmd" in
          *display.core.DaemonMain*) kill "$pid" 2>/dev/null ;;
        esac
      fi
      ;;
  esac
fi

rm -rf "$MODDIR/run" "$MODDIR/var" 2>/dev/null
exit 0
