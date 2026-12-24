package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** With the real restic, whose path is in HERMOD_TEST_RESTIC. */
@EnabledIfEnvironmentVariable(named = "HERMOD_TEST_RESTIC", matches = ".+")
class WhatIsKeptComesBackAsItWasTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private final List<String> said = new ArrayList<>();
    private final List<String> system = new ArrayList<>();
    private Trial desk;
    private Path photos;

    @BeforeEach
    void start() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        desk.makeHouse();
        desk.says("sam", "share-space", "in", dir.resolve("pool").toString(), "up-to", "3G", "at", "127.0.0.1:0", "pin", "2468");
        clock.pass(Duration.ofMinutes(1));
        photos = Files.createDirectories(dir.resolve("home/photos/summer [1]"));
        Files.writeString(photos.resolve("a *.txt"), "hello");
        Files.writeString(photos.resolve("-ümlaut ?.txt"), "again");
        var b = new byte[3_000_000];
        new Random(1).nextBytes(b);
        Files.write(photos.resolve("big.jpg"), b);
        photos = photos.getParent();
    }

    @AfterEach void stop() { desk.close(); }

    private Keeping keeping(String user) {
        return new Keeping(dir.resolve("home"), Path.of(System.getenv("HERMOD_TEST_RESTIC")), (what, args) -> {
            try { return desk.ask.answer(user, what, args); } catch (RuntimeException | IOException e) { throw e; } catch (Exception e) { throw new IOException(e); }
        }, said::add, clock, command -> system.add(String.join(" ", command)));
    }

    private static Map<String, String> tree(Path at) throws IOException {
        var all = new java.util.TreeMap<String, String>();
        try (Stream<Path> s = Files.walk(at)) { for (var f : s.filter(Files::isRegularFile).toList()) all.put(at.relativize(f).toString(), java.util.Arrays.hashCode(Files.readAllBytes(f)) + " " + Files.getLastModifiedTime(f)); }
        return all;
    }

    @Test
    void a_folder_is_kept_tested_and_had_back_as_it_was_on_a_day() throws Exception {
        var k = keeping("sam");
        k.add(photos.toString(), "");
        assertThat(said.toString()).contains("kept on desk: 3 files, 3.0 MB", "fetched back and compared: 3 files, all the same", "And once a day from now on");
        assertThat(system).contains("systemctl --user enable --now hermod-keep.timer");
        assertThat(k.worry()).isEmpty();
        var before = tree(photos);
        var first = said.size();
        k.list();
        var id = said.get(first).substring(0, 8);
        Files.delete(photos.resolve("summer [1]/a *.txt"));
        Files.writeString(photos.resolve("summer [1]/-ümlaut ?.txt"), "ruined");
        Thread.sleep(1100);
        k.now();
        var to = dir.resolve("home/had back");
        k.back(photos.toString(), id, to.toString(), "");
        assertThat(tree(to.resolve("photos"))).isEqualTo(before);
        assertThatThrownBy(() -> k.back(photos.toString(), "", to.toString(), "")).as("never over something").hasMessageContaining("nothing is written over it");
        k.back(photos.resolve("summer [1]/-ümlaut ?.txt").toString(), "", dir.resolve("one").toString(), "");
        assertThat(Files.readString(dir.resolve("one/-ümlaut ?.txt"))).as("the last one").isEqualTo("ruined");
        assertThatThrownBy(() -> k.back(photos.resolve("summer [1]/a *.txt").toString(), "", dir.resolve("two").toString(), "")).hasMessageContaining("was not in the copy of");
    }

    @Test
    void root_keeps_the_settings_of_the_machine_as_one_of_its_people_and_beside_their_own() throws Exception {
        var etc = Files.createDirectories(dir.resolve("etc"));
        Files.writeString(etc.resolve("fstab"), "what is mounted where");
        keeping("sam").add(photos.toString(), "");
        var root = new Keeping(dir.resolve("root"), Path.of(System.getenv("HERMOD_TEST_RESTIC")), (what, args) -> {
            try { return desk.ask.answer("root", what, args); } catch (RuntimeException | IOException e) { throw e; } catch (Exception e) { throw new IOException(e); }
        }, said::add, clock, command -> system.add(String.join(" ", command)), "sam", dir.resolve("system"));
        said.clear();
        root.add(etc.toString(), "");
        assertThat(said.toString()).as("its own last copy is tested, not sam's").contains("kept on desk: 1 files", "fetched back and compared: 1 files, all the same", "And once a day from now on.");
        assertThat(system).contains("systemctl enable --now hermod-keep.timer");
        assertThat(dir.resolve("system/etc/systemd/system/hermod-keep.timer")).content().contains("OnCalendar=daily");
        said.clear();
        keeping("sam").test();
        assertThat(said.toString()).contains("compared: 3 files");
        root.back(etc.toString(), "", dir.resolve("had").toString(), "");
        assertThat(dir.resolve("had/etc/fstab")).hasContent("what is mounted where");
        assertThatThrownBy(() -> desk.says("kid", "keep-open", "for-user", "sam")).as("only root says for whom").hasMessageContaining("does not know you");
        assertThatThrownBy(() -> desk.says("root", "plan", "for-user", "sam", "change", "allow", "who", "everyone", "what", "everything")).as("and only for this").hasMessageContaining("does not know you");
    }

    @Test
    void a_test_that_fails_is_told_and_goes_on_being_told() throws Exception {
        var k = keeping("sam");
        k.add(photos.toString(), "");
        // The disk of the lender spoils what is on it.
        try (var s = Files.walk(dir.resolve("pool"))) {
            for (var f : s.filter(p -> p.toString().contains("/data/") && Files.isRegularFile(p)).toList()) {
                var b = Files.readAllBytes(f);
                for (int i = 0; i < b.length; i += 50) b[i] ^= 1;
                Files.write(f, b);
            }
        }
        assertThatThrownBy(k::test).isInstanceOf(IOException.class);
        clock.pass(Duration.ofDays(8)); // and once a week it looks by itself
        desk.program.house().service().speak();
        assertThatThrownBy(k::now).isInstanceOf(IOException.class);
        assertThat(k.worry()).startsWith("Your copies: ");
    }

    @Test
    void what_does_not_fit_is_not_begun() throws Exception {
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim");
        assertThatThrownBy(() -> keeping("kid").add(photos.toString(), "")).hasMessageContaining("may not ask that of desk");
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/storage", "up-to", "1G");
        try (var f = new java.io.RandomAccessFile(photos.resolve("film").toFile(), "rw")) {
            var b = new byte[50_000_000];
            for (int i = 0; i < 22; i++) { new Random(i).nextBytes(b); f.write(b); }
        }
        assertThatThrownBy(() -> keeping("kid").add(photos.toString(), "")).hasMessageContaining("that is 1.1 GB more, and desk has room for 1.0 GB of yours");
        assertThat(desk.says("sam", "kept").path("kept").get(0).path("bytes").asLong()).as("only the beginnings").isLessThan(10_000);
        assertThat(keeping("kid").worry()).as("what never began is nothing to worry about").isEmpty();
        Files.delete(photos.resolve("film"));
        keeping("kid").add(photos.toString(), "desk");
        assertThat(said.toString()).contains("kept on desk");
    }

    @Test
    void what_is_kept_can_be_had_back_after_the_loan_has_ended_and_old_copies_go_with_the_pin() throws Exception {
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim");
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/storage", "up-to", "1G");
        var k = keeping("kid");
        k.add(photos.toString(), "");
        for (int i = 0; i < 3; i++) {
            Files.writeString(photos.resolve("new.txt"), "more " + i);
            Thread.sleep(1100);
            k.now();
        }
        assertThatThrownBy(() -> k.tidy(() -> "0000")).hasMessage("that is not your PIN");
        k.tidy(() -> "1111");
        said.clear();
        k.list();
        assertThat(said).as("of four on one day the first of all stays, and the last").hasSize(2);
        var grant = desk.program.house().list().records(clock.instant()).stream().filter(r -> r.type().equals("grant") && !r.inNameOf().equals(r.houseId())).findFirst().orElseThrow().id();
        desk.change("sam", "2468", "stop", "id", grant.substring(0, 8));
        k.back(photos.toString(), "", dir.resolve("back").toString(), "");
        assertThat(tree(dir.resolve("back/photos"))).isEqualTo(tree(photos));
        assertThatThrownBy(k::now).hasMessageContaining("may not ask that of desk");
        assertThat(k.worry()).contains("may not ask that of desk");
        k.stop(photos.toString());
        assertThat(system).contains("systemctl --user disable --now hermod-keep.timer").noneMatch(c -> c.equals("systemctl daemon-reload"));
        assertThat(k.worry()).isEmpty();
    }
}
