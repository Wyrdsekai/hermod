package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Found by a reader who had not built it (2026-12-21): {@code page-cert.sh} had Tailscale write the page's certificate
 * and key into the service's own folder, and then, as root, gave them to the service and closed the key to others, by
 * their names there. The service, which may rename anything in its folder, could put a link in the place of either
 * between the two steps, and root then gave it whatever the link led to: a disk of the machine, or the file of its
 * passwords. A timer of the system runs it again every week, with nobody there. Now Tailscale writes into a folder of
 * root's alone, and the two files are put into the service's folder by the service's own account: a link there leads
 * only where the service could write anyway. Root does nothing by a name in that folder.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ThePagesCertificateIsPutInTheServicesFolderAsTheServiceTest {

    @TempDir Path dir;
    private RootScriptRig rig;
    private Path passwords, shadow;

    @BeforeEach
    void machine() throws Exception {
        RootScriptRig.assumeItCanRun();
        rig = new RootScriptRig(dir, "page-cert.sh");
        // Tailscale writes each file as its makers do: into a new one beside it, which is then renamed. And then, where the
        // test says so, the service wins the race that it would run: whatever has just come into its folder becomes a link.
        rig.stand("tailscale", """
            echo "tailscale $*" >> "$RAN"
            crt=; key=
            while [ $# -gt 0 ]; do case "$1" in --cert-file) crt=$2; shift 2 ;; --key-file) key=$2; shift 2 ;; *) shift ;; esac; done
            [ ! -e "$DIR/no-certificate" ] || exit 1
            printf 'THE CERTIFICATE\\n' > "$crt.tmp" && mv "$crt.tmp" "$crt"
            printf 'THE KEY\\n' > "$key.tmp" && mv "$key.tmp" "$key"
            if [ -e "$DIR/the-service-races" ]; then
              for f in "$HERMOD_TREE"/etc/hermod/*.new; do [ -e "$f" ] || continue; rm -f "$f"; ln -s "$HERMOD_TREE/etc/passwd" "$f"; done
            fi
            """);
        rig.standIns("systemctl");
        passwords = rig.at("etc/passwd");
        rig.mode(passwords, "rw-r--r--");
        shadow = rig.file("etc/shadow", "root:the hash of root's password\n");
        rig.mode(shadow, "rw-r-----");
    }

    @Test
    void a_link_that_the_service_puts_in_its_folder_gives_it_nothing_of_roots() throws Exception {
        rig.says("the-service-races");
        // And before it begins, the service has links where the two files will be.
        rig.link("etc/hermod/page-tailscale.crt", shadow);
        rig.link("etc/hermod/page-tailscale.key", passwords);
        var said = rig.root("desk.example.ts.net");
        assertThat(said.code()).as(said.out()).isZero();
        assertThat(said.last()).as("where the service finds them").isEqualTo("/etc/hermod/page-tailscale.crt /etc/hermod/page-tailscale.key");
        assertThat(rig.mode(passwords)).as("nothing of root's was closed").isEqualTo("rw-r--r--");
        assertThat(rig.mode(shadow)).isEqualTo("rw-r-----");
        assertThat(passwords).content().startsWith("root:x:0:0");
        assertThat(shadow).hasContent("root:the hash of root's password");
        for (var f : new String[]{"crt", "key"}) {
            var p = rig.at("etc/hermod/page-tailscale." + f);
            assertThat(Files.isSymbolicLink(p)).as(f + ": the link is gone, and a file of the service's is in its place").isFalse();
            assertThat(p).hasContent(f.equals("crt") ? "THE CERTIFICATE" : "THE KEY");
            assertThat(rig.mode(p)).isEqualTo("rw-------");
        }
        var ran = rig.ran();
        assertThat(ran).as("put there as the service").anyMatch(l -> l.startsWith("setpriv --reuid=root --regid=root --clear-groups --no-new-privs"));
        assertThat(ran).as("root itself changes, moves and gives away nothing in the service's folder")
            .filteredOn(l -> l.matches("(chmod|chown|mv) .*") && l.contains(rig.at("etc/hermod").toString())).isEmpty();
        assertThat(Files.list(rig.at("etc/hermod")).toList()).as("nothing else is left there").hasSize(2);
        assertThat(Files.list(rig.at("run")).filter(p -> p.getFileName().toString().startsWith("hermod-page")).toList()).as("nor where Tailscale wrote").isEmpty();
        assertThat(rig.at("etc/systemd/system/hermod-page-cert.service")).content().contains("ExecStart=/bin/sh /opt/hermod/page-cert.sh desk.example.ts.net");
    }

    @Test
    void where_tailscale_writes_is_roots_alone_and_nothing_is_left_there_when_it_gives_nothing() throws Exception {
        rig.says("no-certificate");
        var said = rig.root("desk.example.ts.net");
        assertThat(said.code()).isEqualTo(1);
        assertThat(said.last()).isEqualTo("hermod: tailscale gave no certificate for desk.example.ts.net");
        assertThat(rig.ran()).filteredOn(l -> l.startsWith("tailscale")).singleElement().asString()
            .contains("--cert-file " + rig.at("run/hermod-page-cert.")).doesNotContain(rig.at("etc/hermod").toString());
        assertThat(Files.list(rig.at("run")).filter(p -> p.getFileName().toString().startsWith("hermod-page")).toList()).isEmpty();
        assertThat(rig.at("etc/hermod")).isEmptyDirectory();
    }

    @Test
    void no_more_certificate_takes_the_two_away_as_the_service() throws Exception {
        rig.link("etc/hermod/page-tailscale.crt", shadow);
        rig.file("etc/hermod/page-tailscale.key", "THE KEY\n");
        rig.file("etc/systemd/system/hermod-page-cert.timer", "");
        assertThat(rig.root("--not").code()).isZero();
        assertThat(rig.at("etc/hermod")).isEmptyDirectory();
        assertThat(shadow).exists();
        assertThat(rig.at("etc/systemd/system/hermod-page-cert.timer")).doesNotExist();
        assertThat(rig.ran()).anyMatch(l -> l.startsWith("setpriv --reuid=root"));
    }
}
