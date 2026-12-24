package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.OfferState;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Task;
import org.wyrdsekai.hermod.TaskEnvelope;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The machine on which a program of the house lives keeps what is said to it until the program asks for work, hands it
 * over with who said it, and waits for the answer: so long and no longer. A program that does not ask holds nobody up.
 */
class WhatIsSaidToAProgramWaitsForItToAskAndNoLongerThanItsTimeTest {

    private final Trial.Shifting clock = new Trial.Shifting();
    private final AtomicInteger told = new AtomicInteger();
    private final Map<String, Offer> made = new HashMap<>();
    private final Serving serving = new Serving((name, account) -> made.computeIfAbsent(account, a -> Offer.of(Offer.SERVICE, Serving.what(name))), clock, told::incrementAndGet);
    private final SigningKey kim = SigningKey.generate();
    private final SigningKey phone = SigningKey.generate();
    private final SigningKey desk = SigningKey.generate();

    @AfterEach
    void stop() { serving.close(); }

    private Job said(String... params) {
        var offer = serving.offers().isEmpty() ? Offer.of(Offer.SERVICE, "program none") : serving.offers().get(0);
        return new Job(TaskEnvelope.seal(Task.of(Serving.SAY, Offer.SERVICE, offer.what(), Trial.args(params), 0), "h", kim.id(), phone, desk, desk.id(), offer.id(), Instant.now()), offer);
    }

    @Test
    void it_is_offered_while_it_asks_and_handed_what_was_said_with_who_said_it() throws Exception {
        assertThat(serving.offers()).isEmpty();
        assertThat(serving.execute(said("text", "hello")).error()).isEqualTo(Serving.NOT_THERE);
        assertThat(serving.serve("books", "library", Duration.ZERO)).as("nothing was said yet").isNull();
        var offer = serving.offers().get(0);
        assertThat(offer.kind()).isEqualTo(Offer.SERVICE);
        assertThat(offer.what()).isEqualTo("program library");
        assertThat(Serving.programOf(offer)).contains("library");
        assertThat(offer.residency()).isEmpty();
        assertThat(told.get()).as("the house is told that it is there").isEqualTo(1);

        var answer = CompletableFuture.supplyAsync(() -> serving.execute(said("text", "hello", "frame", "{}", "person", "somebody else")));
        var work = serving.serve("books", "library", Duration.ofSeconds(10));
        assertThat(work.text()).isEqualTo("hello");
        assertThat(work.frame()).isEqualTo("{}");
        assertThat(work.personId()).as("who asks is whom the request was signed for").isEqualTo(kim.id());
        assertThat(work.keyId()).as("and with which of their keys").isEqualTo(phone.id());
        assertThat(work.machineId()).isEqualTo(desk.id());
        // An answer from another account, or to something else, is none.
        assertThat(serving.answer("other", work.id(), "not this", "", "")).isFalse();
        assertThat(serving.answer("books", "another", "not this", "", "")).isFalse();
        assertThat(answer).isNotDone();
        assertThat(serving.answer("books", work.id(), "words", "<p>a page</p>", "")).isTrue();
        assertThat(serving.answer("books", work.id(), "again", "", "")).as("it is answered once").isFalse();
        var got = answer.get(10, TimeUnit.SECONDS);
        assertThat(got.ok()).isTrue();
        assertThat(LocalSocket.JSON.readTree(got.output()).path("text").asText()).isEqualTo("words");
        assertThat(LocalSocket.JSON.readTree(got.output()).path("page").asText()).isEqualTo("<p>a page</p>");
    }

    @Test
    void so_many_wait_for_it_at_once_and_what_is_too_much_or_nothing_is_not_handed_on() throws Exception {
        serving.serve("books", "library", Duration.ZERO);
        assertThat(serving.execute(said()).error()).isEqualTo("there is nothing said");
        assertThat(serving.execute(said("text", "x".repeat(Serving.LARGEST + 1))).error()).isEqualTo("that is too much to say at once");
        assertThat(serving.execute(said("text", "語".repeat(Serving.LARGEST / 3 + 1))).error()).as("it is bytes that are counted, not letters").isEqualTo("that is too much to say at once");
        var waiting = new ArrayList<CompletableFuture<org.wyrdsekai.hermod.TaskExecutor.TaskResult>>();
        for (int i = 0; i < Serving.AT_ONCE; i++) waiting.add(CompletableFuture.supplyAsync(() -> serving.execute(said("text", "one of many")), Thread::startVirtualThread)); // each waits in a thread of its own: of the shared ones there are only as many as cores
        for (int i = 0; i < 200 && serving.offers().get(0).state() != OfferState.LENT; i++) Thread.sleep(20);
        assertThat(serving.offers().get(0).state()).as("it has as many as it takes").isEqualTo(OfferState.LENT);
        assertThat(serving.execute(said("text", "one more")).error()).isEqualTo("lent");
        // It takes them one by one, each only once, and answers each by its id.
        for (int i = 0; i < Serving.AT_ONCE; i++) {
            var work = serving.serve("books", "library", Duration.ofSeconds(10));
            serving.answer("books", work.id(), "answered", "", "");
        }
        assertThat(serving.serve("books", "library", Duration.ZERO)).isNull();
        for (var w : waiting) assertThat(w.get(10, TimeUnit.SECONDS).ok()).isTrue();
        assertThat(serving.offers().get(0).state()).isEqualTo(OfferState.FREE);
        // What it answers that is too large, or nothing at all, is told as that.
        var large = CompletableFuture.supplyAsync(() -> serving.execute(said("text", "hello")));
        var much = serving.serve("books", "library", Duration.ofSeconds(10)).id();
        assertThatThrownBy(() -> serving.answer("books", much, "", "x".repeat(Serving.LARGEST + 1), "")).hasMessage("that is too large to carry: an answer may have 200 KB");
        assertThat(large.get(10, TimeUnit.SECONDS).error()).as("in the house's words, not as the program's").isEqualTo("what the program answered is too large to carry");
        var nothing = CompletableFuture.supplyAsync(() -> serving.execute(said("text", "hello")));
        serving.answer("books", serving.serve("books", "library", Duration.ofSeconds(10)).id(), "", "", "");
        assertThat(nothing.get(10, TimeUnit.SECONDS).error()).isEqualTo("the program answered nothing");
    }

    @Test
    void a_program_that_does_not_fetch_or_does_not_answer_holds_nobody_up_for_long_and_one_that_stops_is_gone() throws Exception {
        serving.fetchedWithin = Duration.ofMillis(300);
        serving.answeredWithin = Duration.ofMillis(300);
        serving.serve("books", "library", Duration.ZERO);
        var never = serving.execute(said("text", "hello"));
        assertThat(never.error()).isEqualTo(Serving.NOT_THERE);
        assertThat(never.tokens()).as("it was not begun").isZero();
        var slow = CompletableFuture.supplyAsync(() -> serving.execute(said("text", "hello")));
        assertThat(serving.serve("books", "library", Duration.ofSeconds(10))).isNotNull();
        assertThat(slow.get(10, TimeUnit.SECONDS).error()).isEqualTo("the program did not answer in time");

        serving.answeredWithin = Duration.ofSeconds(30);
        var running = CompletableFuture.supplyAsync(() -> serving.execute(said("text", "hello")));
        var work = serving.serve("books", "library", Duration.ofSeconds(10));
        serving.stop("other");
        assertThat(serving.offers()).as("nobody else stops it").hasSize(1);
        serving.stop("books");
        assertThat(serving.offers()).isEmpty();
        assertThat(running.get(10, TimeUnit.SECONDS).error()).isEqualTo("the program stopped answering");
        assertThat(serving.answer("books", work.id(), "too late", "", "")).isFalse();

        serving.serve("books", "library", Duration.ZERO);
        clock.pass(Duration.ofSeconds(61));
        assertThat(serving.offers()).as("a minute without asking").isEmpty();
        assertThat(serving.answers("books")).isFalse();
    }
}
