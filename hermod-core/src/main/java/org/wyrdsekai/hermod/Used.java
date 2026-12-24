package org.wyrdsekai.hermod;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * What one machine lent under grants with limits, in sums: how much for each of them, and how many requests run now. It
 * is told to the machines that lend, when something of it changes, so that all of them count together. It says nothing of
 * what was asked, and nothing at all of what is used without a limit.
 *
 * @param version   the protocol version
 * @param houseId   the house
 * @param machineId the machine that lent it
 * @param signedAt  when this was so; a later one takes the place of an earlier
 * @param sums      one for each grant, person and day
 * @param signature by that machine, over everything above
 */
public record Used(int version, String houseId, String machineId, Instant signedAt, List<Sum> sums, byte[] signature) {

    /**
     * What one person used under one grant on one day.
     *
     * @param account    what it counts against, see {@link Allowance#account}
     * @param viaAccount the same for the grant to manage behind it; empty if there is none
     * @param personId   who used it
     * @param day        the day it is counted for
     * @param tokens     how much
     * @param running    how many requests of it run now
     */
    public record Sum(String account, String viaAccount, String personId, LocalDate day, long tokens, long running) {
        /** Checks that nothing is missing. */
        public Sum {
            Protocol.need(account, "account");
            Protocol.need(viaAccount, "viaAccount");
            Protocol.need(personId, "personId");
            Protocol.need(day, "day");
            if (tokens < 0 || running < 0) throw new IllegalArgumentException("less than nothing was used");
        }
    }

    /** Checks that nothing is missing, and copies the list. */
    public Used {
        Protocol.need(houseId, "houseId");
        Protocol.need(machineId, "machineId");
        Protocol.need(signature, "signature");
        signedAt = Protocol.moment(signedAt);
        sums = List.copyOf(Protocol.need(sums, "sums"));
    }

    /**
     * Sign it.
     *
     * @param houseId    the house
     * @param machineKey this machine's key
     * @param at         the current time, later than in the last one
     * @param sums       what was used here
     * @return the signed sums
     */
    public static Used sign(String houseId, SigningKey machineKey, Instant at, List<Sum> sums) {
        var draft = new Used(Protocol.VERSION, houseId, machineKey.id(), at, sums, new byte[0]);
        return new Used(draft.version, houseId, machineKey.id(), at, sums, machineKey.sign(draft.signedBytes()));
    }

    /**
     * The bytes the signature covers: everything but the signature (PROTOCOL.md §4).
     *
     * @return the bytes
     */
    public byte[] signedBytes() {
        var b = new SignedBytes("used").number(version).text(houseId).text(machineId).moment(signedAt).count(sums.size());
        for (var s : sums) b.text(s.account()).text(s.viaAccount()).text(s.personId()).text(s.day().toString()).number(s.tokens()).number(s.running());
        return b.done();
    }
}
