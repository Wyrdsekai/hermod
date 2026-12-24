package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** The graphics cards of this machine, of whichever maker, and what runs on them. */
interface Cards {

    /** @param name the program's name, to be compared with the known model servers and then forgotten */
    record Process(Noticing.Kind kind, long megabytes, String name) {}

    /**
     * A card as it is now.
     *
     * @param id       fixed for ever, unlike the number, which changes when a card is added or taken out
     * @param use      how hard it works, in percent
     * @param tellsWho whether the processes on it are known; where they are not, there is only how much is in use in all
     */
    record Card(String id, int number, String name, long megabytes, long usedMegabytes, int use, String driver, boolean tellsWho, List<Process> processes) {
        /** What is held for drawing; everything that is in use, where nobody tells what for. */
        long drawing() { return tellsWho ? processes.stream().filter(p -> p.kind() == Noticing.Kind.DRAWS).mapToLong(Process::megabytes).sum() : usedMegabytes; }

        boolean isCalled(String typed) { return id.equals(typed) || Integer.toString(number).equals(typed); }
    }

    /** Every card, now. None where there is none that this knows. */
    List<Card> look() throws IOException;

    /** With the real tools of this machine. */
    static Cards here() {
        var nvidia = Nvidia.here();
        var amd = Amd.here();
        var apple = new Apple(Nvidia::run);
        var counted = AmdOnWindows.here();
        boolean mac = System.getProperty("os.name", "").startsWith("Mac");
        boolean windows = System.getProperty("os.name", "").startsWith("Windows");
        return () -> {
            if (mac) return apple.look(0);
            var all = new ArrayList<>(nvidia.look());
            int next = all.stream().mapToInt(Card::number).max().orElse(-1) + 1;
            all.addAll(windows ? counted.look(next) : amd.look(next));
            return all;
        };
    }
}
