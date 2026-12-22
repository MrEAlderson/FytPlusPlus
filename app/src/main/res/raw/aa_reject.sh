#!/system/bin/sh
#
# FYT++ Android Auto rejection responder.
#
# The QCC Bluetooth module on the FYT 7870 advertises the wireless Android Auto
# service from its own signed firmware, so the phone keeps trying to start a
# wireless AA session and shows a stuck "Connecting to Android Auto" notification
# whenever CarLink is frozen / disabled / not answering.
#
# This daemon takes CarLink's place on the module's AT channel (/dev/auto_serial)
# and, as soon as a wireless AA link comes up, answers the phone's handshake with
# a "no" message instead of accepting it, so the phone stops the attempt without a
# Bluetooth reconnection. It mirrors exactly how CarLink talks to the module
# (ExtBluetooth: read tokens AA/ZB/SS, write "AT#ZA<hex>"), so no module firmware
# is touched.
#
# Two modes:
#   respond  (start)  - freeze CarLink, log, and REFUSE each AA session.
#   capture           - freeze CarLink and only LOG what the phone sends (decoded),
#                       without answering. Used to record a real handshake so the
#                       exact rejection can be tuned. No AT#ZA is ever sent.
#
# Only ONE process may read /dev/auto_serial at a time, so while this runs CarLink
# must be frozen. A plain "pm disable-user" does NOT stick on this firmware (it
# auto-re-enables CarLink), so we freeze it the way App Manager's "enhanced disable"
# does: force-stop + disable + suspend (suspend survives a firmware "pm enable"),
# and a watchdog re-freezes CarLink if the firmware starts it again. Freezing also
# disables wired/USB Android Auto. Switching the feature off fully restores CarLink.
#
# Usage: aa_reject.sh <files_dir> start|capture|stop
#
# Everything here is best-effort and reversible; nothing is written to firmware.

DIR="$1"
ACTION="$2"

DEV=/dev/auto_serial
CARLINK=com.syu.carlink
PIDFILE="$DIR/aa_reject.pid"
WATCHFILE="$DIR/aa_reject.watch.pid"
LOGFILE="$DIR/aa_reject.log"

# How often the watchdog checks whether the firmware brought CarLink back.
WATCH_INTERVAL=30

# Handshake frames, as the hex that follows "AT#ZA" (the module daemon adds its own
# AT#SG length prefix + checksum). Wire format of each frame:
#   [uint16 BE payload-length][uint16 BE message-type][protobuf payload]
#
# WifiConnectionRejection (type 10 = 0x000A):
#   payload 08 01  ->  field 1 (rejection_reason) = 1 (MOBILE_DEVICE_ID_NOT_FOUND)
REJECT=0002000A0801
# WifiStartResponse (type 7 = 0x0007) with status = STATUS_NO_COMPATIBLE_VERSION (-1):
#   payload 18 ff ff ff ff ff ff ff ff ff 01  ->  field 3 (status) = -1
# Defined for tuning; not sent by default because an out-of-order response can
# desync the handshake on some phones. Add "send \"$VERFAIL\"" below to try it.
VERFAIL=000B000718FFFFFFFFFFFFFFFFFF01

log() {
    # Keep the log tiny; it is only an aid while testing.
    echo "$(date '+%m-%d %H:%M:%S') $1" >> "$LOGFILE" 2>/dev/null
    tail -n 200 "$LOGFILE" > "$LOGFILE.tmp" 2>/dev/null && mv "$LOGFILE.tmp" "$LOGFILE" 2>/dev/null
}

send() {
    printf 'AT#ZA%s\r\n' "$1" > "$DEV" 2>/dev/null && log "tx $1"
}

# Strong, sticky freeze (like App Manager's "enhanced disable"). Quiet: the caller logs.
freeze() {
    am force-stop "$CARLINK" >/dev/null 2>&1
    pm disable-user --user 0 "$CARLINK" >/dev/null 2>&1
    # Suspend is NOT undone by the firmware's "pm enable", so CarLink stays frozen.
    pm suspend --user 0 "$CARLINK" >/dev/null 2>&1
}

unfreeze() {
    pm unsuspend --user 0 "$CARLINK" >/dev/null 2>&1
    pm enable "$CARLINK" >/dev/null 2>&1
}

carlink_running() {
    pidof "$CARLINK" >/dev/null 2>&1
}

# True only if the given PID file names a live process that is this daemon. A bare "kill -0" is
# not enough: PIDs are reused after a reboot, so a stale file can name an unrelated process.
is_ours() {
    p=$(cat "$1" 2>/dev/null)
    [ -n "$p" ] && kill -0 "$p" 2>/dev/null && \
        tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null | grep -q 'aa_reject.sh'
}

stop_watchdog() {
    if [ -f "$WATCHFILE" ]; then
        is_ours "$WATCHFILE" && kill "$(cat "$WATCHFILE" 2>/dev/null)" 2>/dev/null
        rm -f "$WATCHFILE"
    fi
}

# FYT++ was uninstalled: its folder is gone, and the package manager answers but doesn't know it.
# <files_dir> is /data/user/0/<package>/files.
app_gone() {
    [ -d "$DIR" ] && return 1
    pkg=${DIR%/files}
    pkg=${pkg##*/}
    pm path "$pkg" >/dev/null 2>&1 && return 1
    pm path android >/dev/null 2>&1
}

stop() {
    # Stop the watchdog first, so it can't re-freeze after we restore CarLink.
    stop_watchdog
    if [ -f "$PIDFILE" ]; then
        is_ours "$PIDFILE" && kill "$(cat "$PIDFILE" 2>/dev/null)" 2>/dev/null
        rm -f "$PIDFILE"
    fi
    unfreeze
    log "stopped; CarLink restored"
}

# Decodes and logs one incoming AA message, and (in respond mode) refuses it.
handle_line() {
    line="$1"
    case "$line" in
        AA*)
            # Wireless AA link just came up.
            sent=0
            log "rx AA (wireless AA link up)"
            if [ "$RESPOND" = 1 ]; then
                send "$REJECT"
                sent=$((sent + 1))
            fi
            ;;
        ZB*)
            # An AA message from the phone: decode [len][type][payload] for the log.
            hex=${line#ZB}
            len=$(printf '%s' "$hex" | cut -c1-4)
            typ=$(printf '%s' "$hex" | cut -c5-8)
            pl=$(printf '%s' "$hex" | cut -c9-)
            log "rx ZB type=$typ len=$len payload=$pl"
            # Respond mode: keep refusing, bounded so we never spam the channel.
            if [ "$RESPOND" = 1 ] && [ "$sent" -lt 4 ]; then
                send "$REJECT"
                sent=$((sent + 1))
            fi
            ;;
        SS*)
            sent=0
            log "rx SS (disconnected)"
            ;;
        "")
            ;;
        *)
            log "rx $line"
            ;;
    esac
}

run() {
    # Already running? (pid in the file is alive and is this daemon)
    if is_ours "$PIDFILE"; then
        log "already running, pid $(cat "$PIDFILE")"
        exit 0
    fi
    # One that outlived its daemon would go on freezing CarLink even after a stop.
    stop_watchdog
    echo $$ > "$PIDFILE"
    log "started pid $$ mode=$MODE"

    # Take sole ownership of the AT channel: CarLink must not read it too.
    if pm path "$CARLINK" >/dev/null 2>&1; then
        freeze
        log "CarLink frozen (force-stop + disable + suspend)"
    fi

    # Watchdog: the firmware re-enables CarLink on its own, so re-freeze it whenever
    # it comes back to life. This is what keeps the channel ours over time.
    # It also gives CarLink back once FYT++ is gone (seen three times in a row, so never during an update).
    (
        gone=0
        while :; do
            sleep "$WATCH_INTERVAL"
            if app_gone; then gone=$((gone + 1)); else gone=0; fi
            if [ $gone -ge 3 ]; then
                unfreeze
                kill $$ 2>/dev/null
                exit 0
            fi
            # Without the daemon there is nothing to guard. ($$ is the daemon's PID here, too.)
            kill -0 $$ 2>/dev/null || exit 0
            if carlink_running; then
                freeze
                log "CarLink was started again; re-froze it"
            fi
        done
    ) &
    echo $! > "$WATCHFILE"

    sent=0
    while :; do
        if [ ! -e "$DEV" ]; then
            sleep 5
            continue
        fi
        # One open for the whole inner loop; blocks until the module sends a line.
        while IFS= read -r line; do
            handle_line "$line"
        done < "$DEV"
        # EOF / device closed: reopen after a short pause.
        sleep 2
    done
}

case "$ACTION" in
    stop)
        stop
        ;;
    capture)
        MODE=capture
        RESPOND=0
        run
        ;;
    *)
        MODE=respond
        RESPOND=1
        run
        ;;
esac
