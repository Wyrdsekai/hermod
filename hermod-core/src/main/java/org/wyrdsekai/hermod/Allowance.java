package org.wyrdsekai.hermod;

import java.time.LocalDate;

/**
 * One grant that allows somebody something now. Each stands by itself, with its own limits; a request is counted
 * against one of them.
 *
 * @param grantId    the grant's id
 * @param account    what is used under it is counted under this name, which stays the same when the grant is renewed
 * @param grant      what it says
 * @param viaAccount when a manager signed it, the same for the grant that lets them manage; empty when the owner signed it
 * @param via        what that one says, or null. Its limits are for everything that was given under it.
 * @param open       whether this is one of its hours
 * @param day        the day a use of it is counted for now: today in the house, or the day before in hours that began before
 *                   midnight
 */
public record Allowance(String grantId, String account, RecordBody.Grant grant, String viaAccount, RecordBody.Grant via, boolean open, LocalDate day) {}
