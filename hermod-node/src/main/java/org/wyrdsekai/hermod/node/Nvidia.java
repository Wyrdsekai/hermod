package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** The NVIDIA cards of this machine and what runs on them, as {@code nvidia-smi} tells it. It needs no rights of its own. */
final class Nvidia implements Cards {

    /** Runs a command and returns what it printed. */
    interface Run { String run(List<String> command) throws IOException; }

    private final Run run;

    Nvidia(Run run) { this.run = run; }

    /** With the real tool. */
    static Nvidia here() { return new Nvidia(Nvidia::run); }

    /** None when there is no such tool here. */
    @Override
    public List<Card> look() throws IOException {
        var cards = new ArrayList<Card>();
        for (var line : run.run(List.of("nvidia-smi", "--query-gpu=index,uuid,name,memory.total,memory.used,utilization.gpu,driver_version", "--format=csv,noheader,nounits")).lines().toList()) {
            var f = line.split(", *");
            if (f.length < 7) continue;
            cards.add(new Card(f[1].trim(), (int) number(f[0]), f[2].trim().replaceFirst("^NVIDIA ", ""), number(f[3]), number(f[4]), (int) number(f[5]), f[6].trim(), true, List.of()));
        }
        if (cards.isEmpty()) return cards;
        var all = String.join(",", cards.stream().map(c -> Integer.toString(c.number())).toList()); // it shows four unless it is told which
        var processes = processes(run.run(List.of("nvidia-smi", "pmon", "-c", "1", "-s", "um", "-i", all)));
        return cards.stream().map(c -> new Card(c.id(), c.number(), c.name(), c.megabytes(), c.usedMegabytes(), c.use(), c.driver(), true, processes.getOrDefault(c.number(), List.of()))).toList();
    }

    /** The columns differ from one driver to the next, so they are found by their names. */
    static Map<Integer, List<Process>> processes(String text) throws IOException {
        var found = new HashMap<Integer, List<Process>>();
        List<String> names = null;
        for (var line : text.lines().toList()) {
            var f = List.of(line.replaceFirst("^# *", "").trim().split("\\s+"));
            if (line.startsWith("#")) {
                if (names == null && f.contains("gpu")) names = f;
                continue;
            }
            if (names == null || line.isBlank()) continue;
            int pid = names.indexOf("pid");
            int type = names.indexOf("type");
            int memory = names.indexOf("fb");
            int command = names.indexOf("command");
            if (pid < 0 || type < 0 || memory < 0 || command < 0) throw new IOException("nvidia-smi pmon prints something else than it did");
            if (f.size() <= memory || f.get(pid).equals("-")) continue; // nothing runs there
            var kind = f.get(type).equals("C") ? Noticing.Kind.COMPUTES : Noticing.Kind.DRAWS;
            found.computeIfAbsent((int) number(f.get(0)), g -> new ArrayList<>())
                .add(new Process(kind, number(f.get(memory)), f.size() > command ? named(String.join(" ", f.subList(command, f.size()))) : ""));
        }
        if (names == null) throw new IOException("nvidia-smi pmon prints something else than it did");
        return found;
    }

    /** Windows gives the whole path of a program, and its ending; a program is known by its name as elsewhere. */
    static String named(String program) { return program.contains("\\") ? program.substring(program.lastIndexOf('\\') + 1).replaceFirst("(?i)\\.exe$", "") : program; }

    /** The tool is there and no card of its maker is, or no driver: a machine that has it from another time. A card that was shared and is not seen reads busy all the same. */
    private static final List<Integer> NO_CARD = System.getProperty("os.name", "").startsWith("Windows") ? List.of(4, 6, 9) : List.of(6, 9); // on Windows it tells a service that it may not, where there is nothing

    private static long number(String s) {
        try { return Long.parseLong(s.trim()); } catch (NumberFormatException e) { return 0; } // "-" and "[N/A]" mean nothing
    }

    static String run(List<String> command) throws IOException {
        Tool p;
        try { p = new Tool(new ProcessBuilder(command).redirectErrorStream(false).redirectError(ProcessBuilder.Redirect.DISCARD).start()); }
        catch (IOException notThere) { return ""; }
        return p.read(command.get(0).equals("nvidia-smi") ? NO_CARD : List.of());
    }

    /** A tool that hangs, as this one does when a driver is in trouble, must not take the program with it. */
    private record Tool(java.lang.Process p) {
        /** @param nothing the ways of ending that mean there is nothing to tell of, and are no failure */
        String read(List<Integer> nothing) throws IOException {
            var out = CompletableFuture.supplyAsync(() -> {
                try { return new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8); } catch (IOException e) { return ""; }
            });
            try {
                var text = out.get(10, TimeUnit.SECONDS);
                if (!p.waitFor(5, TimeUnit.SECONDS)) throw new IOException("it did not answer");
                if (nothing.contains(p.exitValue())) return "";
                if (p.exitValue() != 0) throw new IOException("it ended with " + p.exitValue());
                return text;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
                throw new IOException("it did not answer");
            } finally {
                p.destroyForcibly();
            }
        }
    }
}
