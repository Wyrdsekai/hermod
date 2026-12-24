package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Carries nothing, and remembers what it was told, at the machine that lends and at the one that borrows. */
final class PretendCarrier implements Devices.Carrier {

    /** The port at which the device answers on the lending machine, as a real carrier would say it. */
    static final int AT = 3240;

    final List<String> said = Collections.synchronizedList(new ArrayList<>());
    /** Where the way ends at the borrowing machine, and what it was told there, the last time. */
    volatile Path socket;
    volatile Map<String, String> told;
    /** What the person who borrows allowed at their machine, the last time. */
    volatile Map<String, String> allowed;
    /** The devices that it was asked what is left of a loan before, in turn; and whether that fails. */
    final List<String> leftOver = Collections.synchronizedList(new ArrayList<>());
    volatile boolean leftOverFails;
    /** The sockets of the loans that it was told to give up, in turn. */
    final List<Path> givenUp = Collections.synchronizedList(new ArrayList<>());
    /** What it fails at: "lend", "take back", "borrow" or "give up"; nothing when empty. */
    volatile String fails = "";
    /** What it refuses with when it is asked to lend, in its own words, where it is not null. */
    volatile RuntimeException lendRefuses;
    /** What it says when it lends. */
    volatile Devices.Carrier.Lent lends = Devices.Carrier.Lent.atPort(AT, false, Map.of("bus", "1-1"));
    /** Each of these holds that step until it is let go, when it is not null; and the other is let go when the step is reached. */
    volatile CountDownLatch holdsLend, holdsTakeBack, holdsBorrow, holdsGiveUp;
    final CountDownLatch lendReached = new CountDownLatch(1), takeBackReached = new CountDownLatch(1), borrowReached = new CountDownLatch(1), giveUpReached = new CountDownLatch(1);

    private static void hold(CountDownLatch reached, CountDownLatch holds) {
        reached.countDown();
        if (holds == null) return;
        try { holds.await(30, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    @Override public Devices.Carrier.Lent lend(Home.SharedDevice device) throws IOException {
        said.add("lend " + device.name());
        hold(lendReached, holdsLend);
        if (fails.equals("lend")) throw new IOException("it does not do that now");
        if (lendRefuses != null) throw lendRefuses;
        return lends;
    }

    @Override public void takeBack(Home.SharedDevice device) {
        said.add("take back " + device.name());
        hold(takeBackReached, holdsTakeBack);
        said.add("taken back " + device.name());
        if (fails.equals("take back")) throw new IllegalStateException("it does not do that now");
    }

    @Override public void borrow(String what, Path socket, Map<String, String> told, Map<String, String> allowed) throws IOException {
        this.socket = socket;
        this.told = told;
        this.allowed = allowed;
        said.add("borrow " + what);
        hold(borrowReached, holdsBorrow);
        if (fails.equals("borrow")) throw new IOException("it does not do that now");
    }

    @Override public void giveUp(String what, Path socket) {
        givenUp.add(socket);
        said.add("give up " + what);
        hold(giveUpReached, holdsGiveUp);
        said.add("given up " + what);
        if (fails.equals("give up")) throw new IllegalStateException("it does not do that now");
    }

    @Override public void leftOver(Home.SharedDevice device) {
        leftOver.add(device.name());
        if (leftOverFails) throw new IllegalStateException("it does not do that now");
    }

    /** How often it was told something that begins so. */
    long times(String what) { synchronized (said) { return said.stream().filter(s -> s.startsWith(what)).count(); } }
}
