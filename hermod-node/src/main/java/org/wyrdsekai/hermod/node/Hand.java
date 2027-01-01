package org.wyrdsekai.hermod.node;

import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.TaskExecutor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * What may be asked of a machine about itself: how it is, and to keep its cards for the house. It is an offer like any
 * other, of kind {@code service} and named {@code hand}, so whether somebody may ask is a matter of grants. A fixed set
 * of questions with checked answers; nothing that is sent here is ever run.
 */
final class Hand implements TaskExecutor {

    static final String WHAT = "hand";
    static final String LOOK = "hermod.look";
    static final String MINE = "hermod.mine";
    /** Who keeps how much here: for whoever manages what it lends. */
    static final String KEPT = "hermod.kept";
    /** To wake another machine, in the networks that this one is in. */
    static final String WAKE = "hermod.wake";
    /** Which updates wait for it. */
    static final String UPDATES = "hermod.updates";
    /** The Hermod software version, not the protocol version. */
    static final String VERSION = "hermod.version";

    private final Lending cards;
    private final Cards graphics;
    private final Path disk;

    private final java.util.function.UnaryOperator<String> kept;
    /** What became of it when the house last asked this machine to bring itself up to date or to start again; empty where it never was. */
    volatile java.util.function.Supplier<String> asked = () -> "";
    /** What looks at the packages without changing anything. */
    volatile Nvidia.Run pretends = Nvidia::run;

    Hand(Lending cards, Cards graphics, Path disk, java.util.function.UnaryOperator<String> kept) {
        this.kept = kept;
        this.cards = cards;
        this.graphics = graphics;
        this.disk = disk;
    }

    static Offer offer(MachineDirectory files) throws IOException { return files.offer(Offer.SERVICE, WHAT); }

    @Override
    public boolean handles(String taskType) { return QUESTIONS.contains(taskType); }

    @Override
    public TaskResult execute(Job j) {
        try {
            return TaskResult.ok(j.request().envelopeId(), switch (j.request().taskType()) { case LOOK -> look(); case KEPT -> kept.apply(j.request().personId()); case UPDATES -> updates(); case VERSION -> Kind.VERSION; case WAKE -> wake(j.request().params().getOrDefault("addresses", "")); default -> mine(j.request().params()) + stays(j.request().params()); });
        } catch (IllegalArgumentException e) {
            return TaskResult.fail(j.request().envelopeId(), e.getMessage());
        }
    }

    /** Which updates wait, and what became of it when the house last asked the machine to do something about them. */
    String updates() {
        var waits = Updates.here(pretends, Path.of("/"), java.time.Instant.now());
        var last = asked.get();
        return last.isEmpty() ? waits : waits + "; " + last;
    }

    static String wake(String addresses) {
        var all = Waking.addresses(addresses);
        try { Waking.wake(all); } catch (IOException e) { throw new IllegalArgumentException("it could not be sent: " + e.getMessage()); }
        return "sent";
    }

    /**
     * What a release from elsewhere does not lift: that somebody at this machine itself said that it is theirs. It is said
     * whether this machine lends a camera or none, or the answer would tell that there is one.
     */
    private String stays(Map<String, String> params) {
        return params.containsKey("release") && cards.isMineHere() ? "\nBut somebody at that machine itself said that it is theirs, and that holds for a camera or a microphone, if it lends one, until the same account or root releases it there" : "";
    }

    /** "mine" for a while, or the end of it. */
    String mine(Map<String, String> params) {
        var card = params.getOrDefault("card", Lending.ALL);
        if (params.containsKey("release")) {
            cards.release(card);
            return "released. What its graphics cards do for the house begins again when they have been quiet for a minute";
        }
        long minutes;
        try { minutes = Long.parseLong(params.getOrDefault("minutes", Long.toString(Lending.MINE_LASTS.toMinutes()))); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("for how long, in minutes"); }
        if (minutes < 1 || minutes > Duration.ofDays(31).toMinutes()) throw new IllegalArgumentException("from a minute to a month");
        cards.mine(card, Duration.ofMinutes(minutes));
        long still = cards.stillRunning();
        return "yours for " + (minutes % 60 == 0 ? span(Duration.ofMinutes(minutes)) : minutes + " minutes")
            + (still < 0 ? "" : "; somebody's work on it has up to " + still + " seconds to finish, and nothing new begins");
    }

    /**
     * How many threads the machine has: not how many this service may use, which is one, by its own unit. The load
     * is the whole machine's, and is to be read against the whole machine.
     */
    static int threads() {
        var all = read("/proc/cpuinfo").map(c -> (int) c.lines().filter(l -> l.startsWith("processor")).count()).orElse(0);
        return all > 0 ? all : Runtime.getRuntime().availableProcessors();
    }

    /** For how many seconds a Mac has been up; nothing where that cannot be asked. */
    private static long upOnAMac() {
        try {
            var p = new ProcessBuilder("/usr/sbin/sysctl", "-n", "kern.boottime").redirectErrorStream(true).start();
            var said = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) { p.destroyForcibly(); return -1; }
            var m = java.util.regex.Pattern.compile("sec = ([0-9]+)").matcher(said);
            return m.find() ? java.time.Instant.now().getEpochSecond() - Long.parseLong(m.group(1)) : -1;
        } catch (IOException | RuntimeException e) {
            return -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    /** How the machine is: up since, load, memory, which kind of hermod it has, disk, cards. Sizes and numbers, no names of what runs. */
    String look() {
        var out = new StringBuilder();
        read("/proc/uptime").ifPresent(u -> out.append("up       ").append(span(Duration.ofSeconds((long) Double.parseDouble(u.split(" ")[0])))).append('\n'));
        read("/proc/loadavg").ifPresent(l -> out.append("load     ").append(l.split(" ")[0]).append(" on ").append(threads()).append(" threads\n"));
        read("/proc/meminfo").ifPresent(m -> {
            var of = m.lines().map(x -> x.split("\\s+")).filter(x -> x.length > 1).collect(Collectors.toMap(x -> x[0], x -> x[1], (a, b) -> a));
            if (of.containsKey("MemTotal:") && of.containsKey("MemAvailable:")) {
                out.append("memory   ").append(gigabytes(Long.parseLong(of.get("MemAvailable:")) * 1024)).append(" free of ").append(gigabytes(Long.parseLong(of.get("MemTotal:")) * 1024)).append('\n');
            }
        });
        if (out.isEmpty() && java.lang.management.ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) { // not Linux
            long up = upOnAMac();
            if (up > 0) out.append("up       ").append(span(Duration.ofSeconds(up))).append('\n');
            if (os.getSystemLoadAverage() >= 0) out.append(String.format(java.util.Locale.ROOT, "load     %.2f on %d threads%n", os.getSystemLoadAverage(), os.getAvailableProcessors()));
            out.append("memory   ").append(gigabytes(os.getFreeMemorySize())).append(" unused of ").append(gigabytes(os.getTotalMemorySize())).append('\n');
        }
        out.append("hermod   runs ").append(Kind.here().how).append('\n');
        try {
            var s = Files.getFileStore(disk);
            out.append("disk     ").append(gigabytes(s.getUsableSpace())).append(" free of ").append(gigabytes(s.getTotalSpace())).append('\n');
        } catch (IOException e) { /* nothing to say about it */ }
        try {
            for (var c : graphics.look()) {
                out.append("card     ").append(c.name()).append(", ").append(gigabytes(c.usedMegabytes() << 20)).append(" of ").append(gigabytes(c.megabytes() << 20)).append(" in use, working at ").append(c.use()).append("%, driver ").append(c.driver()).append('\n');
            }
        } catch (IOException e) {
            out.append("card     cannot be looked at\n");
        }
        out.append(System.getProperty("os.name", "").startsWith("Mac") ? Attached.lookOnMac(Nvidia::run) : new Attached(Path.of("/sys")).look());
        return out.toString();
    }

    private static java.util.Optional<String> read(String file) {
        try { return java.util.Optional.of(Files.readString(Path.of(file))); } catch (IOException e) { return java.util.Optional.empty(); } // not a Linux machine
    }

    static String gigabytes(long bytes) { return bytes >= 10L << 30 ? Math.round(bytes / (double) (1L << 30)) + " GB" : String.format(java.util.Locale.ROOT, "%.1f GB", bytes / (double) (1L << 30)); }

    static String span(Duration d) {
        if (d.toDays() > 0) return d.toDays() + (d.toDays() == 1 ? " day" : " days");
        if (d.toHours() > 0) return d.toHours() + (d.toHours() == 1 ? " hour" : " hours");
        return d.toMinutes() + (d.toMinutes() == 1 ? " minute" : " minutes");
    }

    private static final List<String> QUESTIONS = List.of(LOOK, MINE, KEPT, WAKE, UPDATES, VERSION);
}
