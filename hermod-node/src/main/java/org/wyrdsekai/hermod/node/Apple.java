package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The graphics of an Apple chip, as {@code ioreg} tells of it to everybody: how hard it works and how much of the
 * machine's memory it has in use, and not for which program.
 */
final class Apple {

    private final Nvidia.Run run;

    Apple(Nvidia.Run run) { this.run = run; }

    List<Cards.Card> look(int number) throws IOException {
        var text = run.run(List.of("ioreg", "-r", "-d", "1", "-w", "0", "-c", "IOAccelerator"));
        var model = Pattern.compile("\"model\" = \"([^\"]+)\"").matcher(text);
        if (!model.find()) return List.of(); // no such tool here, or a chip that it does not know
        long memory = Long.parseLong(run.run(List.of("sysctl", "-n", "hw.memsize")).strip());
        return List.of(new Cards.Card("APPLE-" + model.group(1).replace(' ', '-'), number, model.group(1), memory >> 20, of(text, "In use system memory") >> 20, (int) of(text, "Device Utilization %"), "Metal", false, List.of()));
    }

    private static long of(String text, String what) throws IOException {
        var m = Pattern.compile("\"" + Pattern.quote(what) + "\"=([0-9]+)").matcher(text);
        if (!m.find()) throw new IOException("ioreg does not tell '" + what + "'");
        return Long.parseLong(m.group(1));
    }
}
