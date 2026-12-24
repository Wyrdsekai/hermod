package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.Keys;
import org.wyrdsekai.hermod.Limit;
import org.wyrdsekai.hermod.PrivateData;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.Thing;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Supplier;

/**
 * What programs tell the people of the house, and ask them. A notice is a few lines. A question is a few lines and two
 * to four answers, of which its person chooses one; their key signs the words, the answers and the one chosen, and the
 * program is handed that. Both wait here, on the machine where the program lives, until their person looks. Nothing is
 * sent to anybody, and no phone is made to ring.
 *
 * Whether a program may tell somebody anything is that person's to say and nobody's for them: a grant by them to
 * write to private data of theirs called {@code notices}, with how often in a day if they said so. It is counted here.
 * Nothing in the house changes by an answer, and nothing is kept longer than a week.
 */
final class Told {

    /** The name of the private data that a notice is written to: what its person is told. */
    static final String DATA = "notices";
    static final Duration LASTS = Duration.ofDays(7);
    /** So many of one program wait for one person, and no more. */
    static final int MOST_WAITING = 20;
    /** Letters in what is told, in what opens the program's page, and in one answer. */
    static final int MOST_WORDS = 500;
    static final int MOST_OPENS = 200;
    static final int MOST_ANSWER = 40;
    /** An answer is signed now: so far its moment may be from this machine's. */
    static final Duration CLOCKS = Duration.ofMinutes(2);

    private final Path file;
    private final Supplier<HouseList> list;
    private final Supplier<Instant> now;

    Told(Path file, Supplier<HouseList> list, Supplier<Instant> now) {
        this.file = file;
        this.list = list;
        this.now = now;
    }

    /**
     * What a person's key signs when they answer a program's question: the usual form, so that it can be taken for
     * nothing else, with every word that was shown to them.
     *
     * @param at the moment at which it was answered, in milliseconds, by the clock of whatever signed
     */
    static byte[] bytes(String houseId, String programId, String personId, String keyId, String id, String words, List<String> answers, String chosen, long at) {
        var out = new ByteArrayOutputStream();
        var d = new DataOutputStream(out);
        try {
            for (var s : new String[]{"hermod/3", "answer", houseId, programId, personId, keyId, id, words, String.join("\n", answers), chosen}) {
                var b = s.getBytes(StandardCharsets.UTF_8);
                d.writeInt(b.length);
                d.write(b);
            }
            d.writeLong(at);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    /** Words for a person to read: plain, a few lines, and nothing that is not a letter, a mark or a new line. */
    private static String plain(String s, int most, String what) {
        var t = s.strip();
        if (t.isEmpty()) throw new IllegalArgumentException(what + " is empty");
        if (t.codePointCount(0, t.length()) > most) throw new IllegalArgumentException(what + " may have " + most + " letters");
        if (t.codePoints().anyMatch(c -> c != '\n' && (Character.isISOControl(c) || Character.getType(c) == Character.FORMAT || Character.getType(c) == Character.PRIVATE_USE || Character.getType(c) == Character.UNASSIGNED))) {
            throw new IllegalArgumentException(what + " is plain words");
        }
        return t;
    }

    /** The answers that a question offers, as they were said: two to four, each short, none twice. */
    static List<String> answers(String said) {
        if (said == null || said.isBlank()) return List.of();
        var all = new ArrayList<String>();
        for (var a : said.split(",")) {
            var t = plain(a, MOST_ANSWER, "an answer");
            if (t.contains("\n")) throw new IllegalArgumentException("an answer is one line");
            if (all.stream().anyMatch(t::equalsIgnoreCase)) throw new IllegalArgumentException("each answer is there once");
            all.add(t);
        }
        if (all.size() < 2 || all.size() > 4) throw new IllegalArgumentException("a question has two to four answers");
        return all;
    }

    private List<ObjectNode> kept() throws IOException {
        var all = new ArrayList<ObjectNode>();
        if (Files.exists(file)) for (var e : LocalSocket.JSON.readTree(Files.readAllBytes(file))) if (now.get().isBefore(Instant.parse(e.path("at").asText()).plus(LASTS))) all.add((ObjectNode) e);
        return all;
    }

    private void keep(List<ObjectNode> all) throws IOException { Home.replace(file, LocalSocket.JSON.writeValueAsBytes(all)); }

    private static boolean waits(JsonNode e) { return !e.path("done").asBoolean() && !e.has("answer"); }

    /**
     * A program tells people something, or asks them. Each of them is told only if they said that this program may,
     * and no more often in a day than they said.
     *
     * @param programId the program, as the house knows it
     * @param name      what the program is called, for whoever reads it
     * @param to        the people, by their ids
     * @param opens     what is said to the program as from its own page when its person opens the notice; or nothing
     * @param answers   the answers that a question offers; none for a notice
     * @return who was told, each with the id by which the program asks after it; and who was not, and why
     */
    synchronized ObjectNode tell(String programId, String name, List<String> to, String text, String opens, List<String> answers) throws IOException {
        var words = plain(text, MOST_WORDS, "what is told");
        var leads = opens == null || opens.isBlank() ? "" : plain(opens, MOST_OPENS, "what opens the program's page");
        var l = list.get();
        var today = l.today(now.get()).toString();
        var all = kept();
        var out = LocalSocket.JSON.createObjectNode();
        var told = out.putArray("told");
        var not = out.putArray("not");
        for (var person : new LinkedHashSet<>(to)) {
            var leave = l.allowances(programId, new Thing.Data(new PrivateData(person, DATA)), Grant.WRITE, now.get());
            long waiting = all.stream().filter(e -> e.path("program").asText().equals(programId) && e.path("to").asText().equals(person) && waits(e)).count();
            long toldToday = all.stream().filter(e -> e.path("program").asText().equals(programId) && e.path("to").asText().equals(person) && e.path("day").asText().equals(today)).count();
            // What several grants allow adds up, and one without a number allows as often as one likes.
            boolean asOften = leave.stream().anyMatch(a -> a.grant().limits().stream().noneMatch(x -> x.unit().equals(Limit.TIMES_A_DAY)));
            long often = leave.stream().flatMap(a -> a.grant().limits().stream()).filter(x -> x.unit().equals(Limit.TIMES_A_DAY)).mapToLong(Limit::amount).sum();
            var why = leave.isEmpty() ? "they have not said that you may tell them things"
                : waiting >= MOST_WAITING ? MOST_WAITING + " of yours wait for them already"
                : !asOften && toldToday >= often ? "they were told as often today as they allow" : "";
            if (!why.isEmpty()) {
                not.addObject().put("person", person).put("why", why);
                continue;
            }
            var e = LocalSocket.JSON.createObjectNode().put("id", Keys.randomId()).put("program", programId).put("name", name).put("to", person)
                .put("at", now.get().toString()).put("day", today).put("text", words);
            if (!leads.isEmpty()) e.put("opens", leads);
            if (!answers.isEmpty()) answers.forEach(e.putArray("answers")::add);
            all.add(e);
            told.addObject().put("id", e.path("id").asText()).put("person", person);
        }
        keep(all);
        return out;
    }

    /**
     * What became of something that a program told: it waits, its person put it away, or they answered. An answer comes
     * with the bytes that their key signed and the signature, for the program to check against the key that the
     * house's list names for them.
     */
    synchronized ObjectNode told(String programId, String id) throws IOException {
        var e = kept().stream().filter(x -> x.path("id").asText().equals(id) && x.path("program").asText().equals(programId)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("you told nobody anything by that id, or it is more than a week ago"));
        var o = LocalSocket.JSON.createObjectNode().put("person", e.path("to").asText());
        if (e.has("answer")) {
            var a = e.path("answer");
            var all = new ArrayList<String>();
            e.path("answers").forEach(x -> all.add(x.asText()));
            var signed = bytes(list.get().houseId(), programId, e.path("to").asText(), a.path("key").asText(), id, e.path("text").asText(), all, a.path("chosen").asText(), a.path("at").asLong());
            return o.put("answered", true).put("answer", a.path("chosen").asText()).put("key", a.path("key").asText()).put("at", a.path("at").asLong())
                .put("signed", Base64.getEncoder().encodeToString(signed)).put("signature", a.path("signature").asText());
        }
        return e.path("done").asBoolean() ? o.put("done", true) : o.put("waiting", true);
    }

    /** What waits here for somebody, as it is shown to them: whose words they are, the words, and for a question the answers. */
    synchronized ArrayNode waitingFor(String personId) throws IOException {
        var a = LocalSocket.JSON.createArrayNode();
        for (var e : kept()) {
            if (!e.path("to").asText().equals(personId) || !waits(e)) continue;
            var x = a.addObject().put("id", e.path("id").asText()).put("program", e.path("name").asText()).put("programId", e.path("program").asText()).put("at", e.path("at").asText()).put("text", e.path("text").asText());
            if (e.has("opens")) x.put("opens", e.path("opens").asText());
            if (e.has("answers")) x.set("answers", e.path("answers"));
        }
        return a;
    }

    private ObjectNode waiting(List<ObjectNode> all, String personId, String id) {
        return all.stream().filter(x -> x.path("id").asText().equals(id) && x.path("to").asText().equals(personId) && waits(x)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("nothing of that id waits for you here"));
    }

    /** Its person puts it away: a notice that they have read, or a question that they do not answer. Its words are kept no longer. */
    synchronized void done(String personId, String id) throws IOException {
        var all = kept();
        var e = waiting(all, personId, id);
        e.put("done", true).put("text", "");
        e.remove("opens");
        keep(all);
    }

    /**
     * Its person answers a question. Their key has signed the words that are kept here, the answers, the one chosen
     * and the moment: bytes that are made here anew, from what the program said, so that an answer to other words
     * is no answer.
     *
     * @param keyId which key of theirs signed; the one that the request came with
     */
    synchronized void answer(String personId, String keyId, String id, String chosen, long at, byte[] signature) throws IOException {
        var all = kept();
        var e = waiting(all, personId, id);
        var offered = new ArrayList<String>();
        e.path("answers").forEach(x -> offered.add(x.asText()));
        if (offered.isEmpty()) throw new IllegalArgumentException("that is not a question");
        if (!offered.contains(chosen)) throw new IllegalArgumentException("that is not one of the answers");
        if (Duration.between(Instant.ofEpochMilli(at), now.get()).abs().compareTo(CLOCKS) > 0) throw new IllegalArgumentException("the answer was not signed now: is the clock right?");
        var l = list.get();
        var key = l.keyOf(personId, keyId, now.get()).orElseThrow(() -> new IllegalArgumentException("that key is not yours now"));
        if (!Keys.verify(key, bytes(l.houseId(), e.path("program").asText(), personId, keyId, id, e.path("text").asText(), offered, chosen, at), signature)) {
            throw new IllegalArgumentException("what was signed is not this question with that answer");
        }
        e.putObject("answer").put("chosen", chosen).put("key", keyId).put("at", at).put("signature", Base64.getEncoder().encodeToString(signature));
        keep(all);
    }
}
