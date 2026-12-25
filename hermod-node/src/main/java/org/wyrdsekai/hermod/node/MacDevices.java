package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * Sets a Mac up to borrow what Linux machines lend, and to lend its speakers, its screen, a camera and a microphone; and takes
 * that away again. The same commands as for a Linux machine lead here ({@link Install}): it looks and changes nothing, says what it will do, and
 * asks. What is done there as root is in {@code devices-mac.pl}.
 */
final class MacDevices {

    private static final String HELPER = "sudo -n /usr/bin/perl /opt/hermod/devices-mac.pl ";

    /** Looks as whoever SSH reaches, and changes nothing. */
    static final String LOOK = """
        export LC_ALL=C
        [ -f /opt/hermod/devices-mac.pl ] && [ -f /opt/hermod/carry-mac.sh ] && echo helper=yes
        for at in /opt/homebrew /usr/local; do
          [ -x "$at/bin/brew" ] && [ -d "$at/Cellar" ] || continue
          echo "homebrew=$(stat -f %Su "$at/Cellar")"
          for p in socat ffmpeg mpv; do [ -x "$at/bin/$p" ] && echo "has=$p"; done
          break
        done
        said=$(/usr/libexec/ApplicationFirewall/socketfilterfw --getglobalstate 2>/dev/null)
        case "$said" in *"State = "[0-9]*) n=${said##*State = }; echo "firewall=${n%"${n#?}"}" ;; *disabled*) echo firewall=0 ;; *enabled*) echo firewall=1 ;; "") ;; *) echo firewall=words ;; esac
        /usr/libexec/ApplicationFirewall/socketfilterfw --listapps 2>/dev/null | grep -A1 ': .*/socat *$' | grep -qi 'block incoming' && echo blocked=yes
        [ -f /etc/hermod-devices/.lend ] || [ -f /etc/hermod-devices/.borrow ] && echo before=yes
        true
        """;

    private final Install.Shell there;
    private final UnaryOperator<String> type;
    private final Consumer<String> say;
    /** What the Mac is called in what is said here. */
    private final String mac;
    private final boolean typed;
    private String owner = "", brings = "", firewall = "";
    private boolean before, blocked;

    /** @param typed whether somebody typed that name: with none it is this very machine */
    MacDevices(Install.Shell there, UnaryOperator<String> type, Consumer<String> say, String mac, boolean typed) {
        this.there = there;
        this.type = type;
        this.say = say;
        this.mac = mac;
        this.typed = typed;
    }

    private void look(List<String> needs) throws IOException {
        var lines = there.run("sh -s", LOOK.getBytes(StandardCharsets.UTF_8)).lines().toList();
        if (!lines.contains("helper=yes")) throw new IllegalArgumentException("the hermod on " + mac + " is older than this one and cannot lend or borrow devices: hermod install " + (typed ? mac : "--here") + " first");
        owner = value(lines, "homebrew");
        if (owner.isEmpty()) throw new IllegalArgumentException(mac + " has no Homebrew, with which what this needs comes to a Mac. Hermod does not install it: https://brew.sh says how. Then say this once more");
        if (!owner.matches("[A-Za-z_][A-Za-z0-9_.-]*")) throw new IllegalArgumentException("Homebrew on " + mac + " belongs to nobody who could be asked to install with it");
        var missing = needs.stream().filter(n -> !lines.contains("has=" + n)).toList();
        brings = missing.isEmpty() ? "" : missing.size() == 1 ? missing.get(0) : String.join(", ", missing.subList(0, missing.size() - 1)) + " and " + missing.get(missing.size() - 1);
        firewall = value(lines, "firewall");
        before = lines.contains("before=yes");
        blocked = lines.contains("blocked=yes");
    }

    private static String value(List<String> lines, String of) { return lines.stream().filter(l -> l.startsWith(of + "=")).map(l -> l.substring(of.length() + 1).replaceAll("\\p{Cntrl}", "").strip()).findFirst().orElse(""); }

    /** What Homebrew will do, as whom, and what that means for whoever runs what it brings. */
    private void saysWhatComes(List<String> needs) {
        if (brings.isEmpty()) {
            say.accept("  nothing from Homebrew: " + String.join(", ", needs) + " are there already.");
        } else {
            say.accept("  " + brings + ", with what they need in turn (that can be some dozens of packages). Homebrew installs them, as " + owner + ", to whom");
            say.accept("  it belongs there, and not as root. It is told to leave alone all else that it has. Two things can change all the same:");
            say.accept("  a package that is there in an older version than one of these needs is made newer; and a name such as python3 can lead");
            say.accept("  to a newer package that came with these. What did change is said when it is done.");
        }
        say.accept("  Hermod's service, and whoever uses this, run these programs of Homebrew's. " + owner + ", and any other admin of " + mac + ",");
        say.accept("  can exchange them.");
    }

    private boolean agreed() {
        if (type.apply("Go on? (yes) ").strip().equals("yes")) return true;
        say.accept("left as it was");
        return false;
    }

    /** The helper's last line, which says ok; or why not. What it says before that is passed on. */
    private String helped(String words) throws IOException {
        var said = there.run(HELPER + words + " 2>&1 || true", new byte[0]).strip(); // what it says when it fails is wanted
        var lines = said.lines().toList();
        var last = lines.isEmpty() ? "" : lines.get(lines.size() - 1);
        if (!last.startsWith("hermod: ") && !last.startsWith("ok")) throw new IOException("that did not go through: " + said);
        lines.subList(0, lines.size() - 1).stream().filter(l -> l.startsWith("hermod: ")).forEach(l -> say.accept(l.substring(8)));
        if (last.startsWith("hermod: ")) throw new IllegalArgumentException(last.substring(8));
        return last;
    }

    /** The same, and what Homebrew brought is said as it was. */
    private void setUp(String words) throws IOException {
        var said = helped(words);
        for (var part : said.split("; ")) if (part.startsWith("brought by Homebrew") || part.startsWith("and made newer") || part.startsWith("and these names lead")) say.accept(part);
    }

    // ── borrowing ──

    void borrows(boolean any) throws IOException {
        if (any) throw new IllegalArgumentException("--whatever-it-is is about USB devices, and a Mac borrows none as such. Without it: hermod borrows " + mac);
        var needs = List.of("socat", "ffmpeg", "mpv");
        look(needs);
        say.accept("This lets people at " + mac + " use what other machines of the house lend: print on their printers, play and show on their");
        say.accept("speakers and screens, copy files from and to a stick, scan a page, and see and hear through a camera or a microphone that");
        say.accept("they were given. Not a USB device as such: a Mac cannot be made to believe that one is plugged in. It brings to " + mac + ":");
        saysWhatComes(needs);
        say.accept("Nothing stays running as root for this, and nobody at " + mac + " but the account that borrowed something reaches it.");
        say.accept("'hermod borrows " + mac + " --not --remove' takes it away.");
        if (!agreed()) return;
        setUp("setup borrow");
        say.accept("From now on people at " + mac + " use what they were given with hermod print, play, show, files, fetch, put, scan, see and hear.");
    }

    // ── lending ──

    /**
     * @param hermod the command there, as root
     * @param at     the address at which the others reach it
     */
    void lend(String sort, String name, String at, String hermod) throws IOException {
        if (!OnAMac.LENDS.contains(sort)) throw new IllegalArgumentException(OnAMac.LENDS_ONLY);
        boolean sound = sort.equals("speakers");
        var needs = List.of("socat", "mpv");
        look(needs);
        reachable();
        say.accept("This will make on " + mac + ":");
        saysWhatComes(needs);
        say.accept("  A small helper beside the service. The system starts it as root when the service asks it. For this it does two things: it");
        say.accept("  starts what " + (sound ? "plays" : "shows") + " in the session of whoever is logged in at " + mac + ", and ends it again.");
        saysThePorts(at);
        if (sound) {
            say.accept("Whoever is given " + name + " plays sound on " + mac + ", as loud as they send it, in the session of whoever is logged in there. That");
            say.accept("  person, or anybody at " + mac + ", ends it with 'hermod mine'. It plays while the Mac is locked, too. While nobody is logged");
            say.accept("  in there, it is not lent.");
        } else {
            say.accept("Whoever is given " + name + " shows pictures with sound on the whole screen of " + mac + ", in the session of whoever is logged in there.");
            say.accept("  Escape or q there ends what is shown; that person, or anybody at " + mac + ", ends the loan with 'hermod mine'. While nobody");
            say.accept("  is logged in there, it is not lent; and over a locked screen nothing can be shown.");
            say.accept("  While something is shown there, the screen neither goes dark nor locks itself, so the desktop of whoever is logged in stays");
            say.accept("  open for as long as somebody shows something.");
            say.accept("  A screen that sleeps is woken for it, and sleeps again when the picture is over.");
            say.accept("  A player there reads what is sent. Give it only to somebody whom you would let play a video file of theirs on " + mac + ".");
        }
        say.accept("'hermod lend " + mac + " --not " + name + "' stops lending it, and 'hermod lend " + mac + " --not --remove' takes all of it away.");
        if (!agreed()) return;
        try {
            setUp("setup lend " + sort);
            helped("add " + name + " " + sort);
        } catch (IllegalArgumentException refused) {
            notSetUpAfterAll();
            throw refused;
        }
        try {
            say.accept(there.run(hermod + " --name " + name + " --sort " + sort + " --at " + at, new byte[0]).strip());
        } catch (IOException | RuntimeException e) {
            there.run(HELPER + "drop " + name + " 2>&1 || true", new byte[0]); // the helper does not know a name that the service does not lend
            throw e;
        }
        say.accept("To let somebody use it: hermod allow <person> " + mac + "/" + name + ". They use it with: hermod " + (sound ? "play" : "show") + " <file> --to " + name + " --on " + mac);
    }

    /** Refuses where the firewall there would keep everybody out. */
    private void reachable() {
        if (blocked) throw new IllegalArgumentException("somebody has told the firewall of " + mac + " to keep out what comes to socat, and Hermod leaves that as it is. So nobody could reach what it lends. An admin of it can let socat in, or take it off the list, in the settings under Network, Firewall, Options; then say this once more");
        if (firewall.equals("2")) throw new IllegalArgumentException("the firewall of " + mac + " keeps out everything that comes in ('Block all incoming connections'), and so nobody could reach what it lends. That is for its admin to change, in the settings under Network, Firewall");
        if (!firewall.matches("[01]")) throw new IllegalArgumentException("whether the firewall of " + mac + " is on is not known, so it cannot be said whether anybody would reach what it lends: " + (firewall.isEmpty() ? "it answered nothing" : "its answer is in words that this version of Hermod does not know"));
    }

    private void saysThePorts(String at) {
        say.accept("  The ports " + Devices.FIRST_PORT + " to " + Devices.LAST_PORT + " at " + at + " are used while something is lent, by a connection that nobody but the two");
        say.accept("  machines of the loan can open.");
        say.accept(firewall.equals("1") ? "  The firewall of " + mac + " is on. A Mac's firewall knows programs and no ports: it is told to let in what comes to socat, whatever"
                + "\n  that is started for." : "  The firewall of " + mac + " is off, and stays as it is. If it is switched on later, say this command once more.");
    }

    /** Which cameras and microphones it has, by the word of Hermod's helper, which uses none of them for that; and who is at its screen. */
    static final String LOOK_AT_SENSES = """
        export LC_ALL=C
        h=/opt/hermod/Hermod.app/Contents/MacOS/Hermod
        at=$(stat -f %Su /dev/console)
        if [ -x "$h" ]; then
          echo built=yes
          # Never as root: as whoever is at the screen, or as nobody.
          if [ "$(id -u)" = 0 ]; then
            as=$at; [ "$as" != root ] || as=nobody
            /usr/bin/sudo -n -u "$as" "$h" devices 2>/dev/null
          else "$h" devices 2>/dev/null; fi
        fi
        echo "screen=$at"
        true
        """;

    /** One of them: what is typed for it, what it is as root writes it down, and what it calls itself. */
    private record Sense(String id, String kind, String which, String name) {
        static Sense of(String line) {
            var p = line.split(" ", 3);
            return p.length < 2 || !p[0].matches("[a-z-]{1,20}-[0-9a-f]{6}") || !Senses.WHICH.matcher(p[1]).matches() ? null : new Sense(p[0], p[0].substring(0, p[0].length() - 7), p[1], p.length < 3 ? "" : p[2].replaceAll("\\p{Cntrl}", "").strip());
        }
        String shown() { return id + (name.isEmpty() ? "" : " (" + name + ")"); }
    }

    /** The one that was named, by itself or by its kind; else the only one that is this Mac's own. A phone's that is near, or one that a program makes, is never taken unless it was named. */
    private Sense which(String sort, String typed, List<Sense> all) {
        var said = all.stream().limit(20).map(Sense::shown).toList();
        if (all.isEmpty()) throw new IllegalArgumentException(mac + " has no " + sort + " now that could be lent");
        var fit = all.stream().filter(s -> typed.isEmpty() ? !List.of("phone", "program").contains(s.kind()) : s.id().equals(typed) || s.kind().equals(typed)).toList();
        if (fit.size() == 1) return fit.get(0);
        if (fit.size() > 1) throw new IllegalArgumentException(mac + " has more than one; say which with --device: " + String.join(", ", said));
        throw new IllegalArgumentException(typed.isEmpty() ? mac + " has no " + sort + " of its own now. What is near it, or made by a program there, is lent only when it is named with --device: " + String.join(", ", said) : mac + " has no " + sort + " called '" + typed + "'. What it has: " + String.join(", ", said));
    }

    /** A camera or a microphone, which is lent as one person's own ({@link Install#lend}), while that person is at the screen of the Mac. */
    void lendSense(String sort, String typed, String name, String at, String hermod, String whoseId, String whose, Map<String, String> options) throws IOException {
        boolean camera = sort.equals("camera");
        look(List.of("socat"));
        reachable();
        var lines = there.run("sh -s", LOOK_AT_SENSES.getBytes(StandardCharsets.UTF_8)).lines().toList();
        if (!lines.contains("built=yes")) throw new IllegalArgumentException(OnAMac.NO_HELPER);
        var it = which(sort, typed, lines.stream().filter(l -> l.startsWith(sort + "=")).map(l -> Sense.of(l.substring(sort.length() + 1))).filter(java.util.Objects::nonNull).toList());
        var front = value(lines, "screen");
        var account = options.getOrDefault("account", front);
        if (account.equals("root") || account.isEmpty()) throw new IllegalArgumentException("nobody is at the screen of " + mac + " now, so it is not known which account there is " + whose + "'s. Say it with --account <name>");
        if (!account.matches("[A-Za-z_][A-Za-z0-9_.-]{0,31}")) throw new IllegalArgumentException("'" + account + "' is not the name of an account that can be used here");
        say.accept("It is this " + sort + " of " + mac + ": " + it.shown() + ".");
        if (it.kind().equals("usb")) say.accept("  Plugged in elsewhere, it may count as another, and is then not lent until it is set up again.");
        if (it.kind().equals("phone")) say.accept("  It is the " + sort + " of a phone that is near that Mac, and is lent whenever that phone offers it.");
        say.accept("This will make on " + mac + ":");
        saysWhatComes(List.of("socat"));
        say.accept("  A small helper beside the service. The system starts it as root when the service asks it. For this it has Hermod's helper for a");
        say.accept("  Mac started in the session of " + account + ", which sends from the " + sort + ", and ends it again.");
        saysThePorts(at);
        say.accept(name + " will be " + whose + "'s own: " + whose + " alone can give it, from any machine and from a phone. You cannot, nor can whoever runs the");
        say.accept("  house. The house does not announce it" + (options.containsKey("no-asking") ? "." : ", and " + whose + " is told who asks for it."));
        say.accept("  Whoever is root on " + mac + " could use it without Hermod, and the account of the hermod service there can open it whenever " + whose);
        say.accept("  is at that screen, once it is set up: to set it up is to trust both. And whoever runs the machine that carries the house's");
        say.accept("  messages can read in them that it is asked for, under which name, by whom, and who has it; never what it " + (camera ? "sees." : "hears."));
        say.accept("Whoever is given it " + (camera ? "sees what that camera sees" : "hears what that microphone hears") + ", for as long as each loan lasts, and can keep it.");
        say.accept("It is lent only while " + account + " is logged in at the screen of " + mac + ": that account is taken for " + whose + "'s" + (options.containsKey("account") ? "." : ", because it is at that screen now."));
        say.accept("  If it is another: --account <name>. While nobody is logged in there, or somebody else is, it is not lent; macOS does not allow that.");
        say.accept("While it is used, a notice is on that screen; where it cannot be shown, it is not lent. On a locked screen it is seen only once that is");
        say.accept("  unlocked, and until then " + (camera ? "only the camera's own light, if it has one, shows that it is on." : "nothing may show that the microphone is on.") + " A click on the notice ends it, and for a minute nothing of it is lent. Anybody at " + mac + " can end it with 'hermod mine' too, and then it stays off until the");
        say.accept("  same account releases it there, or root, or that time is over.");
        say.accept("macOS asks once, on the screen of " + mac + ", whether \"Hermod\" may use the " + sort + ". Only " + account + " can answer, and that comes last here.");
        say.accept("'hermod lend " + mac + " --not " + name + "' stops lending it, and 'hermod lend " + mac + " --not --remove' takes all of it away.");
        if (!agreed()) return;
        try {
            setUp("setup lend " + sort);
            if (!helped("add " + name + " " + sort + " " + it.which() + " " + account).equals("ok " + it.which())) throw new IllegalArgumentException("the hermod on " + mac + " did not say what that " + sort + " is");
        } catch (IllegalArgumentException refused) {
            notSetUpAfterAll();
            throw refused;
        }
        try {
            say.accept(there.run(hermod + " --name " + name + " --sort " + sort + " --which " + it.which() + " --whose " + Names.DIGITS + whoseId + " --at " + at + (options.containsKey("no-asking") ? " --no-asking" : ""), new byte[0]).strip());
        } catch (IOException | RuntimeException e) {
            try { // what was lent under that name before is lent still; and where that cannot be brought back, it is said
                helped("undo " + name);
            } catch (IOException | RuntimeException not) {
                say.accept("What was set up for " + name + " on " + mac + " could not be undone: " + not.getMessage() + ". There, as an admin: sudo /usr/bin/perl /opt/hermod/devices-mac.pl undo " + name);
            }
            throw e;
        }
        say.accept("Now the click. If macOS was not asked before, there is on the screen of " + mac + ": \"Hermod\" would like to access the " + sort + ". Click Allow there. This waits for it, for three minutes ...");
        String allowed;
        try { allowed = helped("allow " + name); } catch (IOException | IllegalArgumentException not) { allowed = "ok later"; say.accept(not.getMessage()); } // it is set up all the same
        say.accept(switch (allowed) {
            case "ok yes" -> "macOS allows Hermod the " + sort + " of " + mac + ".";
            case "ok no" -> "macOS does not allow Hermod the " + sort + " of " + mac + ", so it is not lent yet. " + account + " allows it there, in System Settings, Privacy & Security, " + (camera ? "Camera" : "Microphone") + ": switch Hermod on.";
            default -> "Nobody has answered yet, so it is not lent yet. When " + account + " is at " + mac + ", they type there: sh /opt/hermod/from-mac.sh allow " + sort;
        });
        say.accept(whose + " gives it with: hermod allow <person> " + mac + "/" + name + " --once, or --for 3d. Whoever has it uses it with: hermod " + (camera ? "see " : "hear ") + name + " --on " + mac);
    }

    /** As on Linux: where the Mac was set up for nothing before, what this made is taken away again. */
    private void notSetUpAfterAll() throws IOException {
        if (before) {
            say.accept("What was put on it for devices before stays. To take it away: hermod lend " + mac + " --not --remove");
            return;
        }
        var left = removed();
        say.accept(left.isEmpty() ? "What was put on it for that was taken away again." : "What was put on it for that was taken away again, but for that.");
    }

    private List<String> removed() throws IOException {
        var lines = new ArrayList<>(there.run(HELPER + "remove 2>&1 || true", new byte[0]).strip().lines().toList());
        var left = lines.stream().filter(l -> l.startsWith("hermod: ")).map(l -> l.substring(8)).toList();
        left.forEach(say); // what stays, and why: it is said and not passed over
        if (left.isEmpty() && (lines.isEmpty() || !lines.get(lines.size() - 1).startsWith("ok"))) throw new IOException("that did not go through: " + String.join("\n", lines));
        return left;
    }

    void drop(String name) throws IOException { helped("drop " + name); }

    /** Everything that was put there for devices goes, and what Homebrew brought for it. */
    void remove() throws IOException {
        say.accept(removed().isEmpty() ? "what was put there for devices is gone, and what Homebrew brought for it. What Homebrew made newer for it stays newer" : "what was put there for devices is gone, but for that");
    }
}
