package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The AMD graphics of this machine, as the Linux kernel tells of them to everybody: how hard a chip works and how much
 * memory it has in use. Which program does that, the kernel tells only to root, and this is not.
 */
final class Amd {

    private static final long MEGABYTE = 1 << 20;

    private final Path sys;
    private final Path processor;
    private final List<Path> names;

    /**
     * @param sys       {@code /sys}
     * @param processor {@code /proc/cpuinfo}, which names the graphics that a processor has in it
     * @param names     where a list of PCI names may be
     */
    Amd(Path sys, Path processor, List<Path> names) {
        this.sys = sys;
        this.processor = processor;
        this.names = names;
    }

    static Amd here() { return new Amd(Path.of("/sys"), Path.of("/proc/cpuinfo"), List.of(Path.of("/usr/share/misc/pci.ids"), Path.of("/usr/share/hwdata/pci.ids"))); }

    /** Every one that this can read, now. Their numbers begin after those of the others. */
    List<Cards.Card> look(int firstNumber) throws IOException {
        var all = new ArrayList<Cards.Card>();
        List<Path> dirs;
        try (var s = Files.list(sys.resolve("class/drm"))) { dirs = s.filter(d -> d.getFileName().toString().matches("card[0-9]+")).sorted().toList(); } catch (IOException none) { return all; }
        for (var d : dirs) {
            var at = d.resolve("device");
            if (!read(at, "vendor").equals("0x1002") || read(at, "gpu_busy_percent").isEmpty()) continue;
            var slot = Pattern.compile("PCI_SLOT_NAME=(\\S+)").matcher(read(at, "uevent"));
            var device = read(at, "device").replaceFirst("^0x", "");
            long own = number(at, "mem_info_vram_total");
            long shared = number(at, "mem_info_gtt_total");
            // A chip in the processor works in the memory of the machine, and what it has of its own is a small part set aside.
            var inside = inProcessor().filter(n -> own < shared);
            long total = inside.isPresent() ? own + shared : own;
            long used = number(at, "mem_info_vram_used") + (inside.isPresent() ? number(at, "mem_info_gtt_used") : 0);
            all.add(new Cards.Card("AMD-" + device + "-" + (slot.find() ? slot.group(1) : d.getFileName().toString()), firstNumber + all.size(), inside.orElseGet(() -> listed(device)), total / MEGABYTE, used / MEGABYTE,
                (int) number(at, "gpu_busy_percent"), "amdgpu", false, List.of()));
        }
        return all;
    }

    /** "AMD RYZEN AI MAX+ 395 w/ Radeon 8060S" has a Radeon 8060S in it. */
    private Optional<String> inProcessor() {
        try (var s = Files.lines(processor)) {
            return s.filter(l -> l.startsWith("model name")).findFirst().map(l -> Pattern.compile("w/ (Radeon.*)").matcher(l)).filter(java.util.regex.Matcher::find).map(m -> m.group(1).strip());
        } catch (IOException | java.io.UncheckedIOException e) {
            return Optional.empty();
        }
    }

    private String listed(String device) {
        for (var file : names) {
            try (var s = Files.lines(file)) {
                var theirs = s.dropWhile(l -> !l.startsWith("1002 ")).skip(1).takeWhile(l -> l.startsWith("\t") || l.startsWith("#")).filter(l -> l.startsWith("\t" + device + " ")).findFirst();
                if (theirs.isPresent()) { // "Navi 31 [Radeon RX 7900 XT/7900 XTX]": people know it by what is in the brackets
                    var m = Pattern.compile("\\[(.+)]").matcher(theirs.get());
                    return m.find() ? m.group(1) : theirs.get().strip().substring(device.length()).strip();
                }
            } catch (IOException | java.io.UncheckedIOException e) { /* the next */ }
        }
        return "AMD graphics " + device;
    }

    private static String read(Path dir, String name) {
        try { return Files.readString(dir.resolve(name)).strip(); } catch (IOException e) { return ""; }
    }

    private static long number(Path dir, String name) throws IOException {
        try { return Long.parseLong(read(dir, name)); } catch (NumberFormatException e) { throw new IOException("the kernel does not tell " + name + " of a card"); }
    }
}
