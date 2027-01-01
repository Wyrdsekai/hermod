package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.RecordBody.Revocation;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.nats.Carriers;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A desk where the house was made, two carriers, and a machine with a card, each with the whole program, and real message
 * servers. Skipped unless {@code HERMOD_TEST_NATS_SERVER} holds the path of a nats-server.
 */
@EnabledIfEnvironmentVariable(named = "HERMOD_TEST_NATS_SERVER", matches = ".+")
class SeveralMachinesOfOneHouseTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private final Map<String, Trial> all = new HashMap<>();
    private final Map<String, RecordBody.Machine> bodies = new HashMap<>();
    private Trial desk;
    private SigningKey houseKey;

    private static int freePort() throws IOException {
        for (;;) {
            try (var a = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                if (a.getLocalPort() + Carriers.BETWEEN_CARRIERS > 65_000) continue;
                try (var b = new ServerSocket(a.getLocalPort() + Carriers.BETWEEN_CARRIERS, 1, InetAddress.getLoopbackAddress())) { return a.getLocalPort(); } catch (IOException taken) { /* another */ }
            }
        }
    }

    private HouseRecord signed(RecordBody body) {
        var h = desk.program.house();
        var r = h.list().next(body, houseKey, Duration.ofDays(200), clock.instant());
        assertThat(h.list().add(r, clock.instant()).reason()).isEmpty();
        h.link().tell(List.of(r));
        return r;
    }

    /** As the installer will do it: the machine makes its keys, the house signs its record, and it is given the list. */
    private void install(String name, boolean carries) throws Exception {
        var t = new Trial(dir.resolve(name), clock);
        all.put(name, t);
        var files = t.home.machine();
        var body = new RecordBody.Machine(files.machineKey().publicKey(), new String(Operations.publicNatsKey(files)), name, houseKey.id(), true, true, true, Operations.OFFERS, List.of());
        if (carries) {
            var at = List.of("127.0.0.1:" + freePort());
            body = body.carrying(at, ServerCertificate.loadOrCreate(t.home.state().resolve("carrier"), at).der());
        }
        bodies.put(name, body);
        signed(body);
        t.home.keep(new Home.Settings(houseKey.id(), System.getenv("HERMOD_TEST_NATS_SERVER"), name.equals("tv") ? List.of(new Home.SharedCard("GPU-1", "Test Card", 49152, List.of("llama-server"), 400)) : List.of(), Map.of()));
        files.keep(houseKey.publicKey(), desk.program.house().list().records(clock.instant()));
        t.program.open();
    }

    @BeforeEach
    void aHouse() throws Exception {
        LOOK.set(this::everybodysView);
        desk = new Trial(dir.resolve("desk"), clock);
        all.put("desk", desk);
        houseKey = OwnerSecret.fromWords(desk.makeHouse()).houseKey();
        install("east", true);
        install("west", true);
        install("tv", false);
        soon("everybody is there", () -> {
            for (var m : desk.says("sam", "status").path("machines")) if (!m.path("there").asBoolean()) return false;
            return desk.says("sam", "status").path("machines").size() == 4;
        });
    }

    @AfterEach void stop() { all.values().forEach(Trial::close); }

    /** What each machine sees of the others, for when something does not happen. */
    private static final ThreadLocal<java.util.function.Supplier<String>> LOOK = new ThreadLocal<>();
    private static final java.util.function.Supplier<String> seen = () -> LOOK.get() == null ? "" : LOOK.get().get();

    private String everybodysView() {
        var out = new StringBuilder();
        all.forEach((name, t) -> {
            if (!t.program.hasHouse()) return;
            var h = t.program.house();
            out.append("\n  ").append(name).append(h.link().isConnected() ? " is with " + h.link().carrier().orElse("?") : " is with nobody").append(", knows ").append(h.list().machines(clock.instant()).size()).append(" machines and hears");
            h.list().machines(clock.instant()).forEach(m -> { if (h.service().table().isThere(m.record().id(), clock.instant())) out.append(' ').append(m.body().name()); });
        });
        return out.toString();
    }

    private static void soon(String what, Callable<Boolean> is) throws Exception {
        for (int i = 0; i < 300 && !is.call(); i++) Thread.sleep(100);
        assertThat(is.call()).as("%s%s", what, seen.get()).isTrue();
    }

    /** A minute and a little more in which nothing happens on the card. All machines go on announcing. */
    private void quietMinute() throws Exception {
        var cards = all.get("tv").program.house().cards();
        cards.look();
        clock.pass(Duration.ofSeconds(61));
        cards.look();
    }

    @Test
    void everybody_sees_within_seconds_when_a_card_is_used_and_may_say_mine_from_another_room() throws Exception {
        quietMinute();
        soon("the tv's card is free, seen from the desk", () -> desk.cardOf("sam", "tv").equals("free"));
        all.get("tv").computing = "llama-server 20000";
        all.get("tv").program.house().cards().look();
        Thread.sleep(500);
        assertThat(desk.cardOf("sam", "tv")).as("a model that is loaded and idle").isEqualTo("free");
        all.get("tv").computing = "ffmpeg 300";
        soon("somebody's own work", () -> desk.cardOf("sam", "tv").equals("busy"));
        all.get("tv").computing = "";
        quietMinute();
        soon("and free again", () -> desk.cardOf("sam", "tv").equals("free"));

        clock.pass(Duration.ofSeconds(31)); // a door takes nothing in its first half minute
        assertThat(desk.says("sam", "mine", "machine", "tv", "minutes", "60").path("text").asText()).isEqualTo("yours for 1 hour");
        soon("busy, by sam's word", () -> desk.cardOf("sam", "tv").equals("busy"));
        assertThat(desk.says("sam", "look", "machine", "tv").path("text").asText()).contains("Test Card", "memory", "disk");
        desk.says("sam", "mine", "machine", "tv", "release", "yes");
        quietMinute();
        soon("released", () -> desk.cardOf("sam", "tv").equals("free"));
    }

    @Test
    void somebody_of_the_household_sees_what_they_may_use_and_can_take_nothing_else() throws Exception {
        quietMinute();
        clock.pass(Duration.ofSeconds(31));
        soon("the card is seen", () -> desk.cardOf("sam", "tv").equals("free"));
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim", "groups", "household");
        assertThat(desk.cardOf("kid", "tv")).as("models, and no cards").isEmpty();
        assertThatThrownBy(() -> desk.says("kid", "mine", "machine", "tv")).hasMessage("you may not ask that of tv");
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "tv/cards", "for", "3h", "keep", "yes");
        assertThat(desk.cardOf("kid", "tv")).isNotEmpty();
        soon("the tv has heard of it, and the card is kept for Kim", () -> desk.cardOf("sam", "tv").equals("lent"));
    }

    @Test
    void the_house_goes_on_when_a_carrier_stops_and_each_machine_by_itself_when_both_do() throws Exception {
        quietMinute();
        soon("free", () -> desk.cardOf("sam", "tv").equals("free"));
        all.get("east").close();
        all.get("tv").computing = "ffmpeg 300";
        soon("the desk still hears the tv", () -> desk.cardOf("sam", "tv").equals("busy"));
        all.get("west").close();
        soon("nobody carries", () -> desk.says("sam", "status").path("carrier").asText().isEmpty());
        assertThat(all.get("tv").cardOf("anybody", "tv")).as("the tv shows itself").isEqualTo("busy");
        clock.pass(Duration.ofSeconds(91));
        assertThat(desk.cardOf("sam", "tv")).as("and is away for the desk").isEmpty();
        all.get("east").start();
        soon("and it all comes back by itself", () -> desk.cardOf("sam", "tv").equals("busy"));
    }

    @Test
    void a_machine_that_was_revoked_while_it_was_off_is_refused_and_can_be_approved_again() throws Exception {
        var west = all.get("west");
        var id = west.program.house().key().id();
        west.close();
        signed(Revocation.ofRecord(RecordBody.MACHINE, id));
        soon("the other carrier has heard of it", () -> !all.get("east").program.house().list().machine(id, clock.instant()).good());
        west.start();
        Thread.sleep(3_000);
        assertThat(desk.says("sam", "status").path("machines").toString()).doesNotContain("\"west\"");
        assertThat(all.get("east").program.house().service().table().isThere(id, clock.instant())).isFalse();
        signed(bodies.get("west"));
        soon("approved again", () -> { for (var m : desk.says("sam", "status").path("machines")) if (m.path("name").asText().equals("west")) return m.path("there").asBoolean(); return false; });
    }

    /** It comes back with an old list, in which there is no such carrier, so it refuses the other's message server. */
    @Test
    void a_carrier_that_was_off_when_another_was_added_is_not_left_alone() throws Exception {
        var east = all.get("east");
        east.close();
        soon("all are with west", () -> !desk.says("sam", "status").path("carrier").asText().isEmpty());
        install("north", true);
        all.get("west").close();
        soon("all are with north", () -> desk.says("sam", "status").path("carrier").asText().equals(bodies.get("north").carrierAt().get(0)));
        east.start();
        soon("east has heard of north", () -> east.program.house().list().carriers(clock.instant()).size() == 3);
        soon("and is seen again", () -> { for (var m : desk.says("sam", "status").path("machines")) if (m.path("name").asText().equals("east")) return m.path("there").asBoolean(); return false; });
    }

    /** Found by this test's own beginning, when it was slow: the library gives up for good after a few refusals. */
    @Test
    void a_machine_that_was_refused_for_a_while_comes_back_by_itself_when_it_is_approved() throws Exception {
        var tv = all.get("tv").program.house();
        signed(Revocation.ofRecord(RecordBody.MACHINE, tv.key().id()));
        soon("the tv is put out", () -> !tv.link().isConnected());
        Thread.sleep(15_000);
        assertThat(tv.link().isConnected()).isFalse();
        signed(bodies.get("tv"));
        soon("and is back, though it never heard that it was approved", () -> tv.link().isConnected());
        soon("and seen", () -> !desk.cardOf("sam", "tv").isEmpty());
    }

    // ── lending between machines ──

    private PretendSwap lends(String name) throws Exception {
        var t = all.get(name);
        var swap = new PretendSwap();
        swap.models.remove("large");
        t.swap = swap;
        t.says("root", "share-models", "url", swap.url(), "card", "0");
        var cards = t.program.house().cards();
        cards.look();
        clock.pass(Duration.ofSeconds(61));
        cards.look();
        return swap;
    }

    private java.util.concurrent.CompletableFuture<String> asks(String user, String prompt, String... more) {
        return java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try {
                var a = new ArrayList<>(List.of("prompt", prompt));
                a.addAll(List.of(more));
                return desk.says(user, "ask", a.toArray(String[]::new)).path("text").asText();
            } catch (Exception e) { return "no: " + e.getMessage(); }
        });
    }

    private void untilFree(int machines) throws Exception {
        clock.pass(Duration.ofSeconds(31)); // a door takes nothing in its first half minute
        soon(machines + " machines lend a model", () -> desk.program.house().service().table().snapshot(clock.instant()).stream().filter(l -> l.offer().kind().equals("model") && l.offer().state() == org.wyrdsekai.hermod.OfferState.FREE).count() == machines);
    }

    @Test
    void a_model_answers_from_another_machine_and_when_the_house_wants_the_card_a_third_one_takes_over() throws Exception {
        try (var tv = lends("tv"); var west = lends("west")) {
            untilFree(2);
            assertThat(asks("sam", "hello").get(10, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("you said: hello");
            assertThat(tv.asked.size() + west.asked.size()).isEqualTo(1);
            tv.slow = true;
            west.slow = true;
            var one = asks("sam", "one");
            var two = asks("sam", "two");
            soon("each works for one of them", () -> tv.working.get() == 1 && west.working.get() == 1);
            all.get("tv").says("guest", "mine");
            soon("the desk sees it coming back", () -> desk.cardOf("sam", "tv").equals("coming back"));
            west.slow = false; // west is done, and the tv's notice is over
            clock.pass(Duration.ofSeconds(61));
            assertThat(List.of(one.get(20, java.util.concurrent.TimeUnit.SECONDS), two.get(20, java.util.concurrent.TimeUnit.SECONDS))).as("the one that was stopped was asked again at the other").containsExactlyInAnyOrder("you said: one", "you said: two");
            assertThat(west.asked).hasSizeGreaterThanOrEqualTo(2);
            tv.slow = false;
            soon("and the tv has its card", () -> { clock.pass(Duration.ofSeconds(5)); Thread.sleep(50); return tv.loaded.isEmpty() && desk.cardOf("sam", "tv").equals("busy"); });
        }
    }

    @Test
    void a_large_chat_crosses_the_real_carriers_whole() throws Exception {
        try (var tv = lends("tv")) {
            untilFree(1);
            var prompt = "quote \" slash \\ and Unicode é\n".repeat(30_000);
            assertThat(prompt.getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isGreaterThan(700_000);
            assertThat(asks("sam", prompt).get(30, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("you said: " + prompt);
            assertThat(tv.asked).hasSize(1);
            assertThat(tv.asked.get(0).path("messages").path(0).path("content").asText()).isEqualTo(prompt);
        }
    }

    @Test
    void one_limit_holds_over_both_machines() throws Exception {
        try (var tv = lends("tv"); var west = lends("west")) {
            untilFree(2);
            desk.says("kid", "hello", "name", "Kim", "pin", "1111");
            desk.change("sam", "2468", "let-in", "name", "Kim");
            desk.change("sam", "2468", "allow", "who", "Kim", "what", "models", "tokens", "200"); // each answer uses 42
            soon("both have heard it", () -> all.get("tv").program.house().list().records(clock.instant()).size() == all.get("west").program.house().list().records(clock.instant()).size() && all.get("tv").program.house().list().person(all.get("desk").home.settings().people().get("kid"), clock.instant()).good());
            int answered = 0;
            for (int i = 0; i < 8; i++) {
                if (asks("kid", "x", "tokens", "50").get(10, java.util.concurrent.TimeUnit.SECONDS).equals("you said: x")) answered++;
                Thread.sleep(200);
            }
            assertThat(answered).as("four times 42, and then there are fewer than 50 left, whichever machine was asked").isEqualTo(4);
        }
    }

    @Test
    void whoever_waits_for_a_machine_that_goes_away_does_not_wait_for_ever() throws Exception {
        try (var tv = lends("tv")) {
            untilFree(1);
            tv.slow = true;
            var asked = asks("sam", "hello");
            soon("it works", () -> tv.working.get() == 1);
            all.get("tv").program.house().link().close(); // as when its plug is pulled: no goodbye
            clock.pass(Duration.ofSeconds(91));
            assertThat(asked.get(20, java.util.concurrent.TimeUnit.SECONDS)).startsWith("no: ");
        }
    }

    /** A carrier that begins anew for the page takes the desk's connection with it: what the desk hears of the page comes a moment after the page is there. */
    @Test
    void where_a_carrier_serves_the_page_the_desk_says_when_it_has_heard_and_then_a_phone_can_be_added() throws Exception {
        for (var name : List.of("east", "west", "east")) { // the desk is with one of the two, and once more where it served it already
            var since = desk.says("sam", "page-heard", "machine", name, "since", "0").path("since").asText();
            assertThat(desk.says("sam", "page-heard", "machine", name, "since", since).path("heard").asBoolean()).as("what was heard before does not count").isFalse();
            clock.pass(Duration.ofMillis(1));
            all.get(name).says("root", "page", "at", "127.0.0.1:0");
            soon("the desk hears that " + name + " serves the page", () -> desk.says("sam", "page-heard", "machine", name, "since", since).path("heard").asBoolean());
            clock.pass(Duration.ofSeconds(31)); // a door takes nothing in its first half minute
            soon("and that machine takes the code of a phone", () -> { try { return desk.says("sam", "pair", "machine", name).path("url").asText().startsWith("https://127.0.0.1"); } catch (IllegalArgumentException half) { if (String.valueOf(half.getMessage()).contains("no machine serves")) throw half; return false; } });
        }
    }

    @Test
    void a_program_of_the_house_on_a_machine_that_serves_no_page_answers_a_phone_and_is_told_who_asks() throws Exception {
        var west = all.get("west");
        // The program lives on west, in an account of its own there. The page for phones is on the desk.
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        var moved = desk.says("sam", "plan", "change", "program-add", "name", "library", "house", "yes", "machine", "west", "account", "books");
        var given = desk.says("sam", "sign", "plan", moved.path("plan").asText(), "passphrase", Trial.PASSPHRASE).path("given").toString();
        soon("west has heard that it lives there, and takes its key", () -> { try { west.says("root", "program-take", "given", given); return true; } catch (IllegalArgumentException e) { return false; } });
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        assertThat(west.program.pagePort()).as("west serves no page").isZero();
        var phone = new PretendPhone(desk, clock);
        var shown = desk.says("sam", "pair");
        phone.scan(shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""), "Sam's phone");
        var paired = desk.says("sam", "paired", "pairing", shown.path("pairing").asText());
        desk.says("sam", "sign", "plan", paired.path("plan").asText(), paired.path("needs").asText(), paired.path("needs").asText().equals("pin") ? "2468" : Trial.PASSPHRASE);

        // Another machine of the house that offers something by the program's name is asked nothing: the house's list says where the program lives.
        var east = all.get("east");
        east.program.serving().serve("somebody", "library", Duration.ZERO);
        clock.pass(Duration.ofSeconds(31)); // a door takes nothing in its first half minute
        soon("the desk sees what east offers", () -> desk.program.house().service().table().snapshot(clock.instant()).stream()
            .anyMatch(l -> l.machineId().equals(east.program.house().key().id()) && l.offer().what().equals("program library")));
        assertThatThrownBy(() -> desk.says("sam", "say", "program", "library", "text", "hello")).hasMessage("no program 'library' of the house is answering now");
        assertThatThrownBy(() -> phone.says("say", "program", "library", "text", "hello")).hasMessage("no program 'library' of the house is answering now");
        east.program.serving().stop("somebody");

        // It answers as a program does: it asks the hermod of its own machine for something to answer.
        var serves = new java.util.concurrent.atomic.AtomicBoolean(true);
        var asked = new java.util.concurrent.CopyOnWriteArrayList<com.fasterxml.jackson.databind.JsonNode>();
        var serving = new Thread(() -> {
            while (serves.get()) {
                try {
                    var q = west.says("books", "serve").path("question");
                    if (q.isMissingNode()) continue;
                    asked.add(q);
                    west.says("books", "answer", "id", q.path("id").asText(), "text", "west heard: " + q.path("text").asText(), "page", "<p>from west</p>");
                } catch (Exception e) { if (serves.get()) throw new IllegalStateException(e); }
            }
        }, "a-program-serves");
        serving.setDaemon(true);
        serving.start();
        try {
            soon("the desk sees it offered by west", () -> desk.program.house().service().table().snapshot(clock.instant()).stream()
                .anyMatch(l -> l.machineId().equals(west.program.house().key().id()) && l.offer().what().equals("program library")));
            soon("and the phone is shown it", () -> phone.says("status").toString().contains("program library"));

            var a = phone.says("say", "program", "library", "text", "hello", "keep", "yes");
            assertThat(a.path("text").asText()).isEqualTo("west heard: hello");
            assertThat(asked).hasSize(1);
            assertThat(asked.get(0).path("person").asText()).as("who asks, as west's own door checked them").isEqualTo(desk.says("sam", "me").path("person").asText());
            assertThat(asked.get(0).path("key").asText()).as("with the phone's key").isEqualTo(phone.key.id());
            assertThat(asked.get(0).path("machine").asText()).as("by way of the desk").isEqualTo(desk.program.house().key().id());
            // Its page crossed from west as text, and is kept for the phone's browser where the page for phones is.
            assertThat(desk.program.framed().kept(a.path("frame").asText()).orElseThrow()).endsWith("<p>from west</p>");
            // And from the keyboard of the desk it is the same person with another key of theirs.
            assertThat(desk.says("sam", "say", "program", "library", "text", "from a keyboard").path("text").asText()).isEqualTo("west heard: from a keyboard");
            assertThat(asked.get(1).path("person").asText()).isEqualTo(asked.get(0).path("person").asText());
            assertThat(asked.get(1).path("key").asText()).isNotEqualTo(phone.key.id());
        } finally {
            serves.set(false);
            west.says("books", "serve", "stop", "");
            serving.join(30_000);
        }
        soon("it said that it stops, and nobody is shown it", () -> desk.program.house().service().table().snapshot(clock.instant()).stream().noneMatch(l -> l.offer().what().equals("program library")));
    }

    /**
     * Ask 4's measure: from a machine with no card, the first piece of an answer from a free card on another machine
     * is there within a second of the model's own first word. Here over a real message server, with a model server
     * that says when it wrote its first word.
     */
    @Test
    @org.junit.jupiter.api.Timeout(180) // a message server that lets one message through for each request lets the first piece through and never the answer
    void the_first_piece_from_a_card_on_another_machine_is_there_within_a_moment_of_the_models_own_first_word() throws Exception {
        try (var tv = lends("tv")) {
            untilFree(1);
            tv.firstAfterMs = 500;
            tv.paceMs = 150;
            desk.program.addressPort = 0;
            desk.change("sam", "2468", "program-add", "name", "reader");
            desk.change("sam", "2468", "allow", "who", "reader", "what", "models", "tokens", "100000");
            var key = desk.says("sam", "program-key", "name", "reader", "pin", "2468").path("key").asText();
            assertThat(desk.says("sam", "status").path("machines").toString()).as("the desk itself lends no card and no model").doesNotContain("\"name\":\"desk\",\"there\":true,\"offers\":[{\"kind\":\"card\"");
            var after = new ArrayList<Long>();
            for (int run = 0; run < 5; run++) {
                var asked = "one two three four five " + run;
                var first = new long[1];
                var text = new StringBuilder();
                var r = java.net.http.HttpClient.newHttpClient().send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + desk.program.addressPort() + "/v1/chat/completions"))
                    .header("Authorization", "Bearer " + key).POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"model\":\"small\",\"messages\":[{\"role\":\"user\",\"content\":\"" + asked + "\"}],\"stream\":true}")).build(),
                    java.net.http.HttpResponse.BodyHandlers.ofLines());
                assertThat(r.statusCode()).isEqualTo(200);
                r.body().forEach(line -> {
                    if (!line.startsWith("data: {") || !line.contains("\"content\"")) return;
                    if (first[0] == 0) first[0] = System.nanoTime();
                    try { text.append(LocalSocket.JSON.readTree(line.substring(6)).path("choices").path(0).path("delta").path("content").asText("")); } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
                });
                assertThat(text.toString()).as("each piece was signed by the tv and read in its turn, and together they are the answer").isEqualTo("you said: " + asked);
                assertThat(first[0]).as("the first piece was at the desk before the tv's model had written its last word").isLessThan(tv.lastWordAt);
                after.add((first[0] - tv.firstWordAt) / 1_000_000);
            }
            System.out.println("MEASURED between two machines over a real message server: ms from the model server's first word on the tv to the first piece at the desk's address, five answers: " + after);
            assertThat(after).allMatch(ms -> ms < 1000);
        }
    }

    /** An answer that somebody has begun to read is not begun again at another machine: what was read cannot be taken back. */
    @Test
    @org.junit.jupiter.api.Timeout(240)
    void an_answer_that_was_begun_to_be_read_is_not_begun_again_elsewhere_when_the_house_wants_the_card_back() throws Exception {
        try (var tv = lends("tv"); var west = lends("west")) {
            untilFree(2);
            desk.program.addressPort = 0;
            desk.change("sam", "2468", "program-add", "name", "reader");
            desk.change("sam", "2468", "allow", "who", "reader", "what", "models", "tokens", "100000");
            var key = desk.says("sam", "program-key", "name", "reader", "pin", "2468").path("key").asText();
            for (var swap : List.of(tv, west)) { swap.firstAfterMs = 100; swap.paceMs = 400; }
            var words = "a b c d e f g h i j k l m n o p q r s t u v w x y z a b c d e f g h i j k l m n o p q r s t u v w x y z";
            var lines = new java.util.concurrent.CopyOnWriteArrayList<String>();
            var reading = java.util.concurrent.CompletableFuture.runAsync(() -> {
                try {
                    var r = java.net.http.HttpClient.newHttpClient().send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + desk.program.addressPort() + "/v1/chat/completions"))
                        .header("Authorization", "Bearer " + key).POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"model\":\"small\",\"messages\":[{\"role\":\"user\",\"content\":\"" + words + "\"}],\"stream\":true}")).build(),
                        java.net.http.HttpResponse.BodyHandlers.ofLines());
                    r.body().filter(l -> l.startsWith("data: ")).forEach(lines::add);
                } catch (Exception e) { lines.add("the reading broke: " + e); }
            });
            soon("somebody reads the first words", () -> lines.size() >= 3);
            var writes = tv.working.get() > 0 ? tv : west;
            var other = writes == tv ? west : tv;
            int askedOfTheOther = other.asked.size();
            // Whoever sits at that machine wants its card, and after the notice the work is stopped.
            all.get(writes == tv ? "tv" : "west").says("guest", "mine");
            clock.pass(Duration.ofSeconds(61));
            reading.get(60, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(lines.get(lines.size() - 1)).as("the stream ends by saying why, and not with another answer after the first").contains("\"error\"").contains(org.wyrdsekai.hermod.LocalDoor.WANTED_BACK);
            assertThat(lines).noneMatch(l -> l.contains("[DONE]") || l.contains("finish_reason\":\"stop"));
            assertThat(other.asked.size()).as("the other machine was not asked to begin the same answer again").isEqualTo(askedOfTheOther);
            var read = new StringBuilder();
            for (var l : lines) if (l.contains("\"delta\"")) read.append(LocalSocket.JSON.readTree(l.substring(6)).path("choices").path(0).path("delta").path("content").asText(""));
            assertThat("you said: " + words).as("what was read is the beginning of one answer, once").startsWith(read.toString());
        }
    }
}
