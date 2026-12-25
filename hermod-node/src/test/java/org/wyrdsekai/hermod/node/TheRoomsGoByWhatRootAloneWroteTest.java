package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Found by a reader who had not built it (2026-12-21): what {@code rooms.sh} wrote down for the rooms, and what the unit of
 * their doors runs at every start, lay in {@code /etc/hermod}, which is the service's own folder. The service could put a
 * file of its own there, which root then ran; a link, through which root then wrote; or words, which root believed when it
 * took the rooms away: a package to purge, a setting of the kernel to put back, a place of Incus to delete. Now all of it
 * lies in a folder of root's alone, and what is read back is looked at even so.
 *
 * <p>Run as a pretend root, on a made-up machine, with stand-ins for Incus and every program that changes something
 * ({@link RootScriptRig}).</p>
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class TheRoomsGoByWhatRootAloneWroteTest {

    @TempDir Path dir;
    private RootScriptRig rig;

    @BeforeEach
    void machine() throws Exception {
        RootScriptRig.assumeItCanRun();
        rig = new RootScriptRig(dir, "rooms.sh");
        // Incus, as it answers on a machine where the rooms were set up once: a place of its own for the service, a network, an image.
        Files.writeString(dir.resolve("incus-standin"), """
            #!/bin/sh
            echo "incus $*" >> "$RAN"
            [ ! -e "$DIR/incus-does-not-answer" ] || exit 1
            case "$1 ${2:-} ${3:-}" in
              "info hermod-room-build "*) exit 1 ;;
              "version "*) echo "Client version: 6.0.1"; echo "Server version: 6.0.1" ;;
              "network get "*) echo "10.77.80.1/24" ;;
              "storage get "*) echo "30GiB" ;;
              "profile device show") printf 'root:\\n  path: /\\neth0:\\n  name: eth0\\n' ;;
              "profile device get") echo "20GiB" ;;
              "image alias list") [ -e "$DIR/no-image" ] || echo "hermod-room,0123abcd,image" ;;
              "network acl show") exit 1 ;;
              "list --project "*) [ "$3" = default ] && echo "somebody-elses" || echo "a-room" ;;
              "config trust list") printf 'incus-user-1000,client,cert,fingerprint-of-another\\nincus-user-0,client,cert,fingerprint-of-the-service\\n' ;;
            esac
            exit 0
            """);
        rig.mode(dir.resolve("incus-standin"), "rwxr-xr-x");
        rig.stand("apt-get", """
            echo "apt-get $*" >> "$RAN"
            sim=; what=
            for a; do case "$a" in -s) sim=yes ;; install|purge|update) what=$a ;; esac; done
            names=; seen=
            for a; do [ -z "$seen" ] || case "$a" in -*) ;; *) names="$names $a" ;; esac; [ "$a" != "$what" ] || seen=yes; done
            if [ "$what" = install ] && [ -n "$sim" ]; then
              for n in $names; do grep -qx "$n" "$DIR/installed" 2>/dev/null || echo "Inst $n (1.0 archive [amd64])"; done
            elif [ "$what" = install ]; then
              for n in $names; do echo "$n" >> "$DIR/installed"; done
              ln -sf "$DIR/incus-standin" "$DIR/bin/incus"
              for f in subuid subgid; do echo "root:1000000:1000000000" >> "$HERMOD_TREE/etc/$f"; done
            elif [ "$what" = purge ] && [ -n "$sim" ]; then
              for n in $names; do echo "Purg $n [1.0]"; done
            elif [ "$what" = purge ]; then
              for n in $names; do echo "$n" >> "$DIR/purged"; done
            fi
            exit 0
            """);
        rig.stand("dpkg-query", "printf 'bash\\ncoreutils\\nsomebody-elses\\n'\ncat \"$DIR/installed\" 2>/dev/null || true\n");
        rig.stand("sysctl", "echo \"sysctl $*\" >> \"$RAN\"\n[ \"$1\" != -n ] || echo 128\n");
        rig.stand("iptables", """
            echo "iptables $*" >> "$RAN"
            case "$*" in
              "-S FORWARD") echo "-P FORWARD DROP" ;;
              "-S DOCKER-USER") echo "-N DOCKER-USER"; cat "$DIR/docker-user" 2>/dev/null || true ;;
              -C*) exit 1 ;;
            esac
            exit 0
            """);
        rig.stand("nft", "echo \"nft $*\" >> \"$RAN\"\n[ \"$1\" != -f ] || cat \"$2\" >> \"$DIR/nft-read\"\n");
        rig.standIns("systemctl", "usermod", "gpasswd", "userdel", "groupdel", "hermod");
        Files.writeString(rig.at("etc/group"), "root:x:0:\nincus:x:990:root\n");
        rig.file("sys/kernel/security/apparmor/profiles", "/usr/bin/man (enforce)\nlxc-container-default (enforce)\n");
        rig.file("etc/subuid", "root:1000000:1000000000\n");
        rig.file("etc/subgid", "root:1000000:1000000000\n");
    }

    private void incusIsThere() throws Exception { Files.createSymbolicLink(rig.bin.resolve("incus"), dir.resolve("incus-standin")); }

    private RootScriptRig.Said setup() throws Exception { return rig.root("setup", "2", "2", "4096", "20", "10.0.0.2", "22800"); }

    @Test
    void the_doors_of_the_rooms_run_only_what_root_wrote_whatever_the_service_puts_in_its_folder() throws Exception {
        incusIsThere();
        assertThat(setup().last()).isEqualTo("user-0 10.77.80.1");
        // The service puts files of its own in the place of anything in its folder, which it may: the folder is its own.
        for (var name : List.of("rooms.forward", "rooms.nft", "rooms-doors.sh")) {
            rig.file("etc/hermod/.x", "touch " + dir.resolve("the-service-ran-this-as-root") + "\nflush ruleset\n");
            Files.move(rig.at("etc/hermod/.x"), rig.at("etc/hermod/" + name), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        // The machine starts again, or Docker does: the unit runs as root what it names.
        var unit = Files.readAllLines(rig.at("etc/systemd/system/hermod-rooms-doors.service"));
        var started = unit.stream().filter(l -> l.startsWith("ExecStart=")).map(l -> l.substring("ExecStart=".length())).toList();
        assertThat(started).hasSize(2);
        for (var line : started) {
            assertThat(line).as("nothing of the service's folder is run").doesNotContain(rig.at("etc/hermod").toString() + "/");
            assertThat(rig.system(line).code()).as(line).isZero();
        }
        assertThat(dir.resolve("the-service-ran-this-as-root")).as("root ran nothing of the service's").doesNotExist();
        assertThat(Files.readString(dir.resolve("nft-read"))).as("the packet filter was given root's doors").contains("dnat to 10.77.80.11:22").doesNotContain("flush ruleset");
        assertThat(rig.ran()).as("and the rules beside Docker's that root wrote").contains("iptables -I DOCKER-USER -i hermodbr0 -m comment --comment hermod-rooms -j ACCEPT");
        // Where root keeps them, nobody else may write, or even look.
        assertThat(rig.mode(rig.at("etc/hermod-rooms"))).isEqualTo("rwx------");
    }

    @Test
    void setting_up_the_rooms_writes_nothing_through_a_link_that_the_service_put_in_its_folder() throws Exception {
        rig.says("no-image");
        var names = List.of("rooms.subuid", "rooms.user", "rooms.dnsmasq", "rooms.apparmor", "rooms.sysctl", "rooms.packages", "rooms.project", "rooms.nft", "rooms.forward", "rooms.image");
        for (var n : names) rig.link("etc/hermod/" + n, rig.file("etc/precious-" + n, "what nobody but root may change\n"));
        Files.writeString(rig.at("etc/subuid"), "");
        rig.mode(rig.at("etc/precious-rooms.project"), "rw-r-----");
        assertThat(setup().last()).isEqualTo("user-0 10.77.80.1");
        for (var n : names) {
            assertThat(rig.at("etc/precious-" + n)).as("root wrote nothing through " + n).hasContent("what nobody but root may change");
        }
        assertThat(rig.mode(rig.at("etc/precious-rooms.project"))).isEqualTo("rw-r-----");
    }

    /** What the service may write in its folder, under the names where these were once. */
    private void theServiceWrites(String project) throws Exception {
        rig.file("etc/hermod/rooms.project", project + "\n");
        rig.file("etc/hermod/rooms.packages", "somebody-elses\n");
        rig.file("etc/hermod/rooms.sysctl", "kernel.core_pattern |/dev/shm/x\nkernel.modprobe /dev/shm/x\n");
        rig.file("etc/hermod/rooms.apparmor", "");
        rig.file("etc/hermod/rooms.subuid", "");
        rig.file("etc/hermod/rooms.user", "");
    }

    @Test
    void taking_the_rooms_away_believes_nothing_that_the_service_wrote() throws Exception {
        // A machine that never had rooms, with no Incus: the service writes what would have root purge a package of its
        // choosing, and have the kernel run a program of its own.
        theServiceWrites("");
        var said = rig.root("remove");
        assertThat(said.code()).as(said.out()).isZero();
        assertThat(rig.ran()).as("nothing purged, no setting of the kernel changed").noneMatch(l -> l.startsWith("apt-get") || l.startsWith("sysctl") || l.startsWith("userdel"));
        assertThat(rig.at("etc/subuid")).as("nor the ranges of the machine's users").hasContent("root:1000000:1000000000");
        assertThat(dir.resolve("purged")).doesNotExist();

        // Where Incus answers: the place that is deleted is the service's own, whatever the service says it is.
        incusIsThere();
        Files.createDirectories(rig.at("var/lib/incus/users/0"));
        for (var project : List.of("user-../../../etc", "default", "user-.*", "-x")) {
            theServiceWrites(project);
            assertThat(rig.root("remove").code()).isZero();
            var ran = rig.ran();
            assertThat(rig.at("etc/passwd")).as("for " + project).exists();
            assertThat(ran).as("for " + project).noneMatch(l -> l.startsWith("incus") && (l.contains("--project default") || l.contains("--project user-.") || l.contains("--project -x")))
                .noneMatch(l -> l.contains("fingerprint-of-another"))
                .noneMatch(l -> l.startsWith("apt-get") || l.startsWith("sysctl -q -w"));
            assertThat(ran).as("only the service's own place in Incus").contains("incus delete -f a-room --project user-0", "incus config trust remove fingerprint-of-the-service");
        }
    }

    @Test
    void uninstalling_takes_the_rooms_away_only_where_root_wrote_that_there_are_some() throws Exception {
        var uninstall = new RootScriptRig(dir.resolve("u"), "uninstall.sh");
        uninstall.standIns("systemctl");
        uninstall.accountsGo();
        uninstall.file("opt/hermod/rooms.sh", "echo \"rooms.sh $*\" >> \"$RAN\"\n");
        uninstall.file("etc/hermod/rooms.project", "user-0\n");
        assertThat(uninstall.root().code()).isZero();
        assertThat(uninstall.ran()).as("a file in the service's folder says nothing").noneMatch(l -> l.startsWith("rooms.sh"));
        var again = new RootScriptRig(dir.resolve("v"), "uninstall.sh");
        again.standIns("systemctl");
        again.accountsGo();
        again.file("opt/hermod/rooms.sh", "echo \"rooms.sh $*\" >> \"$RAN\"\n");
        Files.createDirectories(again.at("etc/hermod-rooms"));
        again.mode(again.at("etc/hermod-rooms"), "rwx------");
        assertThat(again.root().code()).isZero();
        assertThat(again.ran()).as("what root wrote does").contains("rooms.sh remove");
    }

    @Test
    void what_root_wrote_down_is_looked_at_before_it_is_used_even_so() throws Exception {
        incusIsThere();
        Files.createDirectories(rig.at("etc/hermod-rooms"));
        rig.mode(rig.at("etc/hermod-rooms"), "rwx------");
        rig.file("etc/hermod-rooms/project", "user-../../../etc\n");
        rig.file("etc/hermod-rooms/packages", "incus-base\n-o\nAPT::x=y\nlibfoo;reboot\n../x\nbtrfs-progs\n");
        rig.file("etc/hermod-rooms/sysctl", "kernel.core_pattern |/dev/shm/x\nfs.inotify.max_user_watches 8192\nvm.max_map_count -1\nkernel.dmesg_restrict 0 1\nvm.panic_on_oom 2\nkernel.sysrq 1\n");
        for (var f : List.of("project", "packages", "sysctl")) rig.mode(rig.at("etc/hermod-rooms/" + f), "rw-r--r--");
        var said = rig.root("remove");
        assertThat(said.code()).as(said.out()).isZero();
        var ran = rig.ran();
        assertThat(ran).as("a package is purged only by a name that is one").contains("apt-get -o DPkg::Lock::Timeout=300 purge -y -q incus-base btrfs-progs");
        assertThat(ran.stream().filter(l -> l.startsWith("sysctl -q -w")).toList()).as("and a setting is put back only if it is one that setup changes, to a number").containsExactly("sysctl -q -w fs.inotify.max_user_watches=8192");
        assertThat(ran).as("the place in Incus is the service's, by its number").contains("incus delete -f a-room --project user-0");
        assertThat(rig.at("etc/passwd")).exists();
        assertThat(rig.at("etc/hermod-rooms")).as("and nothing of it is left").doesNotExist();
    }

    @Test
    void a_list_of_what_came_with_the_rooms_with_nothing_in_it_takes_nothing_away() throws Exception {
        incusIsThere();
        Files.createDirectories(rig.at("etc/hermod-rooms"));
        rig.mode(rig.at("etc/hermod-rooms"), "rwx------");
        rig.file("etc/hermod-rooms/packages", "-o\n");
        rig.mode(rig.at("etc/hermod-rooms/packages"), "rw-r--r--");
        rig.file("var/lib/incus/somebody-elses", "");
        assertThat(rig.root("remove").code()).isZero();
        assertThat(rig.ran()).noneMatch(l -> l.startsWith("apt-get"));
        assertThat(rig.at("var/lib/incus/somebody-elses")).as("what Incus keeps stays, when nothing is known to have come with the rooms").exists();
    }

    @Test
    void what_came_with_the_rooms_goes_with_them_and_nothing_else() throws Exception {
        Files.writeString(rig.at("etc/subuid"), "");
        Files.writeString(rig.at("etc/subgid"), "");
        assertThat(setup().last()).isEqualTo("user-0 10.77.80.1");
        assertThat(rig.at("etc/hermod-rooms/packages")).hasContent("btrfs-progs\nincus-base\nincus-client");
        assertThat(rig.at("etc/hermod")).as("nothing for the rooms in the service's folder").isEmptyDirectory();
        rig.ran();
        var said = rig.root("remove");
        assertThat(said.code()).as(said.out()).isZero();
        assertThat(Files.readAllLines(dir.resolve("purged"))).containsExactly("btrfs-progs", "incus-base", "incus-client");
        var ran = rig.ran();
        assertThat(ran.stream().filter(l -> l.startsWith("sysctl -q -w")).count()).as("each setting that setup changed, put back").isEqualTo(9);
        assertThat(ran).contains("groupdel incus");
        assertThat(rig.at("etc/subuid")).as("the range that came with it goes").hasContent("");
        assertThat(rig.at("etc/hermod-rooms")).doesNotExist();
        assertThat(rig.at("etc/systemd/system/hermod-rooms-doors.service")).doesNotExist();
    }

    @Test
    void a_rule_beside_dockers_is_taken_out_by_its_words_and_nothing_in_it_is_run() throws Exception {
        Files.writeString(dir.resolve("docker-user"), "-A DOCKER-USER -i hermodbr0 -m comment --comment hermod-rooms -j ACCEPT$(touch " + dir.resolve("run-by-eval") + ")\n");
        assertThat(rig.root("remove").code()).isZero();
        assertThat(dir.resolve("run-by-eval")).doesNotExist();
        assertThat(rig.ran()).anyMatch(l -> l.startsWith("iptables -D DOCKER-USER -i hermodbr0") && l.endsWith(")"));
        assertThat(Pattern.compile("\\beval\\b").matcher(Files.readString(Path.of("src/main/dist/rooms.sh"))).find()).isFalse();
    }
}
