#!/system/bin/sh
#
# FYT++ "DUDU coexistence" method (experimental).
#
# Problem: making a custom launcher the system HOME (persist.lsec.launcher) trips the
# stock DUDU launcher's anti-replacement watchdog
# (com.dudu.autoui.manage.console.impl.duduos.c0): when it is no longer the resolved
# HOME it unbinds its MCU/base bridge (DuduOSBridgeClient) -> system-info goes blank,
# shells "pm set-home-activity com.dudu.autoui" on every tick, and sibling handlers
# System.exit(0) -> its Settings render all-white.
#
# This method does NOT demote DUDU. It keeps DUDU registered as HOME (so its watchdog
# stays satisfied and its settings + system-info keep working) and instead overlays the
# chosen launcher on top, redirecting HOME presses to it: whenever DUDU's LauncherActivity
# comes to the foreground, the chosen launcher is brought back in front of it.
#
# Everything here is best-effort and reversible; nothing is written to firmware. The only
# persistent state is the system HOME assignment (persist.lsec.launcher + set-home-activity),
# which the launcher details' "Reset" restores.
#
# Usage: dudu_coexist.sh <files_dir> <preferred_component> start|stop
#   <preferred_component> = pkg/activity of the launcher to overlay (e.g. com.x/.Home)

DIR="$1"
PREF="$2"
ACTION="$3"

DUDU_PKG=com.dudu.autoui
DUDU_HOME="com.dudu.autoui/com.dudu.autoui.ui.activity.launcher.LauncherActivity"
PIDFILE="$DIR/dudu_coexist.pid"
LOGFILE="$DIR/dudu_coexist.log"

# How often (seconds) to check which activity is in front. Integer: toybox sleep on this
# firmware is only guaranteed for whole seconds. 1s keeps the HOME-press redirect snappy
# without polling dumpsys too hard.
POLL=1

# While the display is off nobody presses HOME; it is only checked whether it came back.
OFF_POLL=2
# The display is looked at every this many rounds.
DISPLAY_EVERY=10

# If the launcher doesn't come up this many times in a row (uninstalled, crashing), it is tried less often.
MAX_FAILS=5
FAIL_WAIT=15

log() {
    echo "$(date '+%m-%d %H:%M:%S') $1" >> "$LOGFILE" 2>/dev/null
    tail -n 200 "$LOGFILE" > "$LOGFILE.tmp" 2>/dev/null && mv "$LOGFILE.tmp" "$LOGFILE" 2>/dev/null
}

# Keep DUDU as the system HOME so its watchdog sees itself as home (bridge stays bound,
# no self-exit). Harmless to repeat.
pin_dudu_home() {
    setprop persist.lsec.launcher "$DUDU_PKG" 2>/dev/null
    cmd package set-home-activity "$DUDU_HOME" >/dev/null 2>&1 || \
        pm set-home-activity "$DUDU_HOME" >/dev/null 2>&1
}

# Bring the chosen launcher to the front (same shape as a HOME launch).
overlay() {
    am start -a android.intent.action.MAIN -c android.intent.category.HOME \
        -n "$PREF" -f 0x10200000 >/dev/null 2>&1
}

# The component flattened in the currently resumed activity, if any.
top_activity() {
    dumpsys activity activities 2>/dev/null | \
        grep -m1 -E 'mResumedActivity|topResumedActivity'
}

# Anything but a clear "off" counts as on.
display_off() {
    dumpsys power 2>/dev/null | grep -m1 'mWakefulness=' | grep -qE 'Asleep|Dozing'
}

# True only if the PID file names a live process that is this daemon. A bare "kill -0" is not
# enough: PIDs are reused after a reboot, so a stale file can name an unrelated process.
is_ours() {
    p=$(cat "$PIDFILE" 2>/dev/null)
    [ -n "$p" ] && kill -0 "$p" 2>/dev/null && \
        tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null | grep -q 'dudu_coexist.sh'
}

stop() {
    if [ -f "$PIDFILE" ]; then
        is_ours && kill "$(cat "$PIDFILE" 2>/dev/null)" 2>/dev/null
        rm -f "$PIDFILE"
    fi
    log "stopped"
}

run() {
    if [ -z "$PREF" ]; then
        log "no launcher chosen; nothing to overlay"
        exit 0
    fi
    # Already running? (pid in the file is alive and is this daemon)
    if is_ours; then
        log "already running, pid $(cat "$PIDFILE")"
        exit 0
    fi
    echo $$ > "$PIDFILE"
    log "started pid $$ overlay=$PREF"

    pin_dudu_home
    overlay

    # Redirect loop: while DUDU's launcher is what the HOME press landed on, pop the chosen
    # launcher back in front of it. Only DUDU's LauncherActivity is bounced, so its Settings
    # and system-info activities (different activities) stay reachable.
    fails=0
    rounds=0
    while [ -f "$PIDFILE" ]; do
        sleep "$POLL"
        rounds=$((rounds + 1))
        if [ $rounds -ge $DISPLAY_EVERY ]; then
            rounds=0
            while [ -f "$PIDFILE" ] && display_off; do sleep "$OFF_POLL"; done
        fi
        top=$(top_activity)
        case "$top" in
            *"$DUDU_PKG/"*[Ll]auncher*)
                # Still there right after the last overlay: that one didn't work.
                fails=$((fails + 1))
                [ $fails -le $MAX_FAILS ] && log "DUDU launcher in front -> overlay $PREF"
                [ $fails -eq $MAX_FAILS ] && log "it doesn't come up; trying every ${FAIL_WAIT}s from now on"
                pin_dudu_home
                overlay
                [ $fails -ge $MAX_FAILS ] && sleep "$FAIL_WAIT"
                ;;
            *)
                fails=0
                ;;
        esac
    done
    log "pid file gone; exiting"
}

case "$ACTION" in
    stop) stop ;;
    *) run ;;
esac
