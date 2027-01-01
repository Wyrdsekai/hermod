package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Puts hermod on a machine and takes it off, from the machine where the house was made, over the SSH that its owner has
 * already. It looks first and changes nothing, says what it found and what it will do, and asks. What is done there is in
 * {@code install.sh}, {@code firewall.sh} and {@code uninstall.sh} beside the program.
 */
final class Install {

    /** Runs a command on the machine and returns what it printed. */
    interface Shell {
        String run(String command, byte[] in) throws IOException;

        /** The same, with what is in a file typed to it. However large the file: it is passed on, and not held in memory. */
        default String run(String command, Path in) throws IOException { return run(command, Files.readAllBytes(in)); }

        /** The same as the first, for so many seconds at most, and then a {@link NoAnswer}. */
        default String run(String command, byte[] in, int seconds) throws IOException { return run(command, in); }
    }

    /** Asks the program on this machine. */
    interface Ask { JsonNode ask(String what, Map<String, String> args) throws IOException; }

    private static final String PORT = "4222";

    private final Shell there;
    private final Ask here;
    private final UnaryOperator<String> type;
    private final java.util.function.Consumer<String> say;
    private final Map<String, Shell> others;
    private final Path cache;
    private final Kind usual;
    /** Set only by the operator-driven upgrade path, after its manifest and archive have been verified. */
    private Path verifiedNative;
    private Path verifiedRuntime;
    private boolean verifiedUpgrade;

    /**
     * @param there the machine it is about
     * @param here  the program on this machine
     * @param type  shows a question and returns what the person typed; unseen when it asks for something secret
     * @param say   shows a line
     */
    Install(Shell there, Ask here, UnaryOperator<String> type, java.util.function.Consumer<String> say, Map<String, Shell> others) {
        this(there, here, type, say, others, Path.of(System.getenv().getOrDefault("XDG_CACHE_HOME", System.getProperty("user.home") + "/.cache"), "hermod"));
    }

    /** @param cache where the programs of others lie that the fetch scripts brought */
    Install(Shell there, Ask here, UnaryOperator<String> type, java.util.function.Consumer<String> say, Map<String, Shell> others, Path cache) { this(there, here, type, say, others, cache, Kind.USUAL); }

    /** @param usual which kind of hermod a machine is given where nothing is said: for the test that tries the other one */
    Install(Shell there, Ask here, UnaryOperator<String> type, java.util.function.Consumer<String> say, Map<String, Shell> others, Path cache, Kind usual) {
        this.there = there;
        this.here = here;
        this.type = type;
        this.say = say;
        this.others = others;
        this.cache = cache;
        this.usual = usual;
    }

    // ── looking ──

    /**
     * What a machine is asked. Where an install was cut off, two hermods are there, and what is said of the one that the
     * machine has is said of the one that counts, as install.sh has it: of hermod.old, unless the newer one answers after all.
     */
    static final String LOOK = """
        export LC_ALL=C
        line() { printf '%s=%s\\n' "$1" "$2"; }
        within() { # <seconds> <command> ...: an end to it by the clock, which it does not keep itself. Not every system has 'timeout'
          most=$1; shift
          "$@" & asked=$!
          ( steps=$((most * 5)); while [ $steps -gt 0 ]; do sleep 0.2; steps=$((steps - 1)); done; kill -9 $asked ) >/dev/null 2>&1 </dev/null & watch=$!
          code=0; wait $asked 2>/dev/null || code=$?
          kill $watch 2>/dev/null; wait $watch 2>/dev/null
          return $code
        }
        line system "$(uname -s)"
        line processor "$(uname -m)"
        line name "$(hostname -s 2>/dev/null || hostname)"
        line user "$(id -un)"
        line service "$([ -d /run/systemd/system ] && echo systemd; [ -x /bin/launchctl ] && echo launchd)"
        line java "$(within 20 java -version 2>&1 | sed -n 's/^[^"]*"\\([0-9]*\\).*/\\1/p' | head -n 1)"
        line root "$(sudo -n /bin/sh -c : 2>/dev/null && echo yes)"
        has=/opt/hermod
        if [ -d /opt/hermod.old ]; then within 10 /opt/hermod/bin/hermod status --end-after 10 >/dev/null 2>&1 </dev/null || { has=/opt/hermod.old; line silent yes; }; fi
        line hermod "$([ -d $has ] && echo yes)"
        line runtime "$([ -d $has/runtime ] && echo yes)"
        line kind "$(if [ -d $has/lib ]; then echo java; elif [ -f $has/bin/hermod ]; then echo native; fi)"
        line before "$(sudo -n /bin/sh -c '[ ! -f /var/run/hermod-install/ended ] || /usr/bin/tail -n 1 /var/run/hermod-install/said' 2>/dev/null | sed 's/^hermod: //')"
        line libc "$(getconf GNU_LIBC_VERSION 2>/dev/null | sed -n 's/^glibc \\([0-9]*\\.[0-9]*\\).*/\\1/p')"
        line firewall "$([ "$(uname -s)" = Darwin ] || sudo -n ufw status 2>/dev/null | sed -n 's/^Status: //p')"
        line addresses "$({ ip -o -4 addr show scope global 2>/dev/null || ifconfig 2>/dev/null | awk '/^[a-z]/ {d = $1} /inet / && $2 !~ /^(127|169\\.254)\\./ {print 0, d, "inet", $2}'; } | sed 's/: / /' | awk '{print $2 ":" $4}' | grep -vE '^(docker|br-|veth|virbr)' | tr '\\n' ' ')"
        line cards "$(for d in /sys/class/net/*; do [ -e "$d/device" ] && [ ! -d "$d/wireless" ] && cat "$d/address"; done 2>/dev/null | grep -v '^00:00:00:00:00:00$' | head -n 8 | paste -sd, -)"
        line taken "$(ss -ltnH 2>/dev/null | awk '{print $4}' | grep -E ':(4222|6222)$' | tr '\\n' ' ')"
        line free "$(df -m /opt 2>/dev/null | awk 'NR==2 {print $4}')"
        within 20 nvidia-smi --query-gpu=index,name,memory.total --format=csv,noheader 2>/dev/null | while read -r c; do line card "$c"; done
        n=$(within 20 nvidia-smi -L 2>/dev/null | grep -c '^GPU')
        for d in /sys/class/drm/card*/device; do
          [ "$(cat "$d/vendor" 2>/dev/null)" = 0x1002 ] && [ -r "$d/gpu_busy_percent" ] || continue
          line card "$n, AMD, $(sed -n 's/^model name.*w. \\(Radeon.*\\)/\\1/p' /proc/cpuinfo | head -n 1)"; n=$((n + 1))
        done
        [ "$(uname -s)" != Darwin ] || line card "0, $(sysctl -n machdep.cpu.brand_string), $(($(sysctl -n hw.memsize) / 1048576)) MiB of the machine's"
        within 20 nvidia-smi pmon -c 1 -s um 2>/dev/null | awk '$3 ~ /C/ && $2 ~ /^[0-9]+$/ {print "computes=" $1 " " $NF}' | sort -u
        true
        """;

    /** The same questions, as Windows is asked them. */
    private static final String LOOK_AT_WINDOWS = """
        function line($k, $v) { if ($v) { Write-Output "$k=$v" } }
        line system Windows
        line processor $(if ($env:PROCESSOR_ARCHITECTURE -eq "AMD64") { "x86_64" } elseif ($env:PROCESSOR_ARCHITECTURE -eq "ARM64") { "arm64" } else { $env:PROCESSOR_ARCHITECTURE })
        line name $env:COMPUTERNAME.ToLower()
        line user $env:USERNAME
        line service tasks
        $java = if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\\bin\\java.exe")) { "$env:JAVA_HOME\\bin\\java.exe" } else { (Get-Command java.exe -ErrorAction SilentlyContinue).Source }
        if ($java) { line java ((Get-Item $java).VersionInfo.ProductMajorPart) }
        line root $(if (([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { "yes" })
        $has = if (Test-Path "$env:ProgramFiles\\hermod.old") { "$env:ProgramFiles\\hermod.old" } else { "$env:ProgramFiles\\hermod" }
        line hermod $(if (Test-Path $has) { "yes" })
        line runtime $(if (Test-Path "$has\\runtime\\bin\\java.exe") { "yes" })
        $its = "$env:ProgramFiles\\hermod.install"
        if (Test-Path "$its\\ended") { line before ("$(Get-Content "$its\\said" -Encoding UTF8 -ErrorAction SilentlyContinue | Select-Object -Last 1)" -replace '^hermod: ', '') }
        line addresses ((Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.IPAddress -notlike "127.*" -and $_.IPAddress -notlike "169.254.*" } | ForEach-Object { ($_.InterfaceAlias -replace " ", "") + ":" + $_.IPAddress + "/" }) -join " ")
        line free ([int]((Get-PSDrive ($env:SystemDrive.TrimEnd(":"))).Free / 1MB))
        & nvidia-smi --query-gpu=index,name,memory.total --format=csv,noheader 2>$null | ForEach-Object { if ($LASTEXITCODE -eq 0) { line card $_ } }
        exit 0
        """;

    private boolean windows;
    /** Whether it is a Mac, as {@link #lookWhetherWindows} found it. */
    private boolean mac;

    /** The command on the other machine, as somebody who may do everything there. */
    private String hermod(String what) { return (windows ? "& \"$env:ProgramFiles\\hermod\\hermod.cmd\" " : mac ? OnAMac.HERMOD + " " : "sudo -n /usr/local/bin/hermod ") + what; }

    /** How a script is started as root there. A Mac's sudo looks for a bare name where whoever asks has their programs, and those folders are not root's. */
    private String asRoot() { return mac ? "sudo -n /bin/sh " : "sudo -n sh "; }

    /** A script for Windows. It goes in as what is typed, so nothing in it has to pass through a command line. */
    private String powershell(String script) throws IOException { return there.run("powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -Command -", script.getBytes(StandardCharsets.UTF_8)); }

    /** Each question in it has its own end; this is for what nobody foresaw, such as a disk that no longer answers. */
    private static final int LOOK_TAKES = 180;

    /** What is there. Nothing is changed. */
    Map<String, List<String>> look() throws IOException {
        var found = new TreeMap<String, List<String>>();
        String said;
        try {
            said = there.run("sh -s", LOOK.getBytes(StandardCharsets.UTF_8), LOOK_TAKES);
        } catch (NoAnswer e) {
            throw new IOException("that machine did not say within " + LOOK_TAKES + " seconds what it has, and nothing was changed", e);
        } catch (IOException noShell) { // Windows has none
            try { said = powershell(LOOK_AT_WINDOWS); } catch (IOException neither) { throw noShell; }
        }
        windows = said.lines().anyMatch("system=Windows"::equals);
        said.lines().filter(l -> l.contains("=")).forEach(l -> {
            var v = l.substring(l.indexOf('=') + 1).strip();
            if (!v.isEmpty()) found.computeIfAbsent(l.substring(0, l.indexOf('=')), k -> new ArrayList<>()).add(v);
        });
        return found;
    }

    private static String one(Map<String, List<String>> found, String what) { return found.getOrDefault(what, List.of("")).get(0); }

    private void show(Map<String, List<String>> f, boolean needsNone) {
        // Whether the machine has a Java is of interest only where hermod does not have its own there, and needs one.
        var java = needsNone || one(f, "runtime").equals("yes") ? "" : ", Java " + (one(f, "java").isEmpty() ? "none" : one(f, "java"));
        say.accept(one(f, "name") + ": " + one(f, "system") + " on " + one(f, "processor") + java + ", addresses " + one(f, "addresses"));
        say.accept("  firewall " + (one(f, "firewall").isEmpty() ? "none that this knows (ufw)" : one(f, "firewall")) + (one(f, "taken").isEmpty() ? "" : "; somebody listens on " + one(f, "taken")));
        if (one(f, "silent").equals("yes")) say.accept("  an install there is not over, or was cut off, and the hermod that it put there does not answer. This goes on without its answer");
        if (!before(f).isEmpty()) say.accept("  " + BEFORE.replace("this machine", one(f, "name")) + before(f));
        f.getOrDefault("card", List.of()).forEach(c -> say.accept("  card " + c));
        f.getOrDefault("computes", List.of()).forEach(c -> say.accept("  '" + c.substring(c.indexOf(' ') + 1) + "' computes on card " + c.substring(0, c.indexOf(' '))));
    }

    /** What scripts/build-mac-helper.sh makes, on a Mac: Hermod's own helper, which macOS is asked to allow what it guards. */
    static final String MAC_HELPER = "mac-helper.tar.gz";

    /** The kinds of machine for which scripts/fetch-java.sh makes a Java. */
    static final List<String> JAVA_FOR = List.of("linux-amd64", "linux-arm64", "darwin-arm64", "darwin-amd64", "windows-amd64");

    /** A machine's system and processor, as the files that the fetch scripts bring are named; empty where one of the two is not known here. */
    static String kind(String system, String processor) {
        var s = system.startsWith("Mac") || system.equals("Darwin") ? "darwin" : system.startsWith("Windows") ? "windows" : system.equals("Linux") ? "linux" : "";
        var p = List.of("x86_64", "amd64").contains(processor) ? "amd64" : List.of("aarch64", "arm64").contains(processor) ? "arm64" : "";
        return s.isEmpty() || p.isEmpty() ? "" : s + "-" + p;
    }

    /** In place of a file: hermod is to run on the machine's own Java, also where one was fetched or it has its own there already. */
    private static final String NONE = "none";
    /** The file that tells the install scripts so. */
    static final String THE_MACHINES = "the-machines-java";

    /** The Java that goes along: the one that was named, or the one that was fetched for machines of that kind; null where there is neither, or none is wanted. */
    private Path runtime(Map<String, List<String>> f, Map<String, String> options) {
        if (NONE.equals(options.get("runtime"))) {
            f.remove("runtime"); // what hermod has there goes, and the machine is judged by its own
            return null;
        }
        if (options.containsKey("runtime")) {
            var named = Path.of(options.get("runtime"));
            boolean zip = named.toString().endsWith(".zip");
            if (!Files.isRegularFile(named) || !named.toString().endsWith(".tar.gz") && !(zip && windows)) {
                throw new IllegalArgumentException("a Java is brought along as the file that ./scripts/fetch-java.sh makes (.tar.gz)" + (windows ? ", or as the zip that its makers give out" : "") + "; or say none, for the Java that the machine has. " + named + " is neither");
            }
            return named;
        }
        var fetched = cache.resolve("java-" + kind(one(f, "system"), one(f, "processor")) + ".tar.gz");
        return Files.isRegularFile(fetched) ? fetched : null;
    }

    /** What it takes on the disk there, in MB, with the start-up file that is made there where it could not be made here. */
    private static long megabytes(Path runtime, String kind) throws IOException {
        long bytes = 0;
        if (runtime.toString().endsWith(".zip")) {
            try (var zip = new java.util.zip.ZipFile(runtime.toFile())) { for (var e : java.util.Collections.list(zip.entries())) bytes += Math.max(0, e.getSize()); }
        } else {
            bytes = inside(runtime);
            if (!kind.equals(kind(System.getProperty("os.name", ""), System.getProperty("os.arch", "")))) bytes += 15_000_000;
        }
        return Math.max(1, Math.round(bytes / 1e6));
    }

    /** What is in a packed file, in MB. */
    static long unpacked(Path packed) throws IOException { return Math.max(1, Math.round(inside(packed) / 1e6)); }

    /** A gzip file ends with the size of what is in it. */
    private static long inside(Path packed) throws IOException {
        try (var file = new java.io.RandomAccessFile(packed.toFile(), "r")) {
            if (file.length() < 18) throw new IOException(packed + " is no packed file");
            file.seek(file.length() - 4);
            return Integer.toUnsignedLong(Integer.reverseBytes(file.readInt()));
        }
    }

    /** What will be said of the Java that it runs on, where the other things that are made are said. */
    private String onWhichJava(Map<String, List<String>> f, Path runtime, String folder, boolean none) throws IOException {
        var kind = kind(one(f, "system"), one(f, "processor"));
        if (runtime != null) return "  with a Java of its own in " + folder + ", for hermod alone, about " + megabytes(runtime, kind) + " MB. A Java that the machine has is not used and not changed";
        if (one(f, "runtime").equals("yes")) return "  the Java of its own that hermod has there already stays";
        return "  It will run on the Java " + one(f, "java") + " that " + one(f, "name") + " has" + (none ? ". One of its own that hermod may have there goes" : JAVA_FOR.contains(kind) ? ". To bring hermod a Java of its own: ./scripts/fetch-java.sh " + kind + ", then this once more" : "");
    }

    /** The same, where it is the native program and there is no Java. */
    private static String asTheNativeProgram(Map<String, List<String>> f, long megabytes) {
        return "  as one native program, about " + megabytes + " MB, which needs no Java. A Java that the machine has is not used and not changed"
            + (one(f, "runtime").equals("yes") ? ". The one that hermod has there of its own goes" : "") + (one(f, "kind").equals(Kind.NATIVE.word) ? ". It is the native program there already; --java puts the one on Java there" : "");
    }

    private static void needed(Map<String, List<String>> f, boolean bringsJava, boolean none) {
        var no = new ArrayList<String>();
        boolean mac = one(f, "system").equals("Darwin");
        boolean windows = one(f, "system").equals("Windows");
        if (!mac && !windows && !one(f, "system").equals("Linux")) no.add("it is not a Linux machine, a Mac or Windows, and this version installs only there");
        if (!List.of("x86_64", "aarch64", "arm64").contains(one(f, "processor"))) no.add("its processor is not one this knows");
        if (!mac && !windows && !one(f, "service").equals("systemd")) no.add("it has no systemd");
        var kind = kind(one(f, "system"), one(f, "processor"));
        boolean ownJava = bringsJava || one(f, "runtime").equals("yes");
        if (!ownJava && (one(f, "java").isEmpty() || Integer.parseInt(one(f, "java")) < 21)) {
            no.add("it needs Java 21 or later" + (none ? " of its own for that, and it has " + (one(f, "java").isEmpty() ? "none" : "Java " + one(f, "java")) : JAVA_FOR.contains(kind) ? ", and hermod can bring its own: ./scripts/fetch-java.sh " + kind + ", then this once more" : windows ? "; one can be brought along: --runtime <a Java for it, as the zip that its makers give out>" : ""));
        }
        if (!one(f, "root").equals("yes")) no.add(windows ? "whoever SSH reaches there is no administrator" : "sudo asks for a password there, and this cannot type it");
        int room = ownJava ? 400 : 200; // a newer one is made whole beside the older, with its Java, before it takes its place
        if (!one(f, "free").isEmpty() && Long.parseLong(one(f, "free")) < room) no.add("it has less than " + room + " MB free");
        if (!no.isEmpty()) throw new IllegalArgumentException("not on " + one(f, "name") + ": " + String.join("; ", no));
    }

    // ── installing ──

    /**
     * Put an already verified release on this machine through the ordinary atomic install and rollback path.
     * Unlike {@link #install(Path, Map, String, boolean)}, this never chooses a kind from what happens to be cached:
     * the caller supplies exactly the native archive and optional runtime whose hashes it checked.
     *
     * @param dist    an unpacked Java distribution, or the native distribution's wrapper directory
     * @param nativeProgram the verified native tar.gz, or null for a Java install
     * @param runtime the verified runtime archive, or null to keep the runtime already there
     * @param host    the name SSH knows this machine by; empty for this one
     */
    void upgrade(Path dist, Path nativeProgram, Path runtime, String host) throws IOException {
        if (nativeProgram != null && !Files.isRegularFile(nativeProgram)) throw new IOException("the verified native program is missing");
        if (runtime != null && !Files.isRegularFile(runtime)) throw new IOException("the verified Java runtime is missing");
        this.verifiedNative = nativeProgram;
        this.verifiedRuntime = runtime;
        this.verifiedUpgrade = true;
        try {
            var options = nativeProgram != null ? Map.<String, String>of() : Map.of("runtime", runtime == null ? "keep" : "verified");
            install(dist, options, host, true);
        }
        finally { this.verifiedNative = null; this.verifiedRuntime = null; this.verifiedUpgrade = false; }
    }

    /**
     * Install.
     *
     * @param dist    the directory of this program
     * @param options {@code carry}, {@code name}, {@code share}, {@code runners}, {@code me}, {@code cores}, {@code server}, {@code native}, {@code java}
     * @param host    the name SSH knows the machine by; empty for this one
     * @param alone   only the program: this machine is to have a house made on it, or is given a newer one
     */
    void install(Path dist, Map<String, String> options, String host, boolean alone) throws IOException {
        var f = look();
        boolean upgrading = verifiedUpgrade;
        boolean asNative = upgrading ? verifiedNative != null : NativeProgram.wanted(f, options, usual, () -> NativeProgram.notReady(dist, cache) == null) == Kind.NATIVE;
        var runtime = upgrading ? verifiedRuntime : asNative ? null : runtime(f, options);
        show(f, asNative || runtime != null);
        boolean none = NONE.equals(options.get("runtime"));
        if (asNative) NativeProgram.needed(f, options.containsKey("native"));
        else NativeProgram.hasJars(dist, f);
        needed(f, asNative || runtime != null, none);
        var program = upgrading ? verifiedNative : asNative ? NativeProgram.file(dist, cache) : null;
        boolean newer = one(f, "hermod").equals("yes");
        mac = one(f, "system").equals("Darwin");
        var name = options.getOrDefault("name", mac && !host.isEmpty() ? host : one(f, "name")); // a Mac is called 'Sams-Mac-mini'
        if (mac && options.containsKey("carry")) throw new IllegalArgumentException("a Mac does not carry messages in this version; another machine must");
        var at = carryAt(options, f, newer);
        var server = at.isEmpty() ? null : server(options, one(f, "processor"), windows);
        if (options.getOrDefault("cores", "0").matches(".*[^0-9,-].*")) throw new IllegalArgumentException("processors are written like 0-3");
        var share = options.getOrDefault("share", "").isBlank() ? List.<String>of() : List.of(options.get("share").split(" *, *"));
        for (var c : share) if (!c.matches("[0-9]{1,2}")) throw new IllegalArgumentException("cards are given by their number, as above");
        if (windows) { installOnWindows(dist, f, options, host, name, share, newer, alone, at, server, runtime, none); return; }

        say.accept(newer ? "This puts the present version in the place of the one that is there, and starts it again:" : "This will make on " + one(f, "name") + ":");
        say.accept("  /opt/hermod, /etc/hermod, /var/lib/hermod, " + (mac ? "/var/lib/hermod-run, /var/log/hermod.log, a user _hermod, the service org.wyrdsekai.hermod" : "a user and a service named hermod") + ", and the command hermod");
        say.accept(asNative ? asTheNativeProgram(f, NativeProgram.megabytes(dist, program)) : onWhichJava(f, runtime, "/opt/hermod/runtime", none) + (one(f, "kind").equals(Kind.NATIVE.word) ? ". The native program that is there goes" : ""));
        if (!asNative && NativeProgram.couldBeNative(f, options, usual)) say.accept("  It could run the native program, which needs no Java, and there is none here that goes with this hermod: " + NativeProgram.BRING_IT + ". Then this once more with --native");
        var helper = mac && Files.isRegularFile(cache.resolve(MAC_HELPER)) ? cache.resolve(MAC_HELPER) : null;
        if (helper != null) say.accept("  with Hermod's helper for a Mac beside it, which does nothing before somebody there allows it the camera, the microphone or the screen");
        if (!at.isEmpty()) {
            say.accept("  a message server for the house at " + at.replace(",", ", ") + (one(f, "firewall").equals("active") ? ", with a firewall rule for it, and one for each other carrier" : ""));
            if (!at.contains(",") && !options.containsKey("tailscale")) {
                var tsIp = tailscaleAddressIn(f);
                if (!tsIp.isEmpty()) say.accept("  " + one(f, "name") + " also has Tailscale (" + tsIp + "); add --tailscale to let machines outside reach the house through it too");
            }
        }
        if (!share.isEmpty()) say.accept("  card " + String.join(", ", share) + " shared with the house");
        if (options.containsKey("models")) say.accept("  the models of " + options.get("models") + " lent to the house, whenever it does not use the card itself");
        say.accept("Nothing else is changed there, and 'hermod uninstall" + (host.isEmpty() ? " --here" : " " + name) + "' takes all of it away.");
        if (!type.apply("Go on? (yes) ").strip().equals("yes")) { say.accept("left as it was"); return; }

        var d = there.run("mktemp -d", new byte[0]).strip();
        if (!d.matches("/[A-Za-z0-9/._-]+")) throw new IOException("no place to copy to there");
        try {
            var restic = restic(mac, one(f, "processor"));
            var syncthing = mac ? null : syncthing(one(f, "processor"));
            if (asNative) NativeProgram.give(dist, program, file -> there.run("tar -xzf - --strip-components 1 -C " + d, file));
            if (!asNative || server != null || restic != null || syncthing != null) there.run("tar -xzf - -C " + d, packed(asNative ? null : dist, server, restic, syncthing));
            // By itself and from its file: it is larger than this command's memory likes. It has one folder in it, whatever that is called.
            if (runtime != null) there.run("mkdir " + d + "/runtime && tar -xzf - --strip-components 1 -C " + d + "/runtime", runtime);
            if (none) there.run("touch " + d + "/" + THE_MACHINES, new byte[0]);
            if (helper != null) there.run("tar -xzf - --strip-components 1 -C " + d + " hermod-mac/Hermod.app", helper);
            installed(one(f, "name"), host, d, before(f), asRoot() + d + "/install.sh " + d + " " + options.getOrDefault("cores", "") + " 2>&1; r=$?; rm -rf " + d + "; echo ended=$r");
        } catch (IOException | RuntimeException e) {
            // Where the connection went, that machine still reads there, and takes it away itself when it has done.
            if (!(e instanceof Lost)) try { there.run("rm -rf " + d, new byte[0]); } catch (IOException gone) { /* why it failed is wanted, and not this */ }
            throw notCopied(e, one(f, "name"));
        }
        if (options.containsKey("models")) told("share-models " + quoted(options.get("models")) + " --card " + (share.isEmpty() ? "0" : share.get(0))
            + (options.containsKey("only") ? " --only " + quoted(options.get("only")) : "") + (options.containsKey("at-once") ? " --at-once " + quoted(options.get("at-once")) : ""));
        for (var c : options.containsKey("models") ? share.subList(Math.min(1, share.size()), share.size()) : share) told("share " + c + (options.containsKey("runners") ? " --runners " + quoted(options.get("runners")) : ""));
        if (alone) return;
        join(name, at, options, host, one(f, "cards"));
    }

    private void installOnWindows(Path dist, Map<String, List<String>> f, Map<String, String> options, String host, String name, List<String> share, boolean newer, boolean alone, String at, Path server, Path runtime, boolean none) throws IOException {
        say.accept(newer ? "This puts the present version in the place of the one that is there, and starts it again:" : "This will make on " + one(f, "name") + ":");
        say.accept("  Program Files\\hermod, ProgramData\\hermod, a task named hermod that runs as the local service, and hermod in the machine's Path");
        say.accept(onWhichJava(f, runtime, "Program Files\\hermod\\runtime", none));
        if (!at.isEmpty()) {
            say.accept("  a message server for the house at " + at.replace(",", ", ") + ", with a rule for it in the firewall of Windows, and one for each other carrier");
            if (!at.contains(",") && !options.containsKey("tailscale")) {
                var tsIp = tailscaleAddressIn(f);
                if (!tsIp.isEmpty()) say.accept("  " + one(f, "name") + " also has Tailscale (" + tsIp + "); add --tailscale to let machines outside reach the house through it too");
            }
        }
        if (!share.isEmpty()) say.accept("  card " + String.join(", ", share) + " shared with the house");
        say.accept("Nothing else is changed there, and 'hermod uninstall " + name + "' takes all of it away.");
        if (!type.apply("Go on? (yes) ").strip().equals("yes")) { say.accept("left as it was"); return; }
        var d = powershell("$d = Join-Path $env:TEMP ('hermod-' + [guid]::NewGuid().ToString('N')); New-Item -ItemType Directory -Path $d | Out-Null; Write-Output $d").strip();
        if (!d.matches("[A-Za-z]:\\\\[^\\p{Cntrl}\"'%]+")) throw new IOException("no place to copy to there");
        try {
            there.run("cmd /c \"tar -xzf - -C \"\"" + d + "\"\"\"", output(Stream.concat(Stream.of("tar", "-czf", "-", "-C", dist.toString(), "bin", "lib"), FOR_WINDOWS.stream()).toList(), new byte[0]));
            // The programs of others that go along, each under the name that it has there. From a file: they are larger than this command's memory likes.
            var restic = cache.resolve("restic-windows-amd64.exe");
            var syncthing = cache.resolve("syncthing-windows-amd64.exe");
            for (var along : List.of(java.util.Map.entry("nats-server.exe", server == null ? Path.of("") : server), java.util.Map.entry("restic.exe", Files.isRegularFile(restic) ? restic : Path.of("")),
                java.util.Map.entry("syncthing.exe", Files.isRegularFile(syncthing) ? syncthing : Path.of("")))) {
                if (along.getValue().toString().isEmpty()) continue;
                var packed = Files.createTempFile("hermod-along", ".tar");
                try {
                    output(List.of("tar", "-cf", packed.toString(), "--transform", "s|^.*$|" + along.getKey() + "|", "-C", along.getValue().getParent().toString(), along.getValue().getFileName().toString()), new byte[0]);
                    there.run("cmd /c \"tar -xf - -C \"\"" + d + "\"\"\"", packed);
                } finally {
                    Files.deleteIfExists(packed);
                }
            }
            if (runtime != null) { // the file has one folder in it, whatever it is called
                there.run("cmd /c \"mkdir \"\"" + d + "\\runtime\"\" && tar -xf - --strip-components 1 -C \"\"" + d + "\\runtime\"\"\"", runtime);
            }
            if (none) powershell("New-Item -ItemType File -Path '" + d + "\\" + THE_MACHINES + "' | Out-Null");
            installed(one(f, "name"), host, d, before(f), "cmd /c \"powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File \"\"" + d + "\\install.ps1\"\" \"\"" + d + "\"\" 2>&1\"; $r = $LASTEXITCODE; Remove-Item -Recurse -Force '" + d + "' -ErrorAction SilentlyContinue; \"ended=$r\"");
        } catch (IOException | RuntimeException e) { // as on the others
            if (!(e instanceof Lost)) try { powershell("Remove-Item -Recurse -Force '" + d + "' -ErrorAction SilentlyContinue"); } catch (IOException gone) { /* why it failed is wanted, and not this */ }
            throw notCopied(e, one(f, "name"));
        }
        for (var c : share) told("share " + c + (options.containsKey("runners") ? " --runners " + quoted(options.get("runners")) : ""));
        if (alone) return;
        join(name, at, options, host, "");
    }

    /** What the machine keeps of the end of an install that nobody was there to hear. */
    private static String before(Map<String, List<String>> f) { return one(f, "before"); }

    /** What is said of the install before this one: by the look, and in the same words by the script, where it ended only since. */
    private static final String BEFORE = "the install before this one lost its connection, and this machine finished it by itself. It ended so: ";

    /**
     * The install script there. It says last how it ended ({@code ended=0}). Where that does not come, the script did not end:
     * the connection to it did, however SSH puts that. The machine goes on by itself then, and that is said.
     *
     * @param d      where it was copied to, which is also its name
     * @param before what the look said already of the install before it
     */
    private void installed(String name, String host, String d, String before, String script) throws IOException {
        String said;
        IOException how = null;
        try { said = there.run(script, new byte[0]); } catch (IOException e) { said = ""; how = e; }
        var lines = new ArrayList<>(said.strip().lines().toList());
        var ended = !lines.isEmpty() && lines.get(lines.size() - 1).matches("ended=-?[0-9]+") ? lines.remove(lines.size() - 1).substring(6) : how == null ? "0" : "";
        if (ended.isEmpty()) {
            var why = how instanceof WentWrong w ? w.number : String.valueOf(how.getMessage()).strip().replaceFirst("[.]$", "");
            throw new Lost((host.isEmpty() ? "the install on this machine was cut off" : "the connection to " + name + " was lost") + " (" + why + "). What was begun there goes on by itself: the newer hermod is put in place, or the older one put back if the newer one does not run. "
                + "To see what became of it, say the same command again in a minute or two: it first says how this one ended, and changes nothing before you say yes", how);
        }
        // It was heard, so the machine need not keep it for the next. Where this does not reach it any more, the next says it once more.
        try { if (windows) powershell(HEARD_ON_WINDOWS.replace("@", d)); else there.run(HEARD.replace("@", d), new byte[0]); } catch (IOException gone) { /* then it is kept */ }
        if (!before.isEmpty()) lines.removeIf(("hermod: " + BEFORE + before)::equals);
        if (!ended.equals("0")) {
            var last = lines.isEmpty() ? "the install did not go through, and did not say why" : lines.remove(lines.size() - 1).replaceFirst("^hermod: ", "");
            lines.forEach(say);
            throw new Ended(last);
        }
        lines.forEach(say);
    }

    /** The script did not begin, so nothing was changed. SSH alone says at most with which number it ended. */
    private static IOException notCopied(Exception e, String name) {
        if (e instanceof RuntimeException r) throw r;
        return e instanceof Ended || e instanceof Lost ? (IOException) e : new IOException("hermod could not be copied to " + name + ", and nothing was changed there: " + e.getMessage(), e);
    }

    /** The script on a machine said why it did not go through. */
    private static final class Ended extends IOException { Ended(String m) { super(m); } }

    /** The connection to a machine went while it was being installed. */
    private static final class Lost extends IOException { Lost(String m, Throwable e) { super(m, e); } }

    /** Has a machine forget how an install ended, if it is this one that it keeps. */
    static final String HEARD = "sudo -n /bin/sh -c 'r=/var/run/hermod-install; [ \"$(/bin/cat $r/of)\" != \"@\" ] || /bin/rm -f $r/ended $r/said' 2>/dev/null || true";
    static final String HEARD_ON_WINDOWS = "$r = \"$env:ProgramFiles\\hermod.install\"; if (\"$(Get-Content \"$r\\of\" -Encoding UTF8 -ErrorAction SilentlyContinue)\" -eq '@') { Remove-Item \"$r\\ended\", \"$r\\said\" -Force -ErrorAction SilentlyContinue }; exit 0";

    /** How long the Hermod on a machine may take over what an install asks it after it was put there. */
    private static final int PATIENCE = 120;

    /** Asks the Hermod on that machine something, as part of an install. Whatever it does, that ends by the clock here. */
    private String asked(String what, byte[] in) throws IOException { return there.run(hermod(what), in, PATIENCE).strip(); }

    /** The same, for what the install does as well without: where no answer comes, that is said, and it goes on. */
    private void told(String what) throws IOException {
        try { say.accept(asked(what, new byte[0]).replaceFirst("^Your PIN: ", "")); } // on Windows an administrator is asked for a PIN, and none is needed of one
        catch (NoAnswer e) { say.accept("the hermod there did not answer to 'hermod " + what + "' within " + PATIENCE + " seconds, and the install goes on without that. Say it there again"); }
    }

    /** A program was given its time, and it was up. */
    static final class NoAnswer extends IOException { NoAnswer(String m) { super(m); } }

    private record TailscaleInfo(String ip, String certDomain) {}

    /** Ask Tailscale on the target machine for its IPv4 address, and optionally its HTTPS certificate name. */
    private TailscaleInfo tailscaleInfo(boolean needCert) throws IOException {
        var ts = windows
            ? powershell("(tailscale status --json 2>$null) -join ''")
            : there.run("tailscale status --json 2>/dev/null | tr -d '\\n' | head -c 400000 || true", new byte[0]);
        if (!ts.contains("\"BackendState\":\"Running\"") && !ts.contains("\"BackendState\": \"Running\"")) {
            throw new IllegalArgumentException("Tailscale does not run on that machine: tailscale up, there");
        }
        var ip = java.util.regex.Pattern.compile("\"TailscaleIPs\":\\s*\\[\\s*\"([0-9.]+)\"").matcher(ts);
        var name = java.util.regex.Pattern.compile("\"CertDomains\":\\s*\\[\\s*\"([a-z0-9.-]+)\"").matcher(ts);
        if (!ip.find()) throw new IllegalArgumentException("Tailscale has no IPv4 address on that machine");
        if (needCert && !name.find()) throw new IllegalArgumentException("Tailscale gives no certificates for that machine: switch them on for your Tailscale, under DNS, HTTPS certificates");
        return new TailscaleInfo(ip.group(1), needCert ? name.group(1) : (name.find() ? name.group(1) : ""));
    }

    /** A Tailscale address seen in the machine's interface list, if any (for hints only). */
    private static String tailscaleAddressIn(Map<String, List<String>> f) {
        for (var entry : one(f, "addresses").split(" ")) {
            int colon = entry.indexOf(':');
            if (colon <= 0) continue;
            var iface = entry.substring(0, colon).toLowerCase();
            var ip = entry.substring(colon + 1).replaceFirst("/.*$", "");
            if (iface.contains("tailscale") && ip.matches("[0-9.]+")) return ip;
        }
        return "";
    }

    private String carryAt(Map<String, String> options, Map<String, List<String>> f, boolean newer) throws IOException {
        if (!options.containsKey("carry")) {
            if (options.containsKey("tailscale")) throw new IllegalArgumentException("--tailscale goes with --carry when installing, or with hermod page, rooms, space or lend");
            return "";
        }
        var raw = options.get("carry").trim();
        if (raw.isEmpty()) throw new IllegalArgumentException("say at which of its addresses it carries, such as --carry 10.0.0.2");
        var parts = raw.split(",", -1);
        if (parts.length > 4) throw new IllegalArgumentException("at most four addresses for --carry, such as --carry 10.0.0.2,100.64.0.2");
        var lastPart = parts[parts.length - 1];
        var defaultPort = lastPart.contains(":") ? lastPart.substring(lastPart.lastIndexOf(':') + 1) : PORT;
        if (!defaultPort.matches("[0-9]{1,5}")) throw new IllegalArgumentException("say at which of its addresses it carries, such as --carry 10.0.0.2");
        var ips = new ArrayList<String>();
        for (var part : parts) {
            var p = part.trim();
            var address = p.contains(":") ? p.substring(0, p.lastIndexOf(':')) : p;
            var port = p.contains(":") ? p.substring(p.lastIndexOf(':') + 1) : defaultPort;
            if (!address.matches("[0-9.]+") || !port.matches("[0-9]{1,5}")) throw new IllegalArgumentException("say at which of its addresses it carries, such as --carry 10.0.0.2 or --carry 10.0.0.2,100.64.0.2");
            if (!port.equals(defaultPort)) throw new IllegalArgumentException("all addresses of --carry use the same port");
            if (ips.contains(address)) throw new IllegalArgumentException("the address " + address + " is listed more than once");
            ips.add(address);
        }
        if (options.containsKey("tailscale")) {
            var tsIp = tailscaleInfo(false).ip();
            if (!ips.contains(tsIp)) {
                if (ips.size() >= 4) throw new IllegalArgumentException("at most four addresses for --carry");
                ips.add(tsIp);
            }
        }
        for (var address : ips) {
            if (Arrays.stream(one(f, "addresses").split(" ")).noneMatch(a -> a.contains(":" + address + "/"))) throw new IllegalArgumentException(one(f, "name") + " has no address " + address);
        }
        if (!newer && !one(f, "taken").isEmpty()) throw new IllegalArgumentException("somebody listens on " + one(f, "taken") + " there already");
        return ips.stream().map(ip -> ip + ":" + defaultPort).collect(Collectors.joining(","));
    }

    private Path server(Map<String, String> options, String processor, boolean windows) throws IOException {
        var arch = processor.equals("x86_64") ? "amd64" : "arm64";
        if (windows && !arch.equals("amd64")) throw new IllegalArgumentException("a Windows machine carries messages only on a processor of the x86-64 kind in this version");
        var fetched = cache.resolve(windows ? "nats-server-windows-amd64.exe" : "nats-server-linux-" + arch);
        var server = options.containsKey("server") ? Path.of(options.get("server")) : fetched;
        if (!Files.isRegularFile(server)) throw new IOException("a machine that carries needs nats-server, and there is none at " + server + ": ./scripts/fetch-nats-server.sh " + (windows ? "windows-amd64" : arch));
        return server;
    }

    /** A machine's firewall is told by root's script, or on Windows by the one for the firewall of Windows. */
    private static String wall(Shell shell, String words) throws IOException {
        boolean windows = false, mac = false;
        try { mac = shell.run("uname -s", new byte[0]).strip().equals("Darwin"); } catch (IOException noShell) { windows = true; }
        return shell.run(windows ? "powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File \"$env:ProgramFiles\\hermod\\firewall.ps1\" " + words : (mac ? "sudo -n /bin/sh " : "sudo -n sh ") + "/opt/hermod/firewall.sh " + words, new byte[0]).strip();
    }

    /** What people there need to keep copies elsewhere. A machine does without it, so it goes along only if it was fetched. */
    private Path restic(boolean mac, String processor) {
        var file = cache.resolve("restic-" + (mac ? "darwin" : "linux") + "-" + (processor.equals("x86_64") ? "amd64" : "arm64"));
        return Files.isRegularFile(file) ? file : null;
    }

    /** What carries folders of people's own devices to a machine that lends space. It goes along only if it was fetched. */
    private Path syncthing(String processor) {
        var which = processor.equals("x86_64") ? "amd64" : processor.equals("aarch64") || processor.equals("arm64") ? "arm64" : null;
        var file = which == null ? null : cache.resolve("syncthing-linux-" + which);
        return file != null && Files.isRegularFile(file) ? file : null;
    }

    private void join(String name, String at, Map<String, String> options, String host, String cards) throws IOException {
        try { joined(name, at, options, host, cards); }
        catch (NoAnswer e) { throw new IOException("hermod is on " + name + ", and it did not answer within " + PATIENCE + " seconds when it was asked about the house. The same command again goes on from here", e); }
    }

    private void joined(String name, String at, Map<String, String> options, String host, String cards) throws IOException {
        var me = here.ask("me", Map.of());
        var ask = "keys --machine " + quoted(name) + (at.isEmpty() ? "" : " --carry " + at)
            + (options.containsKey("me") ? " --person " + me.path("person").asText() + " --user " + quoted(userThere()) : "");
        var keys = LocalSocket.JSON.readTree(asked(ask, new byte[0]));
        var itsHouse = keys.path("house").asText();
        if (!itsHouse.isEmpty() && !itsHouse.equals(me.path("house").asText())) throw new IllegalArgumentException(name + " belongs to another house");
        // A machine that is in the house already is only given a newer program, unless it is to carry from now on and does not yet.
        boolean carriesThere = at.isEmpty();
        for (var c : here.ask("carriers", Map.of()).path("carriers")) carriesThere |= c.path("name").asText().equalsIgnoreCase(name) && c.path("at").asText().equals(at);
        // And unless whoever installs it is to be known there and is not yet: then that is signed, and it is told.
        boolean known = !options.containsKey("me") || keys.path("known").asBoolean();
        if (!itsHouse.isEmpty() && carriesThere && known && here.ask("counts", Map.of("key", keys.path("key").asText())).path("counts").asBoolean()) {
            here.ask("reached", Map.of("name", name, "host", host, "cards", cards));
            // It was only given a newer program. If every carrier was replaced meanwhile, this is how it hears of the new ones.
            say.accept(asked("hear", LocalSocket.JSON.writeValueAsBytes(here.ask("news", Map.of()))));
            return;
        }
        var change = new LinkedHashMap<String, String>(Map.of("change", "machine-in", "name", name, "key", keys.path("key").asText(), "natsKey", keys.path("natsKey").asText(), "host", host));
        if (!at.isEmpty()) { change.put("at", at); change.put("cert", keys.path("cert").asText()); }
        if (!cards.isEmpty()) change.put("cards", cards);
        if (options.containsKey("comes-and-goes")) change.put("comes-and-goes", "yes");
        if (options.containsKey("me")) {
            change.put("personKey", keys.path("personKey").asText());
            change.put("proof", keys.path("proof").asText());
            change.put("user", userThere());
        }
        var given = sign(change);
        if (given == null) { say.accept("hermod is on " + name + ", and in no house yet; the same command again goes on from here"); return; }
        if (itsHouse.isEmpty()) say.accept(asked("join", LocalSocket.JSON.writeValueAsBytes(given.path("given"))));
        // One that was in the house already is told by hand what was just signed: it may be the first to carry, and then nobody could tell it.
        // With --me it is handed what a machine that joins is handed, so that whoever installed it is known there from now on.
        else say.accept(asked("hear", LocalSocket.JSON.writeValueAsBytes(options.containsKey("me") ? given.path("given") : here.ask("news", Map.of()))));
        if (!at.isEmpty()) openPorts();
        say.accept(name + " is in the house");
    }

    private String userThere() throws IOException { return (windows ? powershell("Write-Output $env:USERNAME") : there.run("id -un", new byte[0])).strip(); }

    /** For what is asked of a machine after it was installed, when nobody has looked at it this time. */
    private void lookWhetherWindows() {
        try { mac = there.run("uname -s", new byte[0]).strip().equals("Darwin"); }
        catch (IOException noShell) { try { windows = powershell("Write-Output windows").strip().equals("windows"); } catch (IOException neither) { /* then it says so itself at the next step */ } }
    }

    private JsonNode sign(Map<String, String> change) throws IOException {
        var p = here.ask("plan", change);
        p.path("says").forEach(s -> say.accept(s.asText()));
        for (int tries = 0; tries < 3; tries++) {
            var passphrase = type.apply("The passphrase of the house to sign this, or nothing to leave it: ");
            if (passphrase.isEmpty()) return null;
            try { return here.ask("sign", Map.of("plan", p.path("plan").asText(), "passphrase", passphrase)); }
            catch (IllegalArgumentException e) {
                if (!e.getMessage().equals("that is not the passphrase")) throw e;
                say.accept(e.getMessage());
            }
        }
        return null;
    }

    /** Each carrier lets in everybody on its port for the house, and on the other one only the other carriers. */
    private void openPorts() throws IOException {
        var all = new ArrayList<JsonNode>();
        here.ask("carriers", Map.of()).path("carriers").forEach(all::add);
        for (var c : all) {
            var at = c.path("at").asText();
            var entries = at.split(",");
            var port = entries[0].substring(entries[0].lastIndexOf(':') + 1);
            var addresses = Arrays.stream(entries).map(e -> e.substring(0, e.lastIndexOf(':'))).collect(Collectors.joining(","));
            var rest = all.stream().map(o -> o.path("at").asText()).filter(o -> !o.equals(at))
                .map(o -> o.split(",")[0]).map(a -> a.substring(0, a.lastIndexOf(':'))).collect(Collectors.joining(" "));
            var shell = others.get(c.path("host").asText());
            if (shell == null) { say.accept("the firewall of " + c.path("name").asText() + " is not known here; there: sudo sh /opt/hermod/firewall.sh add " + addresses + " " + port + (rest.isEmpty() ? "" : " " + rest)); continue; }
            var said = wall(shell, "add " + addresses + " " + port + (rest.isEmpty() ? "" : " " + rest));
            if (!said.isEmpty()) say.accept("firewall of " + c.path("name").asText() + ":\n  " + said.replace("\n", "\n  "));
        }
    }

    // ── space ──

    /**
     * Have a machine lend space in a folder of one of its disks, or no more.
     *
     * @param machine its name, or empty for this one
     * @param options {@code in}, {@code up-to}, {@code at}; or {@code not}
     */
    void space(String machine, Map<String, String> options) throws IOException {
        lookWhetherWindows();
        if (options.containsKey("not")) {
            say.accept(there.run(hermod("share-space") + " --not", new byte[0]).strip());
            wall(there, "no-space");
            wall(there, "no-folders");
            return;
        }
        var in = options.get("in").replaceFirst(windows ? "\\\\+$" : "/+$", "");
        if (windows ? !in.matches("[A-Za-z]:(\\\\[^\\p{Cntrl}'\"%<>|?*:/\\\\]+)*") : !in.matches("/[^\\p{Cntrl}'\"%\\\\]+")) throw new IllegalArgumentException("say the whole path of the folder, such as " + (windows ? "D:\\pool" : "/mnt/pool"));
        var at = withTailscale(address(machine, options), options);
        var folders = !options.containsKey("folders") ? "" : options.get("folders").matches("[0-9]{2,5}") ? options.get("folders") : Integer.toString(Syncthing.PORT);
        if (!folders.isEmpty() && (windows ? powershell("if (Test-Path \"$env:ProgramFiles\\hermod\\syncthing.exe\") { 'yes' } else { 'no' }") : there.run("test -x /opt/hermod/syncthing && echo yes || echo no", new byte[0])).strip().equals("no")) {
            throw new IllegalArgumentException("there is no Syncthing on that machine to carry folders. Fetch it here, and install once more: ./scripts/fetch-syncthing.sh" + (windows ? " windows-amd64" : "") + ", then hermod install " + (machine.isEmpty() ? "--here" : machine));
        }
        var dir = (windows ? there.run("powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File \"$env:ProgramFiles\\hermod\\space.ps1\" " + quoted(in), new byte[0])
            : there.run(asRoot() + "/opt/hermod/space.sh " + quoted(in) + (folders.isEmpty() ? "" : " folders"), new byte[0])).strip();
        if (!dir.startsWith(in + (windows ? "\\" : "/"))) throw new IOException("that was not understood: " + dir);
        // On Windows nothing holds the service to an amount of memory, and Syncthing is a program of its own beside it.
        if (!folders.isEmpty() && !windows) say.accept("Syncthing runs under the service there from now on, which may take up to 1 GB of memory for it and no longer 256 MB.");
        var said = there.run(hermod("share-space") + " --in " + quoted(dir) + " --up-to " + quoted(options.get("up-to")) + " --at " + at + (folders.isEmpty() ? "" : " --folders " + folders), new byte[0]).strip().split(" ", 3);
        if (said.length != 3 || !said[0].matches("[0-9.,]+") || !said[1].matches("[0-9]+")) throw new IOException("that was not understood: " + String.join(" ", said));
        openFor("space", said[0].replace(',', ' '), said[1]);
        if (folders.isEmpty()) wall(there, "no-folders");
        else openFor("folders", said[0].replace(',', ' '), folders);
        say.accept(said[2]);
    }

    private void openFor(String what, String address, String port) throws IOException {
        var wall = wall(there, what + " " + port + " " + address);
        if (!wall.isEmpty()) say.accept("its firewall:\n  " + wall.replace("\n", "\n  "));
    }

    /**
     * What a machine is called in what is said here: its name, also where it is this one and nobody typed it. Where the
     * program here does not say, "this machine".
     */
    private String called(String machine) {
        if (!machine.isEmpty()) return machine;
        try {
            for (var m : here.ask("status", Map.of()).path("machines")) if (m.path("here").asBoolean() && !m.path("name").asText().isEmpty()) return m.path("name").asText();
        } catch (IOException | RuntimeException notNow) { /* then without its name */ }
        return "this machine";
    }

    /** At which of its addresses: the one that was said, or the one at which it carries. */
    private String address(String machine, Map<String, String> options) throws IOException {
        var at = options.getOrDefault("at", "");
        for (var c : here.ask("carriers", Map.of()).path("carriers")) {
            if (at.isEmpty() && (machine.isEmpty() ? c.path("here").asBoolean() : c.path("name").asText().equalsIgnoreCase(machine))) {
                at = Arrays.stream(c.path("at").asText().split(",")).map(e -> e.replaceFirst(":[0-9]+$", "")).collect(Collectors.joining(","));
            }
        }
        if (!at.matches("[0-9.]+(,[0-9.]+){0,3}(:[0-9]{1,5})?")) throw new IllegalArgumentException("say at which of its addresses, one that the others reach: --at 10.0.0.2");
        return at;
    }

    /** Appends the machine's Tailscale IPv4 address when {@code --tailscale} is set, preserving any trailing {@code :port}. */
    private String withTailscale(String at, Map<String, String> options) throws IOException {
        if (!options.containsKey("tailscale")) return at;
        var tsIp = tailscaleInfo(false).ip();
        var port = at.replaceFirst("^[^:]*", "");
        var addresses = at.replaceFirst(":[0-9]+$", "");
        var list = new ArrayList<>(List.of(addresses.split(",")));
        if (!list.contains(tsIp)) {
            if (list.size() >= 4) throw new IllegalArgumentException("at most four addresses");
            list.add(tsIp);
        }
        return String.join(",", list) + port;
    }

    /** Validated reachable IPv4 address list for lending a device (with optional {@code --tailscale}). */
    private String lendAddresses(String machine, Map<String, String> options) throws IOException {
        var at = withTailscale(address(machine, options), options).replaceFirst(":[0-9]+$", "");
        if (!Pipes.isReachableList(at)) throw new IllegalArgumentException("say at which of its addresses the other machines reach it: --at 10.0.0.2");
        return at;
    }

    // ── rooms ──

    /**
     * Have a machine give rooms, or no more.
     *
     * @param machine its name, or empty for this one
     * @param options {@code up-to}, {@code cpus}, {@code memory}, {@code disk}, {@code card}, {@code at}; or {@code not}, with {@code remove}
     */
    void rooms(String machine, Map<String, String> options) throws IOException {
        lookWhetherWindows();
        if (windows) throw new IllegalArgumentException("not from a Windows machine in this version");
        if (options.containsKey("not")) {
            say.accept(there.run(hermod("share-rooms") + " --not", new byte[0]).strip());
            if (!options.containsKey("remove")) { say.accept("To take the rooms and Incus off the machine: --not --remove"); return; }
            if (!type.apply("Every room on it will be gone, with all that is in them. Go on? (yes) ").strip().equals("yes")) { say.accept("left as it was"); return; }
            var left = there.run(asRoot() + "/opt/hermod/rooms.sh remove 2>&1 || true", new byte[0]).lines().filter(l -> l.startsWith("hermod: ")).map(l -> l.substring(8)).toList();
            left.forEach(say); // what stays, and why: it is said and not passed over
            say.accept(left.isEmpty() ? "the rooms, and what was put there for them, are gone" : "the rooms are gone");
            return;
        }
        var most = options.get("up-to");
        var cpus = options.getOrDefault("cpus", "2");
        long megabytes = Operations.bytes(options.getOrDefault("memory", "4G")) / 1_000_000_000L * 1024;
        long gigabytes = Operations.bytes(options.getOrDefault("disk", "20G")) / 1_000_000_000L;
        if (!most.matches("[1-9][0-9]{0,1}|100") || !cpus.matches("[1-9][0-9]{0,2}") || megabytes < 256 || gigabytes < 1) throw new IllegalArgumentException("--up-to is a number up to 100, --cpus a number, --memory at least 1G and --disk at least 1G");
        // The first address is the one at home. A second one, such as the machine's in Tailscale, is for whoever is elsewhere.
        var addresses = withTailscale(address(machine, options), options).replaceFirst(":.*", "").split(",");
        if (addresses.length > 2 || addresses.length == 2 && addresses[0].equals(addresses[1])) throw new IllegalArgumentException("one address at home, and at most a second one for whoever is not at home: --at 10.0.0.2,100.64.0.2");
        var at = addresses[0];
        var outside = addresses.length == 2 ? addresses[1] : "";
        int first = 22800;
        var looked = there.run("command -v incus >/dev/null 2>&1 && echo incus; command -v docker >/dev/null 2>&1 && echo docker; sudo -n iptables -S 2>/dev/null | grep -q '^-N evpn' && echo vpn; command -v apt-get >/dev/null 2>&1 || echo no-apt; true", new byte[0]);
        if (looked.contains("no-apt")) throw new IllegalArgumentException("rooms are for a Debian or Ubuntu machine in this version");
        say.accept("This will make on " + called(machine) + ":");
        if (!looked.contains("incus")) say.accept("  Incus, which makes the rooms, from the machine's own package archive (incus-base, incus-client, btrfs-progs)");
        say.accept("  a file of " + (Integer.parseInt(most) * gigabytes + 6) + " GB for the disks of the rooms, a network of their own from which they reach the internet,");
        say.accept("  and neither this machine, nor anything at home, nor each other; and the ports " + first + " to " + (first + Integer.parseInt(most) - 1) + " at " + at + ", each led to one room, by which people come in");
        if (!outside.isEmpty()) say.accept("  the same ports at " + outside + ", for whoever is not at home and reaches that address. Who does is not Hermod's to say:\n  if it is the machine's address in Tailscale, it is whoever you share the machine with there, and for which ports");
        if (looked.contains("docker")) say.accept("  three rules beside Docker's, which closes forwarding: they name the rooms' network and nothing else");
        if (looked.contains("vpn")) say.accept("  A VPN's lock is on that machine. While the VPN is on, the rooms go out through it, as the machine does.");
        say.accept("Whoever runs that machine can see what runs in a room. 'hermod rooms" + (machine.isEmpty() ? "" : " " + machine) + " --not --remove' takes all of it away.");
        if (!type.apply("Go on? (yes) ").strip().equals("yes")) { say.accept("left as it was"); return; }
        var said = there.run(asRoot() + "/opt/hermod/rooms.sh setup " + most + " " + cpus + " " + megabytes + " " + gigabytes + " " + at + (outside.isEmpty() ? "" : "," + outside) + " " + first + (options.containsKey("card") ? " card" : "") + " 2>&1 || true", new byte[0]).strip(); // what it says when it fails is wanted
        var last = said.lines().reduce((a, b) -> b).orElse("");
        if (last.startsWith("hermod: ")) throw new IllegalArgumentException(last.substring(8)); // it said why not, in words for whoever asked
        if (!last.matches("user-[0-9]+ [0-9.]+")) throw new IOException("that did not go through: " + said);
        said.lines().filter(l -> l.startsWith("hermod: ")).forEach(l -> say.accept(l.substring(8)));
        say.accept(there.run(hermod("share-rooms") + " --up-to " + most + " --cpus " + cpus + " --memory " + megabytes + " --disk " + gigabytes + " --at " + at + (outside.isEmpty() ? "" : " --elsewhere " + outside) + " --first " + first + " --net " + last.substring(last.indexOf(' ') + 1) + (options.containsKey("card") ? " --card" : ""), new byte[0]).strip());
        say.accept("To let somebody have one: hermod allow <person> " + called(machine) + "/rooms");
    }

    // ── devices that are plugged in ──

    /** What is asked of a machine before it lends or borrows a device: its system, and what is plugged into it. Nothing is changed. */
    private static final String LOOK_AT_DEVICES = """
        export LC_ALL=C
        echo "system=$(uname -s)"
        command -v apt-get >/dev/null 2>&1 && echo apt=yes
        [ -d /run/systemd/system ] && echo systemd=yes
        [ -f /opt/hermod/devices.sh ] && echo helper=yes
        [ -x /usr/bin/socat ] && echo socat=yes
        [ -x /usr/bin/openssl ] && echo openssl=yes
        { /usr/bin/usbip version || /usr/sbin/usbip version; } >/dev/null 2>&1 && echo usbip=yes
        [ -x /usr/bin/lp ] && echo lp=yes
        [ -x /usr/bin/pw-cat ] && echo pw-cat=yes
        [ -x /usr/bin/mpv ] && echo mpv=yes
        [ -x /usr/bin/ffmpeg ] && echo ffmpeg=yes
        [ -x /usr/bin/arecord ] && echo arecord=yes
        [ -x /usr/bin/notify-send ] && echo notify-send=yes
        [ -f /opt/hermod/carry.sh ] && echo carry=yes
        [ -f /opt/hermod/lent.pl ] && echo works=yes
        [ -x /usr/bin/scanimage ] && echo scanimage=yes
        [ -x /usr/bin/perl ] && echo perl=yes
        timeout 10 lpstat -p 2>/dev/null | sed -n 's/^printer \\([^ ]*\\) .*/queue=\\1/p'
        [ -x /usr/bin/setfacl ] && echo setfacl=yes
        # What root wrote down there is for root alone to read; that there is such a place is seen by anybody.
        [ -d /etc/hermod-devices ] && echo lends=yes
        [ -f /etc/systemd/system/hermod-devices.socket ] && echo by-root=yes
        # The video device of each camera that gives its picture, which is the first of those that it has; and each part of a
        # sound card that records, by the card's id.
        where() { w=$(udevadm info -q property "$1" 2>/dev/null | sed -n 's/^ID_PATH=//p' | tr -d '\\000-\\037\\177'); [ -z "$w" ] || echo ", plugged in at $w"; }
        for d in /sys/class/video4linux/video*; do
          [ -r "$d/name" ] && [ "$(cat "$d/index" 2>/dev/null)" = 0 ] || continue
          echo "camera=${d##*/} $(cat "$d/name" | tr -d '\\000-\\037\\177')$(where "$d")"
        done
        for d in /proc/asound/card*/pcm*c; do
          [ -d "$d" ] || continue
          c=${d%/*}; n=${d##*/pcm}
          echo "microphone=hw:$(cat "$c/id" 2>/dev/null | tr -d '\\000-\\037\\177'),${n%c} $(sed -n 's/^name: //p' "$d/info" 2>/dev/null | head -n 1 | tr -d '\\000-\\037\\177')$(where "${c%/*}/../../sys/class/sound/${c##*/}")"
        done
        # What a device calls itself is its own to say: no character in it begins a line or moves the screen here.
        for d in /sys/bus/usb/devices/*; do
          b=${d##*/}
          case "$b" in usb*|*:*) continue ;; esac
          [ -r "$d/idVendor" ] && [ -r "$d/idProduct" ] || continue
          echo "usb=$(cat "$d/idVendor" | tr -d '\\000-\\037\\177'):$(cat "$d/idProduct" | tr -d '\\000-\\037\\177') $(cat "$d/manufacturer" 2>/dev/null | tr -d '\\000-\\037\\177') $(cat "$d/product" 2>/dev/null | tr -d '\\000-\\037\\177')"
        done
        true
        """;
    static final String LINUX_ONLY = "in this version Linux machines and Macs lend and borrow devices, and that one is neither";
    private static final String HELPER = "sudo -n sh /opt/hermod/devices.sh ";

    /** What is plugged in, by its maker and product, and what it calls itself as 'hermod look' shows it. */
    private record Plugged(String id, String name) {}

    /** What the machine's archive brings, as the last look found it: what of socat, openssl and the usbip tools is missing. */
    private String brings = "";
    /** Whether the last look found the machine set up to lend or to borrow devices already. */
    private boolean setUpBefore;
    /** How the helper ends its words where a device is of a kind that is lent only when whoever runs the machine says so. */
    static final String LENT_ONLY_WHEN_SAID = "which is lent only when whoever runs this machine says so";

    /** Looks at a machine that is to lend or borrow a device, and refuses where it cannot. */
    private List<Plugged> lookAtDevices(String machine) throws IOException { return lookAtDevices(machine, "usb"); }

    /** What lending each sort needs besides socat and openssl: how the look says that it is there, and what it is called. */
    private static final Map<String, List<String>> NEEDS = Map.of("camera", List.of("ffmpeg=yes", "ffmpeg"), "microphone", List.of("arecord=yes", "alsa-utils"), "usb", List.of("usbip=yes", "the usbip tools for its kernel"), "printer", List.of("lp=yes", "cups-client"),
        "scanner", List.of("scanimage=yes", "sane-utils"), "storage", List.of("perl=yes", "perl-base"), "speakers", List.of("pw-cat=yes", "pipewire-bin"), "screen", List.of("mpv=yes", "mpv"), "borrow", List.of("usbip=yes", "the usbip tools for its kernel"));
    /** The cameras, or the microphones, that the last look found, where it was for one of those: by what the system calls each. */
    private List<Plugged> senses = List.of();
    /** The queues of printers that the last look found. */
    private List<String> queues = List.of();

    /** Whether the last look found that the helper as root lends for that machine already, and so may know names. */
    private boolean byRoot;

    /** Of a Mac, what lends and borrows there. */
    private MacDevices ofAMac(String machine) { return new MacDevices(there, type, say, called(machine), !machine.isEmpty()); }

    /** @param sort what is to be lent, or {@code borrow}. Whether it is a Mac or Windows was looked at before */
    private List<Plugged> lookAtDevices(String machine, String sort) throws IOException {
        if (windows) throw new IllegalArgumentException(LINUX_ONLY);
        var said = there.run("sh -s", LOOK_AT_DEVICES.getBytes(StandardCharsets.UTF_8));
        var lines = said.lines().toList();
        if (!lines.contains("system=Linux")) throw new IllegalArgumentException(LINUX_ONLY);
        if (!lines.contains("apt=yes") || !lines.contains("systemd=yes")) throw new IllegalArgumentException("in this version a machine lends and borrows devices where it has apt and systemd, as Debian and Ubuntu have");
        if (!lines.contains("helper=yes") || StreamCarrier.SORTS.contains(sort) && !lines.contains("carry=yes") || WorkCarrier.isWork(sort) && !lines.contains("works=yes")) throw new IllegalArgumentException("the hermod on " + called(machine) + " is older than this one and cannot lend or borrow devices: hermod install " + (machine.isEmpty() ? "--here" : machine) + " first");
        var missing = new ArrayList<String>();
        if (!lines.contains("socat=yes")) missing.add("socat");
        if (!lines.contains("openssl=yes")) missing.add("openssl");
        if (!lines.contains(NEEDS.get(sort).get(0))) missing.add(NEEDS.get(sort).get(1));
        if (sort.equals("borrow") && !lines.contains("setfacl=yes")) missing.add("acl");
        if (Senses.isSense(sort) && !lines.contains("notify-send=yes")) missing.add("libnotify-bin");
        senses = lines.stream().filter(l -> l.startsWith(sort + "=")).map(l -> l.substring(sort.length() + 1).split(" ", 2)).map(p -> new Plugged(p[0], p.length < 2 ? "" : named(p[1]))).toList();
        queues = queuesIn(lines);
        byRoot = lines.contains("by-root=yes");
        brings = missing.isEmpty() ? "" : String.join(", ", missing.subList(0, missing.size() - 1)) + (missing.size() > 1 ? " and " : "") + missing.get(missing.size() - 1);
        setUpBefore = lines.contains("lends=yes") || lines.contains("borrows=yes");
        var plugged = new ArrayList<Plugged>();
        for (var l : lines) {
            if (!l.startsWith("usb=")) continue;
            var parts = l.substring(4).split(" ", 2);
            if (!parts[0].matches("[0-9a-f]{4}:[0-9a-f]{4}")) continue;
            plugged.add(new Plugged(parts[0], parts.length < 2 ? "" : named(parts[1])));
        }
        return plugged;
    }

    private static List<String> queuesIn(List<String> lines) { return lines.stream().filter(l -> l.startsWith("queue=")).map(l -> named(l.substring(6))).filter(PrinterCarrier::isQueue).distinct().toList(); }

    /** A device's words as 'hermod look' shows them: one space between two words, none at either end, and nothing that is no letter to be read. */
    private static String named(String words) { return words.replaceAll("\\p{Cntrl}", "").strip().replaceAll("\\s+", " "); }

    /** The maker and product of what was meant: as they were typed, or what is plugged in there and called so. */
    private String which(String machine, List<Plugged> plugged, String typed) {
        var where = called(machine);
        if (typed.matches("[0-9A-Fa-f]{4}:[0-9A-Fa-f]{4}")) {
            var id = typed.toLowerCase(java.util.Locale.ROOT);
            long found = plugged.stream().filter(p -> p.id().equals(id)).count();
            if (found > 1) throw new IllegalArgumentException("two devices on " + where + " have that maker and product, and this does not guess which of them is meant");
            if (found == 0) say.accept("It is not plugged into " + where + " now. It is lent whenever it is, and what it is, is looked at then.");
            return id;
        }
        var called = plugged.stream().filter(p -> !p.name().isEmpty() && p.name().equalsIgnoreCase(named(typed))).toList();
        if (called.isEmpty()) {
            var all = plugged.stream().map(p -> (p.name().isEmpty() ? "a device without a name" : p.name()) + " (" + p.id() + ")").distinct().limit(20).toList();
            throw new IllegalArgumentException("nothing that is plugged into " + where + " is called '" + named(typed) + "'" + (all.isEmpty() ? "" : ". What is: " + String.join(", ", all)));
        }
        var ids = called.stream().map(Plugged::id).distinct().toList();
        if (ids.size() > 1) throw new IllegalArgumentException("more than one device on " + where + " is called so; say which by its maker and product: " + String.join(" or ", ids));
        if (called.size() > 1) throw new IllegalArgumentException("two devices on " + where + " have that maker and product, and this does not guess which of them is meant");
        return ids.get(0);
    }

    /**
     * What the helper there said it did: its last line, which says {@code ok}; or why not, in its words for whoever
     * asked. The lines before that which begin {@code hermod: } are said too, also before a refusal: one may say that
     * something is lent still.
     */
    private String helped(String words) throws IOException {
        var said = there.run(HELPER + words + " 2>&1 || true", new byte[0]).strip(); // what it says when it fails is wanted
        var lines = said.lines().toList();
        var last = lines.isEmpty() ? "" : lines.get(lines.size() - 1);
        if (!last.startsWith("hermod: ") && !last.startsWith("ok")) throw new IOException("that did not go through: " + said);
        lines.subList(0, lines.size() - 1).stream().filter(l -> l.startsWith("hermod: ")).forEach(l -> say.accept(l.substring(8)));
        if (last.startsWith("hermod: ")) throw new IllegalArgumentException(last.substring(8));
        return last;
    }

    /**
     * Have a machine lend a device that is plugged into it, under a name; it looks and asks first. The helper as root
     * is put there, and told which device that name is; the ports of the protected way are opened in its firewall; and
     * the service there offers it, to whoever is given it by name.
     *
     * @param machine its name, or empty for this one
     * @param sort    {@code usb}, {@code printer}, {@code speakers} or {@code screen}
     * @param which   of a USB device its maker and product, or what 'hermod look' calls it; of a printer the name of its
     *                queue there; of the others nothing
     * @param options {@code as}, the name; {@code at}, its address that the others reach; {@code whatever-it-is}, that it
     *                is lent whatever kind of device it says it is, but those that are never lent
     */
    void lend(String machine, String sort, String which, Map<String, String> options) throws IOException {
        if (!Devices.SORTS.contains(sort)) throw new IllegalArgumentException("a machine lends storage, a scanner, a usb device, a printer, its speakers, its screen, a camera or a microphone: hermod lend <machine> storage …, scanner …, usb …, printer …, speakers, screen, camera or microphone");
        var name = Devices.name(options.get("as"));
        lookWhetherWindows();
        if (mac) {
            if (!OnAMac.LENDS.contains(sort)) throw new IllegalArgumentException(OnAMac.LENDS_ONLY);
            var whose = Senses.isSense(sort) ? personOfTheHouse(options.getOrDefault("whose", "")) : null;
            var reached = lendAddresses(machine, options);
            if (whose != null) { ofAMac(machine).lendSense(sort, which, name, reached, hermod("share-device"), whose.id(), whose.name(), options); return; }
            ofAMac(machine).lend(sort, name, reached, hermod("share-device"));
            return;
        }
        if (Senses.isSense(sort)) { lendSense(machine, sort, which, name, options); return; }
        if (WorkCarrier.isWork(sort)) { lendWork(machine, sort, which, name, options); return; }
        if (!sort.equals("usb")) { lendWhatTakesAStream(machine, sort, which, name, options); return; }
        boolean any = options.containsKey("whatever-it-is");
        var plugged = lookAtDevices(machine);
        var id = which(machine, plugged, which);
        var at = lendAddresses(machine, options);
        var where = called(machine);
        var called = called(machine);
        say.accept("This will make on " + where + ":");
        say.accept(brings.isEmpty() ? "  a small helper beside the service; socat, openssl and usbip are there already." : "  " + brings + " from its own package archive, and a small helper beside the service.");
        say.accept("  The system starts the helper as root when the service asks it. For this device it does two things: it takes it from");
        say.accept("  " + where + " for a loan, and gives it back.");
        say.accept("  Never a keyboard, a mouse, a hub, Bluetooth, a reader for smart cards, a camera or a microphone, a disk that is in use");
        say.accept("  there, or what its network goes out through. Storage, a printer, a scanner or camera for pictures, and sound that only plays");
        say.accept(any ? "  are lent, and with --whatever-it-is a device of any other kind too." : "  are lent; a device of any other kind only with --whatever-it-is.");
        say.accept("  The ports " + Devices.FIRST_PORT + " to " + Devices.LAST_PORT + " at " + at + " in its firewall, by which a borrowing machine reaches what it lends, in a");
        say.accept("  connection that nobody but the two machines of the loan can open.");
        say.accept("While " + name + " (" + id + ") is lent, " + where + " does not have it; whoever is there takes it back with 'hermod mine'.");
        say.accept("'hermod lend " + called + " --not " + name + "' stops lending it, and 'hermod lend " + called + " --not --remove' takes all of it away.");
        if (any) {
            say.accept("With --whatever-it-is, " + name + " is lent whatever kind of device it says it is. It may be a scanner, and it may be a fingerprint");
            say.accept("  reader or something else that guards " + where + ": lend it only if you know what it is.");
        }
        if (!type.apply("Go on? (yes) ").strip().equals("yes")) { say.accept("left as it was"); return; }
        boolean before = setUpBefore;
        helped("setup lend");
        try {
            helped("add " + name + " usb " + id + (any ? " any" : ""));
        } catch (IllegalArgumentException refused) {
            notSetUpAfterAll(before, called);
            if (refused.getMessage().endsWith(LENT_ONLY_WHEN_SAID)) {
                throw new IllegalArgumentException(refused.getMessage() + ". If you know what it is: hermod lend " + called + " usb " + id + " --as " + name + " --whatever-it-is", refused);
            }
            throw refused;
        }
        var wall = wall(there, "devices " + at + " " + Devices.FIRST_PORT + " " + Devices.LAST_PORT);
        if (!wall.isEmpty()) say.accept("its firewall:\n  " + wall.replace("\n", "\n  "));
        try {
            say.accept(there.run(hermod("share-device") + " --name " + name + " --sort usb --which " + id + " --at " + at, new byte[0]).strip());
        } catch (IOException | RuntimeException e) {
            there.run(HELPER + "drop " + name + " 2>&1 || true", new byte[0]); // the helper does not know a name that the service does not lend
            throw e;
        }
        say.accept("To let somebody borrow it: hermod allow <person> " + called + "/" + name + ". They borrow it with: hermod use " + name + " --on " + called);
    }

    /**
     * The same for a printer, for speakers and for a screen. A printer prints for the service as it does for any account
     * of its machine, so nothing is put there that runs as root. What plays and shows runs in the session of whoever is
     * logged in, and the helper as root starts it there.
     */
    private void lendWhatTakesAStream(String machine, String sort, String which, String name, Map<String, String> options) throws IOException {
        boolean printer = sort.equals("printer");
        if (printer && !PrinterCarrier.isQueue(which)) throw new IllegalArgumentException(PrinterCarrier.WHICH_QUEUE);
        lookAtDevices(machine, sort);
        var where = called(machine);
        var called = called(machine);
        boolean lookLater = printer && brings.contains("cups-client"); // nothing there can say which queues it has, until that came
        if (printer && !lookLater) queueIsThere(where, which);
        var at = lendAddresses(machine, options);
        say.accept("This will make on " + where + ":");
        if (!brings.isEmpty()) say.accept("  " + brings + " from its own package archive.");
        if (!printer) {
            say.accept("  A small helper beside the service. The system starts it as root when the service asks it. For this it does two things: it");
            say.accept("  starts what " + (sort.equals("speakers") ? "plays" : "shows") + " in the session of whoever is logged in at " + where + ", and ends it again.");
        }
        say.accept("  The ports " + Devices.FIRST_PORT + " to " + Devices.LAST_PORT + " at " + at + " in its firewall, by which a borrowing machine reaches what it lends, in a");
        say.accept("  connection that nobody but the two machines of the loan can open.");
        switch (sort) {
            case "printer" -> say.accept("Whoever is given " + name + " prints on " + which + " what they like, as anybody at " + where + " can. It is given to nobody yet.");
            case "speakers" -> {
                say.accept("Whoever is given " + name + " plays sound on " + where + ", as loud as they send it, in the session of whoever is logged in there. That");
                say.accept("  person, or anybody at " + where + ", ends it with 'hermod mine'. While nobody is logged in there, it is not lent.");
            }
            default -> {
                say.accept("Whoever is given " + name + " shows pictures with sound on the whole screen of " + where + ", in the session of whoever is logged in there.");
                say.accept("  Escape or q there ends what is shown; that person, or anybody at " + where + ", ends the loan with 'hermod mine'. While nobody");
                say.accept("  is logged in there, it is not lent.");
                say.accept("  While something is shown there, the screen neither goes dark nor locks itself, so the desktop of whoever is logged in stays");
                say.accept("  open for as long as somebody shows something.");
                say.accept("  A screen that sleeps is woken for it, and sleeps again when the picture is over.");
                say.accept("  A player there reads what is sent. Give it only to somebody whom you would let play a video file of theirs on " + where + ".");
            }
        }
        say.accept("'hermod lend " + called + " --not " + name + "' stops lending it, and 'hermod lend " + called + " --not --remove' takes all of it away.");
        if (!type.apply("Go on? (yes) ").strip().equals("yes")) { say.accept("left as it was"); return; }
        boolean before = setUpBefore;
        helped("setup lend " + sort);
        try {
            if (lookLater) {
                queues = queuesIn(there.run("sh -s", LOOK_AT_DEVICES.getBytes(StandardCharsets.UTF_8)).lines().toList());
                queueIsThere(where, which);
            }
            if (!printer) helped("add " + name + " " + sort);
            else if (byRoot) helped("drop " + name); // it may have been the name of something that root lends, and is that no more
        } catch (IllegalArgumentException refused) {
            notSetUpAfterAll(before, called);
            throw refused;
        }
        var wall = wall(there, "devices " + at + " " + Devices.FIRST_PORT + " " + Devices.LAST_PORT);
        if (!wall.isEmpty()) say.accept("its firewall:\n  " + wall.replace("\n", "\n  "));
        try {
            say.accept(there.run(hermod("share-device") + " --name " + name + " --sort " + sort + (printer ? " --which " + which : "") + " --at " + at, new byte[0]).strip());
        } catch (IOException | RuntimeException e) {
            if (!printer) there.run(HELPER + "drop " + name + " 2>&1 || true", new byte[0]);
            throw e;
        }
        var by = switch (sort) { case "printer" -> "print"; case "speakers" -> "play"; default -> "show"; };
        say.accept("To let somebody use it: hermod allow <person> " + called + "/" + name + ". They use it with: hermod " + by + " <file> --to " + name + " --on " + called);
    }

    private static final String SAY_IT_LIKE_THIS = "Say it like this:"; // before what the helper says is to be typed

    /**
     * Storage or a scanner, by what is done with it: the helper as root starts what does it, closed off, and nothing of the
     * device but files or a picture crosses.
     */
    private void lendWork(String machine, String sort, String which, String name, Map<String, String> options) throws IOException {
        boolean storage = sort.equals("storage"), any = options.containsKey("whatever-it-is");
        if (any && !storage) throw new IllegalArgumentException("--whatever-it-is says of storage, or of a USB device, that it is lent whatever kind it is. A scanner is one or it is not");
        var slotAndPart = new StringBuilder(); // the slot of a reader, and the part of a disk, where they were said
        for (var w : List.of("slot", "part")) {
            var n = options.getOrDefault(w, "");
            if (n.isEmpty()) continue;
            if (!storage || !n.matches("[1-9][0-9]?")) throw new IllegalArgumentException("--slot says which slot of a card reader is lent, and --part which part of a disk, each by its number: --slot 2 --part 1");
            slotAndPart.append(' ').append(w).append(' ').append(n);
        }
        var plugged = lookAtDevices(machine, sort);
        var where = called(machine);
        var id = which(machine, plugged, which);
        if (plugged.stream().noneMatch(p -> p.id().equals(id))) throw new IllegalArgumentException("plug it into " + where + " first: it is known by the port that it is in, besides what it says that it is");
        var at = lendAddresses(machine, options);
        var is = plugged.stream().filter(p -> p.id().equals(id)).findFirst().map(Plugged::name).orElse("");
        say.accept("It is " + (is.isEmpty() ? id : is + " (" + id + ")") + ", in the port of " + where + " that it is in now. Plugged in elsewhere, it is not lent until it is set up again.");
        say.accept("This will make on " + where + ":");
        if (!brings.isEmpty()) say.accept("  " + brings + " from its own package archive.");
        say.accept("  A small helper beside the service. The system starts it as root when the service asks it. For this it " + (storage ? "opens the storage for the time of a loan," : "starts what scans a page, under"));
        if (storage) {
            say.accept("  in a folder that no account of " + where + " but root can look into, starts what reads and writes the files for whoever borrowed it,");
            say.accept("  and ends both again. What reads and writes has an account that exists only meanwhile, no network, and sees nothing else of " + where + ".");
        } else {
            say.accept("  an account that exists only meanwhile, without network and with nothing else of " + where + " but what is plugged in there, and ends it again.");
        }
        say.accept("  The ports " + Devices.FIRST_PORT + " to " + Devices.LAST_PORT + " at " + at + " in its firewall, by which a borrowing machine reaches what it lends, in a");
        say.accept("  connection that nobody but the two machines of the loan can open.");
        if (storage) {
            say.accept("Whoever is given " + name + " sees all that is on it and can copy all of it. They can copy to it only where you say so when you give it, with");
            say.accept("  --write. They cannot delete or change what is there. It is lent only while nobody at " + where + " uses it or has it open, and while it");
            say.accept("  is lent, leave it plugged in: 'hermod mine' at " + where + " ends that, and says when it can be pulled out.");
            say.accept("While it is set up to be lent, the desktop of " + where + " does not show what is plugged in there. Whoever is at " + where + " says 'hermod mine' to");
            say.accept("  use it themselves, and 'hermod release' when it may be lent again.");
            if (any) say.accept("With --whatever-it-is, " + where + "'s system opens whatever file system is on it. Most of them were not made for disks that strangers hand you: say it only of a disk that is yours.");
        } else {
            say.accept("Whoever is given " + name + " scans whatever lies on its glass, one page at a time, and has the picture. They are not told what lies there,");
            say.accept("  and nobody at " + where + " is told that it scans, but that it can be heard. 'hermod mine' at " + where + " ends it.");
        }
        say.accept("'hermod lend " + where + " --not " + name + "' stops lending it, and 'hermod lend " + where + " --not --remove' takes all of it away.");
        if (!type.apply("Go on? (yes) ").strip().equals("yes")) { say.accept("left as it was"); return; }
        boolean before = setUpBefore;
        String known;
        boolean used;
        try {
            helped("setup lend " + sort); // it also tries whether what does the work can be closed off there, and refuses where it cannot
            known = helped("add " + name + " " + sort + " " + id + (any ? " any" : "") + slotAndPart).replaceFirst("^ok ?", "");
            used = known.endsWith(" used");
            if (used) known = known.substring(0, known.length() - 5);
            if (!Senses.WHICH.matcher(known).matches()) throw new IllegalArgumentException("the hermod on " + where + " did not say what that is");
        } catch (IllegalArgumentException refused) {
            notSetUpAfterAll(before, where);
            if (refused.getMessage().endsWith(LENT_ONLY_WHEN_SAID)) throw new IllegalArgumentException(refused.getMessage() + ". If the disk is yours: hermod lend " + where + " storage " + id + " --as " + name + " --whatever-it-is", refused);
            var says = refused.getMessage();
            int how = says.indexOf(SAY_IT_LIKE_THIS);
            if (how > 0 && says.substring(how + SAY_IT_LIKE_THIS.length()).matches("( --slot [0-9]{1,2})?( --part [0-9]{1,3})?")) {
                throw new IllegalArgumentException(says.substring(0, how) + SAY_IT_LIKE_THIS + " hermod lend " + where + " storage " + id + " --as " + name + says.substring(how + SAY_IT_LIKE_THIS.length()) + (any ? " --whatever-it-is" : ""), refused);
            }
            throw refused;
        }
        var wall = wall(there, "devices " + at + " " + Devices.FIRST_PORT + " " + Devices.LAST_PORT);
        if (!wall.isEmpty()) say.accept("its firewall:\n  " + wall.replace("\n", "\n  "));
        try {
            say.accept(there.run(hermod("share-device") + " --name " + name + " --sort " + sort + " --which " + known + " --at " + at, new byte[0]).strip());
        } catch (IOException | RuntimeException e) {
            there.run(HELPER + "drop " + name + " 2>&1 || true", new byte[0]); // the helper does not know a name that the service does not lend
            throw e;
        }
        if (storage) {
            if (used) say.accept("It is open at " + where + " now, by somebody there or by its desktop: once it is closed and unmounted there, it is lent.");
            say.accept("To let somebody read what is on it: hermod allow <person> " + where + "/" + name + ". To let them copy to it too: the same with --write.");
            say.accept("They see what is on it with: hermod files --from " + name + " --on " + where);
        } else say.accept("To let somebody use it: hermod allow <person> " + where + "/" + name + ". They use it with: hermod scan <file.png> --from " + name + " --on " + where);
    }

    /** Which of them is meant: the one that was named, or the only one. */
    private String whichSense(String where, String sort, String typed) {
        var all = senses.stream().map(p -> p.id() + (p.name().isEmpty() ? "" : " (" + p.name() + ")")).limit(20).toList();
        if (senses.isEmpty()) throw new IllegalArgumentException(where + " has no " + sort + " now that could be lent");
        if (typed.isEmpty() && senses.size() > 1) throw new IllegalArgumentException(where + " has more than one; say which with --device: " + String.join(", ", all));
        if (!typed.isEmpty() && senses.stream().noneMatch(p -> p.id().equals(typed))) throw new IllegalArgumentException(where + " has no " + sort + " that the system calls '" + typed + "'. What it has: " + String.join(", ", all));
        return typed.isEmpty() ? senses.get(0).id() : typed;
    }

    /** Somebody of the house whom the house itself has confirmed, as they were typed: their whole id, and their name. Digits are digits only behind {@code id:}: somebody can be called what another's id begins with. */
    private Plugged personOfTheHouse(String typed) throws IOException {
        var found = new ArrayList<Plugged>();
        var sure = new java.util.HashSet<String>();
        for (var p : here.ask("people", Map.of()).path("people")) {
            var id = p.path("person").asText();
            if (!Names.isMeant(typed, id, p.path("name").asText())) continue;
            found.add(new Plugged(id, p.path("name").asText()));
            if (p.path("confirmed").asBoolean()) sure.add(id);
        }
        if (found.isEmpty()) throw new IllegalArgumentException("there is no person '" + typed + "' in the house");
        if (found.size() > 1) throw new IllegalArgumentException("there are " + found.size() + " of the name '" + typed + "'; say which by the first digits: " + String.join(", ", found.stream().map(p -> Names.DIGITS + p.id().substring(0, 12)).toList()));
        if (!found.get(0).id().matches("[0-9a-f]{64}")) throw new IOException("the house said something else than who is in it");
        if (sure.isEmpty()) throw new IllegalArgumentException("a camera or a microphone is set up only for somebody whom the house itself has confirmed, and it has not confirmed " + found.get(0).name() + ". Whoever has the passphrase of the house does it once: hermod confirm " + Names.DIGITS + found.get(0).id().substring(0, 12));
        return found.get(0);
    }

    /**
     * A camera or a microphone, which is lent as one person's own. Whoever runs the machine says that it may be lent and
     * whose it is; from then on that person alone gives it, and whoever runs the machine cannot.
     */
    private void lendSense(String machine, String sort, String which, String name, Map<String, String> options) throws IOException {
        var whose = personOfTheHouse(options.getOrDefault("whose", ""));
        lookAtDevices(machine, sort);
        var where = called(machine);
        var it = whichSense(where, sort, which);
        // As it goes to a helper as root: checked by the rule that the service has for it, before anything is said or done.
        if (!it.matches(sort.equals("camera") ? "video[0-9]{1,3}" : "hw:[A-Za-z][A-Za-z0-9_-]{0,14},[0-9]{1,2}")) throw new IllegalArgumentException(where + " calls it '" + it + "', and that is no name of a " + sort + " that can be used here");
        var at = lendAddresses(machine, options);
        boolean camera = sort.equals("camera");
        var called = senses.stream().filter(p -> p.id().equals(it)).findFirst().map(Plugged::name).orElse("");
        say.accept("It is this " + sort + " of " + where + ": " + (called.isEmpty() ? it : called + " (" + it + " now)") + ".");
        say.accept("  It is the " + sort + " in this port: plugged in elsewhere, it is not lent until it is set up again. Another of the very same make in the");
        say.accept("  same port cannot be told from it, unless each says a serial number of its own.");
        say.accept("This will make on " + where + ":");
        if (!brings.isEmpty()) say.accept("  " + brings + " from its own package archive.");
        say.accept("  A small helper beside the service. The system starts it as root when the service asks it. For this it starts what sends");
        say.accept("  from the " + sort + ", under an account that exists only meanwhile and reaches nothing else of " + where + ", and ends it again.");
        say.accept("  The ports " + Devices.FIRST_PORT + " to " + Devices.LAST_PORT + " at " + at + " in its firewall, by which a borrowing machine reaches what it lends, in a");
        say.accept("  connection that nobody but the two machines of the loan can open.");
        say.accept(name + " will be " + whose.name() + "'s own: " + whose.name() + " alone can give it, from any machine and from a phone. You cannot, nor can whoever runs the");
        say.accept("  house. The house does not announce it" + (options.containsKey("no-asking") ? "." : ", and " + whose.name() + " is told who asks for it."));
        say.accept("  Whoever is root on " + where + " can use it without Hermod, and the account of the hermod service there can open it at any time once it is");
        say.accept("  set up: to set it up is to trust both. And whoever runs the machine that carries the house's messages can read in them that it is asked");
        say.accept("  for, under which name, by whom, and who has it; never what it " + (camera ? "sees." : "hears."));
        say.accept("Whoever is given it " + (camera ? "sees what that camera sees" : "hears what that microphone hears") + ", for as long as each loan lasts, and can keep it.");
        say.accept("While it is used, nobody else at " + where + " can use that " + sort + ". Whoever is logged in at " + where + " itself is told, by a notice on the screen or");
        say.accept("  a line on a text console, and so is whoever logs in there later; where they cannot be told, it is not lent. On a");
        say.accept("  locked screen the notice may be seen only once it is unlocked. Whoever came over the network is not told. Anybody at " + where + " can end it");
        say.accept("  with 'hermod mine', and it stays off until the same account releases it there, or root, or that time is over.");
        say.accept("It is lent also while nobody is logged in there. Then nothing on " + where + " shows that it is on" + (camera ? " but the camera's own light, if it has one." : ": a microphone has no light."));
        say.accept("'hermod lend " + where + " --not " + name + "' stops lending it, and 'hermod lend " + where + " --not --remove' takes all of it away.");
        if (!type.apply("Go on? (yes) ").strip().equals("yes")) { say.accept("left as it was"); return; }
        boolean before = setUpBefore;
        String is;
        try {
            helped("setup lend " + sort); // it also tries whether what sends can be closed off there, and refuses where it cannot
            is = helped("add " + name + " " + sort + " " + it).replaceFirst("^ok ?", "");
            if (!Senses.WHICH.matcher(is).matches()) throw new IllegalArgumentException("the hermod on " + where + " did not say what that " + sort + " is");
        } catch (IllegalArgumentException refused) {
            notSetUpAfterAll(before, where);
            throw refused;
        }
        try {
            var wall = wall(there, "devices " + at + " " + Devices.FIRST_PORT + " " + Devices.LAST_PORT);
            if (!wall.isEmpty()) say.accept("its firewall:\n  " + wall.replace("\n", "\n  "));
            say.accept(there.run(hermod("share-device") + " --name " + name + " --sort " + sort + " --which " + is + " --whose " + Names.DIGITS + whose.id() + " --at " + at + (options.containsKey("no-asking") ? " --no-asking" : ""), new byte[0]).strip());
        } catch (IOException | RuntimeException e) {
            // What was lent under that name before is lent still; and where that cannot be brought back, it is said.
            try {
                helped("undo " + name);
            } catch (IOException | RuntimeException not) {
                say.accept("What was set up for " + name + " on " + where + " could not be undone: " + not.getMessage() + ". There, as root: sh /opt/hermod/devices.sh undo " + name);
            }
            throw e;
        }
        say.accept(whose.name() + " gives it with: hermod allow <person> " + where + "/" + name + " --once, or --for 3d. Whoever has it uses it with: hermod " + (camera ? "see " : "hear ") + name + " --on " + where);
    }

    private void queueIsThere(String where, String which) {
        if (!queues.contains(which)) throw new IllegalArgumentException(where + " has no printer whose queue is called '" + which + "'" + (queues.isEmpty() ? ", and no other that can be lent" : ". Its queues are: " + String.join(", ", queues)));
    }

    /**
     * Where the device was refused after the machine was set up for it: what that setting up made is taken away again
     * if the machine was set up for nothing before, and so lends and borrows nothing now; else it stays, as it was, and
     * whoever asked hears how to take it away.
     */
    private void notSetUpAfterAll(boolean before, String called) throws IOException {
        if (before) {
            say.accept("What was put on it for devices before stays. To take it away: hermod lend " + called + " --not --remove");
            return;
        }
        var left = there.run(HELPER + "remove 2>&1 || true", new byte[0]).lines().filter(l -> l.startsWith("hermod: ")).map(l -> l.substring(8)).toList();
        left.forEach(say);
        say.accept(left.isEmpty() ? "What was put on it for that was taken away again." : "What was put on it for that was taken away again, but for that.");
    }

    /**
     * Have a machine lend a device no more; or, with an empty name, no device at all, and take away what was put there
     * to lend and borrow them.
     *
     * @param machine its name, or empty for this one
     * @param name    the device's name; empty for all of it
     */
    void lendNoMore(String machine, String name, Map<String, String> options) throws IOException {
        lookWhetherWindows();
        if (windows) throw new IllegalArgumentException(LINUX_ONLY);
        var called = called(machine);
        if (name.isEmpty()) {
            if (!type.apply("Every device that " + called(machine) + " lends is taken back, and what was put there to lend and borrow devices is taken away. Go on? (yes) ").strip().equals("yes")) {
                say.accept("left as it was");
                return;
            }
            removeDevices(machine);
            return;
        }
        Devices.name(name);
        try {
            say.accept(there.run(hermod("share-device") + " --name " + name + " --not", new byte[0]).strip());
        } catch (IOException e) {
            if (!String.valueOf(e.getMessage()).startsWith("this machine lends no device called")) throw e;
            say.accept(e.getMessage()); // and the helper forgets it all the same, if it knows it
        }
        if (mac) ofAMac(machine).drop(name);
        else helped("drop " + name);
        say.accept("To take what was put there for devices off the machine: hermod lend " + called + " --not --remove");
    }

    /** Everything lent ends, and what was put on the machine for devices goes, with the packages that came with it and the rule in its firewall. */
    private void removeDevices(String machine) throws IOException {
        say.accept(there.run(hermod("share-device") + " --not --all", new byte[0]).strip());
        if (mac) { ofAMac(machine).remove(); return; }
        var left = there.run(HELPER + "remove 2>&1 || true", new byte[0]).lines().filter(l -> l.startsWith("hermod: ")).map(l -> l.substring(8)).toList();
        left.forEach(say); // what stays, and why: it is said and not passed over
        var wall = wall(there, "no-devices");
        if (!wall.isEmpty() && !wall.startsWith("hermod: no ufw")) say.accept("its firewall:\n  " + wall.replace("\n", "\n  "));
        say.accept(left.isEmpty() ? "what was put there for devices is gone" : "what was put there for devices is gone, but for that");
    }

    /**
     * Have people at a machine borrow USB devices that others lend; or no more, with {@code not} and {@code remove}.
     * With {@code whatever-it-is}, a device of any kind but those that are never taken, where the person who borrows it
     * says so too: whoever runs the machine says it here, and the service there cannot.
     *
     * @param machine its name, or empty for this one
     */
    void borrows(String machine, Map<String, String> options) throws IOException {
        boolean any = options.containsKey("whatever-it-is");
        var where = called(machine);
        var called = called(machine);
        if (options.containsKey("not")) {
            lookWhetherWindows();
            if (windows) throw new IllegalArgumentException(LINUX_ONLY);
            if (!options.containsKey("remove")) { say.accept("To take what was put there for devices off the machine: hermod borrows " + called + " --not --remove"); return; }
            if (!type.apply("What was put on " + where + " to borrow and lend devices is taken away: what is borrowed there is given back, and what it lends is taken back. Go on? (yes) ").strip().equals("yes")) {
                say.accept("left as it was");
                return;
            }
            removeDevices(machine);
            return;
        }
        lookWhetherWindows();
        if (mac) { ofAMac(machine).borrows(any); return; }
        lookAtDevices(machine, "borrow");
        say.accept("This lets people at " + where + " borrow USB devices that other machines of the house lend. It brings to " + where + ":");
        say.accept((brings.isEmpty() ? "  (socat, openssl, usbip and setfacl are there already)" : "  " + brings + " from its own package archive,") + " and a small helper beside the service,");
        say.accept("  which the system starts as root when the service asks it, to attach a borrowed device and to let it go again.");
        say.accept("  The kernel there listens to a borrowed device only once the helper has read what it says that it is, and then only to");
        say.accept("  storage, a printer, a scanner or camera for pictures, and sound that only plays, each part of it only where the drivers");
        say.accept("  there that would take it are for those. Never to a keyboard, a mouse, a hub, Bluetooth, a reader for smart cards, a camera");
        say.accept("  or a microphone. A disk that is borrowed there is not mounted by itself.");
        if (any) {
            say.accept("With --whatever-it-is, it takes a device of any other kind too, where the person who borrows it says so for that loan. A");
            say.accept("  machine that takes devices of any kind trusts the machines of the house that lend to it, and its own service, as if they");
            say.accept("  plugged the device in by hand.");
        } else {
            say.accept("  A device of any other kind it takes only where it was set up with --whatever-it-is.");
        }
        say.accept("A printer, speakers and a screen of another machine can be borrowed there as well; for those nothing runs as root.");
        say.accept("'hermod borrows " + called + " --not --remove' takes it away.");
        if (!type.apply("Go on? (yes) ").strip().equals("yes")) { say.accept("left as it was"); return; }
        helped("setup borrow" + (any ? " any" : ""));
        say.accept("From now on people at " + where + " borrow a device with: hermod use <its name> --on <the machine that lends it>" + (any ? " [--whatever-it-is]" : ""));
    }

    // ── what a machine does for itself when the house asks ──

    /**
     * Have a machine bring itself up to date and start again when the house asks it; or no more. It is off on every
     * machine until this was said for it, by somebody who can become root there.
     *
     * @param machine its name, or empty for this one
     * @param options {@code not} to take it away
     */
    void upkeep(String machine, Map<String, String> options) throws IOException {
        lookWhetherWindows();
        if (windows) throw new IllegalArgumentException("not for a Windows machine in this version");
        var name = called(machine);
        if (options.containsKey("not")) {
            say.accept(there.run(hermod("share-upkeep") + " --not", new byte[0]).strip());
            there.run(asRoot() + "/opt/hermod/upkeep.sh remove", new byte[0]);
            say.accept("the way to it is closed, and what was put on " + name + " for it is gone");
            return;
        }
        if (there.run("command -v apt-get >/dev/null 2>&1 && echo apt; true", new byte[0]).isBlank()) throw new IllegalArgumentException(name + " has no apt-get, and this knows no other way to bring a machine up to date");
        say.accept("This lets the house ask " + name + " to bring itself up to date, and to start again.");
        say.accept("  Hermod's service there gets no right to do either. A small helper is put beside it, which the system starts as root when the");
        say.accept("  service asks, and which does three things and no others: ask the archives for news, bring packages up to date that are");
        say.accept("  installed already, and start the machine again. What a newer package needs comes with it; nothing is taken away.");
        say.accept("  Nobody else may ask for it until you give it to them by name. A machine's hand does not bring it, and neither does a grant");
        say.accept("  for everything: hermod allow <who> " + called(machine) + "/upkeep");
        say.accept("  The kernel, the drivers, docker and systemd and their like are left out unless whoever asks says all. A program is refused");
        say.accept("  where it would end somebody's work. Every request is in the door's record: hermod used");
        say.accept("'hermod upkeep" + (machine.isEmpty() ? "" : " " + machine) + " --not' takes it away.");
        if (!type.apply("Go on? (yes) ").strip().equals("yes")) { say.accept("left as it was"); return; }
        var said = there.run(asRoot() + "/opt/hermod/upkeep.sh setup 2>&1 || true", new byte[0]).strip();
        var last = said.lines().reduce((a, b) -> b).orElse("");
        if (last.startsWith("hermod: ")) throw new IllegalArgumentException(last.substring(8)); // it said why not, in words for whoever asked
        if (!last.equals("on")) throw new IOException("that did not go through: " + said);
        say.accept(there.run(hermod("share-upkeep"), new byte[0]).strip());
    }

    // ── the page for phones ──

    /**
     * Have a machine serve the page, and open its firewall for it; or neither any more.
     *
     * @param machine its name, or empty for this one
     * @param options {@code at}, or the address at which it carries; {@code not}; {@code name}, {@code certificate} and {@code key}
     */
    void page(String machine, Map<String, String> options) throws IOException {
        lookWhetherWindows();
        if (options.containsKey("not")) {
            there.run(hermod("serve-page") + " --not", new byte[0]);
            if (!windows) there.run(asRoot() + "/opt/hermod/page-cert.sh --not 2>/dev/null || true", new byte[0]);
            say.accept(wall(there, "no-page"));
            say.accept("there is no page for phones there any more");
            return;
        }
        var at = address(machine, options);
        var outside = "";
        if (windows && options.containsKey("tailscale")) throw new IllegalArgumentException("a Windows machine serves the page under the house's own certificate in this version; --tailscale is for a Linux machine");
        if (options.containsKey("tailscale")) {
            // A certificate that phones believe by themselves is for a name, and Tailscale has one for each machine in it.
            var ts = tailscaleInfo(true);
            say.accept("This asks Tailscale for a certificate for " + ts.certDomain() + ", which phones believe without a warning if they are in your Tailscale.");
            say.accept("That name is then in the public lists of certificates, for good, where anybody can read it. A timer of the system has it renewed.");
            if (!type.apply("Go on? (yes) ").strip().equals("yes")) { say.accept("left as it was"); return; }
            var files = there.run(asRoot() + "/opt/hermod/page-cert.sh " + quoted(ts.certDomain()), new byte[0]).strip().split(" ");
            if (files.length != 2 || !files[0].startsWith("/etc/hermod/")) throw new IOException("that was not understood: " + String.join(" ", files));
            var port = at.replaceFirst("^[^:]*", "");
            var addresses = at.replaceFirst(":[0-9]+$", "");
            if (!List.of(addresses.split(",")).contains(ts.ip())) addresses += "," + ts.ip();
            else if (!addresses.endsWith(ts.ip())) throw new IllegalArgumentException("say its address in Tailscale last: --at " + addresses.replace("," + ts.ip(), "").replace(ts.ip() + ",", "") + "," + ts.ip());
            at = addresses + port;
            outside = " --outside-name " + quoted(ts.certDomain()) + " --outside-certificate " + quoted(files[0]) + " --outside-key " + quoted(files[1]);
        }
        var command = new StringBuilder(hermod("serve-page")).append(" --at ").append(at).append(outside);
        for (var o : List.of("name", "certificate", "key")) if (options.containsKey(o)) command.append(" --").append(o).append(' ').append(quoted(options.get(o)));
        var since = heardOfThePage(machine, "0").path("since").asText("0");
        var said = there.run(command.toString(), new byte[0]).strip().split(" ", 3);
        if (said.length != 3 || !said[0].matches("[0-9.,]+") || !said[1].matches("[0-9]+")) throw new IOException("that was not understood: " + String.join(" ", said));
        openFor("page", said[0].replace(',', ' '), said[1]);
        // That machine began anew for this. If it carries the messages, this one lost its connection for a moment, and has yet to hear of the page.
        boolean heard = false;
        for (int i = 0; i < 100 && !(heard = heardOfThePage(machine, since).path("heard").asBoolean()); i++) {
            try { Thread.sleep(pageSteps); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
        }
        say.accept(said[2] + (heard ? ". Now: hermod phone add" : ". This computer has not heard of it from there yet. In a minute: hermod phone add"));
    }

    /** How long is waited between two looks whether this computer has heard of the page, in milliseconds: a hundred of them at most. */
    static int pageSteps = 300;

    private JsonNode heardOfThePage(String machine, String since) {
        try { return here.ask("page-heard", Map.of("machine", machine, "since", since)); }
        catch (IOException | IllegalArgumentException e) { return LocalSocket.JSON.createObjectNode(); } // then it is not known, and that is said
    }

    // ── taking it off ──

    /**
     * Take a machine out of the house, and hermod off it.
     *
     * @param machine its name in the house
     * @param lost    it is gone, or somebody has it: its keys never count again, and nothing is done there
     * @param without numbers of what was signed there and is not to be signed again
     */
    void uninstall(String machine, boolean lost, String without) throws IOException {
        boolean carried = false;
        for (var c : here.ask("carriers", Map.of()).path("carriers")) carried |= c.path("name").asText().equalsIgnoreCase(machine);
        var change = new TreeMap<>(Map.of("change", "machine-out", "machine", machine));
        if (lost) change.put("lost", "yes");
        if (!without.isEmpty()) change.put("without", without);
        if (sign(change) == null) { say.accept("left as it was"); return; }
        if (!lost) lookWhetherWindows();
        if (!lost && windows) say.accept(powershell("$u = Join-Path $env:TEMP 'hermod-uninstall.ps1'; Copy-Item \"$env:ProgramFiles\\hermod\\uninstall.ps1\" $u; & $u; $r = $LASTEXITCODE; Remove-Item $u; exit $r").strip());
        var stays = "";
        if (!lost && !windows) {
            var lines = new ArrayList<>(there.run("d=$(mktemp -d) && cp /opt/hermod/uninstall*.sh $d/ && " + asRoot() + "$d/uninstall.sh 2>&1; r=$?; rm -rf $d; echo ended=$r", new byte[0]).strip().lines().toList());
            // It goes on where something fails, and says last what it could not remove; all that it said before is wanted too.
            var ended = lines.isEmpty() ? "" : lines.remove(lines.size() - 1);
            if (!ended.equals("ended=0")) stays = lines.isEmpty() ? "that did not go through" : lines.remove(lines.size() - 1).replaceFirst("^hermod: ", "");
            if (!lines.isEmpty()) say.accept(String.join("\n", lines));
        }
        if (carried) openPorts();
        if (!stays.isEmpty()) throw new IOException(stays);
    }

    // ── the means ──

    /** What a Windows machine is sent, beside the program itself. */
    static final List<String> FOR_WINDOWS = List.of("install.ps1", "uninstall.ps1", "firewall.ps1", "space.ps1", "java-modules.txt");

    /**
     * What a Linux machine or a Mac is sent, beside the program itself: all of it, the parts for Windows too. A
     * machine that was installed installs others in its turn, of any kind, and until 2026-12-21 it could not install
     * a Windows machine, because those parts had been left behind on the way to it.
     */
    static final List<String> PARTS = Stream.concat(Stream.of("install.sh", "runtime.sh", "uninstall.sh", "install-mac.sh", "uninstall-mac.sh", "firewall.sh", "space.sh", "page-cert.sh", "rooms.sh", "upkeep.sh", "devices.sh", "carry.sh", "lent.pl", "devices-mac.pl", "carry-mac.sh", "from-mac.sh", "java-mac.sh", "show-keys.conf", "hermod.service"), FOR_WINDOWS.stream()).toList();

    /**
     * Whether another machine can be installed from one with this system, as {@code os.name} gives it: what stands
     * in the way, or null. The copying uses what a Linux machine has; the tar of a Mac and of Windows does not know
     * all of it, and a Windows machine keeps only its own parts.
     */
    static String cannotInstallFrom(String system) {
        if (system.startsWith("Mac")) return "another computer is installed from a Linux computer of the house, and this one is a Mac";
        if (system.startsWith("Windows")) return "another computer is installed from a Linux computer of the house, and this one runs Windows";
        return null;
    }

    /** The program, and for a carrier its server, as one file. Without a {@code dist}, only what goes along with it. */
    static byte[] packed(Path dist, Path server, Path restic, Path syncthing) throws IOException {
        var command = new ArrayList<>(List.of("tar", "-czf", "-"));
        if (dist != null) {
            command.addAll(List.of("-C", dist.toString(), "bin", "lib"));
            command.addAll(PARTS);
            if (Files.exists(dist.resolve(NativeProgram.MADE_FROM))) command.add(NativeProgram.MADE_FROM);
        }
        if (server != null || restic != null || syncthing != null) command.addAll(List.of("--transform", "s|^.*/nats-server[^/]*$|nats-server|", "--transform", "s|^.*/restic-[^/]*$|restic|", "--transform", "s|^.*/syncthing-[^/]*$|syncthing|", "-P"));
        if (server != null) command.add(server.toAbsolutePath().toString());
        if (restic != null) command.add(restic.toAbsolutePath().toString());
        if (syncthing != null) command.add(syncthing.toAbsolutePath().toString());
        return output(command, new byte[0]);
    }

    /** The directory that this program runs from. */
    static Path dist() throws IOException {
        var dir = Kind.file().getParent().getParent(); // from lib, or from bin
        if (!Files.exists(dir.resolve("install.sh"))) throw new IOException("this is not run from where hermod can be copied; build it with ./gradlew installDist and use its bin/hermod");
        return dir;
    }

    static Shell ssh(String host) {
        if (!host.matches("[A-Za-z0-9_][A-Za-z0-9_.@:-]{0,200}")) throw new IllegalArgumentException("'" + host + "' is not a name for ssh");
        return through(command -> List.of("ssh", "-o", "BatchMode=yes", "-o", "ConnectTimeout=10", "-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=4", host, command));
    }

    static Shell local() { return through(command -> List.of("sh", "-c", command)); }

    private static Shell through(java.util.function.Function<String, List<String>> words) {
        return new Shell() {
            @Override public String run(String command, byte[] in) throws IOException { return new String(output(words.apply(command), in, null, 0), StandardCharsets.UTF_8); }
            @Override public String run(String command, byte[] in, int seconds) throws IOException { return new String(output(words.apply(command), in, null, seconds), StandardCharsets.UTF_8); }
            // A Java runtime is larger than the memory that this command has.
            @Override public String run(String command, Path in) throws IOException { return new String(output(words.apply(command), null, in, 0), StandardCharsets.UTF_8); }
        };
    }

    private static String quoted(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    static byte[] output(List<String> command, byte[] in) throws IOException { return output(command, in, null, 0); }

    /** A program that did not go well: what it wrote says why, and with which number it ended is there beside that. */
    static final class WentWrong extends IOException {
        final String number;

        WentWrong(String program, int code, String wrote) {
            super(why(program, code, wrote));
            number = program + " ended with " + code;
        }

        /** What SSH writes of itself on every connection, such as that the other end is old, is not why. */
        private static String why(String program, int code, String wrote) {
            var why = (program.equals("ssh") ? wrote.replaceAll("(?m)^\\*\\* .*\\R?", "") : wrote).strip();
            return why.isEmpty() ? program + " ended with " + code : why.replaceFirst("^hermod: ", "");
        }
    }

    /**
     * @param file    what is typed to it instead, straight from a file
     * @param seconds after which it is waited for no longer, and ended as far as whoever asks may; 0 is as long as it takes
     */
    private static byte[] output(List<String> command, byte[] in, Path file, int seconds) throws IOException {
        var b = new ProcessBuilder(command);
        if (file != null) b.redirectInput(file.toFile());
        var p = b.start();
        var wrong = new ByteArrayOutputStream();
        var errors = CompletableFuture.runAsync(() -> { try { p.getErrorStream().transferTo(wrong); } catch (IOException e) { /* then there is nothing to read */ } });
        var feeding = CompletableFuture.runAsync(() -> { try (var out = p.getOutputStream()) { if (in != null) out.write(in); } catch (IOException e) { /* it did not want it */ } });
        // Read beside: where something that it started is left, what it says has no end.
        var saying = seconds == 0 ? null : CompletableFuture.supplyAsync(() -> { try { return p.getInputStream().readAllBytes(); } catch (IOException e) { return new byte[0]; } });
        byte[] out;
        try {
            if (saying == null) out = p.getInputStream().readAllBytes();
            else try { out = saying.get(seconds, java.util.concurrent.TimeUnit.SECONDS); }
            catch (java.util.concurrent.TimeoutException e) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
                throw new NoAnswer("no answer within " + seconds + " seconds");
            } catch (java.util.concurrent.ExecutionException e) { throw new IOException(e.getCause()); }
            int code = p.waitFor();
            errors.join();
            feeding.join();
            if (code != 0) {
                throw new WentWrong(command.get(0), code, wrong.toString(StandardCharsets.UTF_8));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
        return out;
    }
}
