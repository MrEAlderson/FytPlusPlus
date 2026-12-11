# Loads the FYT++ de-esser into the unit's audio service, or takes it out again. Run as root in
# init's mount namespace:
#   nsenter -t 1 -m sh deesser_engine.sh install <lib.so> <package> [force] | remove
#
# Safety:
#  - Nothing on a partition that survives a reboot is changed or loaded from. The effect lives in
#    memory (tmpfs) and is mounted over the originals, so a reboot always undoes everything. Nothing
#    here starts by itself at boot.
#  - A watcher takes it out again if the app gets uninstalled or the audio service keeps restarting.
#  - Devices it was not made for are refused, and a load that fails is rolled back.
#
# The last line printed is the result.

BASE=/dev/fytdeess
# Small notes that must outlive a reboot.
PENDING=/data/adb/fytdeess.pending   # audio was being restarted; still there later: the unit went down
STRIKES=/data/adb/fytdeess.strikes   # loads that were not followed by two calm minutes
TRIPPED=/data/adb/fytdeess.tripped   # the watcher took the effect out
LIBS=/vendor/lib/soundfx
CONF=/vendor/etc/audio_effects.xml
UUID=7b1c2a90-5e3d-4c8a-9f21-4d65a0e7c002
HAL=android.hardware.audio.service

mounted() { [ -e $LIBS/libfytdeess.so ] || grep -q fytdeess $CONF; }

stop_watcher() {
    [ -f $BASE/watcher.pid ] && kill "$(cat $BASE/watcher.pid)" 2>/dev/null
    rm -f $BASE/watcher.pid
}

unmount_ours() {
    [ -e $LIBS/libfytdeess.so ] && umount -l $LIBS
    grep -q fytdeess $CONF && umount -l $CONF
    grep -q " $BASE " /proc/mounts && umount -l $BASE
    rmdir $BASE 2>/dev/null
    # Where earlier test builds kept their copy.
    rm -rf /data/adb/fytdeess
}

loaded() {
    pid=$(pidof $HAL) && grep -q libfytdeess.so /proc/$pid/maps
}

# Only the kind of audio service this was built and tried for.
unsupported() {
    [ "$(getprop ro.build.version.sdk)" -ge 28 ] || { echo "Android is too old"; return 0; }
    [ -f $CONF ] && [ -f $LIBS/libdynproc.so ] || { echo "The audio effects are set up differently"; return 0; }
    [ -n "$(getprop init.svc.audioserver)" ] || { echo "No audio server to restart"; return 0; }
    pid=$(pidof $HAL) || { echo "No audio service of the expected kind"; return 0; }
    # The head of a program: the fifth byte says 32-bit (1) or 64-bit (2), bytes 19 and 20 the
    # processor (0x28 is ARM).
    head=$(head -c 20 /proc/$pid/exe | od -An -tx1 | tr -d ' \n')
    case $head in
        7f454c4601*2800) ;;
        *) echo "The audio service is not 32-bit ARM"; return 0 ;;
    esac
    return 1
}

# Restarts audio and succeeds if the audio service comes back and stays up.
restart_audio() {
    old=$(pidof $HAL)
    setprop ctl.restart audioserver
    new=
    for i in 1 2 3 4 5 6 7 8 9 10; do
        sleep 1
        new=$(pidof $HAL)
        [ -n "$new" ] && [ "$new" != "$old" ] && break
    done
    [ -n "$new" ] && [ "$new" != "$old" ] || return 1
    for i in 1 2 3 4 5 6 7 8; do
        sleep 1
        [ "$(pidof $HAL)" = "$new" ] && pidof audioserver >/dev/null || return 1
    done
}

# Runs for as long as the effect is mounted.
watch() {
    package=$1
    echo $$ > $BASE/watcher.pid
    hal=$(pidof $HAL)
    hal=${hal%% *}
    gone=0
    restarts=0
    ticks=0
    while mounted; do
        sleep 5
        ticks=$((ticks + 1))

        # Uninstalled: its data folder is gone, and the package manager answers but does not know
        # the app. Only asked when the folder is missing, so that a normal check costs next to nothing.
        if [ -d "/data/data/$package" ] || pm path "$package" >/dev/null 2>&1; then
            gone=0
        elif pm path android >/dev/null 2>&1; then
            gone=$((gone + 1))
        fi
        if [ $gone -ge 3 ]; then
            # The app took its effect with it, so audio is not interrupted for this.
            rm -f $PENDING $STRIKES $TRIPPED
            unmount_ours
            return
        fi

        if [ ! -d "/proc/$hal" ]; then
            new=$(pidof $HAL)
            if [ -n "$new" ]; then
                hal=${new%% *}
                restarts=$((restarts + 1))
            fi
        fi
        if [ $restarts -ge 2 ]; then
            touch $TRIPPED
            unmount_ours
            restart_audio
            return
        fi
        [ $ticks -eq 24 ] && rm -f $STRIKES
        [ $((ticks % 60)) -eq 0 ] && restarts=0
    done
}

start_watcher() {
    [ -f $BASE/watcher.pid ] && kill -0 "$(cat $BASE/watcher.pid)" 2>/dev/null && return
    cp "$SELF" $BASE/engine.sh
    setsid sh $BASE/engine.sh watch "$1" </dev/null >/dev/null 2>&1 &
}

install() {
    lib=$1
    package=$2
    [ "$3" = force ] && rm -f $PENDING $STRIKES $TRIPPED

    if loaded && cmp -s "$lib" $BASE/soundfx/libfytdeess.so; then
        start_watcher "$package"
        echo READY
        return
    fi
    [ -e $TRIPPED ] && { echo TRIPPED; return; }
    strikes=$(cat $STRIKES 2>/dev/null || echo 0)
    [ -e $PENDING ] || [ "$strikes" -ge 2 ] && { echo INTERRUPTED; return; }
    if reason=$(unsupported); then
        echo "UNSUPPORTED $reason"
        return
    fi

    stop_watcher
    unmount_ours
    mounted && { echo "FAILED could not unmount the old version"; return; }
    mkdir -p $BASE && mount -t tmpfs -o mode=755,size=16m tmpfs $BASE &&
        mkdir $BASE/soundfx && cp $LIBS/*.so $BASE/soundfx/ && cp "$lib" $BASE/soundfx/libfytdeess.so ||
        { unmount_ours; echo "FAILED could not copy the effect libraries"; return; }
    sed -e 's|<libraries>|&<library name="fytdeess" path="libfytdeess.so"/>|' \
        -e "s|<effects>|&<effect name=\"fyt_deesser\" library=\"fytdeess\" uuid=\"$UUID\"/>|" \
        $CONF > $BASE/audio_effects.xml
    [ "$(grep -c fytdeess $BASE/audio_effects.xml)" = 2 ] ||
        { unmount_ours; echo "FAILED unexpected effect list on this firmware"; return; }
    chmod 755 $BASE/soundfx && chmod 644 $BASE/soundfx/*.so $BASE/audio_effects.xml
    chcon -R u:object_r:vendor_file:s0 $BASE/soundfx
    chcon u:object_r:vendor_configs_file:s0 $BASE/audio_effects.xml

    echo $((strikes + 1)) > $STRIKES
    touch $PENDING
    sync
    if mount -o bind $BASE/soundfx $LIBS && mount -o bind $BASE/audio_effects.xml $CONF &&
        restart_audio && loaded; then
        rm -f $PENDING
        start_watcher "$package"
        echo READY
    else
        unmount_ours
        restart_audio
        rm -f $PENDING $STRIKES
        echo "FAILED the audio service did not load the effect"
    fi
}

remove() {
    stop_watcher
    if mounted; then
        unmount_ours
        restart_audio
    else
        unmount_ours
    fi
    rm -f $PENDING $STRIKES $TRIPPED
    echo REMOVED
}

SELF=$0
case $1 in
    install) install "$2" "$3" "$4" ;;
    remove) remove ;;
    watch) watch "$2" ;;
esac
