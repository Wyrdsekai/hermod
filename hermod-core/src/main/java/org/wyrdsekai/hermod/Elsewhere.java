package org.wyrdsekai.hermod;

import java.time.LocalDate;

/**
 * What was used at the other machines. A limit holds over everything that its grant covers: one for a single machine is
 * that machine's, and one for every model of the house is the whole house's. So a door adds up what the others have told.
 */
public interface Elsewhere {

    /** A door that hears of no others, such as the only one of its house. */
    Elsewhere NOTHING = new Elsewhere() {
        @Override public long tokens(String account, String personId, LocalDate day, String ownerId) { return 0; }
        @Override public long tokensVia(String account, LocalDate day, String ownerId) { return 0; }
        @Override public long running(String account, String personId, String ownerId) { return 0; }
        @Override public long runningVia(String account, String ownerId) { return 0; }
        @Override public boolean isCutOff() { return false; }
    };

    /**
     * The tokens counted for a day under one grant, at the other machines.
     *
     * @param account  what it counts against, see {@link Allowance#account}
     * @param personId only what this person used; empty for everybody it is for
     * @param day      the day
     * @param ownerId  whose grant it is: only their machines are asked, because only those lend what is theirs
     * @return the sum
     */
    long tokens(String account, String personId, LocalDate day, String ownerId);

    /**
     * The same for everything that was given by virtue of one grant to manage.
     *
     * @param account what it counts against, see {@link Allowance#viaAccount}
     * @param day     the day
     * @param ownerId whose grant it is
     * @return the sum
     */
    long tokensVia(String account, LocalDate day, String ownerId);

    /**
     * The requests that run now under one grant, at the other machines.
     *
     * @param account  what it counts against
     * @param personId only those of this person; empty for everybody it is for
     * @param ownerId  whose grant it is
     * @return how many
     */
    long running(String account, String personId, String ownerId);

    /**
     * The same for everything that was given by virtue of one grant to manage.
     *
     * @param account what it counts against
     * @param ownerId whose grant it is
     * @return how many
     */
    long runningVia(String account, String ownerId);

    /**
     * Whether this machine hears none of the others now, so that nobody can say what was used there since. Then it gives
     * a tenth of what a day has: nobody is left with nothing, and nobody gets the whole of it at each machine.
     *
     * @return true if it is alone
     */
    boolean isCutOff();
}
