#!/system/bin/sh
# Uninstall hook: kill every daemon instance we own (verify cmdline), then clean volatile files.

MODDIR=${0%/*}

for proc in /proc/[0-9]*; do
  pid=${proc#/proc/}
  [ -r "$proc/cmdline" ] || continue
  cmd=$(tr '\0' ' ' < "$proc/cmdline" 2>/dev/null)
  case "$cmd" in
    *display.core.DaemonMain*)
      kill "$pid" 2>/dev/null
      ;;
  esac
done

sleep 1
for proc in /proc/[0-9]*; do
  pid=${proc#/proc/}
  [ -r "$proc/cmdline" ] || continue
  cmd=$(tr '\0' ' ' < "$proc/cmdline" 2>/dev/null)
  case "$cmd" in
    *display.core.DaemonMain*)
      kill -9 "$pid" 2>/dev/null
      ;;
  esac
done

rm -rf "$MODDIR/run" "$MODDIR/var" 2>/dev/null
exit 0