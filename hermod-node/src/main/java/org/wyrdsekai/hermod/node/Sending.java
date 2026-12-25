package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * What {@code hermod files}, {@code hermod fetch}, {@code hermod put} and {@code hermod scan} do ({@link Copying}); what {@code hermod print}, {@code hermod play} and {@code hermod show} do, and the other way round {@code hermod see}
 * and {@code hermod hear}, which receive what a camera or a microphone of another machine gives. They run as the person who types them, with
 * the person's own rights to their files, and not in the service: they send a document, sound, or a picture with its
 * sound into the way of a loan, at the socket that only this person's account reaches.
 *
 * <p>A device that they have borrowed already is used, and stays theirs. Any other is borrowed for this alone, and given
 * back at the end, whatever the end was.</p>
 */
final class Sending {

    /** Asks the program on this machine. */
    interface Asks { JsonNode ask(String what, Map<String, String> args) throws IOException; }

    /** After so long without an answer, whoever waits is told why that may be. Shorter where it is tried out. */
    static volatile long waitsFor = 4_000;
    static final String WAITS = "still waiting for an answer. A machine that was just set up, changed or started takes nothing for half a minute; then this goes on by itself";

    /** For so long whoever gives a device waits for its machine, and for the device, to be heard. Shorter where it is tried out. */
    static volatile long hearsWithin = 20_000;
    static final String WAITS_TO_HEAR = "that machine, or what it lends, is not heard yet. A machine that was told to lend something a moment ago starts again and is heard a few seconds later: waiting for it";

    /**
     * Ask about a device, and wait a little where it is not heard yet: a machine that was told to lend something
     * starts again, is not heard for some seconds, and says only then what it lends. Whoever gives the device to
     * somebody at once would be told that the machine is not heard, or that it lends no such thing. Only those two
     * refusals are waited for, it is said once why, and when the time is over the refusal stands as it was said. A
     * machine that is not heard is waited for the whole time; a name that a machine does not lend, a quarter of it,
     * so that a name typed wrongly costs five seconds and not twenty.
     */
    static JsonNode whenHeard(Consumer<String> say, Asks ask, String what, Map<String, String> args) throws IOException {
        long end = System.nanoTime() + hearsWithin * 1_000_000;
        long nameEnds = 0; // a machine that is heard says at once what it lends: a name that it still does not know is soon taken for a wrong one
        boolean said = false;
        while (true) {
            try {
                return ask.ask(what, args);
            } catch (IllegalArgumentException refused) {
                var why = refused.getMessage() == null ? "" : refused.getMessage();
                boolean machine = why.contains(Words.NOT_HEARD_NOW), name = why.contains(Words.NOT_HEARD);
                long now = System.nanoTime();
                if (name && nameEnds == 0) nameEnds = now + hearsWithin * 1_000_000 / 4;
                if (!machine && !name || now >= end || name && now >= nameEnds) throw refused;
                if (!said) say.accept(WAITS_TO_HEAR);
                said = true;
                try { Thread.sleep(Math.max(1, Math.min(1_500, hearsWithin / 12))); } catch (InterruptedException over) { Thread.currentThread().interrupt(); throw refused; }
            }
        }
    }

    /**
     * Ask, and say once why it may take long when it does: the machine that lends answers nobody for half a minute
     * after it was changed, and whoever asks then waits for it without a word of their own.
     */
    static JsonNode patiently(Consumer<String> say, Asks ask, String what, Map<String, String> args) throws IOException {
        var answered = new java.util.concurrent.atomic.AtomicBoolean();
        var tells = new Thread(() -> {
            try { Thread.sleep(waitsFor); } catch (InterruptedException over) { return; }
            if (!answered.get()) say.accept(WAITS);
        }, "hermod-waits");
        tells.setDaemon(true);
        tells.start();
        try {
            return ask.ask(what, args);
        } finally {
            answered.set(true);
            tells.interrupt();
        }
    }

    /** Asks the person for something that is not shown while they type it. */
    interface Secret { String ask(String prompt) throws IOException; }

    /** More than this a printer does not take: {@code carry.sh} at the other machine says the same. */
    static final long MOST = 100_000_000;
    /** So much of what the other machine says at the end is read, in bytes. It is a line. */
    static final int ANSWER = 300;
    /**
     * What ffmpeg may take a file of the person's for: films and music as people have them. A file is what it holds and
     * not what it is called, and one that is a list has other files of theirs opened, or an address: so the kinds that
     * are lists are not among these, and nothing is opened but files.
     */
    static final List<String> ONLY = List.of("-protocol_whitelist", "file,pipe", "-format_whitelist", "mov,mp4,matroska,webm,mpegts,avi,ogg,flac,mp3,wav,aac");
    /** The codec takes pictures of an even width and height only: a line is left out of one that is odd. */
    private static final List<String> H264 = List.of("-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2", "-c:v", "libx264", "-preset", "veryfast", "-tune", "zerolatency", "-pix_fmt", "yuv420p", "-g", "50", "-c:a", "aac", "-f", "mpegts", "-");
    private static final String TAKEN_BACK = "the connection ended before all of it was sent: somebody at that machine may have taken it back or logged out, its time may be over, or it could not be played there";
    /** All of it was sent, and the other machine did not say that it came to its end: a short film is sent whole long before it is over. */
    private static final String NOT_TO_ITS_END = "it ended there before it was over: somebody at that machine may have taken it back or logged out, or its time may be over";

    /** What a command sends to, or receives from: its name and machine, where that is, and what it takes or gives. */
    private record To(String name, String machine, Path way, String takes) {}

    /** What is done with it once it is there. */
    private interface Sends { void to(To at) throws IOException; }

    private final Asks ask;
    private final Secret pin;
    private final Consumer<String> say;
    /** Where what a program of this machine says of the person's own file goes: to them, as it says it. */
    Consumer<String> theirs = System.err::println;
    private final Map<String, String> env;
    /** Held while something is borrowed or given back, so that whoever ends this in the middle of it waits for how it came out. */
    private final ReentrantLock lending = new ReentrantLock();
    /** What this borrowed and has not given back. */
    private To ours;
    private volatile boolean ended;
    private volatile Process runs;
    /** For so long a command waits for another of the same person that sends to the same device. */
    Duration patience = Duration.ofMinutes(10);

    /** @param env the person's environment: where their programs are, and which screen is theirs */
    Sending(Asks ask, Secret pin, Consumer<String> say, Map<String, String> env) {
        this.ask = ask;
        this.pin = pin;
        this.say = say;
        this.env = env;
    }

    // ── what is typed ──

    /** Each file as a document of its own. All of them are looked at before anything is borrowed. */
    void print(List<String> files, Map<String, String> options) throws IOException {
        for (var f : files) {
            long size = Files.size(file(f));
            if (size > MOST) throw new IllegalArgumentException(f + " is more than a printer takes at once, which is 100 MB");
            if (size == 0) throw new IllegalArgumentException("there is nothing in " + f);
        }
        with("printer", options, "30", at -> {
            for (var f : files) {
                String said;
                // How much it is goes first: whoever prints it knows then whether all of it came.
                try (var in = new SequenceInputStream(new ByteArrayInputStream((Files.size(Path.of(f)) + "\n").getBytes(StandardCharsets.US_ASCII)), Files.newInputStream(Path.of(f)))) { said = sent(at, in); }
                if (said.isEmpty()) throw new IOException(f + ": it is not known whether it was printed. " + at.machine() + " said nothing of it");
                if (!said.equals("ok")) throw new IOException(f + " was not printed: " + said.replaceFirst("^hermod: ", ""));
                say.accept(f + " is with the printer " + at.name() + " of " + at.machine());
            }
        });
    }

    void play(String file, Map<String, String> options) throws IOException {
        file(file);
        var ffmpeg = program("ffmpeg", "ffmpeg");
        with("speakers", options, "240", at -> stream(at, together(List.of(ffmpeg, "-loglevel", "error"), ONLY, List.of("-i", named(file), "-vn", "-f", "s16le", "-ar", "48000", "-ac", "2", "-"))));
    }

    void playWhatPlaysHere(Map<String, String> options) throws IOException {
        if (mac) { sendsOfThisMac("speakers", "sound", options); return; }
        var pwcat = program("pw-cat", "pipewire-bin");
        with("speakers", options, "240", at -> stream(at, List.of(pwcat, "--record", "--raw", "--format", "s16", "--rate", "48000", "--channels", "2", "-P", "{ stream.capture.sink = true }", "-")));
    }

    void show(String file, Map<String, String> options) throws IOException {
        file(file);
        var ffmpeg = program("ffmpeg", "ffmpeg");
        // The picture on the cover of a record is not one that moves: V leaves it out.
        var seen = output(together(List.of(program("ffprobe", "ffmpeg"), "-v", "error"), ONLY, List.of("-select_streams", "V:0", "-show_entries", "stream=codec_type", "-of", "csv=p=0", "-i", named(file))));
        if (!seen.contains("video")) throw new IllegalArgumentException("there is no video in " + file + ". To play the sound of a file: hermod play");
        with("screen", options, "240", at -> stream(at, together(List.of(ffmpeg, "-loglevel", "error"), ONLY, List.of("-i", named(file)), H264)));
    }

    void showThisScreen(Map<String, String> options) throws IOException {
        if (mac) { sendsOfThisMac("screen", "screen", options); return; }
        if (options.containsKey("display")) throw new IllegalArgumentException("--display is for a Mac. Here the screen that is sent is the one of the window in which you say it");
        if (!env.getOrDefault("WAYLAND_DISPLAY", "").isEmpty()) throw new IllegalArgumentException("this version cannot send a Wayland screen, which this one is. A file can be shown: hermod show <file>");
        var display = env.getOrDefault("DISPLAY", "");
        if (!display.matches("[A-Za-z0-9./_]*:[0-9]{1,5}(\\.[0-9]{1,3})?")) throw new IllegalArgumentException("there is no screen here that can be sent: say it in a window of the desktop that you mean");
        var ffmpeg = program("ffmpeg", "ffmpeg");
        with("screen", options, "240", at -> stream(at, together(List.of(ffmpeg, "-loglevel", "error", "-f", "x11grab", "-framerate", "25", "-i", display), H264)));
    }

    /**
     * What is on this Mac's own screen, or what plays on it. macOS gives that only to a program that this person allowed, which
     * is Hermod's helper: it runs in their session, and {@code from-mac.sh} starts it and hands on what comes. Whether it is
     * allowed is settled before anything is borrowed.
     */
    private void sendsOfThisMac(String to, String what, Map<String, String> options) throws IOException {
        if (!Files.isExecutable(app) || !Files.isRegularFile(fromMac)) throw new IllegalArgumentException(OnAMac.NO_HELPER);
        var display = options.getOrDefault("display", "1");
        if (!display.matches("[1-9][0-9]?")) throw new IllegalArgumentException("displays are numbered from 1");
        var p = start(List.of("/bin/sh", fromMac.toString(), "ready", what)).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        runs = p;
        if (ended) p.destroy();
        try {
            // As it comes: it says what to click, and waits for that.
            try (var lines = new java.io.BufferedReader(new java.io.InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) { for (String line; (line = lines.readLine()) != null; ) theirs.accept(line); }
            if (p.waitFor() != 0) throw new IllegalArgumentException("nothing was sent, and nothing was borrowed for it");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        } finally {
            p.destroy();
            runs = null;
        }
        with(to, options, "240", at -> stream(at, List.of("/bin/sh", fromMac.toString(), "send", what, display)));
    }

    /** Whether this is a Mac, and where its helper is. Others where it is tried out. */
    boolean mac = OnAMac.here();
    Path app = OnAMac.APP, fromMac = OnAMac.FROM;

    /** What a camera of another machine sees, in a window or into a file; until the person ends it, or the loan is over. */
    void see(String name, Map<String, String> options) throws IOException {
        // The words of the player of a lent screen, for the same reason: one container and one kind of picture, and nothing
        // that would have it open anything but its input. It is in a window and not over the whole screen, and has the
        // keys that it has by itself, because it is this person's own. Which camera it is, is not among its words: every
        // account of this computer sees with what a program was started. A camera gives no sound, and none is taken from one.
        receive("camera", name, options, at -> List.of(program("mpv", "mpv"), "--no-config", "--no-terminal", "--no-input-terminal", "--ytdl=no", "--load-scripts=no", "--autoload-files=no", "--sid=no", "--aid=no", "--demuxer=lavf", "--demuxer-lavf-format=mpegts", "--vd=h264,-", "--profile=low-latency", "-"));
    }

    /** What a microphone hears, on the speakers of this machine or into a file. */
    void hear(String name, Map<String, String> options) throws IOException {
        // A Mac has no pw-cat. The player that shows a camera there plays raw sound too, and is told that it is nothing else.
        if (OnAMac.here()) receive("microphone", name, options, at -> List.of(program("mpv", "mpv"), "--no-config", "--no-terminal", "--no-input-terminal", "--ytdl=no", "--load-scripts=no", "--autoload-files=no", "--no-video", "--audio-display=no",
            "--input-media-keys=no", "--demuxer=rawaudio", "--demuxer-rawaudio-format=s16le", "--demuxer-rawaudio-rate=48000", "--demuxer-rawaudio-channels=2", "--profile=low-latency", "-"));
        else receive("microphone", name, options, at -> List.of(program("pw-cat", "pipewire-bin"), "--playback", "--raw", "--format", "s16", "--rate", "48000", "--channels", "2", "-"));
    }

    private void receive(String sort, String name, Map<String, String> options, java.util.function.Function<To, List<String>> player) throws IOException {
        Devices.name(name);
        var all = new HashMap<>(options);
        all.put("to", name);
        var typed = options.get("into");
        if (typed == null) player.apply(new To(name, "", null, "")); // that it is there, before anything is borrowed
        else if (Files.exists(Path.of(typed), java.nio.file.LinkOption.NOFOLLOW_LINKS)) throw new IllegalArgumentException("there is a file " + typed + " already, and it is left as it is");
        with(sort, all, Integer.toString(Senses.MINUTES), at -> { if (typed == null) shown(at, player.apply(at)); else written(at, Path.of(typed)); });
    }

    // ── storage and a scanner ──

    /** What is on a stick that another machine lends, in one of its folders. */
    void files(String typed, Map<String, String> options) throws IOException {
        var path = Copying.path(typed);
        reaching("storage", options, "30", at -> talking(at, path, c -> {
            var all = c.look(path);
            say.accept((path.isEmpty() ? "on " + at.name() + " of " + at.machine() : "in " + Copying.shown(path) + " on " + at.name() + " of " + at.machine()) + (all.isEmpty() ? " there is nothing" : ":"));
            for (var t : all) {
                var when = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochSecond(t.when()), java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
                say.accept(String.format("  %10s  %s  %s", t.kind().equals("file") ? Copying.size(t.size()) : t.kind().equals("folder") ? "folder" : "-", when, t.shown() + (t.kind().equals("folder") ? "/" : t.kind().equals("other") ? "   (a link or the like, which is not copied)" : "")));
            }
        }));
    }

    /** Files and folders of a stick, into a folder here. */
    void fetch(List<String> typed, Map<String, String> options) throws IOException {
        var into = Path.of(options.getOrDefault("into", "."));
        if (!Files.isDirectory(into)) throw new IllegalArgumentException("there is no folder " + into + " here to copy into");
        for (var t : typed) { // before anything is borrowed; and once more when it is copied
            var name = Copying.path(t);
            if (!name.isEmpty() && Files.exists(Copying.named(into, name.substring(name.lastIndexOf('/') + 1).getBytes(StandardCharsets.UTF_8)), java.nio.file.LinkOption.NOFOLLOW_LINKS)) throw thereAlready(into.resolve(name.substring(name.lastIndexOf('/') + 1)).toString());
        }
        reaching("storage", options, "240", at -> {
            for (var t : typed) {
                var path = Copying.path(t);
                var called = path.isEmpty() ? at.name() : path.substring(path.lastIndexOf('/') + 1);
                talking(at, path, c -> {
                    Copying.Copied done;
                    try { done = c.fetch(path, into, called); } catch (java.nio.file.FileAlreadyExistsException e) { if (!into.resolve(called).toString().equals(e.getMessage())) throw e; throw thereAlready(Copying.shown(e.getMessage())); }
                    say.accept(into.resolve(called) + " is there: " + what(done));
                });
            }
        });
    }

    /** Files and folders of this person's, to a stick; into a folder of it that is there. */
    void put(List<String> typed, Map<String, String> options) throws IOException {
        for (var t : typed) {
            var p = Path.of(t);
            if (!Files.exists(p)) throw new IllegalArgumentException("there is no file or folder " + t);
            if (!Files.isReadable(p) || !Files.isRegularFile(p) && !Files.isDirectory(p)) throw new IllegalArgumentException(t + " is neither a file nor a folder that you can read");
        }
        var all = new HashMap<>(options);
        all.put("write", "yes");
        var into = Copying.path(options.getOrDefault("into", ""));
        reaching("storage", all, "240", at -> {
            for (var t : typed) {
                var from = Path.of(t).toRealPath();
                if (from.getFileName() == null) throw new IllegalArgumentException(t + " is not a folder that can be copied");
                var to = (into.isEmpty() ? "" : into + "/") + (Path.of(t).normalize().getFileName().toString().matches("|\\.\\.") ? from : Path.of(t).normalize()).getFileName();
                talking(at, to, c -> say.accept(Copying.shown(to) + " is on " + at.name() + " of " + at.machine() + ": " + what(c.put(from, to))));
            }
            if (ours == null) say.accept("before it is pulled out at " + at.machine() + ", give it back: hermod use " + at.name() + " --on " + at.machine() + " --stop");
            else saysWhenOut = true;
        });
    }

    /** One page, into a new file. */
    void scan(String file, Map<String, String> options) throws IOException {
        var to = Path.of(file);
        var name = to.getFileName() == null ? "" : to.getFileName().toString();
        if (!name.toLowerCase(java.util.Locale.ROOT).endsWith(".png")) throw new IllegalArgumentException("a page comes as a picture of the kind PNG: call the file something.png");
        if (Files.exists(to, java.nio.file.LinkOption.NOFOLLOW_LINKS)) throw thereAlready(file);
        if (!Files.isDirectory(to.toAbsolutePath().getParent())) throw new IllegalArgumentException("there is no folder " + to.toAbsolutePath().getParent() + " here");
        var page = PAGES.get(options.getOrDefault("page", "a4").toLowerCase(java.util.Locale.ROOT));
        if (page == null) throw new IllegalArgumentException("a page is one of " + String.join(", ", new java.util.TreeSet<>(PAGES.keySet())));
        var dpi = options.getOrDefault("dpi", "300");
        if (!RESOLUTIONS.contains(dpi)) throw new IllegalArgumentException("how fine it is scanned is one of " + String.join(", ", RESOLUTIONS) + " (dots to an inch)");
        reaching("scanner", options, "30", at -> {
            say.accept("scanning at " + at.machine() + " ...");
            talking(at, "", c -> {
                Copying.Page had;
                try { had = c.scan(options.containsKey("grey"), Integer.parseInt(dpi), page, to); } catch (java.nio.file.FileAlreadyExistsException e) { throw thereAlready(file); }
                say.accept("the page is in " + file);
                if (had.width() < page.width() - 20 || had.height() < page.height() - 20) say.accept("the glass there is smaller than that page: " + had.width() / 10 + " by " + had.height() / 10 + " mm of it were scanned");
            });
        });
    }

    /** What a page measures, in tenths of a millimetre. */
    static final Map<String, Copying.Page> PAGES = Map.of("a4", new Copying.Page(2100, 2970), "a5", new Copying.Page(1480, 2100), "letter", new Copying.Page(2159, 2794), "legal", new Copying.Page(2159, 3556));
    static final List<String> RESOLUTIONS = List.of("75", "100", "150", "200", "300", "600");

    private static IllegalArgumentException thereAlready(String what) { return new IllegalArgumentException("there is something called " + what + " already, and it is left as it is"); }

    private static String what(Copying.Copied d) {
        return (d.files == 1 ? "one file" : d.files + " files") + ", " + Copying.size(d.bytes) + (d.left == 0 ? "" : ". " + (d.left == 1 ? "One thing in it is" : d.left + " things in it are") + " neither file nor folder (a link or the like), and " + (d.left == 1 ? "was" : "were") + " left out");
    }

    /** As the other commands: --from says which where something comes from it, and --to where something goes to it. */
    private void reaching(String sort, Map<String, String> options, String minutes, Sends sends) throws IOException {
        var all = new HashMap<>(options);
        if (options.containsKey("from")) all.put("to", options.get("from"));
        with(sort, all, minutes, sends);
    }

    private interface Talks { void with(Copying c) throws IOException; }

    private volatile Copying copying;
    /** Whether something was copied to what is given back at the end: then it is said that it can be pulled out, or not yet. */
    private boolean saysWhenOut;

    /** One thing asked of it, over a connection of its own; and why not, in words. */
    private void talking(To at, String path, Talks does) throws IOException {
        Answering way;
        try { way = new Answering(at.way()); } catch (IOException e) { throw new IOException(at.name() + " of " + at.machine() + " cannot be reached: it may have been taken back"); }
        try (way) {
            var c = new Copying(way);
            copying = c;
            if (ended) c.end();
            try {
                does.with(c);
            } catch (IOException e) {
                throw ended ? new IOException(c.asked ? "stopped here. Whether " + Copying.shown(path) + " is on " + at.name() + " is not known: hermod files shows it" : "stopped here. What was not finished was thrown away") : said(e, c, at, path);
            } finally {
                copying = null;
            }
        }
    }

    /** Why it did not come to its end, when nobody here ended it. */
    private static IOException said(IOException e, Copying c, To at, String path) {
        try {
            throw e;
        } catch (Answering.Refused no) {
            return new IOException(why(no, at, Copying.shown(path)));
        } catch (java.nio.file.FileSystemException here) { // the words of this system hold the whole path, and so a name as it is on the stick
            return new IOException("that could not be written or read here: " + Copying.shown(String.valueOf(here.getFile())) + (here.getReason() == null ? here instanceof java.nio.file.FileAlreadyExistsException ? ", which came twice" : "" : ": " + Copying.shown(here.getReason())));
        } catch (Answering.CutShort cut) {
            return new IOException("the connection to " + at.machine() + " ended before it was done: " + at.name() + " may have been taken back or pulled out there, or its time may be over. "
                + (c.asked ? "Whether " + Copying.shown(path) + " is on it is not known: hermod files shows it" : "What had come of it by then was thrown away"));
        } catch (IOException other) {
            return new IOException(Copying.shown(String.valueOf(other.getMessage())), other);
        }
    }

    /** Why not, by the word of the protocol: what the other machine's system says of it is not passed on. */
    static String why(Answering.Refused no, String name, String machine, String path) {
        var it = name + " of " + machine;
        var what = path.isEmpty() ? it : path;
        return switch (no.code) {
            case "missing" -> path.isEmpty() ? machine + " does not find " + name + " now" : "there is no " + path + " on " + it;
            case "kind" -> what + " is neither a file nor a folder, and is not copied";
            case "name" -> what + ": that, or a name in it, is not one that something on " + it + " can have";
            case "there" -> "there is something called " + what + " on " + it + " already, and nothing there is written over";
            case "reading" -> "you have borrowed " + it + " for reading only. Give it back (hermod use " + name + " --on " + machine + " --stop), and then say this again";
            case "closed" -> what + " on " + it + " is not open to everybody, and is left alone";
            case "full" -> "there is not enough room on " + it + " for that. Nothing of it was left there";
            case "large" -> what + " is larger than a file on " + it + " can be. Nothing of it was left there";
            case "gone" -> it + " cannot be read or written any more: it, or the card in it, may have been pulled out at " + machine + " or exchanged for another, or be damaged. What was not finished is not on it";
            case "changed" -> what + " changed on " + it + " while it was read. What had come of it was thrown away";
            case "busy" -> "the scanner " + it + " is at work, or does not answer";
            case "mode" -> it + " does not scan so: try without --grey, or with it";
            case "resolution" -> it + " does not scan as fine as that, or as coarsely. What it can" + (no.more.isEmpty() ? " is not said" : ": " + no.more) + " (--dpi)";
            default -> "it could not be done at " + machine + " (" + no.code + ")";
        };
    }

    private static String why(Answering.Refused no, To at, String path) { return why(no, at.name(), at.machine(), path); }

    /** The end of the command, when somebody ended it: what still runs for it is stopped, and what it borrowed is given back. Nothing, where it ended by itself. */
    void over() {
        ended = true; // first, so that a program that is being started just now is stopped too
        var p = runs;
        if (p != null) p.destroy();
        var c = copying;
        if (c != null) c.end(); // what is not whole here goes now, and the other machine sees that nobody is there and does the same
        try {
            // Longer than it takes to borrow something at most: ended just then, it is given back all the same.
            if (!lending.tryLock(60, TimeUnit.SECONDS)) return;
            try { back(); } finally { lending.unlock(); }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ── what it is sent to ──

    private void with(String sort, Map<String, String> options, String minutes, Sends sends) throws IOException {
        var name = options.getOrDefault("to", "");
        var machine = options.getOrDefault("on", "");
        var lasts = options.containsKey("for") ? Long.toString(Operations.duration(options.get("for")).toMinutes()) : minutes;
        String typed = null; // the PIN, asked for before anything is waited for
        var at = had(sort, name, machine);
        if (at == null) {
            var which = new HashMap<String, String>(Map.of("sort", sort));
            if (!name.isEmpty()) which.put("name", name);
            if (!machine.isEmpty()) which.put("machine", machine);
            var it = ask.ask("which-device", which);
            at = new To(it.path("name").asText(), it.path("machine").asText(), null, "");
            typed = it.path("pin").asBoolean() ? pin.ask(askedFor(at)) : "";
        }
        // One command of theirs at a time for one device, from before it is borrowed until after it is given back: the end
        // of one would otherwise take from the other what both of them use.
        try (var alone = alone(at, Senses.isSense(sort) || WorkCarrier.isWork(sort) ? "uses" : "sends to")) {
            var now = had(sort, at.name(), at.machine()); // what was there may have been another command's, and gone back
            try {
                if (now == null) now = borrow(sort, at, typed == null ? pin.ask(askedFor(at)) : typed, lasts, options.containsKey("write"));
                if (!StreamCarrier.KINDS.get(sort).equals(now.takes())) throw new IllegalArgumentException(WorkCarrier.isWork(sort) ? "this version does not know how that device is asked: one of the two machines is older than the other" : Senses.isSense(sort) ? "this version cannot receive what that device gives" : "this version cannot send what that device takes");
                sends.to(now);
            } finally {
                lending.lock();
                try { back(); } finally { lending.unlock(); }
            }
        }
    }

    private static String askedFor(To at) { return "Your PIN, to borrow " + at.name() + " of " + at.machine() + ": "; }

    /** Wait until no other command of this person sends to that device, and keep the others waiting until this is closed. */
    private FileChannel alone(To at, String does) throws IOException {
        var file = place().resolve((at.name() + " " + at.machine().toLowerCase(java.util.Locale.ROOT)).replaceAll("[^A-Za-z0-9_-]", "_") + ".lock");
        var c = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            long until = System.nanoTime() + patience.toNanos();
            for (boolean said = false; !held(c); said = true) {
                if (ended) throw new IOException("stopped here");
                if (!said) say.accept("another command of yours " + does + " " + at.name() + " of " + at.machine() + " now; this one waits until it is done");
                if (System.nanoTime() >= until) throw new IOException("another command of yours still " + does + " " + at.name() + " of " + at.machine() + (does.equals("uses") ? "" : "; nothing was sent"));
                Thread.sleep(200);
            }
            return c;
        } catch (InterruptedException e) {
            c.close();
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        } catch (IOException | RuntimeException e) {
            c.close();
            throw e;
        }
    }

    private static boolean held(FileChannel c) throws IOException {
        try { return c.tryLock() != null; } catch (OverlappingFileLockException here) { return false; } // held by this very program
    }

    /** A folder of the person's own, for the locks: beside what runs for them now, or among what their programs may throw away. */
    private Path place() throws IOException {
        var runtime = env.getOrDefault("XDG_RUNTIME_DIR", "");
        var cache = env.getOrDefault("XDG_CACHE_HOME", "");
        var under = runtime.startsWith("/") && Files.isDirectory(Path.of(runtime)) ? Path.of(runtime) : cache.startsWith("/") ? Path.of(cache) : Path.of(env.getOrDefault("HOME", System.getProperty("user.home")), ".cache");
        var own = under.resolve("hermod");
        if (!Files.isDirectory(own)) {
            if (own.getFileSystem().supportedFileAttributeViews().contains("posix")) Files.createDirectories(own, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            else Files.createDirectories(own); // on a system without these rights, under what is the person's own already
        }
        return own;
    }

    /** What they have borrowed already of that sort, if it is one; null if it is none. */
    private To had(String sort, String name, String machine) throws IOException {
        var all = new ArrayList<JsonNode>();
        for (var b : ask.ask("devices", Map.of()).path("borrowed")) {
            if (b.path("sort").asText().equals(sort) && (name.isEmpty() || b.path("name").asText().equals(name)) && (machine.isEmpty() || b.path("machine").asText().equalsIgnoreCase(machine))) all.add(b);
        }
        if (all.isEmpty()) return null;
        if (all.size() > 1) throw new IllegalArgumentException("you have borrowed more than one; say which: " + String.join(", or ", all.stream().map(b -> (WorkCarrier.isWork(sort) ? "--from " : "--to ") + b.path("name").asText() + " --on " + b.path("machine").asText()).toList()));
        var b = all.get(0);
        if (b.path("way").asText().isEmpty()) throw new IllegalArgumentException("you have borrowed " + b.path("name").asText() + " from another account of this machine, and only that one can use it");
        return to(b);
    }

    private static To to(JsonNode b) { return new To(b.path("name").asText(), b.path("machine").asText(), Path.of(b.path("way").asText()), b.path(b.has(StreamCarrier.GIVES) ? StreamCarrier.GIVES : b.has(StreamCarrier.ANSWERS) ? StreamCarrier.ANSWERS : StreamCarrier.TAKES).asText()); }

    private To borrow(String sort, To it, String typed, String minutes, boolean writes) throws IOException {
        var args = new HashMap<String, String>(Map.of("name", it.name(), "machine", it.machine(), "for", minutes));
        if (Senses.isSense(sort)) args.put("sort", sort); // nothing of it is heard, so what is meant is said
        if (writes) args.put("write", "yes");
        if (!typed.isEmpty()) args.put("pin", typed);
        lending.lock();
        try {
            if (ended) throw new IOException("stopped here");
            ours = to(patiently(say, ask, "use", args));
            return ours;
        } finally {
            lending.unlock();
        }
    }

    /** What this borrowed goes back; once. */
    private void back() {
        var it = ours;
        ours = null;
        if (it == null) return;
        try {
            var said = ask.ask("use", Map.of("name", it.name(), "machine", it.machine(), "stop", "yes"));
            if (!said.path("back").asBoolean(true) && List.of("pcm", "mpegts").contains(it.takes())) say.accept("what plays or shows at " + it.machine() + " has not ended yet; that machine goes on trying to end it");
            else if (!said.path("back").asBoolean(true)) say.accept(it.machine() + " has not let go of " + it.name() + " yet: leave it plugged in there for a while. hermod mine, typed there, says when it can be pulled out");
            else if (said.path("unplug").asBoolean(false)) { if (saysWhenOut) say.accept("it can be pulled out at " + it.machine() + " now"); }
            else if (saysWhenOut) say.accept("whether it can be pulled out at " + it.machine() + " is not known here: hermod mine, typed there, says it");
        } catch (IOException | IllegalArgumentException e) {
            say.accept("hermod: " + it.name() + " of " + it.machine() + " could not be given back: " + e.getMessage() + ". hermod devices shows whether you have it still");
        }
    }

    // ── sending ──

    /** What a program of this machine writes goes there until it ends. */
    private void stream(To at, List<String> command) throws IOException {
        say.accept("sending to " + at.name() + " of " + at.machine() + "; Ctrl-C ends it"); // whether it is taken there is not known yet
        var p = start(command).start();
        runs = p;
        if (ended) p.destroy();
        // What it says of their own file is for them. Not what it says of being ended, once they ended it themselves.
        var its = new Thread(() -> {
            try (var lines = new java.io.BufferedReader(new java.io.InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = lines.readLine()) != null; ) if (!ended) theirs.accept(line);
            } catch (IOException gone) { /* it ended */ }
        }, "hermod-what-it-says");
        its.setDaemon(true);
        its.start();
        try {
            String said;
            try (var from = p.getInputStream()) { said = sent(at, from); }
            if (!said.isEmpty() && !said.equals("ok")) throw new IOException(said.replaceFirst("^hermod: ", ""));
            if (p.waitFor(10, TimeUnit.SECONDS) && command.contains(fromMac.toString()) && List.of(3, 4).contains(p.exitValue())) { // from-mac.sh says so
                throw new IOException(p.exitValue() == 3 ? "it was ended at this Mac, in the menu of macOS that shows what is recorded" : "it was ended, because somebody else is at the screen of this Mac now, or you logged out");
            }
            if (p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() != 0) throw new IOException((command.contains(fromMac.toString()) ? "what is sent from this Mac" : Path.of(command.get(0)).getFileName().toString()) + " could not go on to the end");
            if (said.isEmpty() && !ended) throw new IOException(NOT_TO_ITS_END); // ended by them, what became of it over there is not asked
            if (!ended) say.accept("sent to " + at.name() + " of " + at.machine() + ", to its end");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        } finally {
            p.destroy();
            runs = null;
        }
    }

    /**
     * Send all of it, and wait until the other end closes. It is listened to all the while: what it says is the last that it has to say,
     * so once a line of it is there nothing more is sent. It may say why it takes no more long before all is sent, and to read
     * that only afterwards is to lose it, because a connection breaks that is written to when nobody takes it any more.
     *
     * @return what it said, if that can be read by anybody: one line of letters; else nothing
     */
    private static String sent(To at, InputStream from) throws IOException {
        SocketChannel c;
        try {
            c = SocketChannel.open(UnixDomainSocketAddress.of(at.way()));
        } catch (IOException e) {
            throw new IOException(at.name() + " of " + at.machine() + " cannot be reached: it may have been taken back");
        }
        try (c) {
            var back = ByteBuffer.allocate(ANSWER);
            var answered = new java.util.concurrent.atomic.AtomicBoolean();
            var listens = Thread.ofVirtual().start(() -> {
                try {
                    while (back.hasRemaining() && !answered.get() && c.read(back) >= 0) if (back.position() > 0 && back.get(back.position() - 1) == '\n') answered.set(true);
                    if (answered.get()) c.close(); // also where it waits in the middle of sending a piece
                } catch (IOException closed) { /* what came before that is what it said */ }
            });
            boolean whole = true;
            var some = new byte[64 * 1024];
            for (int n; whole && !answered.get() && (n = from.read(some)) >= 0; ) {
                try {
                    for (var b = ByteBuffer.wrap(some, 0, n); b.hasRemaining(); ) c.write(b);
                } catch (IOException closed) { // it takes no more; it may have said why
                    whole = false;
                }
            }
            if (whole && !answered.get()) try { c.shutdownOutput(); } catch (IOException closed) { /* then it closed first, with all of it */ }
            try { listens.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
            var said = new String(back.array(), 0, back.position(), StandardCharsets.ISO_8859_1).strip();
            if (!said.matches("[\\x20-\\x7e]+")) said = "";
            if (!whole && said.isEmpty()) throw new IOException(TAKEN_BACK);
            return said;
        }
    }

    // ── receiving ──

    /** Takes what comes, piece by piece, until it returns false. */
    private interface Takes { boolean some(byte[] b, int n); }

    private static SocketChannel reached(To at) throws IOException {
        try {
            return SocketChannel.open(UnixDomainSocketAddress.of(at.way()));
        } catch (IOException e) {
            throw new IOException(at.name() + " of " + at.machine() + " cannot be reached: it may have been taken back");
        }
    }

    /**
     * Take what it gives until it ends or whoever takes it has had enough. Nothing is sent to it.
     *
     * @return whether anything came
     */
    private static boolean taken(SocketChannel c, Takes takes) {
        boolean any = false;
        var some = ByteBuffer.allocate(64 * 1024);
        try {
            for (int n; (n = c.read(some)) >= 0; some.clear()) {
                any |= n > 0;
                if (!takes.some(some.array(), n)) return true;
            }
        } catch (IOException closed) { /* the loan is over, or whoever watched closed the window */ }
        return any;
    }

    private static IOException nothingCame(To at) { return new IOException("nothing came from " + at.name() + " of " + at.machine() + ": somebody at that machine may be using it, or it was taken back"); }

    private void saidThatItEnded(To at) { if (!ended) say.accept(at.name() + " of " + at.machine() + " has ended: its time may be over, or it was taken back"); }

    /** What it gives goes to a program of this machine, until that ends or it does. */
    private void shown(To at, List<String> command) throws IOException {
        say.accept("from " + at.name() + " of " + at.machine() + "; Ctrl-C ends it");
        try (var c = reached(at)) {
            var p = new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.INHERIT).start();
            runs = p;
            if (ended) p.destroy();
            var gone = new java.util.concurrent.atomic.AtomicBoolean(); // whoever watched has closed it: also while nothing comes
            p.onExit().thenRun(() -> { gone.set(true); try { c.close(); } catch (IOException e) { /* it is closed */ } });
            try {
                var to = p.getOutputStream();
                boolean any = taken(c, (b, n) -> { try { to.write(b, 0, n); to.flush(); return true; } catch (IOException e) { gone.set(true); return false; } });
                boolean itself = !gone.get(); // the stream ended, and not whoever watched
                try { to.close(); } catch (IOException e) { /* the program has ended, and takes no more */ }
                if (!itself) return;
                p.waitFor(5, TimeUnit.SECONDS); // for the last of what came
                if (!any) throw nothingCame(at);
                saidThatItEnded(at);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            } finally {
                p.destroy();
                runs = null;
            }
        }
    }

    /** What it gives is written as it comes, into a file that nobody else reads. */
    private void written(To at, Path into) throws IOException {
        boolean any;
        try (var c = reached(at); var to = FileChannel.open(into, java.util.Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))) {
            say.accept("from " + at.name() + " of " + at.machine() + " into " + into + (at.takes().equals("pcm") ? ", as raw sound: 48000 times a second, two channels of 16 bits (s16le)" : ", as an MPEG transport stream") + "; Ctrl-C ends it");
            var failed = new IOException[1];
            any = taken(c, (b, n) -> { try { for (var all = ByteBuffer.wrap(b, 0, n); all.hasRemaining(); ) to.write(all); return true; } catch (IOException e) { failed[0] = e; return false; } });
            if (failed[0] != null) throw new IOException("it could not all be written into " + into + ": " + failed[0].getMessage());
        }
        if (!any) {
            Files.deleteIfExists(into);
            throw nothingCame(at);
        }
        saidThatItEnded(at);
    }

    // ── files and programs of this machine ──

    private static Path file(String typed) {
        var p = Path.of(typed);
        if (!Files.exists(p)) throw new IllegalArgumentException("there is no file " + typed);
        if (!Files.isRegularFile(p) || !Files.isReadable(p)) throw new IllegalArgumentException(typed + " is not a file that you can read");
        return p;
    }

    /** A file's name as a program takes it for one: not for an option where it begins with a dash, nor for an address where it has a colon. */
    static String named(String typed) { return typed.startsWith("-") || typed.contains(":") && !typed.startsWith("/") ? "./" + typed : typed; }

    /** A program on the person's path, by its whole path. */
    private String program(String name, String of) {
        var places = new ArrayList<>(List.of(env.getOrDefault("PATH", "/usr/bin:/bin").split(File.pathSeparator)));
        // Who comes to a Mac over SSH does not have Homebrew's folder on their path, and has its programs all the same.
        if (OnAMac.here()) OnAMac.HOMEBREWS.forEach(h -> places.add(h + "/bin"));
        for (var d : places) {
            if (d.startsWith("/") && Files.isRegularFile(Path.of(d, name)) && Files.isExecutable(Path.of(d, name))) return Path.of(d, name).toString();
        }
        throw new IllegalArgumentException("this needs " + name + ", which is not on this machine. " + (OnAMac.here() ? "hermod borrows, said for this Mac at a computer of the house, brings it" : "On Debian and Ubuntu: sudo apt install " + of));
    }

    @SafeVarargs
    private static List<String> together(List<String>... parts) {
        var all = new ArrayList<String>();
        for (var p : parts) all.addAll(p);
        return all;
    }

    /** With nothing to read from the keyboard: ffmpeg takes what is typed there for orders. */
    private static ProcessBuilder start(List<String> command) { return new ProcessBuilder(command).redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null"))); }

    private static String output(List<String> command) throws IOException {
        var p = start(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try (var in = p.getInputStream()) { return new String(in.readNBytes(10_000), StandardCharsets.UTF_8); } finally { p.destroy(); }
    }
}
