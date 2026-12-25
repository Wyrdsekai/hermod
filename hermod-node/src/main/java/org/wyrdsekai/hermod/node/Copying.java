package org.wyrdsekai.hermod.node;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * What a person does with storage that another machine lends, at their own machine: sees what is on it, copies from it, and
 * copies to it. And a page that a scanner sends, put into a file of theirs.
 *
 * <p>A copy that was cut short is never taken for a whole one. Until all of it is there it is called
 * {@code .hermod-….part}, here as on the stick, and it goes away when it is not finished. Nothing that is there is ever
 * written over, at neither end.</p>
 *
 * <p>What the names on a stick are, whoever wrote them there chose. Here each is one name in the folder of the copy or it is
 * refused; and nothing of one that could move the screen is shown.</p>
 */
final class Copying {

    /** So many folders in one another at most: a damaged stick can have one that is in itself. */
    static final int DEEP = 64;

    /** One thing on the stick: {@code folder}, {@code file} or {@code other}, which is a link or the like and is not copied. */
    record Thing(String kind, long size, long when, byte[] name) {
        String shown() { return Copying.shown(new String(name, StandardCharsets.UTF_8)); }
    }

    /** What came of a copy: how many files, how many bytes, and how many things were left out because they are neither files nor folders. */
    static final class Copied {
        long files, bytes, left;
    }

    private final Answering at;
    /** What is being made here now, under the name of a part; null when nothing is. */
    private Path part;
    private boolean over;

    Copying(Answering at) { this.at = at; }

    /** A name as it can be shown: with nothing in it that moves the screen, or turns the letters around it. */
    static String shown(String name) { return name.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}\\p{Cs}]", "?"); }

    /** How much something is: a letter is shown in bytes, and only what is large in millions of them. */
    static String size(long bytes) { return bytes == 1 ? "1 byte" : bytes < 1000 ? bytes + " bytes" : bytes < 1_000_000 ? String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1000.0) : Operations.amount(bytes); }

    /** A path on the stick as somebody types it: with or without a slash at either end, and nothing for all of it. What is no path, the other machine refuses. */
    static String path(String typed) {
        var p = typed.replaceAll("^/+|/+$", "");
        return p.equals(".") ? "" : p.replaceFirst("^\\./", "");
    }

    private static String last(String path) { return path.substring(path.lastIndexOf('/') + 1); }

    // ── what is on it ──

    List<Thing> look(String path) throws IOException { return look(path.getBytes(StandardCharsets.UTF_8)); }

    private List<Thing> look(byte[] path) throws IOException {
        at.say("look", path, path.length);
        var all = new ArrayList<Thing>();
        for (Answering.Said s; !(s = at.hear()).word().equals("end"); ) {
            if (!List.of("folder", "file", "other").contains(s.word())) throw strange();
            all.add(thing(s));
        }
        all.sort(Comparator.comparing((Thing t) -> !t.kind().equals("folder")).thenComparing(Thing::shown, String.CASE_INSENSITIVE_ORDER));
        return all;
    }

    private static IOException strange() { return new IOException("the machine that lends it answered something else than it was asked"); }

    /** A size, a moment, and the name as it is on the stick. */
    private static Thing thing(Answering.Said s) throws IOException {
        var b = s.body();
        int one = -1, two = -1;
        for (int i = 0; i < b.length && two < 0; i++) if (b[i] == ' ') { if (one < 0) one = i; else two = i; }
        if (two < 0) throw strange();
        return new Thing(s.word(), number(b, 0, one), number(b, one + 1, two), java.util.Arrays.copyOfRange(b, two + 1, b.length));
    }

    private static long number(byte[] b, int from, int to) throws IOException {
        var n = new String(b, from, to - from, StandardCharsets.ISO_8859_1);
        if (!n.matches("-?[0-9]{1,18}")) throw strange();
        return Long.parseLong(n);
    }

    // ── from it ──

    /**
     * Copy a file or a folder of the stick into a folder here.
     *
     * @param path   on the stick; empty for all of it
     * @param into   a folder that is there
     * @param called what it is called here
     */
    Copied fetch(String path, Path into, String called) throws IOException {
        var to = named(into, called.getBytes(StandardCharsets.UTF_8));
        if (Files.exists(to, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(to.toString());
        var done = new Copied();
        var made = begin(into);
        try {
            List<Thing> all = null; // where it is no folder, it is asked for as a file
            try { all = look(path); } catch (Answering.Refused no) { if (!no.code.equals("missing") || path.isEmpty()) throw no; }
            var bytes = path.getBytes(StandardCharsets.UTF_8);
            if (all == null) file(bytes, made, done);
            else { Files.createDirectory(made); folder(bytes, all, made, done, 1); }
            finish(to);
            return done;
        } finally {
            tidy();
        }
    }

    private void folder(byte[] path, List<Thing> all, Path to, Copied done, int deep) throws IOException {
        if (deep > DEEP) throw new IOException("the folders on it go too deep, as they do on a stick that is damaged");
        for (var t : all) {
            if (t.kind().equals("other")) { done.left++; continue; }
            var its = under(path, t.name());
            var here = named(to, t.name());
            if (t.kind().equals("folder")) {
                Files.createDirectory(here);
                folder(its, look(its), here, done, deep + 1);
            } else file(its, here, done);
        }
    }

    private static byte[] under(byte[] path, byte[] name) {
        if (path.length == 0) return name;
        var all = java.util.Arrays.copyOf(path, path.length + 1 + name.length);
        all[path.length] = '/';
        System.arraycopy(name, 0, all, path.length + 1, name.length);
        return all;
    }

    private void file(byte[] path, Path to, Copied done) throws IOException {
        at.say("get", path, path.length);
        var said = at.hear("file").text().split(" ");
        if (said.length != 2 || !said[0].matches("[0-9]{1,18}") || !said[1].matches("-?[0-9]{1,12}")) throw strange();
        long size = Long.parseLong(said[0]);
        done.bytes += written(to, size);
        done.files++;
        try { Files.setLastModifiedTime(to, FileTime.fromMillis(Long.parseLong(said[1]) * 1000)); } catch (IOException | IllegalArgumentException not) { /* then it is of now */ }
    }

    /** What comes, into a new file, until its end. @param size how much it has to be; less than zero where that was not said */
    private long written(Path to, long size) throws IOException {
        long have = 0;
        try (var out = Files.newByteChannel(to, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            for (Answering.Said s; !(s = at.hear()).word().equals("end"); have += s.body().length) {
                if (!s.word().equals("data")) throw strange();
                if (size >= 0 && have + s.body().length > size) throw new Answering.CutShort();
                for (var b = ByteBuffer.wrap(s.body()); b.hasRemaining(); ) out.write(b);
            }
        }
        if (size >= 0 && have != size) throw new Answering.CutShort();
        return have;
    }

    /** One name of the stick in a folder here: that, and nothing that leads elsewhere, however it is written. */
    static Path named(Path in, byte[] name) throws IOException {
        String n;
        try { n = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(name)).toString(); } catch (CharacterCodingException e) { throw new IOException("something on it has a name in letters that cannot be read here: " + shown(new String(name, StandardCharsets.UTF_8))); }
        try {
            var p = in.getFileSystem().getPath(n);
            if (!n.isEmpty() && !n.equals(".") && !n.equals("..") && n.indexOf('/') < 0 && n.indexOf(File.separatorChar) < 0 && !p.isAbsolute() && p.getNameCount() == 1 && p.toString().equals(n)) return in.resolve(p);
        } catch (InvalidPathException e) { /* a name that this system has not */ }
        throw new IOException("'" + shown(n) + "' is a name that no file here can have");
    }

    // ── to it ──

    /**
     * Copy a file or a folder of this person's to the stick.
     *
     * @param from what is copied
     * @param to   where on the stick it will be, with its name
     */
    Copied put(Path from, String to) throws IOException {
        var done = new Copied();
        at.say("put", to);
        at.hear("ok");
        if (Files.isDirectory(from)) {
            Files.walkFileTree(from, new SimpleFileVisitor<>() { // no link is followed: a folder may have one to all that this person has
                @Override public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) throws IOException {
                    at.say("folder", rest(from, d));
                    at.hear("ok");
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                    if (a.isRegularFile()) sent(f, rest(from, f), a, done); else done.left++;
                    return FileVisitResult.CONTINUE;
                }
            });
        } else sent(from, "", Files.readAttributes(from, BasicFileAttributes.class), done);
        at.say("done");
        asked = true;
        at.hear("ok");
        asked = false;
        return done;
    }

    /** Whether all of a copy was sent, and what became of it was not heard: then it may be there, whole. */
    boolean asked;

    /** The names below a folder with a slash between them, whatever this system has there. */
    private static String rest(Path from, Path f) {
        var names = new ArrayList<String>();
        if (!f.equals(from)) from.relativize(f).forEach(n -> names.add(n.toString()));
        return String.join("/", names);
    }

    private void sent(Path f, String rest, BasicFileAttributes a, Copied done) throws IOException {
        try (InputStream in = Files.newInputStream(f)) {
            long size = a.size(), have = 0;
            at.say("file", size + " " + Math.max(0, a.lastModifiedTime().toMillis() / 1000) + " " + rest);
            at.hear("go");
            var some = new byte[Answering.PIECE];
            for (int n; (n = in.readNBytes(some, 0, some.length)) > 0; have += n) {
                if (have + n > size) throw new IOException(f + " changed while it was copied, and is not there");
                at.say("data", some, n);
                if (at.hasSaid()) at.hear("no"); // why it goes no further
            }
            if (have != size) throw new IOException(f + " changed while it was copied, and is not there");
            at.say("end");
            at.hear("ok");
            done.files++;
            done.bytes += size;
        }
    }

    // ── a page ──

    /** How much of a page was scanned, in tenths of a millimetre. */
    record Page(int width, int height) {}

    /** Scan one page into a new file. */
    Page scan(boolean grey, int dpi, Page page, Path to) throws IOException {
        if (Files.exists(to, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(to.toString());
        var made = begin(to.toAbsolutePath().getParent());
        try {
            at.say("scan", (grey ? "grey " : "colour ") + dpi + " " + page.width() + " " + page.height());
            var said = at.hear("picture").text();
            if (!said.matches("png [0-9]{1,5} [0-9]{1,5}")) throw strange();
            if (written(made, -1) == 0) throw new Answering.CutShort();
            finish(to);
            var p = said.split(" ");
            return new Page(Integer.parseInt(p[1]), Integer.parseInt(p[2]));
        } finally {
            tidy();
        }
    }

    // ── what is not whole ──

    private synchronized Path begin(Path in) throws IOException {
        if (over) throw new IOException("ended");
        part = in.resolve(".hermod-" + String.format("%016x", ThreadLocalRandom.current().nextLong()) + ".part");
        return part;
    }

    /** All of it is there: now it has its name. Whoever put something there meanwhile keeps it. */
    private synchronized void finish(Path to) throws IOException {
        if (over) throw new IOException("ended");
        Files.move(part, to);
        part = null;
    }

    /** Whatever is not whole goes. Also when the person ended it, from another thread: nothing begins after that. */
    private synchronized void tidy() {
        if (part == null) return;
        // Another thread may still make a file in it, once: what it wrote with is closed already.
        for (int i = 0; i < 20 && Files.exists(part, LinkOption.NOFOLLOW_LINKS); i++) try {
            Files.walkFileTree(part, new SimpleFileVisitor<>() {
                @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException { Files.delete(f); return FileVisitResult.CONTINUE; }
                @Override public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException { Files.delete(d); return FileVisitResult.CONTINUE; }
            });
        } catch (IOException left) { /* it was never begun, or it stays under the name of a part */ }
        part = null;
    }

    void end() {
        synchronized (this) { over = true; }
        at.close();
        tidy();
    }
}
