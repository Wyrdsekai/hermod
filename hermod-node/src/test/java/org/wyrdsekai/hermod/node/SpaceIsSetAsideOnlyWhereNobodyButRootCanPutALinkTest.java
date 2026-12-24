package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Found by a reader who had not built it (2026-12-21): {@code space.sh} made {@code <folder>/hermod-space} as root, gave
 * it to the service, closed it to others, and had the system let the service write there; and it followed a link of that
 * name without a look. Where somebody else may write the folder, such as a share of a group, they could put that link
 * there first, to the folder of the system's units, say: root then gave that folder to the service, and the service
 * could have the system start what it liked. Now the folder, and every folder above it, must be one that nobody but root
 * may change; one of the service's own is refused; and {@code hermod-space} is made without following anything.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class SpaceIsSetAsideOnlyWhereNobodyButRootCanPutALinkTest {

    @TempDir Path dir;
    private RootScriptRig rig;
    private ServerSocketChannel service;
    private Path units;

    @BeforeEach
    void machine() throws Exception {
        RootScriptRig.assumeItCanRun();
        rig = new RootScriptRig(dir, "space.sh");
        rig.standIns("systemctl", "hermod");
        // The service answers again when it was started anew.
        service = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        service.bind(UnixDomainSocketAddress.of(rig.at("run/hermod/hermod.sock")));
        units = rig.at("etc/systemd/system");
    }

    @AfterEach void stop() throws Exception { if (service != null) service.close(); }

    private Path conf() { return rig.at("etc/systemd/system/hermod.service.d/space.conf"); }

    @Test
    void a_link_that_somebody_else_put_where_the_space_would_be_is_not_followed() throws Exception {
        // A share of a group: whoever is in the group may make anything in it.
        var share = rig.folder("srv/share");
        rig.mode(share, "rwxrwxr-x");
        rig.link("srv/share/hermod-space", units);
        var said = rig.root(share.toString());
        assertThat(said.code()).isEqualTo(1);
        assertThat(said.last()).isEqualTo("hermod: " + share + " can be changed by others than root, and the space is set aside only where nobody but root can change anything on the way to it");
        assertThat(rig.mode(units)).as("the folder of the units was not given away nor closed").isEqualTo("rwxr-xr-x");
        assertThat(conf()).doesNotExist();
        assertThat(rig.ran()).noneMatch(l -> l.contains(units.toString()));

        // A folder above it that others may change is the same: they could put a link in the place of the folder itself.
        rig.folder("srv/share/below");
        assertThat(rig.root(share.resolve("below").toString()).last()).startsWith("hermod: " + share + " can be changed by others than root");
    }

    @Test
    void a_link_where_the_space_would_be_is_refused_wherever_it_came_from() throws Exception {
        var pool = rig.folder("mnt/pool");
        rig.link("mnt/pool/hermod-space", units);
        var said = rig.root(pool.toString());
        assertThat(said.code()).isEqualTo(1);
        assertThat(said.last()).isEqualTo("hermod: " + pool + "/hermod-space is a link, and the space is not set aside through one: take it away first");
        assertThat(rig.mode(units)).isEqualTo("rwxr-xr-x");
        assertThat(conf()).doesNotExist();
    }

    @Test
    void a_folder_of_the_services_own_is_refused() throws Exception {
        rig.mode(rig.at("var/lib/hermod"), "rwx------");
        var inside = rig.folder("var/lib/hermod/pool");
        var said = rig.root(inside.toString());
        assertThat(said.code()).isEqualTo(1);
        assertThat(said.last()).isEqualTo("hermod: " + inside + " is in the service's own folder: take a folder on a disk");
        assertThat(conf()).doesNotExist();
    }

    @Test
    void a_folder_that_is_reached_through_a_link_is_said_by_where_it_is() throws Exception {
        var real = rig.folder("data/pool");
        rig.folder("mnt");
        var link = Files.createSymbolicLink(rig.at("mnt/pool"), real);
        var said = rig.root(link.toString());
        assertThat(said.last()).isEqualTo("hermod: " + link + " leads to " + real + ": say that one");
        assertThat(conf()).doesNotExist();
    }

    @Test
    void a_folder_that_root_alone_may_change_is_set_aside_for_the_service() throws Exception {
        var pool = rig.folder("mnt/pool");
        var said = rig.root(pool.toString());
        assertThat(said.code()).as(said.out()).isZero();
        assertThat(said.last()).isEqualTo(pool + "/hermod-space");
        assertThat(rig.mode(pool.resolve("hermod-space"))).isEqualTo("rwx------");
        assertThat(conf()).hasContent("[Service]\nReadWritePaths=-\"" + pool + "/hermod-space\"");
        assertThat(rig.ran()).contains("chown -h root " + pool + "/hermod-space", "systemctl restart hermod.service");
        assertThat(rig.root(pool.toString(), "folders").code()).as("and again, with folders").isZero();
        assertThat(rig.at("etc/systemd/system/hermod.service.d/folders.conf")).content().contains("MemoryMax=1G");
    }
}
