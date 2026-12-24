package org.wyrdsekai.hermod;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A request: one task, for one machine, signed twice. The person's key says who asks, and the machine's key says where
 * the request came from. It is good at no other machine, and only once.
 *
 * @param version          the protocol version
 * @param houseId          the house
 * @param envelopeId       this request's own id, random. The same task sent to another door is another request.
 * @param personId         who asks
 * @param personKeyId      which of their keys signed
 * @param machineId        the machine it comes from
 * @param targetId         the machine it is for
 * @param offerId          which of that machine's offers it wants
 * @param taskType         what to do
 * @param dataDomain       private data it touches, named as {@link PrivateData} does, or {@code "none"}
 * @param dataAccess       what it does with that: {@code "read"}, {@code "write"}, or {@code "none"}
 * @param params           what the work needs. Small values only: hermod carries requests, not files.
 * @param tokenBudget      the most it may use
 * @param signedAt         when, to the millisecond
 * @param expiresAt        after this it must be refused; at most two minutes later
 * @param proof            records that the machine may not have heard of yet. Each proves itself.
 * @param personSignature  the person's signature
 * @param machineSignature the machine's signature, which also covers the person's
 */
public record TaskEnvelope(int version, String houseId, String envelopeId, String personId, String personKeyId, String machineId,
                           String targetId, String offerId, String taskType, String dataDomain, String dataAccess, Map<String, String> params,
                           long tokenBudget, Instant signedAt, Instant expiresAt, List<HouseRecord> proof,
                           byte[] personSignature, byte[] machineSignature) {

    /** Checks that nothing is missing, and puts the parameters in order. */
    public TaskEnvelope {
        Protocol.need(houseId, "houseId");
        if (!Keys.isRandomId(envelopeId)) throw new IllegalArgumentException("a request needs a 128-bit id");
        Protocol.need(personId, "personId");
        Protocol.need(personKeyId, "personKeyId");
        Protocol.need(machineId, "machineId");
        Protocol.need(targetId, "targetId");
        Protocol.need(offerId, "offerId");
        Protocol.need(taskType, "taskType");
        if (Task.NONE.equals(dataDomain)) {
            if (!Task.NONE.equals(dataAccess)) throw new IllegalArgumentException("a request that does something with no data");
        } else {
            PrivateData.parse(dataDomain);
            if (!RecordBody.Grant.READ.equals(dataAccess) && !RecordBody.Grant.WRITE.equals(dataAccess)) throw new IllegalArgumentException("data is read or written");
        }
        proof = List.copyOf(Protocol.need(proof, "proof"));
        if (proof.size() > Protocol.MOST_PROOF) throw new IllegalArgumentException("too much proof");
        Protocol.need(personSignature, "personSignature");
        Protocol.need(machineSignature, "machineSignature");
        if (tokenBudget < 0) throw new IllegalArgumentException("a budget below zero");
        signedAt = Protocol.moment(signedAt);
        expiresAt = Protocol.moment(expiresAt);
        var copy = new TreeMap<String, String>();
        Protocol.need(params, "params").forEach((k, v) -> copy.put(k, Protocol.need(v, k)));
        params = Collections.unmodifiableMap(copy);
    }

    /**
     * Address a task to one offer of one machine, and sign it.
     *
     * @param task      the task
     * @param houseId   the house
     * @param personId  who asks
     * @param person    one of their keys
     * @param machine   this machine's key
     * @param targetId  the machine it is for
     * @param offerId   the offer it wants
     * @param now       the current time
     * @return the signed request
     */
    public static TaskEnvelope seal(Task task, String houseId, String personId, Signs person, SigningKey machine,
                                    String targetId, String offerId, Instant now) {
        var draft = new TaskEnvelope(Protocol.VERSION, houseId, Keys.randomId(), personId, person.id(), machine.id(), targetId, offerId,
            task.taskType(), task.dataDomain(), task.dataAccess(), task.params(), task.tokenBudget(), now, now.plus(task.lives()), task.proof(),
            new byte[0], new byte[0]);
        var byPerson = draft.signed(person.sign(draft.personBytes()), new byte[0]);
        return byPerson.signed(byPerson.personSignature, machine.sign(byPerson.machineBytes()));
    }

    private TaskEnvelope signed(byte[] byPerson, byte[] byMachine) {
        return new TaskEnvelope(version, houseId, envelopeId, personId, personKeyId, machineId, targetId, offerId, taskType, dataDomain,
            dataAccess, params, tokenBudget, signedAt, expiresAt, proof, byPerson, byMachine);
    }

    /**
     * The bytes the person signs (PROTOCOL.md §4).
     *
     * @return those bytes
     */
    public byte[] personBytes() { return fields("request by a person").done(); }

    /**
     * The bytes the machine signs: the same fields, and the person's signature.
     *
     * @return those bytes
     */
    public byte[] machineBytes() { return fields("request from a machine").bytes(personSignature).done(); }

    /**
     * The fingerprint of this exact request, with every field and both signatures. An answer carries it.
     *
     * @return 64 hex digits
     */
    public String mark() {
        return Keys.hex(Keys.sha256(fields("request").bytes(personSignature).bytes(machineSignature).done()));
    }

    private SignedBytes fields(String kindOfThing) {
        var b = new SignedBytes(kindOfThing).number(version).text(houseId).text(envelopeId).text(personId).text(personKeyId)
            .text(machineId).text(targetId).text(offerId).text(taskType).text(dataDomain).text(dataAccess).count(params.size());
        params.forEach((name, value) -> b.text(name).hashOf(value));
        return b.number(tokenBudget).moment(signedAt).moment(expiresAt).texts(proof.stream().map(HouseRecord::mark).toList());
    }
}
