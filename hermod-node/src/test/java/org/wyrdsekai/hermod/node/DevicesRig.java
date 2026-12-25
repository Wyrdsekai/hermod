package org.wyrdsekai.hermod.node;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The helper as root for devices, {@code devices.sh}, run as a pretend root in a space of its own ({@code unshare -r}),
 * with a made-up {@code /sys} and {@code /proc} and a stand-in for every program that it runs. The stand-ins write down
 * what they were called with, and do to the made-up {@code /sys} what the real ones would do to the real one: binding
 * a device, loading a part of the kernel, a device that arrives on the controller for borrowed ones. Nothing of this
 * machine is touched, no part of the kernel is loaded, and no usbip, unshare -n or modprobe runs for real.
 */
final class DevicesRig implements AutoCloseable {

    static final Path SCRIPT = Path.of("src/main/dist/devices.sh").toAbsolutePath();
    /** The controller for borrowed devices, as the stand-in for modprobe makes it, and its two hubs. */
    static final String VHCI = "devices/platform/vhci_hcd.0";

    final Path dir, sys, proc, list, run, lib, units, systemd, bin, ran, modules, rules, vhciState, seats;
    /** The account of the service. Here it is the pretend root, who owns what the test makes. */
    String account = "root";
    /** For so long, in seconds, a request may be at work. */
    int patience = 20;
    String kernel = "7.0.0-48-generic";
    /** How long root's watch sleeps between two looks, and after how long it looks again who is there, in seconds. */
    String looksEvery = "0.1", whoEvery = "1";
    /** A round that begins so many seconds after the one before it began: the machine slept meanwhile. */
    String wokeAfter = "60";
    private final List<ServerSocketChannel> sockets = new ArrayList<>();

    /** Skipped where there is no such space, or not the plain tools that the helper uses. */
    static void assumeItCanRun() throws Exception {
        assumeTrue(Files.exists(SCRIPT) && Files.isExecutable(Path.of("/bin/sh")), "the helper and a shell");
        for (var tool : List.of("od", "awk", "flock", "timeout", "stat", "readlink", "install", "getent", "sort", "comm"))
            assumeTrue(Files.isExecutable(Path.of("/usr/bin", tool)) || Files.isExecutable(Path.of("/bin", tool)), tool);
        var can = new ProcessBuilder("unshare", "-r", "true").redirectErrorStream(true).start();
        assumeTrue(can.waitFor(10, TimeUnit.SECONDS) && can.exitValue() == 0, "a space of its own can be made here");
    }

    DevicesRig(Path dir) throws Exception {
        this.dir = dir;
        sys = Files.createDirectories(dir.resolve("sys"));
        proc = Files.createDirectories(dir.resolve("proc"));
        list = dir.resolve("hermod-devices");
        run = dir.resolve("run");
        lib = Files.createDirectories(dir.resolve("lib"));
        units = Files.createDirectories(dir.resolve("units"));
        systemd = Files.createDirectories(dir.resolve("systemd"));
        bin = Files.createDirectories(dir.resolve("bin"));
        ran = dir.resolve("ran");
        modules = Files.createDirectories(dir.resolve("modules"));
        rules = dir.resolve("rules");
        vhciState = dir.resolve("vhci_hcd");
        seats = dir.resolve("seats");
        for (var d : List.of("bus/usb/devices", "bus/usb/drivers", "class/block", "class/net", "module", "devices/platform", "fs/btrfs")) Files.createDirectories(sys.resolve(d));
        Files.writeString(sys.resolve("bus/usb/drivers_probe"), "");
        Files.createDirectories(proc.resolve("self"));
        Files.createDirectories(proc.resolve("net"));
        // The first program is in the machine's own network; whoever runs the helper may be in another.
        Files.createSymbolicLink(Files.createDirectories(proc.resolve("1/ns")).resolve("net"), Path.of("net:[4026531840]"));
        Files.createSymbolicLink(Files.createDirectories(proc.resolve("self/ns")).resolve("net"), Path.of("net:[4026539999]"));
        Files.writeString(proc.resolve("1/mountinfo"), "22 1 0:21 / / rw,relatime shared:1 - ext4 /dev/nvme0n1p2 rw\n");
        for (var d : List.of("tmp", "var/tmp", "dev/mqueue")) Files.createDirectories(proc.resolve("1/root").resolve(d));
        for (var s : List.of("devices.sh", "carry.sh", "lent.pl")) Files.copy(SCRIPT.resolveSibling(s), Files.createDirectories(dir.resolve("scripts")).resolve(s));
        Files.writeString(proc.resolve("self/mountinfo"), "22 1 0:21 / / rw,relatime shared:1 - ext4 /dev/nvme0n1p2 rw\n");
        Files.writeString(proc.resolve("swaps"), "Filename\t\t\t\tType\t\tSize\t\tUsed\t\tPriority\n");
        Files.writeString(proc.resolve("net/route"), "Iface\tDestination\tGateway \tFlags\tRefCnt\tUse\tMetric\tMask\t\tMTU\tWindow\tIRTT\n");
        Files.writeString(proc.resolve("net/ipv6_route"), "");
        Files.createDirectories(lib.resolve("borrowing"));
        Files.createDirectories(run, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwxr-x---")));
        Files.createDirectories(list, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwxr-xr-x")));
        // Set up to lend and to borrow devices of the known kinds, as setup writes it: a test of what it was not set up for says so.
        setUpFor("lend", "yes");
        setUpFor("borrow", "known");
        Files.createDirectories(dir.resolve("active"));
        kernelLists();
        standIns();
        // Two devices that every account may open, as a machine has them, and a terminal.
        for (var d : List.of("fuse", "tty3")) Files.writeString(Files.createDirectories(dir.resolve("dev")).resolve(d), "");
        Files.setPosixFilePermissions(dir.resolve("dev/fuse"), PosixFilePermissions.fromString("rw-rw-rw-"));
    }

    /** What root wrote down that this machine was set up for: lend (yes), or borrow (known or any); nothing takes it away. */
    void setUpFor(String what, String how) throws IOException {
        var f = list.resolve("." + what);
        if (how == null) { Files.deleteIfExists(f); return; }
        Files.writeString(f, how + "\n");
        Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rw-r--r--"));
    }

    // ── the kernel's own lists of its drivers ──

    /**
     * Which driver would take what, and where each lies, as the kernel's lists have it: a few of each sort. Storage,
     * printers and sound by their classes; a keyboard by its class; a network card and a remote control by their
     * maker and product, as such drivers are written; and the driver for hubs, built into the kernel, which takes some
     * hubs by their maker and product too.
     */
    private void kernelLists() throws IOException {
        aliases("alias usb:v*p*d*dc*dsc*dp*ic08isc*ip*in* usb_storage", "alias usb:v*p*d*dc*dsc*dp*ic08isc06ip62in* uas", "alias usb:v*p*d*dc*dsc*dp*ic07isc01ip*in* usblp",
            "alias usb:v*p*d*dc*dsc*dp*ic01isc*ip*in* snd_usb_audio", "alias usb:v*p*d*dc*dsc*dp*ic03isc*ip*in* usbhid", "alias usb:v0B95p1790d*dc*dsc*dp*ic*isc*ip*in* asix",
            "alias usb:v0471p0602d*dc*dsc*dp*ic*isc*ip*in* ati_remote2", "alias usb:v0D49p7010d*dc*dsc*dp*ic*isc*ip*in* ums_onetouch", "alias usb:v*p*d*dc*dsc*dp*ic02isc06ip*in* cdc_ether");
        Files.write(modules.resolve("modules.dep"), List.of("kernel/drivers/usb/storage/usb-storage.ko.zst:", "kernel/drivers/usb/storage/uas.ko.zst: kernel/drivers/usb/storage/usb-storage.ko.zst",
            "kernel/drivers/usb/storage/ums-onetouch.ko.zst: kernel/drivers/usb/storage/usb-storage.ko.zst", "kernel/drivers/usb/class/usblp.ko.zst:", "kernel/sound/usb/snd-usb-audio.ko.zst:",
            "kernel/drivers/hid/usbhid/usbhid.ko.zst:", "kernel/drivers/net/usb/asix.ko.zst:", "kernel/drivers/net/usb/cdc_ether.ko.zst:", "kernel/drivers/input/misc/ati_remote2.ko.zst:"));
        Files.write(modules.resolve("modules.builtin"), List.of("kernel/drivers/usb/core/usbcore.ko"));
        Files.writeString(modules.resolve("modules.builtin.modinfo"), "usbcore.license=GPL\0usbcore.alias=usb:v*p*d*dc*dsc*dp*ic09isc*ip*in*\0usbcore.alias=usb:v0424p4915d*dc*dsc*dp*ic*isc*ip*in*\0usbcore.alias=usb:v*p*d*dc09dsc*dp*ic*isc*ip*in*\0");
    }

    /** More of what the kernel's list of its modules says would take what: lines such as {@code alias usb:v0B95p1790d*dc*dsc*dp*ic*isc*ip*in* asix}. */
    void aliases(String... lines) throws IOException {
        Files.write(modules.resolve("modules.alias"), List.of(lines), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
    }

    /** A module of the kernel, where it lies: {@code kernel/drivers/input/misc/powermate.ko.zst}. */
    void module(String path) throws IOException {
        Files.writeString(modules.resolve("modules.dep"), path + ":\n", java.nio.file.StandardOpenOption.APPEND);
    }

    // ── the stand-ins ──

    private void stand(String name, String body) throws IOException {
        var f = bin.resolve(name);
        Files.writeString(f, "#!/bin/sh\n" + body);
        Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private void standIns() throws IOException {
        var vhci = "\"$HERMOD_SYS\"/" + VHCI;
        stand("usbip", """
            echo "usbip $*" >> "$RAN"
            heard=$(cat 2>/dev/null) || heard=
            [ -z "$heard" ] || echo "usbip could read: $heard" >> "$RAN"
            case "$1" in
              version) [ ! -e "$DIR/no-usbip" ] ;;
              bind) [ ! -e "$DIR/bind-fails" ] && mkdir -p "$HERMOD_SYS/bus/usb/drivers/usbip-host/$3" ;;
              unbind) rmdir "$HERMOD_SYS/bus/usb/drivers/usbip-host/$3" ;;
              port)
                for d in VHCI/usb7/7-*; do
                  [ -d "$d" ] || continue
                  b=${d##*/}
                  printf 'Port %02d: <Port in Use> at High Speed(480Mbps)\\n       unknown vendor : unknown product (1234:5678)\\n       %s -> usbip://127.0.0.1:3240/3-3.5\\n           -> remote bus/dev 003/007\\n' "${b#7-}" "$b"
                done ;;
              detach) mkdir -p "$DIR/let-go"; rm -rf "$DIR/let-go/7-$3"
                if [ -e "$DIR/lingers" ]; then ( sleep 0.7; mv VHCI/usb7/7-$3 "$DIR/let-go/" ) > /dev/null 2>&1 &
                else mv VHCI/usb7/7-$3 "$DIR/let-go/"; fi ;;
              *) exit 1 ;;
            esac
            """.replace("VHCI", vhci));
        stand("modprobe", """
            [ "$1" = -R ] || echo "modprobe $*" >> "$RAN"
            case "$1" in
              -n) [ ! -e "$DIR/no-modules" ] ;;
              -R) # which modules would take this, by the kernel's list of them; a look, and not written down
                  found=
                  while read -r w p n; do [ "$w" = alias ] || continue; case "$2" in $p) echo "$n"; found=1 ;; esac; done < "$HERMOD_MODULES/modules.alias"
                  [ -n "$found" ] ;;
              -r) [ ! -e "$DIR/in-use" ] || exit 1
                  rm -rf "$HERMOD_SYS/module/$(echo "$2" | tr - _)"
                  [ "$2" != vhci-hcd ] || rm -rf VHCI
                  [ "$2" != usbip-host ] || rm -rf "$HERMOD_SYS/bus/usb/drivers/usbip-host" ;;
              usbip-host) mkdir -p "$HERMOD_SYS/module/usbip_host" "$HERMOD_SYS/bus/usb/drivers/usbip-host" ;;
              vhci-hcd)
                mkdir -p "$HERMOD_SYS/module/vhci_hcd"
                for h in usb7 usb8; do mkdir -p VHCI/$h; echo 1 > VHCI/$h/authorized_default; echo 1 > VHCI/$h/interface_authorized_default; done
                : > VHCI/usbip_debug ;;
              *) exit 1 ;;
            esac
            """.replace("VHCI", vhci));
        stand("systemctl", """
            # Which systemd runs: asked at each request, and not written down.
            case "$*" in "show -p Version --value") cat "$DIR/systemd-version" 2>/dev/null || echo 255.4-1ubuntu8; exit 0 ;; esac
            echo "systemctl $*" >> "$RAN"
            for last; do :; done
            # Of a person's own units, in their session: whose is written before the unit's name.
            at=
            case "$1" in --user) at=${2#--machine=}; at="${at%@.host}-"; shift 2 ;; esac
            case "$1" in
              show-environment) [ ! -e "$DIR/hangs-environment" ] || exec sleep 30
                cat "$DIR/environment" 2>/dev/null ;;
              is-active)
                [ ! -e "$DIR/hangs-is-active" ] || exec sleep 30
                # A person's own manager of units, asked of the system: it runs, unless the test says otherwise.
                case "$last" in user@*) cat "$DIR/manager" 2>/dev/null || echo active; exit 0 ;; esac
                [ -z "$at" ] || [ ! -e "$DIR/unit-says" ] || { cat "$DIR/unit-says"; exit 1; }
                if [ -e "$DIR/active/$at$last" ]; then s=active; else s=inactive; fi
                case "$last" in hermod-files-*.service) [ $s = inactive ] || [ ! -e "$DIR/ending" ] || s=deactivating ;; esac
                case "$*" in *--quiet*) ;; *) echo $s ;; esac
                [ $s = active ] ;;
              stop)
                waits=yes; case "$2" in --no-block) waits=; shift ;; esac
                # What works with a stick is told to end, and is deleting what is left of a copy: whoever asks waits, unless they said not to.
                case "$2" in hermod-files-*)
                  [ ! -e "$HERMOD_SYS/class/block/sda/device/state" ] || echo "ended while the disk is $(cat "$HERMOD_SYS/class/block/sda/device/state")" >> "$RAN"
                  rm -f "$DIR/ending"
                  if [ -e "$DIR/sweeps" ]; then : > "$DIR/ending"; [ -z "$waits" ] || exec sleep 30; exit 0; fi ;;
                esac
                case "$2" in hermod-see-*|hermod-hear-*) [ ! -e "$DIR/will-not-stop" ] || exit 1 ;; esac
                [ -z "$at" ] || [ ! -e "$DIR/hangs-stop" ] || exec sleep 30
                [ -z "$at" ] || [ ! -e "$DIR/plays-on" ] || exit 1
                case "$2" in hermod-files-*|hermod-scan-*) [ ! -e "$DIR/will-not-stop" ] || exit 1 ;; esac
                rm -f "$DIR/active/$at$2"
                [ $# -lt 3 ] || rm -f "$DIR/active/$3" # a socket and what it starts, together
                # What came with that unit goes with it: its connection was what carried it.
                for b in $(cat "$DIR/came-with/$2" 2>/dev/null); do
                  [ -d VHCI/usb7/$b ] || continue
                  [ ! -e "$DIR/lingers" ] || continue # the kernel takes it off a moment later: what 'detach' began
                  mkdir -p "$DIR/let-go"; rm -rf "$DIR/let-go/$b"; mv VHCI/usb7/$b "$DIR/let-go/"
                done
                rm -f "$DIR/came-with/$2" ;;
              show) cat "$DIR/uid" 2>/dev/null || echo 1000 ;; # the account of a unit that has one of its own
              list-units) [ ! -e "$DIR/list-fails" ] || exit 1
                ls "$DIR/active" ;;
              *) ;;
            esac
            """.replace("VHCI", vhci));
        // A unit that it starts: what it was handed is written down, word by word, the script inside it as one word. A
        // unit that borrows a device has it arrive on the controller, as made ready by the test, and writes down what
        // the hubs of the controller were told to let in at that moment.
        stand("systemd-run", """
            unit=
            for a; do case "$a" in --unit=*) unit=${a#--unit=} ;; esac; done
            # A notice in somebody's session, which is waited for: it was shown, unless the test says that it cannot be.
            case "$unit" in hermod-tell-*|hermod-untell-*)
              echo "systemd-run $*" >> "$RAN"
              [ ! -e "$DIR/hangs-notice" ] || exec sleep 30
              [ ! -e "$DIR/notice-fails" ]; exit ;;
            esac
            # In a person's own session: a socket comes where the unit was told to listen, with the rights that socat gives it.
            if [ "$2" = --user ]; then
              echo "systemd-run $*" >> "$RAN"
              [ ! -e "$DIR/hangs-run" ] || exec sleep 30
              who=${3#--machine=}; who=${who%@.host}
              [ ! -e "$DIR/run-fails" ] || exit 1
              : > "$DIR/active/$who-$unit.service"
              for a; do case "$a" in UNIX-LISTEN:*) in=${a#UNIX-LISTEN:}; in=${in%%,*} ;; esac; done
              echo "the folder is $(stat -c %a "${in%/*}")" >> "$RAN"
              [ -e "$DIR/no-socket" ] || { ln "$DIR/a-socket" "$in" && chmod 660 "$in"; }
              exit 0
            fi
            echo "systemd-run $unit" >> "$RAN"
            [ ! -e "$DIR/run-fails" ] || exit 1
            [ ! -e "$DIR/hangs-run" ] || exec sleep 30
            n=0; while [ -e "$DIR/slow" ] && [ $n -lt 600 ]; do sleep 0.05; n=$((n + 1)); done # half a minute at most: nothing of a test outlives it
            mkdir -p "$DIR/units"
            for a; do case "$a" in *'"$1"'*) echo "<script>"; printf '%s' "$a" > "$DIR/units/$unit.script" ;; *) printf '%s\\n' "$a" ;; esac; done > "$DIR/units/$unit"
            : > "$DIR/active/$unit.service"
            case "$unit" in
              hermod-usbipd) : > "$HERMOD_RUN/handing/usbipd.sock" ;;
              # What tries whether such a unit is closed off: it can do what the test says, and says that it is done.
              hermod-try-*)
                [ ! -e "$DIR/changes-meanwhile" ] || echo "# another" >> "$DIR/scripts/carry.sh"
                for a; do case "$a" in */x) echo "$(stat -c %a "$a") $(stat -c %a "${a%/x}")" > "$DIR/elsewhere" ;; esac; done
                exit $(cat "$DIR/could" 2>/dev/null || echo 40) ;;
              # What sends from a camera or a microphone: a socket comes where it was told to listen, as in a session.
              hermod-see-*|hermod-hear-*)
                [ ! -e "$DIR/sender-fails" ] || { rm -f "$DIR/active/$unit.service"; exit 1; }
                for a; do case "$a" in UNIX-LISTEN:*) in=${a#UNIX-LISTEN:}; in=${in%%,*} ;; esac; done
                echo "the folder is $(stat -c %a "${in%/*}")" >> "$RAN"
                [ -e "$DIR/no-socket" ] || { ln "$DIR/a-socket" "$in" && chmod 660 "$in"; } ;;
              # What is mounted for storage, and mounted no more: as the first program of the machine sees it.
              hermod-mount-*) rm -f "$DIR/active/$unit.service"
                [ ! -e "$DIR/mount-fails" ] || exit 32
                for last; do :; done
                echo "99 1 8:17 / $last rw - vfat /dev/x rw" >> "$HERMOD_PROC/1/mountinfo"
                [ ! -e "$DIR/pulled-meanwhile" ] || echo 99 > "$HERMOD_SYS/bus/usb/devices/3-3.5/devnum"
                [ ! -e "$DIR/exchanged-meanwhile" ] || echo 99 > "$HERMOD_SYS/class/block/sda/diskseq"
                [ ! -e "$DIR/opened-meanwhile" ] || echo "98 1 8:17 / /media/kim/STICK rw - vfat /dev/x rw" >> "$HERMOD_PROC/1/mountinfo"
                [ ! -e "$DIR/rule-while-mounted" ] || { cat "$DIR"/rules-now/* 2>/dev/null; [ ! -e "$DIR/hidden" ] || echo hidden; } > "$DIR/rule-while-mounted" ;;
              hermod-umount-*) rm -f "$DIR/active/$unit.service"
                [ ! -e "$HERMOD_SYS/class/block/sda/device/state" ] || echo "unmounted while the disk is $(cat "$HERMOD_SYS/class/block/sda/device/state")" >> "$RAN"
                [ ! -e "$DIR/umount-fails" ] || exit 32
                for last; do :; done
                grep -v " $last " "$HERMOD_PROC/1/mountinfo" > "$DIR/mountinfo.new"; cat "$DIR/mountinfo.new" > "$HERMOD_PROC/1/mountinfo" ;;
              # What works with storage or a scanner: the system makes the socket, and starts the unit when somebody comes.
              hermod-files-*|hermod-scan-*)
                [ ! -e "$DIR/sender-fails" ] || { rm -f "$DIR/active/$unit.service"; exit 1; }
                : > "$DIR/active/$unit.socket"
                for a; do case "$a" in --socket-property=ListenStream=*) in=${a#*=ListenStream=} ;; esac; done
                [ -e "$DIR/no-socket" ] || ln "$DIR/a-socket" "$in" ;;
              hermod-usb-take-*)
                cat VHCI/usb7/authorized_default VHCI/usb8/authorized_default | tr '\\n' ' ' >> "$DIR/held-when-attached"
                echo >> "$DIR/held-when-attached"
                cat VHCI/usb7/interface_authorized_default VHCI/usb8/interface_authorized_default | tr '\\n' ' ' >> "$DIR/parts-held-when-attached"
                echo >> "$DIR/parts-held-when-attached"
                if [ -e "$DIR/attach-fails" ]; then rm -f "$DIR/active/$unit.service"; exit 0; fi
                n=1
                for f in "$DIR"/arrives "$DIR"/arrives-too; do
                  [ -e "$f" ] || continue
                  while [ -e VHCI/usb7/7-$n ]; do n=$((n + 1)); done
                  mkdir -p VHCI/usb7/7-$n "$DIR/came-with"
                  cp "$f" VHCI/usb7/7-$n/descriptors
                  # A device that keeps whoever lets it in waiting; one whose number is another once it was let in.
                  if [ -e "$DIR/slow-device" ]; then mkfifo VHCI/usb7/7-$n/authorized; else echo 0 > VHCI/usb7/7-$n/authorized; fi
                  if [ -e "$DIR/changing-device" ]; then mkfifo VHCI/usb7/7-$n/devnum; else echo $((n + 1)) > VHCI/usb7/7-$n/devnum; fi
                  # Its parts, as the kernel makes them once it is let in: each held, with what would take it.
                  [ ! -f "$f.parts" ] || while read -r k a; do
                    mkdir -p "VHCI/usb7/7-$n/7-$n:1.$k"
                    echo 0 > "VHCI/usb7/7-$n/7-$n:1.$k/authorized"
                    echo "$a" > "VHCI/usb7/7-$n/7-$n:1.$k/modalias"
                  done < "$f.parts"
                  echo "7-$n" >> "$DIR/came-with/$unit.service"
                done ;;
            esac
            """.replace("VHCI", vhci));
        // apt-get: what is not there is said to come new, and what is purged is what is named, and what else the test says.
        stand("apt-get", """
            echo "apt-get $*" >> "$RAN"
            sim=; what=
            for a; do case "$a" in -s) sim=yes ;; install|purge|update) what=$a ;; esac; done
            [ -n "$what" ] || exit 1
            names=; seen=
            for a; do [ -z "$seen" ] || case "$a" in -*) ;; *) names="$names $a" ;; esac; [ "$a" != "$what" ] || seen=yes; done
            for n in $names; do grep -qx "$n" "$DIR/archive-lacks" 2>/dev/null && exit 100; done
            if [ "$what" = install ] && [ -n "$sim" ]; then
              for n in $names; do grep -qx "$n" "$DIR/installed" 2>/dev/null || echo "Inst $n (1.0 archive [amd64])"; done
              for n in $names; do [ "$n" != socat ] || echo "Inst libwrap-like (1.0 archive [amd64])"; done
            elif [ "$what" = install ]; then
              for n in $names; do echo "$n" >> "$DIR/installed"; done
              for n in $names; do [ "$n" != socat ] || echo "libwrap-like" >> "$DIR/installed"; done
            elif [ "$what" = purge ] && [ -n "$sim" ]; then
              for n in $names; do echo "Purg $n [1.0]"; done
              cat "$DIR/purge-takes-more" 2>/dev/null || true
            elif [ "$what" = purge ]; then
              for n in $names; do echo "$n" >> "$DIR/purged"; done
            fi
            exit 0
            """);
        stand("dpkg-query", """
            echo "dpkg-query $*" >> "$RAN"
            printf 'bash\\ncoreutils\\nsomebody-elses\\n'
            cat "$DIR/installed" 2>/dev/null || true
            """);
        // What runs only inside a unit, never from the helper itself: if it ran here, that is written down.
        for (var never : List.of("unshare", "setpriv", "usbipd", "socat", "openssl")) stand(never, "echo \"" + never + " ran: $*\" >> \"$RAN\"\nexit 1\n");
        // ip: asked by the helper only which addresses an interface has, as the test says; anything else runs only inside a unit.
        stand("ip", """
            if [ "$1 $2 $3 $4" = "-o addr show dev" ]; then cat "$DIR/addresses/$5" 2>/dev/null; exit 0; fi
            echo "ip ran: $*" >> "$RAN"
            exit 1
            """);
        // blkid: what a disk holds, as the test says, by its name under /dev; a look, and not written down.
        stand("blkid", """
            for last; do :; done
            cat "$DIR/blkid/${last##*/}" 2>/dev/null || exit 2
            """);
        // blockdev: what the kernel remembers of a disk goes. How the disk is then, and whether a loan's rule could still stop it.
        stand("blockdev", """
            for last; do :; done
            echo "blockdev $1 ${last##*/} while it is $(cat "$HERMOD_SYS/class/block/sda/device/state" 2>/dev/null)$(ls "$DIR"/rules-now/00-* >/dev/null 2>&1 && echo ' and has a rule')" >> "$RAN"
            """);
        // Who is logged in at the machine, as the test says: one file for each session, as loginctl shows it.
        stand("loginctl", """
            [ ! -e "$DIR/hangs-loginctl" ] || exec sleep 30
            case "$1" in
              list-sessions) for f in "$DIR"/sessions/*; do [ ! -e "$f" ] || echo "     ${f##*/} 1000 somebody seat0 4242 user tty2 no -"; done ;;
              show-session) [ ! -e "$DIR/ends-meanwhile" ] || rm -f "$DIR/sessions/$2"
                [ ! -e "$DIR/show-fails" ] || exit 1
                cat "$DIR/sessions/$2" 2>/dev/null ;;
              *) exit 1 ;;
            esac
            """);
        // Nobody can be given a file in here: whose it was to be is written down. The person at the machine may put
        // something else in the place of the socket until the folder is taken from them.
        stand("chown", """
            echo "chown $*" >> "$RAN"
            case "$1" in 0:0|"0:$HERMOD_ACCOUNT") if [ -e "$DIR/puts-a-link" ]; then rm -f "$2/in"; ln -s "$DIR/a-socket" "$2/in"; fi ;; esac
            """);
        // Whether a terminal shows its text (0) or a picture (1), as the test says; without that, its text.
        stand("perl", "for last; do :; done\n[ ! -e \"$DIR/perl-fails\" ] || exit 1\ncat \"$DIR/drawn/${last##*/}\" 2>/dev/null || printf 0\n");
        stand("stat", "cat \"$DIR/owner\" 2>/dev/null || echo 1000\n");
        stand("notify-send", "echo \"notify-send ran: $*\" >> \"$RAN\"\n[ -e \"$DIR/old-notices\" ] || echo '  -p, --print-id'\n");
        for (var there : List.of("lp", "pw-cat", "mpv", "setfacl", "ffmpeg", "arecord", "scanimage")) stand(there, "echo \"" + there + " ran: $*\" >> \"$RAN\"\nexit 1\n");
        // udev: what it says of a disk is what the rules said when it was looked at last, and not what they say now.
        stand("udevadm", "echo \"udevadm $*\" >> \"$RAN\"\ncase \"$1\" in trigger)\n"
            + "  rm -f \"$DIR/hidden\"; [ -e \"$DIR/udev-is-deaf\" ] || [ ! -e \"$HERMOD_RULES/90-hermod-storage.rules\" ] || for t in $(sed -n 's/.*TEST!=\"\\([^\"]*\\)\".*/\\1/p' \"$HERMOD_RULES/90-hermod-storage.rules\"); do [ -e \"$t\" ] || : > \"$DIR/hidden\"; done ;; info)\n"
            + "  case \"$4\" in */class/block/*) [ ! -e \"$DIR/hidden\" ] || echo UDISKS_IGNORE=1; exit 0 ;; esac\n"
            + "  if [ -e \"$DIR/late-answers\" ]; then n=$(cat \"$DIR/late-answers\"); if [ \"${n:-0}\" -le 1 ]; then rm -f \"$DIR/late-answers\"; else echo $((n - 1)) > \"$DIR/late-answers\"; fi; exit 1; fi\n"
            + "  cat \"$DIR/v4l/${4##*/}\" 2>/dev/null ;; esac\n");
    }

    /** What the helper is started with: every program a stand-in, every place a folder of the test's. */
    Map<String, String> environment() {
        var env = new TreeMap<String, String>();
        env.put("HERMOD_SYS", sys.toString());
        env.put("HERMOD_PROC", proc.toString());
        env.put("HERMOD_LIST", list.toString());
        env.put("HERMOD_LIB", lib.toString());
        env.put("HERMOD_RUN", run.toString());
        env.put("HERMOD_UNITS", units.toString());
        env.put("HERMOD_SOCKET", dir.resolve("hermod-devices.sock").toString());
        env.put("HERMOD_SYSTEMD", systemd.toString());
        env.put("HERMOD_ACCOUNT", account);
        env.put("HERMOD_KERNEL", kernel);
        env.put("HERMOD_MODULES", modules.toString());
        env.put("HERMOD_RULES", rules.toString());
        env.put("HERMOD_RULES_NOW", rulesNow().toString());
        env.put("HERMOD_UDEV_HEARS", dir.resolve("udev-hears").toString());
        env.put("HERMOD_VHCI_STATE", vhciState.toString());
        env.put("HERMOD_SEATS", seats.toString());
        env.put("HERMOD_DEV", dir.resolve("dev").toString());
        env.put("HERMOD_SELF", "/opt/hermod/devices.sh");
        env.put("HERMOD_LOOKS_EVERY", looksEvery);
        env.put("HERMOD_WHO_EVERY", whoEvery);
        env.put("HERMOD_WOKE_AFTER", wokeAfter);
        env.put("HERMOD_SCRIPTS", dir.resolve("scripts").toString());
        env.put("HERMOD_WAITS_FOR_TURN", "1");
        env.put("HERMOD_CARRY", "/opt/hermod/carry.sh");
        env.put("HERMOD_LENT", "/opt/hermod/lent.pl");
        env.put("HERMOD_MOUNT", "/usr/bin/mount");
        env.put("HERMOD_UMOUNT", "/usr/bin/umount");
        env.put("HERMOD_SCANIMAGE", bin.resolve("scanimage").toString());
        env.put("HERMOD_PATIENCE", Integer.toString(patience));
        for (var p : List.of("usbip", "usbipd", "modprobe", "systemctl", "systemd-run", "unshare", "setpriv", "ip", "socat", "openssl", "apt-get", "dpkg-query", "blkid", "blockdev", "udevadm", "loginctl", "chown", "stat", "lp", "pw-cat", "mpv", "setfacl", "ffmpeg", "arecord", "notify-send", "perl")) {
            env.put("HERMOD_" + p.toUpperCase(java.util.Locale.ROOT).replace('-', '_').replace("APT_GET", "APT").replace("PW_CAT", "PWCAT"), bin.resolve(p).toString());
        }
        env.put("RAN", ran.toString());
        env.put("DIR", dir.toString());
        return env;
    }

    /** One request through the socket, as the system hands it over: what is sent, and the one line that comes back. */
    String asked(String line) throws Exception { return sent((line + "\n").getBytes(StandardCharsets.UTF_8)); }

    String sent(byte[] bytes) throws Exception { return run(bytes, "serve").strip(); }

    /** What whoever runs the machine does as root: what it printed, both of its outputs, and whether it ended well. */
    record Said(String out, int code) {
        String last() { return out.strip().lines().reduce((a, b) -> b).orElse(""); }
    }

    Said root(String... words) throws Exception {
        var all = new ArrayList<String>(List.of("unshare", "-r", "/bin/sh", SCRIPT.toString()));
        all.addAll(List.of(words));
        var b = new ProcessBuilder(all).directory(dir.toFile()).redirectErrorStream(true);
        b.environment().putAll(environment());
        var p = b.start();
        p.getOutputStream().close();
        var out = Ends.said(p, 45);
        assertThat(p.waitFor(1, TimeUnit.SECONDS)).as("it ends").isTrue();
        return new Said(out, p.exitValue());
    }

    private String run(byte[] in, String... words) throws Exception {
        var all = new ArrayList<String>(List.of("unshare", "-r", "/bin/sh", SCRIPT.toString()));
        all.addAll(List.of(words));
        var b = new ProcessBuilder(all).directory(dir.toFile());
        b.environment().putAll(environment());
        b.redirectError(ProcessBuilder.Redirect.appendTo(dir.resolve("journal").toFile())); // where the system puts it: never to whoever asked
        var p = b.start();
        try {
            Ends.fed(p, in);
            var out = Ends.said(p, 45); // a helper that never ends fails here, and is stopped with what it started
            assertThat(p.exitValue()).as("a request ends well, whatever was answered: " + out).isZero();
            assertThat(out.strip().lines().count()).as("one line comes back: " + out).isLessThanOrEqualTo(1);
            return out;
        } finally {
            p.destroyForcibly();
        }
    }

    /** A stand-in called by the test itself, as something else on the machine would: a controller that somebody else loaded, a unit that ended. */
    void standIn(String name, String... args) throws Exception {
        var all = new ArrayList<String>(List.of(bin.resolve(name).toString()));
        all.addAll(List.of(args));
        var b = new ProcessBuilder(all).redirectErrorStream(true);
        b.environment().putAll(environment());
        var p = b.start();
        p.getOutputStream().close(); // it hears nothing: a stand-in that reads what it is sent finds an end at once
        Ends.said(p, 45);
        assertThat(p.waitFor(20, TimeUnit.SECONDS)).isTrue();
    }

    /** What the stand-ins were called with since the last time this was asked. */
    List<String> ran() throws IOException {
        var all = Files.exists(ran) ? Files.readAllLines(ran) : List.<String>of();
        Files.deleteIfExists(ran);
        return all;
    }

    /** The same, and it stays to be asked again. */
    List<String> ranSoFar() throws IOException { return Files.exists(ran) ? Files.readAllLines(ran) : List.of(); }

    /** What the helper wrote where the system keeps what it says of itself. */
    String journalSays() throws IOException { return Files.exists(dir.resolve("journal")) ? Files.readString(dir.resolve("journal")) : ""; }

    /** Waits a while for something to come true. */
    static boolean soon(java.util.concurrent.Callable<Boolean> is) throws Exception {
        for (int i = 0; i < 400 && !is.call(); i++) Thread.sleep(25);
        return is.call();
    }

    /** What a unit that it started was handed, word by word. */
    List<String> unit(String name) throws IOException { return Files.readAllLines(dir.resolve("units").resolve(name)); }

    /** The script that a unit that it started runs, as it was handed. */
    String script(String name) throws IOException { return Files.readString(dir.resolve("units").resolve(name + ".script")); }

    boolean active(String unit) { return Files.exists(dir.resolve("active").resolve(unit + ".service")); }

    // ── what is plugged in ──

    /**
     * What a device says that it is, as the kernel has it in the file {@code descriptors}: a device of a class, with one
     * configuration of interfaces of these classes, each with an endpoint.
     */
    static byte[] descriptors(int deviceClass, int... interfaces) { return of(0x1234, 0x0204, deviceClass, interfaces); }

    /** The same, of a device with this maker and product. */
    static byte[] of(int maker, int product, int deviceClass, int... interfaces) {
        var out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{18, 1, 0x00, 0x02, (byte) deviceClass, 0, 0, 64, (byte) maker, (byte) (maker >> 8), (byte) product, (byte) (product >> 8), 0, 1, 1, 2, 3, 1});
        int total = 9 + interfaces.length * 16;
        out.writeBytes(new byte[]{9, 2, (byte) total, (byte) (total >> 8), (byte) interfaces.length, 1, 0, (byte) 0x80, 50});
        for (int i = 0; i < interfaces.length; i++) {
            out.writeBytes(new byte[]{9, 4, (byte) i, 0, 1, (byte) interfaces[i], 0, 0, 0});
            out.writeBytes(new byte[]{7, 5, (byte) (0x81 + i), 2, 0, 2, 0});
        }
        return out.toByteArray();
    }

    /**
     * A device for sound as the class of sound says it: a part that controls it, with its terminals, and a part that
     * streams it, with its endpoint.
     *
     * @param in       the kind of the terminal at which sound comes in: 0x0101 from the machine (it plays), 0x0201 a microphone
     * @param out      the kind of the terminal at which it goes out: 0x0301 a speaker, 0x0101 to the machine (it records)
     * @param endpoint the address of the endpoint of the part that streams: 0x01 towards the device, 0x81 towards the machine
     * @param usage    what that endpoint is for, as its attributes say it: 0x05 data, 0x11 only the feedback of a stream that plays
     * @param refresh  how often it is refreshed, as the older devices say that an endpoint is only feedback: 0 where it is data
     */
    static byte[] sound(int in, int out, int endpoint, int usage, int refresh) {
        var o = new ByteArrayOutputStream();
        o.writeBytes(new byte[]{18, 1, 0x00, 0x02, 0, 0, 0, 64, 0x34, 0x12, 0x04, 0x02, 0, 1, 1, 2, 3, 1});
        byte[] control = {9, 4, 0, 0, 0, 1, 1, 0, 0,                                   // the part that controls sound
            9, 36, 1, 0, 1, 30, 0, 1, 1,                                                 // its header
            12, 36, 2, 1, (byte) in, (byte) (in >> 8), 0, 2, 3, 0, 0, 0,                 // where sound comes in
            9, 36, 3, 2, (byte) out, (byte) (out >> 8), 0, 1, 0};                        // and where it goes out
        byte[] stream = {9, 4, 1, 0, 0, 1, 2, 0, 0,                                      // the part that streams it, at rest
            9, 4, 1, 1, 1, 1, 2, 0, 0,                                                   // and at work
            9, 5, (byte) endpoint, (byte) usage, (byte) 0xc8, 0, 1, (byte) refresh, 0};  // with its endpoint
        int total = 9 + control.length + stream.length;
        o.writeBytes(new byte[]{9, 2, (byte) total, (byte) (total >> 8), 2, 1, 0, (byte) 0x80, 50});
        o.writeBytes(control);
        o.writeBytes(stream);
        return o.toByteArray();
    }

    /**
     * What the kernel says of each part of a device in its descriptors, once it is let in: the number of the part and its
     * modalias, as the kernel writes it, of the first configuration and each part at rest.
     */
    static List<String> parts(byte[] d) {
        var out = new ArrayList<String>();
        int at = d.length >= 18 ? 18 : d.length;
        while (at + 1 < d.length && (d[at] & 0xff) >= 2) {
            int l = d[at] & 0xff;
            if (at + l > d.length) break;
            if (d[at + 1] == 4 && l >= 9 && d[at + 3] == 0) {
                out.add((d[at + 2] & 0xff) + " " + String.format("usb:v%04Xp%04Xd%04Xdc%02Xdsc%02Xdp%02Xic%02Xisc%02Xip%02Xin%02X", (d[8] & 0xff) | (d[9] & 0xff) << 8, (d[10] & 0xff) | (d[11] & 0xff) << 8,
                    (d[12] & 0xff) | (d[13] & 0xff) << 8, d[4] & 0xff, d[5] & 0xff, d[6] & 0xff, d[at + 5] & 0xff, d[at + 6] & 0xff, d[at + 7] & 0xff, d[at + 2] & 0xff));
            }
            at += l;
        }
        return out;
    }

    /** Where a device that is plugged in at that bus lies in the made-up /sys. */
    Path device(String bus) { return sys.resolve("devices/pci0000:00/0000:00:14.0/usb" + bus.substring(0, bus.indexOf('-'))).resolve(bus); }

    /** A device plugged in at a bus, with its maker and product, saying that it is of these classes. */
    Path plug(String bus, String id, int deviceClass, int... interfaces) throws IOException { return plug(bus, id, descriptors(deviceClass, interfaces)); }

    Path plug(String bus, String id, byte[] descriptors) throws IOException {
        var d = Files.createDirectories(device(bus));
        Files.writeString(d.resolve("idVendor"), id.substring(0, 4) + "\n");
        Files.writeString(d.resolve("idProduct"), id.substring(5) + "\n");
        Files.writeString(d.resolve("bDeviceClass"), String.format("%02x%n", descriptors[4]));
        Files.write(d.resolve("descriptors"), descriptors);
        Files.createSymbolicLink(sys.resolve("bus/usb/devices").resolve(bus), d);
        return d;
    }

    /** A disk in a device, sdX, with partitions sdX1, sdX2 ...; its numbers 8:16 and so on. */
    void disk(String bus, String name, int partitions) throws IOException {
        var block = Files.createDirectories(device(bus).resolve(bus + ":1.0/host6/target6:0:0/6:0:0:0/block").resolve(name));
        Files.writeString(block.resolve("dev"), "8:16\n");
        Files.writeString(block.resolve("size"), "125000\n");
        Files.createDirectories(block.resolve("holders"));
        Files.writeString(Files.createDirectories(block.resolve("device")).resolve("state"), "running\n");
        Files.createSymbolicLink(sys.resolve("class/block").resolve(name), block);
        for (int i = 1; i <= partitions; i++) {
            var p = Files.createDirectories(block.resolve(name + i));
            Files.writeString(p.resolve("dev"), "8:" + (16 + i) + "\n");
            Files.writeString(p.resolve("partition"), i + "\n");
            Files.writeString(p.resolve("size"), "124000\n");
            Files.createDirectories(p.resolve("holders"));
            Files.createSymbolicLink(sys.resolve("class/block").resolve(name + i), p);
        }
    }

    /** Which plugging-in of a device this is, on which bus, and its serial number; and the version of USB of that bus. */
    void plugged(String bus, String serial, int number) throws IOException {
        var d = device(bus);
        Files.writeString(d.resolve("busnum"), bus.substring(0, bus.indexOf('-')) + "\n");
        Files.writeString(d.resolve("devnum"), number + "\n");
        if (!serial.isEmpty()) Files.writeString(d.resolve("serial"), serial + "\n");
        Files.writeString(sys.resolve("devices/pci0000:00/0000:00:14.0/usb" + bus.substring(0, bus.indexOf('-'))).resolve("version"), " 2.00\n");
    }

    /** This machine has udev, as every one with a desktop; the others have nothing that opens sticks. */
    void hasUdev() throws IOException {
        var s = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        s.bind(UnixDomainSocketAddress.of(dir.resolve("udev-hears")));
        sockets.add(s);
    }

    /** Whether the desktop here is kept from the storage that is lent, as udev says it. */
    boolean isHidden() { return Files.exists(dir.resolve("hidden")); }

    /** A disk in another slot of the reader that has sda: the same device, and a number more at the end of its place. */
    void slot(String bus, int slot, String name) throws IOException {
        var block = Files.createDirectories(device(bus).resolve(bus + ":1.0/host6/target6:0:0/6:0:0:" + (slot - 1) + "/block").resolve(name));
        Files.writeString(block.resolve("dev"), "8:" + slot * 32 + "\n");
        Files.writeString(block.resolve("size"), "60000000\n");
        Files.createDirectories(block.resolve("holders"));
        Files.createSymbolicLink(sys.resolve("class/block").resolve(name), block);
    }

    /** The rules of udev that are gone with the next start of the machine. */
    Path rulesNow() { return dir.resolve("rules-now"); }

    /** What is in a disk: the number that the kernel gives to each card, or other medium, and its size in sectors, 0 where there is none; and that it can be taken out. */
    void medium(String disk, String number, int size) throws IOException {
        var d = sys.resolve("class/block").resolve(disk);
        if (number == null) Files.deleteIfExists(d.resolve("diskseq")); else Files.writeString(d.resolve("diskseq"), number + "\n");
        Files.writeString(d.resolve("size"), size + "\n");
        Files.writeString(d.resolve("removable"), "1\n");
    }

    /**
     * Another card is in sda, or none: the kernel says so, and udev does what the rules of a loan say, as the real ones do it. What udev
     * writes by itself (ATTR) has no end of line; and the kernel takes the word for the state of a disk only with one.
     */
    void exchanged(String number, int size) throws Exception {
        medium("sda", number, size);
        var state = sys.resolve("class/block/sda/device/state");
        var before = Files.readString(state);
        try (var all = Files.list(rulesNow())) {
            for (var f : all.sorted().toList()) for (var l : Files.readAllLines(f)) {
                if (!l.contains("ENV{DISK_MEDIA_CHANGE}==\"1\"")) continue;
                var runs = java.util.regex.Pattern.compile("(?:PROGRAM==|RUN\\+=)\"/bin/sh -c '([^']*)'\"").matcher(l);
                var writes = java.util.regex.Pattern.compile("ATTR\\{device/state}=\"([a-z]*)\"").matcher(l);
                if (runs.find()) assertThat(new ProcessBuilder("/bin/sh", "-c", runs.group(1)).start().waitFor()).isZero();
                if (writes.find()) Files.writeString(state, writes.group(1));
            }
        }
        if (!List.of("running\n", "offline\n").contains(Files.readString(state))) Files.writeString(state, before);
    }

    /** It is pulled out. */
    void unplug(String bus) throws IOException { Files.delete(sys.resolve("bus/usb/devices").resolve(bus)); }

    /** A network card in a device: an interface of that name, whose device is the device's first interface. */
    void networkCard(String bus, String name) throws IOException {
        var nic = Files.createDirectories(device(bus).resolve(bus + ":1.0/net").resolve(name));
        Files.createSymbolicLink(nic.resolve("device"), device(bus).resolve(bus + ":1.0"));
        Files.createSymbolicLink(sys.resolve("class/net").resolve(name), nic);
    }

    /** That an interface is up, with an address, as the kernel and ip say it. */
    void upWithAddress(String name, String address) throws IOException {
        Files.writeString(sys.resolve("class/net").resolve(name).resolve("flags"), "0x1003\n");
        Files.createDirectories(dir.resolve("addresses"));
        Files.writeString(dir.resolve("addresses").resolve(name), "3: " + name + "    inet " + address + "/24 brd 10.0.0.255 scope global " + name + "\n");
    }

    /** What a disk holds, as blkid says it of a name under /dev: TYPE=…, UUID=… */
    void holds(String name, String... said) throws IOException {
        Files.createDirectories(dir.resolve("blkid"));
        Files.write(dir.resolve("blkid").resolve(name), List.of(said));
    }

    /** A program here has this open, as /proc says it: its number, and what it has open under /dev. */
    void openIn(int pid, String devName) throws IOException {
        var fd = Files.createDirectories(proc.resolve(Integer.toString(pid)).resolve("fd"));
        Files.createSymbolicLink(fd.resolve("7"), Path.of("/dev").resolve(devName));
    }

    /** An interface of no device, such as a bridge, made of others. */
    void bridge(String name, String... of) throws IOException {
        var br = Files.createDirectories(sys.resolve("devices/virtual/net").resolve(name));
        for (var o : of) Files.createSymbolicLink(br.resolve("lower_" + o), sys.resolve("class/net").resolve(o));
        Files.createSymbolicLink(sys.resolve("class/net").resolve(name), br);
    }

    /** The machine's default route goes out through this interface. */
    void routeThrough(String name) throws IOException {
        Files.writeString(proc.resolve("net/route"), name + "\t00000000\t0101000A\t0003\t0\t0\t100\t00000000\t0\t0\t0\n", java.nio.file.StandardOpenOption.APPEND);
    }

    void mounted(String line) throws IOException { Files.writeString(proc.resolve("self/mountinfo"), line + "\n", java.nio.file.StandardOpenOption.APPEND); }

    void swappedTo(String line) throws IOException { Files.writeString(proc.resolve("swaps"), line + "\n", java.nio.file.StandardOpenOption.APPEND); }

    /** What root wrote down for a name, as add writes it. */
    void listed(String name, String line) throws IOException {
        var f = list.resolve(name);
        Files.writeString(f, line + "\n");
        Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rw-r--r--"));
    }

    // ── who is logged in at a machine that lends its speakers or its screen ──

    /** Somebody logged in: their account and its number, and what the system says of the session, such as Type=x11. */
    void session(String id, String name, int number, String... more) throws IOException {
        var says = new TreeMap<String, String>(Map.of("Name", name, "User", Integer.toString(number), "Seat", "seat0", "Class", "user", "State", "active", "Type", "wayland"));
        for (var m : more) says.put(m.substring(0, m.indexOf('=')), m.substring(m.indexOf('=') + 1));
        Files.createDirectories(dir.resolve("sessions"));
        Files.write(dir.resolve("sessions").resolve(id), says.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toList());
    }

    // ── a camera and a microphone ──

    /** What the system says of a device, by the name of its folder in /sys: ID_PATH=…, ID_VENDOR_ID=… */
    private void known(String device, List<String> says) throws IOException {
        var all = new ArrayList<>(List.of("DEVPATH=/devices/" + device));
        all.addAll(says);
        Files.write(Files.createDirectories(dir.resolve("v4l")).resolve(device), all);
    }

    /** The system does not answer when it is asked what this is. */
    void unanswered(String device) throws IOException { Files.delete(dir.resolve("v4l").resolve(device)); }

    /** A sound card is on this bus, with this number there: both new each time that something is plugged in. */
    void plugging(int card, int bus, int number) throws IOException {
        var usb = Files.createDirectories(sys.resolve("devices/plugged-" + card + "/part"));
        Files.writeString(usb.resolveSibling("busnum"), bus + "\n");
        Files.writeString(usb.resolveSibling("devnum"), number + "\n");
        usbBus(bus, "2.00");
        var link = sys.resolve("class/sound/card" + card + "/device");
        Files.deleteIfExists(link);
        Files.createSymbolicLink(link, usb);
    }

    /** A USB bus of the machine, and the version of USB that it is: a socket has one of each. */
    private void usbBus(int bus, String version) throws IOException {
        Files.writeString(Files.createDirectories(sys.resolve("bus/usb/devices/usb" + bus)).resolve("version"), " " + version + "\n");
    }

    /** A camera is on this USB bus, which is of this version; or the system does not say of which (null). */
    void onBus(String device, int bus, String version) throws IOException {
        var usb = Files.createDirectories(sys.resolve("devices/plugged-" + device + "/part"));
        Files.writeString(usb.resolveSibling("busnum"), bus + "\n");
        if (version != null) usbBus(bus, version);
        var link = sys.resolve("class/video4linux/" + device + "/device");
        Files.deleteIfExists(link);
        Files.createSymbolicLink(link, usb);
    }

    /** What a trial of the closing off found, as root writes it down until the next start of the machine. */
    void found(String sort, String what) throws IOException {
        var own = run.resolve("own");
        if (!Files.exists(own)) Files.createDirectories(own, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var f = Files.writeString(own.resolve("closed-off-" + sort), what + "\n");
        Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rw-------"));
    }

    /** What setup writes down when a trial of the closing off passed on this machine as it is. */
    void tried(String sort) throws Exception {
        var p = new ProcessBuilder("/bin/sh", "-c", "cat devices.sh carry.sh lent.pl | cksum").directory(dir.resolve("scripts").toFile()).start();
        p.getOutputStream().close();
        found(sort, kernel + ", 255.4-1ubuntu8, " + Ends.said(p, 10).strip());
    }

    /** Which terminal is in front, as the kernel says it. */
    void front(String tty) throws IOException { Files.writeString(Files.createDirectories(sys.resolve("class/tty/tty0")).resolve("active"), tty + "\n"); }

    /** That a picture is drawn on a text console (1), or its text shown (0). */
    void drawn(String tty, String what) throws IOException { Files.writeString(Files.createDirectories(dir.resolve("drawn")).resolve(tty), what); }

    /** A video device of the machine: which of its camera's it is, and what the system says of it. */
    void camera(String device, int index, String... says) throws IOException {
        Files.writeString(Files.createDirectories(sys.resolve("class/video4linux").resolve(device)).resolve("index"), index + "\n");
        known(device, List.of(says));
    }

    void noCamera(String device) throws IOException {
        for (var in : List.of("index", "device")) Files.deleteIfExists(sys.resolve("class/video4linux").resolve(device).resolve(in));
        Files.deleteIfExists(sys.resolve("class/video4linux").resolve(device));
    }

    /** What the system says of something that is plugged in: its maker and product, its serial number or none, and where. */
    static String[] usb(String id, String serial, String place) {
        var all = new ArrayList<>(List.of("ID_VENDOR_ID=" + id.substring(0, 4), "ID_MODEL_ID=" + id.substring(5), "ID_PATH=" + place, "ID_V4L_CAPABILITIES=:capture:"));
        if (!serial.isEmpty()) all.add("ID_SERIAL_SHORT=" + serial);
        return all.toArray(String[]::new);
    }

    /** A sound card, by its number now and its id, with a part that records or plays (pcm0c, pcm0p), and what the system says of it. */
    void soundCard(int number, String id, List<String> parts, String... says) throws IOException {
        for (var p : parts) Files.createDirectories(proc.resolve("asound/card" + number).resolve(p));
        Files.writeString(proc.resolve("asound/card" + number).resolve("id"), id + "\n");
        var link = proc.resolve("asound").resolve(id);
        Files.deleteIfExists(link);
        Files.createSymbolicLink(link, Path.of("card" + number));
        Files.createDirectories(sys.resolve("class/sound/card" + number));
        known("card" + number, List.of(says));
    }

    /** A socket of somebody's, for the stand-ins to put where a unit in a session listens. */
    void aSocket() throws IOException {
        var s = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        s.bind(UnixDomainSocketAddress.of(dir.resolve("a-socket")));
        sockets.add(s);
    }

    // ── at a machine that borrows ──

    /** The way of a loan, as the service makes it: a socket in a directory of the loan's own. */
    Path way(String loan) throws IOException {
        var at = Files.createDirectories(lib.resolve("borrowing").resolve(loan)).resolve("way");
        var s = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        s.bind(UnixDomainSocketAddress.of(at));
        sockets.add(s);
        return at;
    }

    /** What arrives on the controller when a device is attached: what it says that it is, and so its parts. */
    void arrives(byte[] descriptors) throws IOException {
        Files.write(dir.resolve("arrives"), descriptors);
        Files.write(dir.resolve("arrives.parts"), parts(descriptors));
    }

    /** Its parts as the kernel would say them, where they say something else than its descriptors: number and modalias, a line each. */
    void arrivesWithParts(String... parts) throws IOException { Files.write(dir.resolve("arrives.parts"), List.of(parts)); }

    /** A part of what arrived, by its number: what the kernel shows of it. */
    Path part(String bus, int number) { return arrived(bus).resolve(bus + ":1." + number); }

    Path arrived(String bus) { return sys.resolve(VHCI).resolve("usb7").resolve(bus); }

    Path letGo(String bus) { return dir.resolve("let-go").resolve(bus); }

    void says(String what) throws IOException { Files.writeString(dir.resolve(what), ""); }

    void saysNoMore(String what) throws IOException { Files.deleteIfExists(dir.resolve(what)); }

    @Override
    public void close() {
        for (var s : sockets) { try { s.close(); } catch (IOException e) { /* gone with the folder */ } }
    }
}
