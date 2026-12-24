package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.OfferState;
import org.wyrdsekai.hermod.PrivateData;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Task;
import org.wyrdsekai.hermod.TaskEnvelope;
import org.wyrdsekai.hermod.TaskExecutor.TaskResult;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The machine that serves a phone its page offers the phone's model, and hands the phone what was let in for it. It does
 * so only for a request that names the phone as its person's private data, because only of such a request has the door
 * asked whether that person gave it. A phone that stops asking lends no more.
 */
class WhatAPhoneLendsIsHandedToItOnlyAsItsPersonsTest {

    private final Trial.Shifting clock = new Trial.Shifting();
    private final AtomicInteger told = new AtomicInteger();
    private final Map<String, Offer> made = new HashMap<>();
    private final PhoneModels models = new PhoneModels((model, keyId) -> made.computeIfAbsent(keyId, k -> Offer.of(Offer.MODEL, model)), clock, told::incrementAndGet);
    private final SigningKey kim = SigningKey.generate();
    private final SigningKey phone = SigningKey.generate();
    private final SigningKey lee = SigningKey.generate();

    @AfterEach
    void stop() { models.close(); }

    private String theirs() { return new PrivateData(kim.id(), PhoneModels.dataName(phone.id())).toString(); }

    private Job asked(SigningKey by, String data, long tokens, String... params) {
        var p = Trial.args(params);
        var offer = models.offers().isEmpty() ? Offer.of(Offer.MODEL, "none") : models.offers().get(0);
        var task = Task.of(ModelWork.CHAT, Offer.MODEL, "", p, tokens);
        if (data != null) task = task.reading(PrivateData.parse(data));
        return new Job(TaskEnvelope.seal(task, "h", by.id(), by, by, by.id(), offer.id(), Instant.now()), offer);
    }

    /** The phone, once: it asks for work, answers with what it is given, and says so. */
    private CompletableFuture<PhoneModels.Work> answers(String text, long tokens, String failed) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                var work = models.lend(kim.id(), phone.id(), "small-phone", Duration.ofSeconds(10));
                if (work != null) models.lent(kim.id(), phone.id(), work.id(), text, tokens, failed);
                return work;
            } catch (Exception e) { throw new IllegalStateException(e); }
        });
    }

    @Test
    void a_phone_that_asks_for_work_is_offered_as_its_persons_and_one_that_stops_asking_is_gone() throws Exception {
        assertThat(models.offers()).isEmpty();
        assertThat(models.lend(kim.id(), phone.id(), "small-phone", Duration.ZERO)).as("there is nothing to answer yet").isNull();
        assertThat(models.offers()).hasSize(1);
        var offer = models.offers().get(0);
        assertThat(offer.kind()).isEqualTo(Offer.MODEL);
        assertThat(offer.what()).isEqualTo("small-phone");
        assertThat(offer.state()).isEqualTo(OfferState.FREE);
        assertThat(offer.residency()).as("it says whose it is, and nothing of the phone but digits of its key").containsExactly(kim.id() + "/phone-" + phone.id().substring(0, 16));
        assertThat(PhoneModels.phoneOf(offer)).contains(new PrivateData(kim.id(), "phone-" + phone.id().substring(0, 16)));
        assertThat(told.get()).as("the house is told that there is one more model").isEqualTo(1);

        clock.pass(Duration.ofSeconds(40));
        models.lend(kim.id(), phone.id(), "small-phone", Duration.ZERO);
        clock.pass(Duration.ofSeconds(40));
        assertThat(models.offers()).as("it asked again in time").hasSize(1);
        assertThat(models.offers().get(0).id()).as("and it is the same offer as before").isEqualTo(offer.id());

        clock.pass(Duration.ofSeconds(10));
        assertThat(models.offers()).as("46 seconds without a word from it").isEmpty();
        models.look();
        assertThat(told.get()).as("and the house is told so").isEqualTo(2);
        assertThat(models.execute(asked(kim, theirs(), 100, "prompt", "hello")).error()).isEqualTo(PhoneModels.NOT_THERE);
    }

    @Test
    void a_question_reaches_the_phone_only_if_it_names_the_phone_as_its_persons() throws Exception {
        models.lend(kim.id(), phone.id(), "small-phone", Duration.ZERO);

        // Let in by what the house allows for this machine's models, and by nothing of the phone's person.
        var plain = models.execute(asked(lee, null, 100, "prompt", "hello"));
        assertThat(plain.ok()).isFalse();
        assertThat(plain.error()).isEqualTo("this model is on somebody's phone, and is asked for as theirs");
        assertThat(plain.tokens()).as("it was not begun").isZero();
        // Naming somebody else's phone, or this one as somebody else's, is no better.
        var other = new PrivateData(kim.id(), PhoneModels.dataName(lee.id())).toString();
        assertThat(models.execute(asked(lee, other, 100, "prompt", "hello")).error()).isEqualTo("this model is on somebody's phone, and is asked for as theirs");
        var asLees = new PrivateData(lee.id(), PhoneModels.dataName(phone.id())).toString();
        assertThat(models.execute(asked(lee, asLees, 100, "prompt", "hello")).error()).isEqualTo("this model is on somebody's phone, and is asked for as theirs");
        assertThat(models.lend(kim.id(), phone.id(), "small-phone", Duration.ZERO)).as("none of them reached the phone").isNull();

        // Named as its person's, it is handed to the phone, with no more to write than a phone is asked for.
        var phoneSide = answers("a short answer", 42, "");
        var answer = models.execute(asked(lee, theirs(), 100_000, "prompt", "hello", "system", "be brief"));
        var work = phoneSide.get(10, TimeUnit.SECONDS);
        assertThat(work.prompt()).isEqualTo("hello");
        assertThat(work.system()).isEqualTo("be brief");
        assertThat(work.tokens()).isEqualTo(PhoneModels.MOST_TOKENS);
        assertThat(answer).isEqualTo(TaskResult.ok(answer.id(), "a short answer", 42));
    }

    @Test
    void what_a_request_must_have_is_asked_before_the_phone_is_troubled() throws Exception {
        models.lend(kim.id(), phone.id(), "small-phone", Duration.ZERO);
        assertThat(models.execute(asked(kim, theirs(), 0, "prompt", "hello")).error()).isEqualTo("a model needs to be told how much it may write");
        assertThat(models.execute(asked(kim, theirs(), 100, "prompt", " ")).error()).isEqualTo("there is nothing to answer");
        assertThat(models.execute(asked(kim, theirs(), 100, "prompt", "hello", "model", "another")).error()).isEqualTo("this offer is another model");
        assertThat(models.handles(ModelWork.OPENAI)).as("a phone's model takes a plain question").isFalse();
        assertThat(models.lend(kim.id(), phone.id(), "small-phone", Duration.ZERO)).isNull();
    }

    @Test
    void a_phone_answers_one_at_a_time_and_says_when_it_cannot() throws Exception {
        models.lend(kim.id(), phone.id(), "small-phone", Duration.ZERO);
        var first = CompletableFuture.supplyAsync(() -> models.execute(asked(kim, theirs(), 100, "prompt", "one")));
        var work = models.lend(kim.id(), phone.id(), "small-phone", Duration.ofSeconds(10));
        assertThat(work.prompt()).isEqualTo("one");
        assertThat(models.offers().get(0).state()).as("while it answers, it is lent").isEqualTo(OfferState.LENT);
        assertThat(models.execute(asked(kim, theirs(), 100, "prompt", "two")).error()).isEqualTo("lent");

        // An answer to something else, or from somebody else, is no answer.
        models.lent(kim.id(), phone.id(), "another-job", "not this", 1, "");
        models.lent(lee.id(), phone.id(), work.id(), "not theirs", 1, "");
        models.lent(kim.id(), lee.id(), work.id(), "not this phone", 1, "");
        assertThat(first).isNotDone();
        models.lent(kim.id(), phone.id(), work.id(), "", -1, "the model was taken away by the system");
        var failed = first.get(10, TimeUnit.SECONDS);
        assertThat(failed.ok()).isFalse();
        assertThat(failed.error()).isEqualTo("the phone could not answer: the model was taken away by the system");
        assertThat(failed.tokens()).as("nobody can say what it used, so its budget counts").isEqualTo(-1);
        assertThat(models.offers().get(0).state()).isEqualTo(OfferState.FREE);

        // Nothing written is no answer either, and what it used is counted.
        var phoneSide = answers(" ", 7, "");
        var empty = models.execute(asked(kim, theirs(), 100, "prompt", "three"));
        phoneSide.get(10, TimeUnit.SECONDS);
        assertThat(empty.ok()).isFalse();
        assertThat(empty.error()).isEqualTo("the phone's model wrote nothing");
        assertThat(empty.tokens()).isEqualTo(7);
    }

    @Test
    void a_phone_that_does_not_fetch_or_does_not_answer_holds_nobody_up_for_long() throws Exception {
        models.fetchedWithin = Duration.ofMillis(300);
        models.answeredWithin = Duration.ofMillis(300);
        models.lend(kim.id(), phone.id(), "small-phone", Duration.ZERO);
        var never = models.execute(asked(kim, theirs(), 100, "prompt", "hello"));
        assertThat(never.error()).isEqualTo(PhoneModels.NOT_THERE);
        assertThat(never.tokens()).as("it was not begun, and is not counted").isZero();
        assertThat(models.offers()).as("it said that it would ask, and did not: it lends no more").isEmpty();

        models.lend(kim.id(), phone.id(), "small-phone", Duration.ZERO);
        var slow = CompletableFuture.supplyAsync(() -> models.execute(asked(kim, theirs(), 100, "prompt", "hello")));
        assertThat(models.lend(kim.id(), phone.id(), "small-phone", Duration.ofSeconds(10))).isNotNull();
        var late = slow.get(10, TimeUnit.SECONDS);
        assertThat(late.error()).isEqualTo("the phone did not answer in time");
        assertThat(late.tokens()).as("it was begun").isEqualTo(-1);
        assertThat(models.offers()).as("and it is there for the next").hasSize(1);
    }

    @Test
    void a_phone_that_stops_lending_is_gone_at_once_and_what_it_was_answering_is_given_up() throws Exception {
        models.lend(kim.id(), phone.id(), "small-phone", Duration.ZERO);
        var running = CompletableFuture.supplyAsync(() -> models.execute(asked(kim, theirs(), 100, "prompt", "hello")));
        var work = models.lend(kim.id(), phone.id(), "small-phone", Duration.ofSeconds(10));
        models.stop(lee.id(), phone.id());
        assertThat(models.offers()).as("nobody else stops it").hasSize(1);
        models.stop(kim.id(), phone.id());
        assertThat(models.offers()).isEmpty();
        assertThat(running.get(10, TimeUnit.SECONDS).error()).isEqualTo("the phone stopped lending while it answered");
        models.lent(kim.id(), phone.id(), work.id(), "too late", 1, "");
        assertThat(models.lending()).isZero();
    }

    @Test
    void a_request_that_is_cancelled_is_given_up() throws Exception {
        models.lend(kim.id(), phone.id(), "small-phone", Duration.ZERO);
        var job = asked(kim, theirs(), 100, "prompt", "hello");
        var running = CompletableFuture.supplyAsync(() -> models.execute(job));
        assertThat(models.lend(kim.id(), phone.id(), "small-phone", Duration.ofSeconds(10))).isNotNull();
        var stop = Job.class.getDeclaredMethod("stop", String.class); // what the door does when the asker wants it no more
        stop.setAccessible(true);
        stop.invoke(job, "the asker wants it no more");
        assertThat(running.get(10, TimeUnit.SECONDS).error()).isEqualTo("it was cancelled");
        assertThat(models.offers().get(0).state()).isEqualTo(OfferState.FREE);
    }

    @Test
    void a_model_has_a_plain_name_and_a_machine_lends_for_so_many_phones_and_no_more() throws Exception {
        for (var no : new String[] {"", "Small", "a model", "../x", "x".repeat(49)}) {
            assertThatThrownBy(() -> models.lend(kim.id(), phone.id(), no, Duration.ZERO)).as(no).hasMessageContaining("a model's name is small letters");
        }
        assertThatThrownBy(() -> models.lend(kim.id(), "not a key", "small-phone", Duration.ZERO)).hasMessage("that is no key of a phone");
        for (int i = 0; i < PhoneModels.MOST_PHONES; i++) models.lend(kim.id(), SigningKey.generate().id(), "small-phone", Duration.ZERO);
        assertThatThrownBy(() -> models.lend(kim.id(), phone.id(), "small-phone", Duration.ZERO)).hasMessage("too many phones lend through this machine now");
        assertThat(models.lending()).isEqualTo(PhoneModels.MOST_PHONES);
    }

    @Test
    void a_phone_that_changes_hands_lends_for_its_new_person() throws Exception {
        models.lend(kim.id(), phone.id(), "small-phone", Duration.ZERO);
        models.lend(lee.id(), phone.id(), "small-phone", Duration.ZERO);
        assertThat(models.offers()).hasSize(1);
        assertThat(models.offers().get(0).residency()).containsExactly(lee.id() + "/phone-" + phone.id().substring(0, 16));
        assertThat(models.execute(asked(kim, theirs(), 100, "prompt", "hello")).error()).as("named as its former person's").isEqualTo("this model is on somebody's phone, and is asked for as theirs");
    }
}
