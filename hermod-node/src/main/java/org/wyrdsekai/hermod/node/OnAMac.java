package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * What stands on a Mac in the place of what lending and borrowing use on Linux. Its own programs do most of it: perl
 * starts something in a group of its own (Linux: setsid), and chmod lets one account at a socket (Linux: setfacl). What
 * makes the protected way, socat with the openssl that comes along with it, and what plays and converts, ffmpeg and mpv, is Homebrew's.
 *
 * <p>Homebrew's programs can be exchanged by the person whom it belongs to. So the service runs none of them before
 * whoever runs that Mac said that it lends or borrows: root then writes down which Homebrew is meant ({@code devices-mac.pl}),
 * and where nothing is written, this finds nothing.</p>
 */
final class OnAMac {

    private OnAMac() {}

    /** Where Homebrew can be: on Apple's own chip, and on an Intel processor. */
    static final List<Path> HOMEBREWS = List.of(Path.of("/opt/homebrew"), Path.of("/usr/local"));
    /** Where root writes down which it is, and what this Mac was set up for. */
    static final Path SET_UP = Path.of("/etc/hermod-devices");
    static final Path CHMOD = Path.of("/bin/chmod");
    /** Where the helper as root listens, on a Mac that lends. */
    static final Path HELPER = Path.of("/var/run/hermod-devices.sock");
    /** How the command is started there as root: where root alone can have put it. /usr/local/bin can be Homebrew's, and its owner's to change. */
    static final String HERMOD = "sudo -n /opt/hermod/bin/hermod";
    /** What somebody is told to type to do something as root here. A Mac's sudo looks for a bare name in folders that are not root's. */
    static String sudoHermod() { return here() ? "sudo /opt/hermod/bin/hermod" : "sudo hermod"; }

    /** What a Mac lends. */
    static final List<String> LENDS = List.of("speakers", "screen", "camera", "microphone");
    static final String LENDS_ONLY = "a Mac lends its speakers, its screen, a camera and a microphone in this version, and nothing else";
    /** Hermod's own helper, which macOS is asked to allow the camera, the microphone and a recording of the screen; and what a person at a Mac does with it. */
    static final Path APP = Path.of("/opt/hermod/Hermod.app/Contents/MacOS/Hermod"), FROM = Path.of("/opt/hermod/from-mac.sh");
    static final String NO_HELPER = "Hermod's helper for a Mac is not on this one, and without it macOS gives nobody its camera, its microphone or what is on its screen. INSTALL.md, 'The camera, the microphone and the screen of a Mac', says how it is built; then install Hermod there once more";
    static final String NO_USB = "a USB device cannot be borrowed as such at a Mac: its system cannot be made to believe that something is plugged into it. Where the machine that has it lends it by what is done with it, it can be used here:"
        + " what is on a stick or a card with hermod files, fetch and put, a scanner with hermod scan, and a printer with hermod print";

    /** Whether this is one. */
    static boolean here() { return System.getProperty("os.name", "").startsWith("Mac"); }

    /** A program of Homebrew's, where whoever runs this Mac had it set up for lending or borrowing; else null. */
    static Path program(String name) { return program(SET_UP, name); }

    static Path program(Path setUp, String name) {
        var at = homebrew(setUp);
        var p = at == null ? null : at.path().resolve("bin").resolve(name);
        return p != null && Files.isExecutable(p) ? p : null;
    }

    /** The openssl that came along with socat, the newest where there is more than one. The one of the system is another program under that name, and cannot make the keys of a loan. */
    static Path openssl() { var at = homebrew(SET_UP); return openssl(at == null ? null : at.path()); }

    static Path openssl(Path homebrew) {
        if (homebrew == null) return null;
        try (var all = Files.list(homebrew.resolve("opt"))) {
            return all.filter(p -> p.getFileName().toString().matches("openssl@[0-9]{1,2}")).filter(p -> Files.isExecutable(p.resolve("bin/openssl")))
                .max(java.util.Comparator.comparingInt(p -> Integer.parseInt(p.getFileName().toString().substring(8)))).map(p -> p.resolve("bin/openssl")).orElse(null);
        } catch (IOException none) {
            return null;
        }
    }

    /** Homebrew's folder, and the number of the account whose it is, as root wrote both down. */
    record Homebrew(Path path, long owner) {}

    /** Which Homebrew root wrote down; null where nothing was, or not by root alone, or something else than one of the two. */
    static Homebrew homebrew(Path setUp) {
        try {
            var file = setUp.resolve(".homebrew");
            for (var p : List.of(setUp, file)) {
                if (Files.isSymbolicLink(p) || !Files.getOwner(p, LinkOption.NOFOLLOW_LINKS).equals(Files.getOwner(Path.of("/"))) && setUp.equals(SET_UP)) return null;
                var mode = Files.getPosixFilePermissions(p, LinkOption.NOFOLLOW_LINKS);
                if (mode.contains(PosixFilePermission.GROUP_WRITE) || mode.contains(PosixFilePermission.OTHERS_WRITE)) return null;
            }
            var said = Files.readString(file).strip().split(" ");
            if (said.length != 2 || !said[1].matches("[0-9]{1,10}")) return null;
            return HOMEBREWS.stream().filter(h -> h.toString().equals(said[0])).findFirst().map(h -> new Homebrew(h, Long.parseLong(said[1]))).orElse(null);
        } catch (IOException | RuntimeException notSetUp) {
            return null;
        }
    }

    /**
     * Why nothing of Homebrew's is run for a loan now, or null. Looked at when the Mac is set up, by root, and again here each
     * time that somebody borrows: whose Homebrew is may have changed since, or who can write in it, or what its owner may.
     */
    static String untrusted() {
        var at = homebrew(SET_UP);
        return at == null ? null : untrusted(at, OnAMac::isAdmin);
    }

    static String untrusted(Homebrew at, Predicate<String> admin) {
        try {
            var under = at.path().toRealPath();
            var owner = Files.getOwner(under.resolve("Cellar")).getName();
            if (((Number) Files.getAttribute(under.resolve("Cellar"), "unix:uid")).longValue() != at.owner()) return "Homebrew on this Mac belongs to another account than when it was set up. At a computer of the house, say hermod borrows once more";
            if (!admin.test(owner)) return "Homebrew on this Mac belongs to " + owner + ", who is no admin of it any more: what it installs would be run for others here";
            var all = new java.util.ArrayList<Path>();
            for (var d : List.of("bin", "opt", "Cellar", "lib")) all.add(under.resolve(d));
            var ssl = openssl(at.path());
            if (ssl != null) all.add(ssl.toRealPath());
            for (var p : List.of("socat", "ffmpeg", "ffprobe", "mpv")) if (Files.exists(at.path().resolve("bin").resolve(p))) all.add(at.path().resolve("bin").resolve(p).toRealPath());
            for (var first : all) {
                if (!first.startsWith(under)) return first + " lies outside of Homebrew's own folder, so nothing of it is run";
                for (var p = first; p != null && p.startsWith(under); p = p.getParent()) {
                    var a = Files.readAttributes(p, java.nio.file.attribute.PosixFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    long uid = ((Number) Files.getAttribute(p, "unix:uid", LinkOption.NOFOLLOW_LINKS)).longValue(), gid = ((Number) Files.getAttribute(p, "unix:gid", LinkOption.NOFOLLOW_LINKS)).longValue();
                    if (uid != 0 && uid != at.owner() || a.permissions().contains(PosixFilePermission.OTHERS_WRITE)
                        || a.permissions().contains(PosixFilePermission.GROUP_WRITE) && gid != 0 && !a.group().getName().equals(admins)) return "others than the admins of this Mac could change " + p + ", so nothing of it is run";
                }
            }
            return null;
        } catch (IOException | RuntimeException e) {
            return "who could change Homebrew's programs on this Mac cannot be told now, so nothing of them is run";
        }
    }

    /** The group of those who may administer a Mac. Another where it is tried out. */
    static volatile String admins = "admin";

    private static boolean isAdmin(String account) {
        if (!LetIn.isAccount(account)) return false;
        try {
            var p = new ProcessBuilder("/usr/bin/id", "-Gn", account).redirectErrorStream(true).start();
            var said = new String(p.getInputStream().readNBytes(10_000), java.nio.charset.StandardCharsets.UTF_8);
            return p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0 && List.of(said.strip().split("\\s+")).contains(admins);
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** A command in a session of its own, so that all that it starts is in one group and can be ended together. A Mac has no setsid; perl, which it has, can do it. */
    static Stream<String> inItsOwnGroup() { return Stream.of("/usr/bin/perl", "-MPOSIX=setsid", "-e", "setsid() or exit 1; exec @ARGV or exit 1", "--"); }

    /** The words by which one account, and no other, is let through a folder, or at a socket. A Mac keeps such a rule beside the rights of a file as Linux does. */
    static List<String> lets(Path chmod, String account, boolean folder, Path at) {
        return List.of(chmod.toString(), "+a", "user:" + account + " allow " + (folder ? "search" : "read,write"), at.toString());
    }
}
