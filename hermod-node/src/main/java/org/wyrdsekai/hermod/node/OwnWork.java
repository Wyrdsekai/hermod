package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.TaskExecutor;

import java.io.IOException;
import java.util.function.Supplier;

/**
 * What somebody may ask of any machine about what is their own there: what their programs propose, and no to one of those;
 * what programs that live there have told them and ask them, with their answer; a camera or a microphone there, which is
 * a person's and is not announced ({@link Senses}); a code of the house, which somebody whose key is on that machine types
 * there to be confirmed, and which waits and is answered as one does at the machine with the page ({@link PageWork}); and a way to what they keep there, also after they may keep nothing new: it is theirs to fetch and to remove.
 * An offer of kind {@code service} named {@code own}. Everybody in a new house may use it, because nobody is told
 * anything but what is theirs.
 */
final class OwnWork implements TaskExecutor {

    static final String WHAT = "own";
    static final String PROPOSALS = "hermod.proposals";
    static final String DECLINE = "hermod.decline";
    /** What programs that live here have told them or asked them, and wait for; one of those put away; and a question answered. */
    static final String TOLD = "hermod.told";
    static final String TOLD_DONE = "hermod.told.done";
    static final String TOLD_ANSWER = "hermod.told.answer";
    static final String FETCH = "hermod.keep.fetch";
    /** What they used here. Whoever manages what the machine lends is told of everybody. */
    static final String USED = "hermod.used";

    /** Who knows what was proposed here. */
    interface Proposals {
        JsonNode of(String personId) throws IOException;
        /** @param how what became of it, as they say: {@code signed}, {@code done}, or nothing, which is put away */
        void decline(String personId, String number, String how) throws IOException;
        JsonNode used(String personId, String days) throws IOException;
        JsonNode told(String personId) throws IOException;
        void toldDone(String personId, String id) throws IOException;
        /** @param keyId the key of theirs that signed the request, and so the answer */
        void toldAnswer(String personId, String keyId, java.util.Map<String, String> said) throws IOException;
    }

    private final Supplier<SpaceWork.Way> way;
    private final Proposals proposals;
    private final Senses senses;
    private final PageWork codes;

    OwnWork(Supplier<SpaceWork.Way> way, Proposals proposals, Senses senses, Pairings pairings) {
        this.codes = new PageWork(pairings, null, null);
        this.way = way;
        this.proposals = proposals;
        this.senses = senses;
    }

    @Override
    public boolean handles(String taskType) { return java.util.List.of(PROPOSALS, DECLINE, FETCH, USED, TOLD, TOLD_DONE, TOLD_ANSWER, Senses.TASK).contains(taskType) || codes.handles(taskType); }

    @Override
    public TaskResult execute(Job j) {
        var e = j.request();
        if (codes.handles(e.taskType())) return codes.execute(j);
        try {
            if (e.taskType().equals(PROPOSALS)) return TaskResult.ok(e.envelopeId(), proposals.of(e.personId()).toString());
            if (e.taskType().equals(USED)) return TaskResult.ok(e.envelopeId(), proposals.used(e.personId(), e.params().getOrDefault("days", "")).toString());
            if (e.taskType().equals(TOLD)) return TaskResult.ok(e.envelopeId(), proposals.told(e.personId()).toString());
            if (e.taskType().equals(TOLD_DONE)) {
                proposals.toldDone(e.personId(), e.params().getOrDefault("id", ""));
                return TaskResult.ok(e.envelopeId(), "put away");
            }
            if (e.taskType().equals(TOLD_ANSWER)) {
                proposals.toldAnswer(e.personId(), e.personKeyId(), e.params());
                return TaskResult.ok(e.envelopeId(), "answered");
            }
            if (e.taskType().equals(Senses.TASK)) {
                try {
                    return TaskResult.ok(e.envelopeId(), senses.asked(e.personId(), e.machineId(), e.params()).toString(), 0);
                } catch (IOException wrong) { // why is for whoever runs this machine, as with every device
                    return TaskResult.fail(e.envelopeId(), "this device cannot be lent now");
                }
            }
            if (e.taskType().equals(FETCH)) {
                var w = way.get();
                if (w == null) throw new IllegalArgumentException("this machine keeps nothing, or its disk is not there now");
                return TaskResult.ok(e.envelopeId(), w.to(e.personId(), false, e.params().containsKey("removes")), 0);
            }
            proposals.decline(e.personId(), e.params().getOrDefault("number", ""), e.params().containsKey("signed") ? "signed" : e.params().containsKey("done") ? "done" : "");
            return TaskResult.ok(e.envelopeId(), "gone");
        } catch (IllegalArgumentException | IOException wrong) {
            return TaskResult.fail(e.envelopeId(), wrong.getMessage());
        }
    }
}
