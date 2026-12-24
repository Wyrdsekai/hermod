package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * The AMD graphics of a Windows machine, as Windows counts them for everybody who asks: how hard a chip works and how
 * much memory it has in use. Two programs of Windows itself tell it, and nothing has to be installed: the registry
 * says which adapters there are and how much memory each has, and the counters that the Task Manager shows say what
 * is in use now. Which program uses a chip is not asked: what is lent is the chip, as on Linux.
 *
 * <p>The counters are asked for by their English names, so on a Windows in another language nothing is found, and
 * the machine then shows no such chip. One look takes a little over a second, the time of one sample.</p>
 */
final class AmdOnWindows {

    private static final long MEGABYTE = 1 << 20;
    private static final Pattern VALUE = Pattern.compile("^\\s+(\\S+)\\s+REG_\\S+\\s+(.*)$");
    private static final Pattern ENGINE = Pattern.compile("GPU Engine\\(pid_\\d+_luid_0x([0-9A-Fa-f]+)_0x([0-9A-Fa-f]+)_phys_\\d+_eng_\\d+_engtype_([^)]*)\\)\\\\Utilization Percentage");
    private static final Pattern MEMORY = Pattern.compile("GPU Adapter Memory\\(luid_0x([0-9A-Fa-f]+)_0x([0-9A-Fa-f]+)_phys_\\d+\\)\\\\(Dedicated|Shared) Usage");

    private final Nvidia.Run run;
    private final String system;

    /**
     * @param run    runs a program of the machine and gives what it says; nothing where it is not there
     * @param system where Windows keeps its own programs, such as {@code C:\Windows\System32}
     */
    AmdOnWindows(Nvidia.Run run, String system) {
        this.run = run;
        this.system = system;
    }

    static AmdOnWindows here() { return new AmdOnWindows(Nvidia::run, System.getenv().getOrDefault("SystemRoot", "C:\\Windows") + "\\System32"); }

    /** What the registry says of one adapter. */
    private record Adapter(long luid, String device, String name, long own, long shared) {}

    /** Every one that Windows counts now. Their numbers begin after those of the others. */
    List<Cards.Card> look(int firstNumber) throws IOException {
        var adapters = adapters(run.run(List.of(system + "\\reg.exe", "query", "HKLM\\SOFTWARE\\Microsoft\\DirectX", "/s")));
        if (adapters.isEmpty()) return List.of();
        var said = run.run(List.of(system + "\\typeperf.exe", "\\GPU Engine(*)\\Utilization Percentage", "\\GPU Adapter Memory(*)\\Dedicated Usage", "\\GPU Adapter Memory(*)\\Shared Usage", "-sc", "1"));
        var names = new ArrayList<String>();
        var values = new ArrayList<String>();
        for (var line : said.lines().filter(l -> l.startsWith("\"")).toList()) {
            var cells = cells(line);
            if (names.isEmpty()) names.addAll(cells); else if (values.isEmpty()) values.addAll(cells);
        }
        if (names.isEmpty() || names.size() != values.size()) return List.of(); // the counters are not there, or are called otherwise in this language
        var dedicated = new TreeMap<Long, Long>();
        var shared = new TreeMap<Long, Long>();
        var works = new TreeMap<Long, Map<String, Double>>(); // by adapter, and by what kind of work: drawing, computing, video
        for (int i = 1; i < names.size(); i++) {
            double v;
            try { v = Double.parseDouble(values.get(i).trim()); } catch (NumberFormatException e) { continue; } // a counter that has just gone says nothing
            var m = MEMORY.matcher(names.get(i));
            if (m.find()) {
                (m.group(3).equals("Dedicated") ? dedicated : shared).merge(luid(m.group(1), m.group(2)), (long) v, Long::sum);
                continue;
            }
            var e = ENGINE.matcher(names.get(i));
            if (e.find()) works.computeIfAbsent(luid(e.group(1), e.group(2)), k -> new LinkedHashMap<>()).merge(e.group(3), v, Double::sum);
        }
        var all = new ArrayList<Cards.Card>();
        var counted = new TreeMap<String, Integer>();
        for (var a : adapters) {
            // An adapter gets another number of its own each time the machine starts, and the registry remembers those of
            // earlier times. Only the one that is counted now is there.
            if (!dedicated.containsKey(a.luid()) && !shared.containsKey(a.luid())) continue;
            // A chip in the processor works in the memory of the machine, and what it has of its own is a part set aside.
            boolean inside = a.own() < a.shared();
            long total = inside ? a.own() + a.shared() : a.own();
            long used = dedicated.getOrDefault(a.luid(), 0L) + (inside ? shared.getOrDefault(a.luid(), 0L) : 0);
            // As the Task Manager says it: of the kinds of work, the one that keeps it busiest.
            double use = works.getOrDefault(a.luid(), Map.of()).values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
            int nth = counted.merge(a.device(), 1, Integer::sum) - 1;
            all.add(new Cards.Card("AMD-" + a.device() + "-" + nth, firstNumber + all.size(), a.name(), total / MEGABYTE, used / MEGABYTE, (int) Math.min(100, Math.round(use)), "windows", false, List.of()));
        }
        return all;
    }

    private static long luid(String high, String low) { return Long.parseUnsignedLong(high, 16) << 32 | Long.parseUnsignedLong(low, 16); }

    /** The adapters of AMD that the registry knows, in the order that it has them. */
    private static List<Adapter> adapters(String registry) {
        var all = new ArrayList<Adapter>();
        var now = new TreeMap<String, String>();
        for (var line : (registry + "\nHKEY_end").lines().toList()) {
            if (line.startsWith("HKEY_")) {
                if (now.getOrDefault("VendorId", "").equalsIgnoreCase("0x1002") && now.containsKey("AdapterLuid")) {
                    var name = now.getOrDefault("Description", "AMD graphics").replace("(TM)", "").replace("(R)", "").replaceFirst("^AMD ", "").replaceAll("\\s+", " ").strip();
                    all.add(new Adapter(number(now.get("AdapterLuid")), now.getOrDefault("DeviceId", "0x0").replaceFirst("^0x", "").toLowerCase(Locale.ROOT), name, number(now.get("DedicatedVideoMemory")), number(now.get("SharedSystemMemory"))));
                }
                now.clear();
                continue;
            }
            var m = VALUE.matcher(line);
            if (m.matches()) now.put(m.group(1), m.group(2).strip());
        }
        return all;
    }

    private static long number(String hex) {
        try { return hex == null ? 0 : Long.parseUnsignedLong(hex.replaceFirst("^0x", ""), 16); } catch (NumberFormatException e) { return 0; }
    }

    /** One line of what typeperf prints: cells in quotes, with commas between them, and a comma may stand inside a name. */
    private static List<String> cells(String line) {
        var out = new ArrayList<String>();
        var m = Pattern.compile("\"([^\"]*)\"").matcher(line);
        while (m.find()) out.add(m.group(1));
        return out;
    }
}
