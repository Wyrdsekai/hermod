package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Somebody at the machine says "mine" while another machine plays or shows something there: it ends in that very moment, and
 * they are told what was taken back. Where it did not end, that is what they are told, and so is whoever gives it back: it
 * may be over the whole screen still.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatPlaysOrShowsIsSaidToBeOverOnlyWhenItIsTest {

    @TempDir Path dir;
    private LendingDesk d;
    private volatile boolean hangs;
    private final List<String> asked = new java.util.concurrent.CopyOnWriteArrayList<>();

    @BeforeEach
    void aDeskThatLendsItsSoundAndItsScreen() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.way.makesSockets = true;
        var in = Files.writeString(dir.resolve("in"), "");
        d.desk.program.letIn = new LetIn(Path.of("/bin/sh"), c -> true);
        d.desk.program.devicesHelper = line -> { asked.add(line); return line.startsWith("seat-lend") ? in.toString() : hangs ? "hermod: what plays or shows here could not be ended" : "ok"; };
        d.share("sound", "speakers", "22901");
        d.share("tv", "screen", "22902");
        for (var what : List.of("desk/sound", "desk/tv")) d.allow("Kim", what);
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    private String mine(String... more) throws Exception { return d.desk.says("sam", "mine", more).path("text").asText(); }

    @Test
    void mine_ends_it_at_once_and_says_what_was_taken_back() throws Exception {
        for (var one : List.of(List.of("sound", "what another machine played here was ended: sound is this machine's again"), List.of("tv", "what another machine showed here was ended: tv is this machine's again"))) {
            mine("release", "yes");
            d.desk.says("kid", "use", "name", one.get(0), "pin", "1111");
            asked.clear();
            assertThat(mine()).endsWith("\n" + one.get(1));
            assertThat(asked).as("in that moment, and not at the next look").contains("seat-back " + one.get(0));
            assertThat(d.desk.program.devices().lent()).isEmpty();
            assertThat(mine()).as("and nothing where nothing was").doesNotContain("another machine");
        }
    }

    @Test
    void where_it_has_not_ended_neither_mine_nor_giving_it_back_says_that_it_is_over() throws Exception {
        d.desk.says("kid", "use", "name", "tv", "pin", "1111");
        hangs = true;
        assertThat(mine()).contains("tv: what another machine shows here has not ended yet, and this machine goes on trying to end it. Say this again in a moment").doesNotContain("again\n").doesNotContain("is this machine's again");
        assertThat(mine()).as("nor the second time").contains("has not ended yet");
        hangs = false;
        assertThat(mine()).endsWith("tv is this machine's again");
        mine("release", "yes");

        d.desk.says("kid", "use", "name", "sound", "pin", "1111");
        hangs = true;
        var said = d.desk.says("kid", "use", "name", "sound", "stop", "yes");
        assertThat(Hermod.use(said)).isEqualTo("given back to desk, but what plays or shows there has not ended yet; that machine goes on trying to end it\n");
        assertThat(d.desk.program.devices().isFree("speakers:sound")).isFalse();
        hangs = false;
    }

    @Test
    void mine_says_it_also_when_a_camera_was_lent_as_well_and_says_when_that_is_still_on() throws Exception {
        try (var c = new SenseDesk(dir.resolve("with-a-camera"))) {
            var in = c.lends;
            var on = new java.util.concurrent.atomic.AtomicBoolean();
            c.desk.program.devicesHelper = line -> line.contains("-lend ") ? in : on.get() ? "hermod: it could not be ended" : "ok";
            c.desk.says("root", "share-device", "name", "tv", "sort", "screen", "at", "10.0.0.5");
            c.pass(java.time.Duration.ofSeconds(40));
            c.desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/tv");
            for (boolean stays : List.of(false, true)) {
                c.desk.says("sam", "mine", "release", "yes");
                c.look();
                c.use("kid", "eye", "1111");
                c.desk.says("kid", "use", "name", "tv", "pin", "1111");
                on.set(stays);
                var said = c.desk.says("sam", "mine").path("text").asText();
                if (!stays) assertThat(said).contains("Its cameras and microphones are off").endsWith("\nwhat another machine showed here was ended: tv is this machine's again").doesNotContain("still on");
                else assertThat(said).contains("\ntv: what another machine shows here has not ended yet").endsWith("\nA camera of this machine is still on: it could not be ended yet, and this machine goes on trying to. Say this again in a moment");
            }
            on.set(false);
        }
    }

    /** The person at the machine comes first: they are answered in a few seconds, whatever the helper does. */
    @Test
    void a_helper_that_hangs_does_not_keep_whoever_says_mine_waiting() throws Exception {
        d.desk.says("kid", "use", "name", "tv", "pin", "1111");
        var goes = new java.util.concurrent.CountDownLatch(1);
        var helper = d.desk.program.devicesHelper;
        d.desk.program.devicesHelper = line -> { try { goes.await(); } catch (InterruptedException e) { /* it is let go */ } return helper.ask(line); };
        var was = Operations.endsWithin;
        Operations.endsWithin = java.time.Duration.ofMillis(700);
        try {
            assertThat(was).as("a few seconds, and not the 28 that a helper may take").isLessThanOrEqualTo(java.time.Duration.ofSeconds(5));
            long began = System.nanoTime();
            assertThat(mine()).contains("tv: what another machine shows here has not ended yet, and this machine goes on trying to end it");
            assertThat(java.time.Duration.ofNanos(System.nanoTime() - began)).isLessThan(java.time.Duration.ofSeconds(4));
            goes.countDown();
            assertThat(DevicesRig.soon(() -> d.desk.program.devices().isFree("screen:tv"))).as("and it went on without them").isTrue();
        } finally {
            goes.countDown();
            Operations.endsWithin = was;
        }
    }

    /** With a stick that is out and one that is not, as well as the screen: both are the helper's to look at, and it answers nothing. */
    @Test
    void nor_does_it_where_storage_is_set_up_too_and_nothing_is_promised_of_that() throws Exception {
        for (var one : List.of(List.of("stick", "3", "22903"), List.of("other", "4", "22904"))) d.desk.says("root", "share-device", "name", one.get(0), "sort", "storage", "which", "pci-0000:00:14.0-usbv2-0:" + one.get(1) + "/0781:5581/-/0", "at", "10.0.0.5", "port", one.get(2));
        d.pass(java.time.Duration.ofSeconds(40));
        d.allow("Kim", "desk/stick");
        var goes = new java.util.concurrent.CountDownLatch(1);
        var hung = new java.util.concurrent.atomic.AtomicBoolean();
        var in = dir.resolve("in").toString();
        var usb = Files.createDirectories(dir.resolve("sys/bus/usb/devices/3-3"));
        Files.writeString(usb.resolve("busnum"), "3");
        Files.writeString(usb.resolve("devnum"), "7");
        var disk = Files.createDirectories(dir.resolve("sys/class/block/sda"));
        Files.writeString(disk.resolve("size"), "9");
        Files.writeString(disk.resolve("diskseq"), "41");
        DevicesHelper helper = line -> {
            if (hung.get()) try { goes.await(); } catch (InterruptedException e) { /* it is let go */ }
            return line.startsWith("work-lend") ? in + " 3-3 3-7 sda 41" : line.startsWith("seat-lend") ? in : "ok";
        };
        d.desk.program.devicesHelper = helper;
        var work = new WorkCarrier(helper, () -> d.desk.program.letIn, dir.resolve("sys"));
        WorkCarrier.SORTS.forEach(s -> d.desk.program.carriers.put(s, work));
        for (var name : List.of("stick", "tv")) d.desk.says("kid", "use", "name", name, "pin", "1111");
        hung.set(true);
        var was = Operations.endsWithin;
        Operations.endsWithin = java.time.Duration.ofSeconds(2);
        try {
            long began = System.nanoTime();
            assertThat(mine()).contains("\nstick: not yet. Whoever borrowed it is not done with it").contains("\nother is not lent now. Whether it is open at this machine could not be looked at: unmount it before it is pulled out")
                .contains("\ntv: what another machine shows here has not ended yet").doesNotContain("it can be pulled out,");
            assertThat(java.time.Duration.ofNanos(System.nanoTime() - began)).as("one wait for all of it, and not one after the other").isLessThan(java.time.Duration.ofMillis(3_600));
        } finally {
            goes.countDown();
            Operations.endsWithin = was;
        }
    }

    @Test
    void whoever_sent_it_is_told_so_too_and_not_of_a_stick() throws Exception {
        var said = new ArrayList<String>();
        var way = Files.createTempDirectory("hm").resolve("way");
        try (var listens = java.nio.channels.ServerSocketChannel.open(java.net.StandardProtocolFamily.UNIX)) {
            listens.bind(java.net.UnixDomainSocketAddress.of(way));
            for (var answer : List.of("ok\n", "hermod: the screen of that machine is locked\n")) {
                said.clear();
                Thread.ofVirtual().start(() -> { try (var c = listens.accept()) { while (c.read(java.nio.ByteBuffer.allocate(4096)) >= 0) { } c.write(java.nio.ByteBuffer.wrap(answer.getBytes())); } catch (java.io.IOException e) { /* it went */ } });
                MacRig.stand(dir.resolve("ffmpeg"), "echo sound\n");
                var sends = new Sending((what, args) -> LocalSocket.JSON.readTree(switch (what) {
                    case "devices" -> "{\"borrowed\":[]}";
                    case "which-device" -> "{\"name\":\"sound\",\"machine\":\"desk\"}";
                    default -> args.containsKey("stop") ? "{\"back\":false}" : "{\"name\":\"sound\",\"machine\":\"desk\",\"way\":\"" + way + "\",\"takes\":\"pcm\"}";
                }), q -> "1111", said::add, java.util.Map.of("PATH", dir.toString(), "XDG_RUNTIME_DIR", dir.toString()));
                try { sends.play(Files.writeString(dir.resolve("a.ogg"), "x").toString(), java.util.Map.of()); } catch (java.io.IOException refused) { assertThat(refused).hasMessage("the screen of that machine is locked"); }
                assertThat(said).contains("sending to sound of desk; Ctrl-C ends it", "what plays or shows at desk has not ended yet; that machine goes on trying to end it").noneMatch(l -> l.contains("plugged in"));
                if (answer.equals("ok\n")) assertThat(said).contains("sent to sound of desk, to its end");
                else assertThat(said).as("it was not taken").noneMatch(l -> l.startsWith("sent to"));
            }
        } finally {
            Files.deleteIfExists(way);
            Files.delete(way.getParent());
        }
    }
}
