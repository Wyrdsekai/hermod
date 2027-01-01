package org.wyrdsekai.hermod.node;

import org.wyrdsekai.hermod.DefaultRouter;
import org.wyrdsekai.hermod.LocalDoor;
import org.wyrdsekai.hermod.Mesh;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.OfferTable;
import org.wyrdsekai.hermod.PrivateData;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.Signs;
import org.wyrdsekai.hermod.Task;
import org.wyrdsekai.hermod.TaskEnvelope;
import org.wyrdsekai.hermod.TaskExecutor.TaskResult;
import org.wyrdsekai.hermod.Thing;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Asks a model of the house for somebody, wherever one is free. */
final class Asking {

    static final long TOKENS = 4_096;
    /** How long somebody waits for a model that others are using just now. */
    private static final Duration WAIT = Duration.ofSeconds(60);

    /** Why there is no answer, as programs need to tell it apart. */
    enum No { NONE, NOT_THERE, BUSY, LIMIT, TOO_LARGE, FAILED }

    record Answer(String text, No no, String why) {}

    private final Program program;

    Asking(Program program) { this.program = program; }

    private List<OfferTable.Listed> offers(String personId, String model) { return offers(personId, model, ModelWork.CHAT); }

    /** @param type what would be asked: a phone's model takes a plain question and nothing else, so for anything else it is not there */
    private List<OfferTable.Listed> offers(String personId, String model, String type) {
        var h = program.house();
        var now = program.clock.instant();
        return h.service().table().snapshot(now).stream().filter(l -> l.offer().kind().equals(Offer.MODEL) && (model.isEmpty() || l.offer().what().equals(model)))
            .filter(l -> type.equals(ModelWork.CHAT) || PhoneModels.phoneOf(l.offer()).isEmpty())
            .filter(l -> l.ownerId().equals(personId) || !h.list().allowances(personId, l.thing(), Grant.USE, now).isEmpty())
            // The model of somebody's phone is theirs to give: it is there only for them and for whom they gave it.
            .filter(l -> PhoneModels.phoneOf(l.offer()).map(d -> h.list().may(personId, new Thing.Data(d), Grant.READ, now)).orElse(true)).toList();
    }

    /** The phones among them, each once: the model of a phone is asked for as its person's, by name. */
    private static List<PrivateData> phones(List<OfferTable.Listed> offers) {
        return offers.stream().flatMap(l -> PhoneModels.phoneOf(l.offer()).stream()).distinct().toList();
    }

    /** The models that somebody may use and that some machine has now, busy or not. */
    List<String> models(String personId) { return models(personId, ModelWork.CHAT); }

    /** The same, for what would be asked of them: the address for programs asks in a form that a phone's model does not take. */
    List<String> models(String personId, String type) {
        var all = new TreeSet<String>();
        offers(personId, "", type).forEach(l -> all.add(l.offer().what()));
        return List.copyOf(all);
    }

    /**
     * Ask, and wait for the answer. When the house takes the card back while it works, it is asked again elsewhere; when
     * everybody has it lent just now, it is tried for a minute.
     *
     * @param model a model's name, or empty for whichever is free
     */
    Answer ask(String personId, Signs key, String type, String model, Map<String, String> params, long tokens) { return ask(personId, key, type, model, params, tokens, null); }

    /**
     * The same, and what is written of the answer is handed on as it comes. Once a piece was handed on, the question
     * is not asked again at another machine: what somebody has read cannot be taken back, and a second answer would
     * not go on where the first stopped. A phone's own model answers whole.
     *
     * @param pieces takes each piece; or nothing, and then no machine is asked for any
     */
    Answer ask(String personId, Signs key, String type, String model, Map<String, String> params, long tokens, java.util.function.Consumer<String> pieces) {
        var h = program.house();
        var said = new java.util.HashMap<>(params);
        if (pieces != null) said.put(org.wyrdsekai.hermod.Protocol.PIECES, "yes");
        var read = new boolean[1];
        java.util.function.Consumer<String> on = pieces == null ? null : p -> { read[0] = true; pieces.accept(p); };
        if (offers(personId, model, type).isEmpty()) {
            return new Answer(null, No.NOT_THERE, model.isEmpty() ? "there is no model in the house now that you may use" : "there is no model '" + model + "' in the house now that you may use" + (models(personId, type).isEmpty() ? "" : "; there is " + String.join(", ", models(personId))));
        }
        // A question that names nobody's phone goes to none: there it would be refused, and rightly. The machines of the
        // house come first, and phones after them, one after the other, when no machine has the model or none is free.
        var router = new DefaultRouter(h.service().table(), program.clock, l -> PhoneModels.phoneOf(l.offer()).isEmpty() && h.list().may(personId, l.thing(), Grant.USE, program.clock.instant()));
        var toPhones = new DefaultRouter(h.service().table(), program.clock, l -> h.list().may(personId, l.thing(), Grant.USE, program.clock.instant()));
        var meshOfPhones = new Mesh(h.list(), toPhones, id -> id.equals(h.key().id()) ? h.service().door() : h.link().door(id),
            (t, to) -> TaskEnvelope.seal(t, h.list().houseId(), personId, key, h.key(), to.machineId(), to.offer().id(), program.clock.instant()), program.clock);
        var mesh = new Mesh(h.list(), router, id -> id.equals(h.key().id()) ? h.service().door() : h.link().door(id),
            (t, to) -> TaskEnvelope.seal(t, h.list().houseId(), personId, key, h.key(), to.machineId(), to.offer().id(), program.clock.instant()), program.clock);
        TaskResult r;
        long until = System.nanoTime() + WAIT.toNanos();
        int takenBack = 0;
        try {
            while (true) {
                var all = offers(personId, model, type);
                boolean machines = all.stream().anyMatch(l -> PhoneModels.phoneOf(l.offer()).isEmpty());
                r = machines ? mesh.submit(Task.of(type, Offer.MODEL, model, said, tokens), on) : null;
                if (r != null && r.ok()) return new Answer(r.output(), No.NONE, "");
                if (read[0]) break;
                if (type.equals(ModelWork.CHAT)) {
                    for (var phone : phones(all)) {
                        var p = meshOfPhones.submit(Task.of(type, Offer.MODEL, model, params, tokens).reading(phone));
                        if (p.ok()) return new Answer(p.output(), No.NONE, "");
                        if (r == null || r.error().startsWith("no machine offers")) r = p; // why not, of the first that said
                    }
                }
                if (r == null) r = TaskResult.notBegun("", "no machine offers a model that takes this");
                if (r.error().equals(LocalDoor.WANTED_BACK) && ++takenBack < 5) continue;
                boolean inAMoment = r.error().contains(": lent") || r.error().contains("has just started") || r.error().startsWith("no machine offers") && offers(personId, model, type).stream().anyMatch(l -> l.offer().state() == org.wyrdsekai.hermod.OfferState.LENT);
                if (!inAMoment || System.nanoTime() > until) break;
                try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        } catch (Mesh.PayloadTooLarge tooLarge) {
            return new Answer(null, No.TOO_LARGE, tooLarge.getMessage());
        }
        var why = r.error();
        if (why.startsWith("no machine offers")) return new Answer(null, No.BUSY, "the house is using " + (model.isEmpty() ? "every model" : "'" + model + "'") + " now");
        if (why.contains("tokens are left") || why.contains("at once, and they are running")) return new Answer(null, No.LIMIT, why.replaceFirst("^all declined: ", ""));
        if (why.startsWith("all declined")) return new Answer(null, No.BUSY, why.replaceFirst("^all declined: ", ""));
        return new Answer(null, No.FAILED, why);
    }
}
