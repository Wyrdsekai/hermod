package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** An install asks the newer hermod this while the older one is at work: it looks at everything that the service reads when it starts, and leaves all of it as it is. */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ANewerHermodIsAskedWhetherItCanReadWhatIsKeptHereTest {

    @TempDir Path dir;

    private Home home() throws Exception {
        var home = Home.under(dir);
        TrialHouse.create(dir.resolve("trial"), List.of("desk"), Clock.systemUTC().instant());
        Files.createDirectories(home.state());
        try (var all = Files.list(dir.resolve("trial/desk"))) { for (var f : all.toList()) Files.copy(f, home.state().resolve(f.getFileName()), java.nio.file.StandardCopyOption.COPY_ATTRIBUTES); }
        home.machine().natsKey();
        home.keep(new Home.Settings("", "", List.of(new Home.SharedCard("GPU-1", "RTX", 1000, List.of("llama-server"), 0)), Map.of("sam", "ab".repeat(32))).withRooms(new Home.SharedRooms(1, 1, 1000, 1000, "", 0, false, "", "")));
        for (var none : List.of("mine.json", "loans.json", "offers.json", "program-keys.json")) if (!Files.exists(home.state().resolve(none))) Files.writeString(home.state().resolve(none), "{}");
        Files.writeString(home.state().resolve("told.json"), "[]");
        Files.writeString(home.state().resolve("rooms.json"), "{\"rooms\": {}}");
        Files.writeString(Files.createDirectories(home.state().resolve("folders")).resolve("known.json"), "{\"devices\": {\"D\": {\"person\": \"p\", \"since\": \"2026-12-24T10:00:00Z\"}}, \"folders\": {}, \"gone\": {}, \"stopped\": {}}");
        ServerCertificate.loadOrCreate(home.state().resolve("carrier"), List.of("10.0.0.2:4222"));
        Files.writeString(home.state().resolve("door.log"), "{\"at\":\"2026-12-24T10:00:00Z\",\"ki"); // cut short when the power went
        return home;
    }

    private Map<String, String> all() throws Exception {
        var out = new TreeMap<String, String>();
        try (var f = Files.walk(dir)) { for (var p : f.filter(Files::isRegularFile).toList()) out.put(dir.relativize(p).toString(), Files.getLastModifiedTime(p) + Files.readString(p, java.nio.charset.StandardCharsets.ISO_8859_1)); }
        return out;
    }

    @Test
    void it_reads_all_of_it_and_changes_nothing_while_the_older_one_is_at_work() throws Exception {
        var home = home();
        assertThat(home.machine().hasHouse()).isTrue();
        try (var older = home.machine().ledger(Instant.now())) {
            var before = all();
            KeptHere.read(home, Instant.now());
            assertThat(all()).isEqualTo(before);
        }
    }

    @Test
    void on_a_machine_that_keeps_nothing_yet_there_is_nothing_to_say_and_nothing_is_made() throws Exception {
        assertThatCode(() -> KeptHere.read(Home.under(dir.resolve("empty")), Instant.now())).doesNotThrowAnyException();
        assertThat(dir.resolve("empty")).doesNotExist();
    }

    /** Every file that is broken here, and whether the service starts all the same: tried with the service itself, so that the one cannot say otherwise than the other. */
    @Test
    void it_refuses_for_exactly_those_files_without_which_the_service_does_not_start() throws Exception {
        var first = home();
        var lib = first.state();
        var files = List.of(first.config().resolve("settings.json"), lib.resolve("machine-key.json"), lib.resolve("nats-key"), lib.resolve("house.json"), lib.resolve("house-key.pub"), lib.resolve("mine.json"), lib.resolve("loans.json"), lib.resolve("offers.json"),
            lib.resolve("rooms.json"), lib.resolve("folders/known.json"), lib.resolve("carrier/server.crt"), lib.resolve("carrier/server.key"), lib.resolve("door.log"), lib.resolve("told.json"), lib.resolve("program-keys.json"));
        var refused = new java.util.TreeSet<String>();
        for (var f : files) {
            var name = f.getFileName().toString();
            var to = dir.resolve("broken-" + files.indexOf(f));
            try (var all = Files.walk(first.config().getParent())) {
                for (var p : all.filter(p -> !p.startsWith(dir.resolve("trial")) && !p.toString().contains("broken-")).toList()) Files.copy(p, to.resolve(dir.relativize(p)), java.nio.file.StandardCopyOption.COPY_ATTRIBUTES, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            var home = Home.under(to);
            Files.writeString(to.resolve(dir.relativize(f)), "secretword and more");
            String why = null;
            try { KeptHere.read(home, Instant.now()); } catch (java.io.IOException e) { why = e.getMessage(); }
            boolean starts;
            try (var program = new Program(home, Clock.systemUTC(), List::of)) { program.start(); starts = program.hasHouse(); } catch (java.io.IOException | RuntimeException e) { starts = false; }
            assertThat(why == null).as(name + ": " + why + "; and the service " + (starts ? "starts" : "does not start")).isEqualTo(starts);
            if (why != null) { refused.add(name); assertThat(why).as("the part and the sort of fault, and nothing of what stands there").matches("[a-z' ]+: it cannot be read \\([A-Za-z]+\\)"); }
        }
        assertThat(refused).containsExactly("house-key.pub", "house.json", "loans.json", "machine-key.json", "mine.json", "nats-key", "offers.json", "settings.json");
    }

    @Test
    void where_the_program_itself_lacks_a_kind_it_refuses_whatever_the_service_could_live_without() {
        var lacks = com.fasterxml.jackson.databind.exc.InvalidDefinitionException.from((com.fasterxml.jackson.core.JsonParser) null, "no creators, in \"secretword\"", LocalSocket.JSON.constructType(Rooms.Known.class));
        assertThatThrownBy(() -> KeptHere.part("the rooms", false, () -> { throw lacks; })).hasMessage("the rooms: this hermod does not know the kind Known");
        assertThatThrownBy(() -> KeptHere.part("the rooms", false, () -> { throw new NoClassDefFoundError("secretword"); })).hasMessage("the rooms: this hermod lacks a part (NoClassDefFoundError)");
        assertThatCode(() -> KeptHere.part("the rooms", false, () -> { throw new java.io.IOException("secretword"); })).doesNotThrowAnyException();
    }
}
