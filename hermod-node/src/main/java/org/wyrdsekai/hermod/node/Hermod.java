package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;

/**
 * The {@code hermod} command. It asks the program on the same machine and prints what it says; {@code hermod serve} is
 * that program. See {@link #HELP}.
 */
public final class Hermod {

    static final String HELP = """
        hermod status                                what is free in the house
        hermod upgrade --check                       check a signed release manifest
        hermod upgrade [--native|--java] [--force] [--manifest <path|url>] [machine...]
                                                     upgrade carriers first, then the others
        hermod config set notices on|off             signed notices in this admin command line
        hermod look [machine]                        how a machine is: load, memory, disk, cards
        hermod mine [machine] [--card 1] [--for 2h]  keep its cards for yourself; twelve hours unless you say
        hermod release [machine] [--card 1]          and give them back
        hermod wake <machine> [--card 02:00:5e:10:00:01]
                                                     wake one that sleeps; the address of its network card once, if it was
                                                     not installed from here
        hermod ask "a question" [--model name]       have a model of the house answer, wherever one is free
        hermod say <program> "what you say to it"    to a program of the house that answers its people, as yourself;
                                                     to let somebody: hermod allow Kim program:<name>
        hermod allow <program> notices [--times 5]   that program may tell you things and ask you questions, so often a
                                                     day; only you can give that, and hermod stop ends it
        hermod told                                  what programs have told you and ask you; told done <digits> puts
                                                     one away
        hermod answer <digits> <answer>              answer a program's question: your key signs its words and your
                                                     answer, and the program is handed that
        hermod models                                the models that you may use and that are there

        hermod people                                who is in the house, with their digits, and in which groups
        hermod can [person]                          what somebody may do, and why; you, if you name nobody
        hermod who <machine>                         who may use what it lends
        hermod allow <person|group|everyone> <what> [--when "sat 18:00-23:00"] [--for 3d] [--tokens 100000] [--notice 5m] [--keep]
                                                     what: models, cards, everything, a machine, or a machine/cards,
                                                     /storage, /rooms; tank/hand, to look at it, say mine there and
                                                     wake another from it; tank/printer, a device that tank lends,
                                                     which nothing else gives; list, to read who is in the house and
                                                     who may what
        hermod stop <id>                             take one of those back; the id is in front of it
        hermod group add <group> <person>            hermod group remove <group> <person>
        hermod let-in <name> [--group household]     somebody who typed 'hermod hello' here, or a machine that was
                                                     put out. With --confirm the house itself says who they are, by
                                                     its passphrase
        hermod confirm <person> [--as <name>]        the house itself says who somebody is, which a camera or a
                                                     microphone takes. It shows a code: they scan it with the app, or
                                                     type it at the computer that has their key, and then you type
                                                     the passphrase of the house. If their key was made on this
                                                     computer they type their account and PIN instead. With another
                                                     name, nothing that they had is given anew
        hermod code                                  at the computer at which you typed 'hermod hello': it asks for
                                                     the code on the screen of whoever has the passphrase, and shows
                                                     the house that your key is yours
        hermod rename <person> <name>                the same person is called otherwise from now on, and keeps what
                                                     they were given
        hermod put-out <person|machine> [--lost]     out of the house; --lost when the key is lost or stolen
        hermod renew [--within 31d]                  a year more for what ends soon

        hermod program add <name> [--group programs] a program of yours, such as an agent, under a name of its own
        hermod program key <name>                    a key for it, for the address http://127.0.0.1:4220/v1
        hermod program add <name> --house [--account <user>] [--on <machine>]
                                                     a program of the house and nobody's: it runs in an account of its
                                                     own on its machine, stays when whoever added it goes, and on a new
                                                     machine is the same program again, by the house's words. What it
                                                     proposes waits for whoever could give it. In its account, 'hermod
                                                     program key' gives it its key
        hermod mcp <name>                            started by an agent, so that it can see what is free, ask and propose
        hermod proposals                             what programs propose that you could sign or do;
                                                     hermod yes <number>, hermod no <number>

        hermod phone add                             shows a QR code; the phone that scans it becomes yours
        hermod phone remove <phone> [--lost]         it is yours no more; hermod phones shows which you have
        hermod allow <person> phone:<phone>          they may ask the model that this phone of yours lends, while its app
                                                     is open and lends; the app gives it too. hermod stop ends it
        hermod invite <name> [--group household] [--for 3d] [--outside]
                                                     the same for somebody new, who has only a phone; --outside when they
                                                     are not at home, see below. With --confirm the picture is for the
                                                     app alone, and the house itself says who they are, by its passphrase
        hermod page <machine> [--at <its addresses>] that machine serves the page for phones, and opens its firewall for it;
                                                     --not to stop; --name, --certificate and --key for a name of your own.
                                                     With two addresses, 10.0.0.2,100.64.0.2, the second is for outside.
                                                     --tailscale: a certificate from Tailscale for the machine's name
                                                     there, so that phones in your Tailscale see no warning
        hermod used [--days 31]                      who used how much of the models, whose room ran for how long, and for how
                                                     long who had a device; what you used, if you lend nothing

        hermod keep <folder> [--on tank]             copies of it on a machine that lends space, once a day, which only you can
                                                     read; hermod keep shows how it goes; --now, --stop <folder>, --tidy
                                                     with sudo, of the machine itself: sudo hermod keep /etc
                                                     (on a Mac: sudo /opt/hermod/bin/hermod keep /etc)
        hermod back                                  which copies there are
        hermod back <folder or file> [--of 2026-12-01] [--to <folder>] [--from <machine>]
                                                     have it as it was, beside what is there; --test compares some files
        hermod space <machine> --in <folder> --up-to 2T [--at <its addresses>] [--tailscale] [--folders]
                                                     that machine lends space in a folder of a disk; --not to stop;
                                                     --folders: people's own devices can bring folders there too
                                                     to let somebody use it: hermod allow Kim tank/storage --up-to 100G
        hermod kept [machine]                        who keeps how much there; --drop <person> at that machine
        hermod rooms <machine> --up-to 3 [--cpus 2] [--memory 4G] [--disk 20G] [--card] [--at <its addresses>] [--tailscale]
                                                     that machine gives rooms: places of their own for people to run
                                                     programs in, which reach the internet and nothing at home; --card:
                                                     with its graphics card for whoever may use it; --not to stop, and
                                                     --not --remove to take all of it off again. To let somebody have
                                                     one: hermod allow Lee tank/rooms --for 3d. With two addresses,
                                                     10.0.0.2,100.64.0.2, people who are not at home come in at the second
        hermod rooms                                 at that machine: whose rooms there are; --drop <person> takes one away
        hermod room                                  your room, and how to come into it
        hermod room --open [--on tank] [--key ~/.ssh/id_ed25519.pub] [--card]
                                                     have one, or start yours again; your key for SSH opens it. --card:
                                                     with the machine's card. --close stops it and keeps what is in it,
                                                     --drop takes it away with all that is in it
        hermod use <name> [--on tank] [--for 2h]     borrow a device that a machine of the house lends, such as its printer,
                                                     its screen or what is plugged into it, for two hours unless you say,
                                                     twelve at most. It takes your PIN. --stop gives it back. Whoever is at
                                                     that machine can take it back at any time with 'hermod mine'. To let
                                                     somebody borrow one: hermod allow Kim tank/<its name>
                                                     A USB device is taken here only if it says that it is storage, a
                                                     printer, a scanner or camera for pictures, or sound that only plays,
                                                     and the drivers here that would take it are for those.
                                                     --write: storage that you may write to, to be written to as well.
                                                     --whatever-it-is: of any kind but a keyboard, a mouse, a hub,
                                                     Bluetooth, a reader for smart cards, a camera or a microphone, as if it
                                                     were plugged in here by hand; only where this machine was set up so
        hermod print <file>... [--to paper] [--on tank]
                                                     print it on a printer that a machine of the house lends, which must be
                                                     able to print a file of that kind; 100 MB at most
        hermod play <file> [--to sound] [--on tank]  play the sound of a file on the speakers of another machine;
                                                     --what-plays-here: what this machine plays, until you end it
        hermod show <file> [--to tv] [--on tank]     show a video file, with its sound, on the screen of another machine;
                                                     --this-screen: what is on this one, without sound, until you end it.
                                                     On a Mac with more than one display, --display 2 says which
                                                     These three need neither --to nor --on where you may use only one such
                                                     device. One that you have borrowed with 'hermod use' they use and leave
                                                     to you; any other they borrow, with your PIN, and give back at the end,
                                                     also when you end them with Ctrl-C. --for 3h: borrow it for longer
        hermod see <name> --on <machine> [--into <file>]
                                                     what a camera of another machine sees, in a window, or into a file
        hermod hear <name> --on <machine> [--into <file>]
                                                     what a microphone hears, on the speakers here, or into a file as raw
                                                     sound. Both are somebody's own, and nobody is told that they are there:
                                                     you get one only when its owner gave it to you. If they did not, they are
                                                     told that you asked, where they want that. For ten minutes, unless you say
                                                     --for 1h, twelve hours at most; given back like the three above
        hermod files [folder] [--from stick] [--on tank]
                                                     what is on a stick, a disk or a card that a machine of the house lends
        hermod fetch <file or folder>... [--from stick] [--on tank] [--into <folder here>]
                                                     copy it from there; / is all that is on it
        hermod put <file or folder>... [--to stick] [--on tank] [--into <folder there>]
                                                     copy it to there, where you were given it to write to as well
        hermod scan <file.png> [--from glass] [--on tank] [--grey] [--dpi 300] [--page a4]
                                                     scan one page on a scanner of another machine. --dpi: 75, 100, 150, 200,
                                                     300 or 600; --page: a4, a5, letter or legal
                                                     These four borrow and give back as the ones above do. Nothing is written
                                                     over, at neither end, and a copy that is cut short is thrown away
        hermod asks                                  who asks for a camera or a microphone of yours, on any machine
        hermod allow <person> <machine>/<its name> --once
                                                     yes, for ten minutes. Or for longer, with --for 30d, and at set
                                                     hours in that time, with --when "sat,sun 09:00-18:00". You give it from any machine
                                                     where you are known, to one person or one program of the house, and
                                                     nobody else can give it. Not to answer is no; hermod stop takes it back
        hermod devices [--on <machine>]              what this machine lends, each free or in use, and what you have
                                                     borrowed here; of another machine what it lends that you may use, and
                                                     which cameras and microphones there are yours and who has them now
        hermod lend <machine> usb <maker:product, or what 'hermod look <machine>' calls it> --as <name> [--at <its addresses>] [--tailscale] [--whatever-it-is]
                                                     that machine lends a USB device that is plugged into it, under a name
                                                     of your choice; it looks and asks first. Storage, a printer, a scanner,
                                                     sound that only plays; --whatever-it-is: of any other kind too. Never a
                                                     keyboard, a mouse, a hub, Bluetooth, a reader for smart cards, a camera
                                                     or a microphone, a disk that is in use there or what its network goes
                                                     through. --not <name> to stop, and --not --remove to take all of it off
        hermod lend <machine> printer <queue> --as <name> [--at <its addresses>] [--tailscale]
        hermod lend <machine> speakers --as <name> [--at <its addresses>] [--tailscale]
        hermod lend <machine> screen --as <name> [--at <its addresses>] [--tailscale]
                                                     the same for a printer of that machine, by the name of its queue there;
                                                     for its sound; and for its screen with its sound. What is played or shown
                                                     plays and shows in the session of whoever is logged in there. A Mac
                                                     lends these last two, a camera and a microphone, and nothing else
        hermod lend <machine> camera --as <name> --whose <person> [--device video0] [--no-asking] [--at <its addresses>] [--tailscale]
        hermod lend <machine> microphone --as <name> --whose <person> [--device hw:Webcam,0] [--no-asking] [--at <its addresses>] [--tailscale]
                                                     a camera or a microphone of that machine, as that person's own: they alone
                                                     can give it, and nobody is told that it is there. --no-asking: they are told
                                                     of nobody who asks for it. Of a Mac: --device built-in, or usb, and
                                                     --account <name>, that person's account there, if it is not the one that
                                                     is at its screen now
        hermod lend <machine> storage <maker:product, or its name> --as <name> [--slot 2] [--part 1] [--at <its addresses>] [--tailscale] [--whatever-it-is]
        hermod lend <machine> scanner <maker:product, or its name> --as <name> [--at <its addresses>] [--tailscale]
                                                     what is on a stick, a disk or a card in a reader that is plugged into that
                                                     machine now; or a scanner. The machine does what whoever borrows it asks, and
                                                     only the files, or the picture, cross. For reading only, unless you say
                                                     so when you give it: hermod allow Kim tank/stick --write.
                                                     --slot, --part: which slot of a card reader, and which part of a disk,
                                                     where more than one holds files; what is there is listed.
                                                     While it is set up, that machine's desktop does not show it: hermod mine,
                                                     said there, gives it to whoever is there, and hermod release back
                                                     --whatever-it-is: also with another file system than FAT and exFAT
        hermod borrows <machine> [--whatever-it-is] [--not --remove]
                                                     people at that machine may borrow USB devices of the house there;
                                                     --whatever-it-is: of any kind, where the person who borrows says so too.
                                                     At a Mac they use everything else that is lent, and no USB device as such
        hermod folders [--on tank]                   folders that your phone or computer carries to a machine of the house
                                                     with Syncthing, locked so that only your devices can read them; it
                                                     says how to begin. --device <its id>: that device is yours;
                                                     --forget <its id>; --drop <folder>; --again: what was stopped
                                                     or taken away may come again
        hermod folders --share <folder> --with <whom> [--for 3d]
                                                     give a folder of yours to somebody else of the house, whose devices
                                                     then have it too, with the password that you tell them

        hermod hello <your name>                     ask to be let into the house
        hermod hello --paper                         you are in it already: with your 24 words, on another computer
        hermod pin                                   change your PIN
        hermod cards                                 the cards of this machine
        hermod share <card> [--runners llama-server] lend one; --not to stop
        hermod share-models <address> [--card 0] [--only a,b] [--at-once 2]
                                                     lend the models of a llama-swap on this machine; --not to stop
        hermod house create                          make a house, with this machine in it
        hermod house restore --from <ssh name>       the machine with the key of the house is gone: go on from this one, with the
                                                     24 words, and the house list from another machine
        hermod measure <card>                        five minutes with nobody at the screen, to know what 'nobody' looks like

        hermod install --here                        put hermod on this machine, or a newer one over the older
        hermod install <ssh name> [--carry <its addresses>] [--tailscale] [--share 0] [--runners llama-server] [--models <address>]
                       [--me] [--comes-and-goes] [--cores 0-3]
                                                     put it on another and that into the house; it looks and asks first.
                                                     --me: you are known there too, with a key of its own and your PIN;
                                                     --comes-and-goes: a laptop, whose absence is not worth a word
                                                     Linux, a Mac or Windows. The Java that ./scripts/fetch-java.sh made
                                                     for that kind of machine goes along, or the one that you name:
                                                     --runtime <the file>; --runtime none: none, and it runs on the
                                                     Java 21 or later that the machine has
                                                     --native: hermod as one native program, which needs no Java, on
                                                     Linux with an Intel or AMD processor. ./scripts/build-native.sh
                                                     or ./scripts/fetch-native.sh brings it. A machine keeps the kind
                                                     that it has; --java puts the one on Java there again
        hermod updates                               which updates wait for each machine
        hermod update <machine> [--all]              bring it up to date, after looking and asking; the kernel, drivers
                                                     and the like only with --all
        hermod restart <machine>                     and wait until it is back
        hermod upkeep <machine> [--not]              that machine brings itself up to date and starts again when the house
                                                     asks, for whoever is given it: hermod allow <who> <machine>/upkeep.
                                                     Then update and restart ask the machine itself, and need no way in
        hermod move <folder> --from <machine> --to <machine> [--as <folder there>]
                                                     a job with a docker compose file and what it keeps, to another machine;
                                                     if it does not come up there, it is put back
        hermod uninstall <machine> [--lost]          out of the house, and everything off it; --lost when it is gone, and
                                                     then what you signed there is shown, and signed again from here
        """;

    private Hermod() {}

    /** Something the person typed that cannot be meant. */
    static final class Usage extends RuntimeException {
        private static final long serialVersionUID = 1;
        Usage(String m) { super(m); }
    }

    /**
     * Run one command.
     *
     * @param args see {@link #HELP}
     */
    public static void main(String[] args) {
        try {
            System.exit(run(List.of(args)));
        } catch (Usage e) {
            System.err.println("hermod: " + e.getMessage() + "\n\n" + HELP);
            System.exit(2);
        } catch (IllegalArgumentException | IOException e) {
            System.err.println("hermod: " + (e.getMessage() == null || e.getMessage().isBlank() ? "something went wrong and did not say what (" + e.getClass().getSimpleName() + " at " + (e.getStackTrace().length > 0 ? e.getStackTrace()[0] : "?") + ")" : e.getMessage()));
            System.exit(1);
        } catch (Exception e) {
            System.err.println("hermod: " + e);
            System.exit(1);
        }
    }

    /** Interactive admin CLI commands that may show cached signed notices; never serve, mcp, install probes, or config. */
    static final java.util.Set<String> NOTICE_COMMANDS = java.util.Set.of(
        "status", "upgrade", "look", "models", "people", "devices", "asks", "proposals", "told",
        "updates", "rooms", "kept", "folders", "used", "can", "who", "phones"
    );

    static int run(List<String> typed) throws Exception {
        var words = new ArrayList<String>();
        var options = new TreeMap<String, String>();
        read(typed, words, options);
        if (options.containsKey("end-after")) endWithin(options.remove("end-after"));
        var command = words.isEmpty() ? "help" : words.get(0);
        var notice = Notices.View.NONE;
        if (NOTICE_COMMANDS.contains(command)) {
            // This is the only notice caller. It runs only in interactive admin commands, never in serve, mcp, or install helpers.
            var noticesEnabled = true;
            try { noticesEnabled = ask("notices-setting", Map.of()).path("enabled").asBoolean(true); }
            catch (IOException | IllegalArgumentException noService) { /* commands before a service exists still work */ }
            notice = new Notices(Home.userCache(), Kind.VERSION).look(noticesEnabled);
            if (!notice.banner().isEmpty()) System.err.print(notice.banner());
        }
        switch (command) {
            case "serve" -> { timesInTheLog(); serve(); }
            case "ready" -> { var not = new ArrayList<String>(); ask("ready", Map.of()).path("not").forEach(n -> not.add(n.asText())); if (!not.isEmpty()) System.out.println(String.join(", ", not)); } // for them too: what does not work yet
            case "can-read" -> KeptHere.read(Home.here(), Clock.systemUTC().instant()); // for the install scripts, before they stop the hermod that is there
            case "help" -> System.out.print(HELP);
            case "status" -> {
                System.out.print(status(ask("status", Map.of())));
                var worry = Keeping.worryHere(Hermod::ask);
                if (!worry.isEmpty()) System.out.println(worry);
                try { // who waits for a yes to a camera or a microphone of theirs, on any machine
                    var said = ask("asks", Map.of());
                    for (var x : said.path("asks")) System.out.println(x.path("program").asText() + " asks to use your " + x.path("sort").asText() + " " + x.path("name").asText() + " of " + x.path("machine").asText() + ": hermod asks");
                    if (!said.path("again").isEmpty()) System.out.println("What you gave of your cameras or microphones before you were out of the house counts again: hermod asks");
                } catch (IllegalArgumentException | IOException nobody) { /* the house does not know them here */ }
                if (!notice.footer().isEmpty()) System.out.print(notice.footer());
            }
            case "upgrade" -> {
                var names = words.size() == 1 ? List.<String>of() : List.copyOf(words.subList(1, words.size()));
                new Upgrades(Hermod::ask, Hermod::typed, System.out::println, Hermod::sudoFirst, Home.userCache(), Kind.VERSION).run(names, options);
            }
            case "config" -> {
                if (words.size() != 4 || !words.get(1).equals("set")) throw new Usage("hermod config set notices on|off");
                System.out.println(ask("config", Map.of("setting", words.get(2), "value", words.get(3))).path("text").asText());
            }
            case "asks" -> {
                if (words.size() != 1) throw new Usage("hermod asks");
                System.out.print(asks(ask("asks", Map.of())));
            }
            case "keep" -> {
                var k = Keeping.here(Hermod::ask);
                if (words.size() > 2) throw new Usage("hermod keep <folder>");
                if (words.size() == 2) k.add(words.get(1), options.getOrDefault("on", ""));
                else if (options.containsKey("now") || options.containsKey("begin-again")) k.now(options.containsKey("begin-again"));
                else if (options.containsKey("stop")) k.stop(options.get("stop"));
                else if (options.containsKey("tidy")) k.tidy(() -> secret("Your PIN to let them go, or nothing to leave them: "));
                else k.show();
            }
            case "back" -> {
                var k = Keeping.here(Hermod::ask);
                if (words.size() > 2) throw new Usage("hermod back <folder or file>");
                if (options.containsKey("test")) k.test();
                else if (words.size() == 1) k.list();
                else k.back(words.get(1), options.getOrDefault("of", ""), options.getOrDefault("to", ""), options.getOrDefault("from", ""));
            }
            case "space" -> space(words, options);
            case "kept" -> {
                if (options.containsKey("drop")) {
                    options.put("person", options.remove("drop"));
                    if (!line("What " + options.get("person") + " keeps here will be gone for ever. (yes) ").equals("yes")) { System.out.println("left as it was"); break; }
                    if (!System.getProperty("user.name").equals("root")) options.put("pin", secret("Your PIN: "));
                    System.out.println(ask("drop-kept", options).path("text").asText());
                } else System.out.print(kept(ask("kept", with(options, "machine", words, 1))));
            }
            case "folders" -> {
                if (words.size() > 1) throw new Usage("hermod folders [--device <its id>] [--on tank]");
                if (options.containsKey("on")) options.put("machine", options.remove("on"));
                if (options.containsKey("share")) { // a folder of one's own, given to somebody else: a line for the house list, signed like any other
                    if (!options.containsKey("with")) throw new Usage("hermod folders --share <the folder> --with <whom> [--for 3d]");
                    var named = options.get("share");
                    var found = new java.util.TreeSet<String>();
                    for (var m : ask("folders", options.containsKey("machine") ? Map.of("machine", options.get("machine")) : Map.of()).path("machines")) {
                        for (var f : m.path("folders")) if (f.path("label").asText().equalsIgnoreCase(named) || named.length() >= 6 && f.path("folder").asText().startsWith(named.toLowerCase(java.util.Locale.ROOT))) found.add(f.path("folder").asText());
                    }
                    if (found.size() != 1) throw new IllegalArgumentException(found.isEmpty() ? "you have no folder called '" + named + "': hermod folders" : "more than one of your folders is called so: say it by the digits behind it");
                    var give = new java.util.HashMap<String, String>(Map.of("who", options.get("with"), "what", "folder:" + found.first()));
                    if (options.containsKey("for")) give.put("for", options.get("for"));
                    change("allow", give);
                    System.out.println("Now tell " + options.get("with") + " the id of the folder, as your app shows it, and its password. On their device they add a folder with that id,\nfor this machine as an untrusted device, with that password. Whoever has the password reads and changes what is in it.\nTo end it: hermod folders shows the digits for hermod stop. What they have on their devices by then stays there.");
                    break;
                }
                if (options.containsKey("drop")) {
                    if (!line("That folder will be gone from the machine. Your devices keep theirs. (yes) ").equals("yes")) { System.out.println("left as it was"); break; }
                    options.put("pin", secret("Your PIN: "));
                }
                System.out.print(folders(ask("folders", options)));
            }
            case "rooms" -> rooms(words, options);
            case "share-rooms" -> System.out.println(ask("share-rooms", options).path("text").asText()); // for 'hermod rooms', which is root there
            case "room" -> {
                if (words.size() > 1) throw new Usage("hermod room [--on tank] [--key ~/.ssh/id_ed25519.pub] [--card]");
                if (options.containsKey("on")) options.put("machine", options.remove("on"));
                if (options.containsKey("drop")) {
                    if (!line("Your room and everything in it will be gone for ever. (yes) ").equals("yes")) { System.out.println("left as it was"); break; }
                    options.put("pin", secret("Your PIN: "));
                } else if (options.containsKey("key") || options.containsKey("card") || options.remove("open") != null) {
                    // To open it, or to come in again, a key. Theirs by default, where SSH keeps it. Without any of these words it is only shown.
                    var home = java.nio.file.Path.of(System.getProperty("user.home"), ".ssh");
                    var file = options.containsKey("key") ? java.nio.file.Path.of(options.get("key").replaceFirst("^~", System.getProperty("user.home"))) : java.nio.file.Files.exists(home.resolve("id_ed25519.pub")) ? home.resolve("id_ed25519.pub") : home.resolve("id_rsa.pub");
                    if (java.nio.file.Files.isRegularFile(file)) { options.put("key", java.nio.file.Files.readString(file).strip()); options.put("pin", secret("Your PIN: ")); }
                    else throw new IllegalArgumentException("there is no key at " + file + ". Make one: ssh-keygen -t ed25519");
                }
                System.out.print(room(ask("room", options), true));
            }
            case "lend" -> { // that a machine lends a device that is plugged into it, or no more: somebody who can become root there says so
                if (words.size() < 2) throw new Usage("hermod lend <machine> usb <maker:product, or what 'hermod look <machine>' calls it> --as <name> [--at <its address>] [--whatever-it-is]\n       hermod lend <machine> --not <name>, or --not --remove");
                var machine = words.get(1);
                if (options.containsKey("not")) {
                    if (options.containsKey("remove") ? words.size() != 2 : words.size() != 3) throw new Usage("hermod lend <machine> --not <name>, or hermod lend <machine> --not --remove");
                    at(List.of("lend", machine), "lend", (name, i) -> i.lendNoMore(name, options.containsKey("remove") ? "" : words.get(2), options));
                    break;
                }
                if (words.size() >= 3 && Senses.isSense(words.get(2))) {
                    if (words.size() != 3 || !options.containsKey("as") || !options.containsKey("whose")) throw new Usage("hermod lend <machine> " + words.get(2) + " --as <name> --whose <person> [--device <" + (words.get(2).equals("camera") ? "video0" : "hw:Webcam,0") + ">] [--no-asking] [--at <its address>]");
                    at(List.of("lend", machine), "lend", (name, i) -> i.lend(name, words.get(2), options.getOrDefault("device", ""), options));
                    break;
                }
                boolean oneOfAKind = words.size() >= 3 && List.of("speakers", "screen").contains(words.get(2)); // a machine has one of each, and nothing more is said of it
                if ((oneOfAKind ? words.size() != 3 : words.size() < 4) || !options.containsKey("as")) throw new Usage("hermod lend <machine> usb <maker:product, or what 'hermod look <machine>' calls it> --as <name> [--at <its address>] [--whatever-it-is]\n       hermod lend <machine> printer <queue> --as <name> [--at <its address>]\n       hermod lend <machine> speakers --as <name> [--at <its address>], or screen --as <name> [--at <its address>]\n       hermod lend <machine> camera --as <name> --whose <person>, or microphone --as <name> --whose <person>\n       hermod lend <machine> storage <maker:product, or its name> --as <name> [--slot 2] [--part 1] [--whatever-it-is], or scanner <maker:product, or its name> --as <name>");
                var which = String.join(" ", words.subList(3, words.size()));
                at(List.of("lend", machine), "lend", (name, i) -> i.lend(name, words.get(2), which, options));
            }
            case "borrows" -> { // that people at a machine may borrow devices there, or no more
                if (words.size() != 2) throw new Usage("hermod borrows <machine> [--whatever-it-is] [--not --remove]");
                at(words, "borrows", (name, i) -> i.borrows(name, options));
            }
            case "use" -> {
                if (words.size() != 2) throw new Usage("hermod use <name> [--on tank] [--for 2h] [--whatever-it-is], or hermod use <name> --stop");
                options.put("name", words.get(1));
                if (options.containsKey("on")) options.put("machine", options.remove("on"));
                if (options.containsKey("for")) options.put("for", Long.toString(Operations.duration(options.get("for")).toMinutes()));
                if (!options.containsKey("stop")) {
                    if (System.getProperty("user.name").equals("root")) throw new IllegalArgumentException("root borrows nothing: ask as yourself, without sudo");
                    options.put("pin", secret("Your PIN: "));
                }
                System.out.print(use(options.containsKey("stop") ? ask("use", options) : Sending.patiently(System.err::println, Hermod::ask, "use", options)));
            }
            case "print", "play", "show" -> { // to a printer, to speakers or to a screen that a machine of the house lends, as oneself
                boolean live = options.containsKey(command.equals("play") ? "what-plays-here" : "this-screen");
                boolean mixed = options.containsKey(command.equals("play") ? "this-screen" : "what-plays-here"); // sound was meant and the picture would go, or the other way round
                if (mixed || (command.equals("print") ? live || words.size() < 2 : words.size() != (live ? 1 : 2))) throw new Usage(switch (command) {
                    case "print" -> "hermod print <file>... [--to <its name>] [--on <machine>]";
                    case "play" -> "hermod play <file> [--to <its name>] [--on <machine>], or hermod play --what-plays-here";
                    default -> "hermod show <file> [--to <its name>] [--on <machine>], or hermod show --this-screen";
                });
                if (System.getProperty("user.name").equals("root")) throw new IllegalArgumentException("root borrows nothing: ask as yourself, without sudo");
                var s = new Sending(Hermod::ask, Hermod::secret, System.out::println, System.getenv());
                var over = new Thread(s::over); // also when it is ended with Ctrl-C: what it borrowed is given back
                Runtime.getRuntime().addShutdownHook(over);
                switch (command) {
                    case "print" -> s.print(words.subList(1, words.size()), options);
                    case "play" -> { if (live) s.playWhatPlaysHere(options); else s.play(words.get(1), options); }
                    default -> { if (live) s.showThisScreen(options); else s.show(words.get(1), options); }
                }
            }
            case "see" -> receives(command, words, options);
            case "files", "fetch", "put", "scan" -> works(command, words, options);
            case "devices" -> {
                if (words.size() != 1) throw new Usage("hermod devices [--on <machine>]");
                System.out.print(devices(ask("devices", options.containsKey("on") ? Map.of("machine", options.get("on")) : Map.of())));
            }
            case "share-device" -> { // for whoever sets this machine up to lend a device, which is root here; or somebody who manages what it lends
                if (!System.getProperty("user.name").equals("root")) options.put("pin", secret("Your PIN: "));
                System.out.println(ask("share-device", options).path("text").asText());
            }
            case "share-space" -> { // for 'hermod space', which is root there
                var p = ask("share-space", options);
                System.out.println(p.path("address").asText() + " " + p.path("port").asText() + " " + p.path("text").asText());
            }
            case "look" -> System.out.print(ask("look", with(options, "machine", words, 1)).path("text").asText());
            case "mine" -> {
                if (options.containsKey("for")) options.put("minutes", Long.toString(Operations.duration(options.remove("for")).toMinutes()));
                System.out.println(ask("mine", with(options, "machine", words, 1)).path("text").asText());
            }
            case "release" -> { options.put("release", "yes"); System.out.println(ask("mine", with(options, "machine", words, 1)).path("text").asText()); }
            case "ask" -> {
                if (words.size() != 2) throw new Usage("hermod ask \"a question\"");
                System.out.println(ask("ask", with(options, "prompt", words, 1)).path("text").asText());
            }
            case "models" -> {
                var m = ask("models", Map.of()).path("models");
                if (m.isEmpty()) System.out.println("none now");
                m.forEach(x -> System.out.println(x.asText()));
            }
            case "wake" -> {
                if (words.size() != 2) throw new Usage("hermod wake <machine>");
                System.out.println(ask("wake", with(options, "machine", words, 1)).path("text").asText());
            }
            case "share-models" -> { if (!System.getProperty("user.name").equals("root")) options.put("pin", secret("Your PIN: ")); System.out.println(ask("share-models", with(options, "url", words, 1)).path("text").asText()); }
            case "say" -> { // to a program of the house, as oneself
                if (words.size() != 3) throw new Usage("hermod say <program> \"what you say to it\"");
                var a = ask("say", Map.of("program", words.get(1), "text", words.get(2)));
                System.out.println(a.path("text").asText().isEmpty() ? "(it answered with a page of its own, which a phone shows)" : a.path("text").asText());
            }
            case "told" -> { // what programs have told you and ask you, on whichever machine they live
                if (words.size() == 3 && words.get(1).equals("done")) { System.out.println(ask("told-done", Map.of("id", words.get(2))).path("text").asText()); break; }
                if (words.size() != 1) throw new Usage("hermod told, or hermod told done <digits>");
                var t = ask("told", Map.of()).path("told");
                if (t.isEmpty()) System.out.println("no program has anything for you");
                for (var x : t) {
                    var answers = new ArrayList<String>();
                    x.path("answers").forEach(a -> answers.add(a.asText()));
                    System.out.println(x.path("id").asText().substring(0, 8) + "  " + x.path("program").asText() + (answers.isEmpty() ? " says:" : " asks, in its own words:"));
                    x.path("text").asText().lines().forEach(l -> System.out.println("          " + l));
                    System.out.println(answers.isEmpty() ? "          to put it away: hermod told done " + x.path("id").asText().substring(0, 8)
                        : "          to answer: hermod answer " + x.path("id").asText().substring(0, 8) + " <" + String.join(" | ", answers) + ">");
                }
            }
            case "answer" -> { // a program's question, answered and signed with your key here; nothing in the house changes by it
                if (words.size() != 3) throw new Usage("hermod answer <digits> <one of the answers>");
                options.put("id", words.get(1));
                options.put("chosen", words.get(2));
                options.put("pin", secret("Your PIN to sign this answer, or nothing to leave it: "));
                if (options.get("pin").isEmpty()) { System.out.println("left as it is"); break; }
                System.out.println(ask("answer", options).path("text").asText());
            }
            case "proposals" -> {
                var p = ask("proposals", Map.of()).path("proposals");
                if (p.isEmpty()) System.out.println("nobody asks for anything");
                for (var x : p) System.out.println(x.path("number").asInt() + "  " + x.path("program").asText() + " proposes: " + x.path("says").asText());
            }
            case "yes" -> {
                var asked = with(options, "number", words, 1);
                asked.put("change", "proposal");
                var p = ask("plan", asked);
                if (!p.has("does")) { signed(p); break; }
                // Not a line for the house's list: something that is done here, as if whoever says yes had typed it.
                var a = p.path("args");
                var does = new ArrayList<String>(List.of(p.path("does").asText()));
                switch (p.path("does").asText()) {
                    case "update" -> { does.add(a.path("machine").asText()); if (a.has("all")) does.add("--all"); }
                    case "restart" -> does.add(a.path("machine").asText());
                    case "invite" -> {
                        does.add(a.path("name").asText());
                        if (a.has("groups")) does.addAll(List.of("--group", a.path("groups").asText()));
                        if (a.has("for")) does.addAll(List.of("--for", a.path("for").asText()));
                    }
                    default -> throw new IllegalArgumentException("this version of the command cannot do that");
                }
                System.out.println("hermod " + String.join(" ", does));
                run(does);
                ask("decline", Map.of("number", p.path("number").asText(), "done", "yes")); // done as it was proposed: it waits no more, and the program can see that
            }
            case "no" -> System.out.println(ask("decline", with(options, "number", words, 1)).path("text").asText());
            case "people" -> System.out.print(people(ask("people", Map.of())));
            case "can" -> System.out.print(lines(ask("can", with(options, "person", words, 1)), "nothing that is somebody else's"));
            case "who" -> System.out.print(lines(ask("who", with(options, "machine", words, 1)), "nobody but its owner"));
            case "cards" -> System.out.print(cards(ask("cards", Map.of())));
            case "measure" -> {
                System.out.println("Leave the machine alone for five minutes.");
                System.out.println(ask("measure", with(options, "card", words, 1)).path("text").asText());
            }
            case "list" -> System.out.println(ask("list", Map.of())); // for 'hermod house restore', which is root there
            case "keys" -> System.out.println(ask("keys", options)); // for 'hermod install', which is root there
            case "join" -> System.out.println(ask("join", Map.of("given", new String(System.in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))).path("text").asText());
            case "program-take" -> System.out.println(ask("program-take", Map.of("given", new String(System.in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))).path("text").asText()); // for 'hermod program add --house --on', which is root there
            case "hear" -> { // through a microphone; and, with nothing said, what another machine knows of the house, for 'hermod install', which is root there
                if (words.size() > 1 || !options.isEmpty()) { receives(command, words, options); break; }
                System.out.println(ask("hear", Map.of("given", new String(System.in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))).path("text").asText());
            }
            case "install" -> install(words, options);
            case "uninstall" -> uninstall(words, options);
            case "move" -> {
                if (words.size() != 2 || !options.containsKey("from") || !options.containsKey("to")) throw new Usage("hermod move <folder> --from <machine> --to <machine>");
                new Moving(machine(options.get("from")), machine(options.get("to")), Hermod::typed, System.out::println).move(words.get(1), options.getOrDefault("as", ""));
            }
            case "updates" -> System.out.print(updates(ask("updates", Map.of())));
            case "upkeep" -> { // that a machine does it for itself when the house asks: switched on, or off, by somebody who can become root there
                if (words.size() > 2) throw new Usage("hermod upkeep [<machine>] [--not]");
                at(words, "upkeep", (name, i) -> i.upkeep(name, options));
            }
            case "share-upkeep" -> System.out.println(ask("share-upkeep", options).path("text").asText()); // for 'hermod upkeep', which is root there
            case "proposed" -> { // for a program, from its own account: what became of what it proposed
                for (var p : ask("proposed", Map.of()).path("proposed")) System.out.println(p.path("number").asInt() + "  " + p.path("change").asText() + "  " + p.path("became").asText());
            }
            case "update", "restart" -> {
                if (words.size() != 2) throw new Usage("hermod " + command + " <machine>");
                var status = ask("status", Map.of());
                for (var m : status.path("machines")) if (command.equals("restart") && m.path("here").asBoolean() && m.path("name").asText().equalsIgnoreCase(words.get(1))) throw new Usage("this is the machine you are at: sudo reboot");
                // A machine that was told to does it for itself, for whoever was given that: asked through its door, and no way in is needed.
                boolean itself = false;
                for (var m : status.path("machines")) if (m.path("name").asText().equalsIgnoreCase(words.get(1))) for (var o : m.path("offers")) itself = itself || o.path("kind").asText().equals("service") && o.path("what").asText().equals(UpkeepWork.WHAT);
                if (itself && !options.containsKey("from-here")) {
                    if (command.equals("restart") && !line("This ends whatever runs on " + words.get(1) + ", also what the house does there. (yes) ").equals("yes")) { System.out.println("left as it was"); break; }
                    var said = new java.util.HashMap<String, String>(Map.of("machine", words.get(1), "what", command));
                    if (options.containsKey("all")) said.put("all", "yes");
                    System.out.println(words.get(1) + ": " + ask("upkeep", said).path("text").asText());
                    if (command.equals("update")) System.out.println("to see how it went: hermod updates");
                    break;
                }
                atHost(words, command, (name, shell) -> {
                    var u = new Upkeep(shell, Hermod::ask, Hermod::typed, System.out::println);
                    if (command.equals("update")) u.update(words.get(1), options.containsKey("all")); else u.restart(words.get(1));
                });
            }
            case "share" -> { if (!System.getProperty("user.name").equals("root")) options.put("pin", secret("Your PIN: ")); System.out.println(ask("share", with(options, "card", words, 1)).path("text").asText()); }
            case "pin" -> { options.put("old", secret("Your PIN now: ")); options.put("pin", twice("The new PIN: ")); System.out.println(ask("pin", options).path("text").asText()); }
            case "hello" -> {
                if (options.containsKey("paper")) {
                    options.put("words", secret("Your 24 words: "));
                    OwnerSecret.fromWords(options.get("words"));
                    options.put("pin", twice("A PIN for you on this computer, four digits or more: "));
                    System.out.println(ask("hello", options).path("text").asText());
                    break;
                }
                if (words.size() < 2) throw new Usage("hermod hello <your name>");
                options.put("name", String.join(" ", words.subList(1, words.size())));
                options.put("pin", twice("A PIN for you, four digits or more: "));
                var a = ask("hello", options);
                if (a.has("words")) paper(a.path("words"), "you");
                System.out.println(a.path("text").asText());
            }
            case "house" -> {
                if (words.size() != 2 || !List.of("create", "restore").contains(words.get(1))) throw new Usage("hermod house create, or hermod house restore --from <ssh name>");
                if (words.get(1).equals("create")) create(options); else restore(options);
            }
            case "allow" -> { // a device that was set up a moment ago is heard a few seconds later: that is waited for
                var asked = with(with(options, "who", words, 1), "what", words, 2);
                asked.put("change", "allow");
                signed(Sending.whenHeard(System.err::println, Hermod::ask, "plan", asked));
            }
            case "stop" -> change("stop", with(options, "id", words, 1));
            case "let-in" -> { if (options.containsKey("group")) options.put("groups", options.remove("group")); shown("let-in", "confirmed", with(options, "name", words, 1)); }
            case "program" -> {
                if (words.size() == 2 && words.get(1).equals("key")) { // asked from a program's own account, by the program: nobody else is in there
                    var k = ask("program-key", Map.of());
                    System.out.println("Shown once. An earlier one is good no more.\n\n  address  http://127.0.0.1:" + k.path("port").asInt() + "/v1\n  key      " + k.path("key").asText() + "\n");
                    break;
                }
                if (words.size() != 3 || !List.of("add", "key").contains(words.get(1))) throw new Usage("hermod program add <name> [--house [--account <user>] [--on <machine>]], or hermod program key <name>");
                if (options.containsKey("house")) { // a program of the house, in an account of its own, here or on a machine that was installed from here
                    var asked = new java.util.HashMap<String, String>(Map.of("change", "program-add", "house", "yes", "name", words.get(2)));
                    if (options.containsKey("account")) asked.put("account", options.get("account"));
                    if (options.containsKey("on")) asked.put("machine", options.get("on"));
                    var p = ask("plan", asked);
                    p.path("says").forEach(l -> System.out.println(l.asText()));
                    var passphrase = secret("The passphrase of the house to sign this, or nothing to leave it: ");
                    if (passphrase.isEmpty()) { System.out.println("left as it was"); break; }
                    var done = ask("sign", Map.of("plan", p.path("plan").asText(), "passphrase", passphrase));
                    if (done.has("given")) { // its key goes to the machine that it lives on, and is kept nowhere else
                        var there = machine(done.path("given").path("machine").asText());
                        System.out.println(there.shell().run("sudo -n /opt/hermod/bin/hermod program-take", done.path("given").toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).strip());
                    } else {
                        System.out.println(done.path("text").asText());
                    }
                    System.out.println("It asks as itself from its account: there, 'hermod program key' gives it a key for http://127.0.0.1:" + Address.PORT + "/v1.");
                    break;
                }
                if (words.get(1).equals("key")) {
                    options.put("name", words.get(2));
                    options.put("pin", secret("Your PIN: "));
                    var k = ask("program-key", options);
                    System.out.println("For " + words.get(2) + ", shown once. An earlier one is good no more.\n\n  address  http://127.0.0.1:" + k.path("port").asInt() + "/v1\n  key      " + k.path("key").asText() + "\n");
                    break;
                }
                if (options.containsKey("group")) options.put("groups", options.remove("group"));
                change("program-add", with(options, "name", words, 2));
            }
            case "mcp" -> {
                if (words.size() != 2) throw new Usage("hermod mcp <the program's name>");
                new Mcp(words.get(1), Hermod::ask).serve(new java.io.BufferedReader(new java.io.InputStreamReader(System.in, java.nio.charset.StandardCharsets.UTF_8)), new java.io.PrintStream(System.out, true, java.nio.charset.StandardCharsets.UTF_8));
            }
            case "phones" -> System.out.print(phones(ask("phones", Map.of())));
            case "phone" -> {
                if (words.size() < 2 || !List.of("add", "remove").contains(words.get(1)) || words.get(1).equals("remove") != (words.size() == 3)) throw new Usage("hermod phone add, or hermod phone remove <phone>");
                if (words.get(1).equals("add")) pair(options); else change("phone-remove", with(options, "phone", words, 2));
            }
            case "invite" -> {
                if (words.size() != 2) throw new Usage("hermod invite <name>");
                if (options.containsKey("group")) options.put("groups", options.remove("group"));
                options.put("invite", "yes");
                pair(with(options, "name", words, 1));
            }
            case "used" -> System.out.print(used(ask("used", options)));
            case "page" -> page(words, options);
            case "serve-page" -> { // for 'hermod page', which is root there
                var p = ask("page", options);
                System.out.println(p.path("address").asText() + " " + p.path("port").asText() + " " + p.path("text").asText());
            }
            case "put-out" -> change("put-out", with(options, "person", words, 1));
            case "confirm" -> { if (options.containsKey("as")) options.put("name", options.remove("as")); shown("confirm", "confirmed", with(options, "person", words, 1)); }
            case "code" -> code(words);
            case "rename" -> change("rename", with(with(options, "person", words, 1), "name", words, 2));
            case "renew" -> change("renew", options);
            case "group" -> {
                if (words.size() != 4 || !List.of("add", "remove").contains(words.get(1))) throw new Usage("hermod group add <group> <person>");
                change("group-" + words.get(1), with(with(options, "group", words, 2), "person", words, 3));
            }
            default -> throw new Usage("there is no command '" + command + "'");
        }
        return 0;
    }

    /** From a camera or a microphone of another machine, as oneself. */
    private static void receives(String command, List<String> words, Map<String, String> options) throws IOException {
        if (words.size() != 2 || !options.containsKey("on")) throw new Usage("hermod " + command + " <name> --on <machine> [--into <file>] [--for 1h]");
        if (System.getProperty("user.name").equals("root")) throw new IllegalArgumentException("root borrows nothing: ask as yourself, without sudo");
        var s = new Sending(Hermod::ask, Hermod::secret, System.out::println, System.getenv());
        Runtime.getRuntime().addShutdownHook(new Thread(s::over)); // also when it is ended with Ctrl-C: what it borrowed is given back
        if (command.equals("see")) s.see(words.get(1), options); else s.hear(words.get(1), options);
    }

    /** What is done with storage or a scanner that a machine of the house lends, as oneself. */
    private static void works(String command, List<String> words, Map<String, String> options) throws IOException {
        if (command.equals("files") ? words.size() > 2 : command.equals("scan") ? words.size() != 2 : words.size() < 2) throw new Usage(switch (command) {
            case "files" -> "hermod files [folder on it] [--from <its name>] [--on <machine>]";
            case "fetch" -> "hermod fetch <file or folder on it>... [--from <its name>] [--on <machine>] [--into <folder here>]";
            case "put" -> "hermod put <file or folder here>... [--to <its name>] [--on <machine>] [--into <folder on it>]";
            default -> "hermod scan <file.png> [--from <its name>] [--on <machine>] [--grey] [--dpi 300] [--page a4]";
        });
        if (System.getProperty("user.name").equals("root")) throw new IllegalArgumentException("root borrows nothing: ask as yourself, without sudo");
        var s = new Sending(Hermod::ask, Hermod::secret, System.out::println, System.getenv());
        Runtime.getRuntime().addShutdownHook(new Thread(s::over)); // also when it is ended with Ctrl-C: what is not whole goes, and what it borrowed is given back
        var given = words.subList(1, words.size());
        switch (command) {
            case "files" -> s.files(given.isEmpty() ? "" : given.get(0), options);
            case "fetch" -> s.fetch(given, options);
            case "put" -> s.put(given, options);
            default -> s.scan(given.get(0), options);
        }
    }

    /** What was typed, as words and as options. Some options take no value, and some only after some commands. */
    static void read(List<String> typed, List<String> words, Map<String, String> options) {
        boolean rooms = !typed.isEmpty() && List.of("room", "rooms", "share-rooms").contains(typed.get(0));
        boolean use = !typed.isEmpty() && typed.get(0).equals("use");
        boolean sends = !typed.isEmpty() && List.of("print", "play", "show").contains(typed.get(0));
        boolean devices = !typed.isEmpty() && List.of("lend", "borrows").contains(typed.get(0));
        boolean shares = !typed.isEmpty() && List.of("lend", "share-device").contains(typed.get(0));
        boolean allow = !typed.isEmpty() && typed.get(0).equals("allow");
        boolean install = !typed.isEmpty() && typed.get(0).equals("install");
        boolean upgrade = !typed.isEmpty() && typed.get(0).equals("upgrade");
        for (int i = 0; i < typed.size(); i++) {
            var t = typed.get(i);
            if (!t.startsWith("--")) { words.add(t); continue; }
            var name = t.substring(2);
            if (List.of("keep", "lost", "not", "manage", "here", "me", "comes-and-goes", "with-the-house-key", "now", "tidy", "test", "all", "outside", "paper", "begin-again", "folders", "again", "tailscale", "house", "confirm").contains(name)
                || rooms && List.of("card", "close", "drop", "open", "remove").contains(name) // elsewhere --card and --drop say which
                || devices && List.of("remove", "whatever-it-is").contains(name)
                || sends && List.of("what-plays-here", "this-screen").contains(name)
                || shares && name.equals("no-asking")
                || allow && name.equals("once")
                || install && List.of("native", "java").contains(name)
                || upgrade && List.of("check", "force", "native", "java", "no-runtime").contains(name)
                || (use || allow) && name.equals("write")
                || !typed.isEmpty() && typed.get(0).equals("scan") && name.equals("grey")
                || use && List.of("stop", "whatever-it-is").contains(name)) options.put(name, "yes"); // and elsewhere --stop says what
            else if (i + 1 < typed.size()) options.put(name, typed.get(++i));
            else throw new Usage("after " + t + " comes a value");
        }
    }

    private static Map<String, String> with(Map<String, String> options, String name, List<String> words, int place) {
        if (words.size() > place) options.put(name, words.get(place));
        return options;
    }

    private static JsonNode ask(String what, Map<String, String> args) throws IOException { return LocalSocket.ask(Home.here().socket(), what, args); }

    /** For whoever cannot wait for ever, as an install that has stopped the older hermod: whatever this is asked, it has ended by then. */
    private static void endWithin(String seconds) {
        if (!seconds.matches("[1-9][0-9]{0,4}")) throw new Usage("--end-after takes a number of seconds");
        var t = new Thread(() -> {
            try { Thread.sleep(Long.parseLong(seconds) * 1000); } catch (InterruptedException e) { return; }
            System.err.println("hermod: no answer within " + seconds + " seconds");
            Runtime.getRuntime().halt(124);
        }, "hermod-within");
        t.setDaemon(true);
        t.start();
    }

    private static void serve() throws Exception {
        var program = new Program(Home.here(), Clock.systemUTC(), Cards.here());
        var stopped = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { program.close(); stopped.countDown(); }));
        program.start();
        stopped.await();
    }

    /** Somebody whose key is on this computer types the code of the house. It is asked for, so that it stands in no history and in no list of what runs. */
    private static void code(List<String> words) throws Exception {
        if (words.size() != 1) throw new Usage("hermod code, and nothing behind it: it asks for the code");
        var code = line("The code on the screen of whoever has the passphrase, or nothing to leave it: ");
        if (code.isBlank()) { System.out.println("left as it was"); return; }
        var p = ask("code", Map.of("code", code));
        System.out.println(p.path("text").asText());
        if (!p.has("watch")) {
            var pin = secret("If it is, your PIN; or nothing to leave it: ");
            if (pin.isEmpty()) { System.out.println("left as it was"); return; }
            p = ask("code", Map.of("code", code, "pin", pin));
            System.out.println(p.path("text").asText());
        }
        var said = p.path("text").asText();
        while (true) {
            var seen = ask("code-seen", Map.of("id", p.path("watch").asText()));
            var text = seen.path("text").asText();
            if (!text.isEmpty() && !text.equals(said)) System.out.println(said = text);
            if (seen.path("done").asBoolean()) return;
            Thread.sleep(1500);
        }
    }

    private static void pair(Map<String, String> options) throws Exception { shown("pair", "paired", options); }

    /** Show a QR code, wait until a phone has answered it, and sign for that phone. Or sign at once, where nothing needs to be scanned. */
    private static void shown(String show, String look, Map<String, String> options) throws Exception {
        var p = ask(show, options);
        if (!p.has("pairing")) { signed(p); return; }
        // What only the app reads is not written out below the picture: there is nothing that a browser could do with it.
        System.out.println((p.has("url") ? Qr.text(p.path("url").asText()) + "\n" : "") + (p.has("text") ? p.path("text").asText() : "Scan this with the camera of the phone, " + (options.containsKey("outside") ? "which can reach that address from where it is" : "on the home network") + ", within ten minutes. Or open there:\n  " + p.path("url").asText()) + "\n");
        var said = ask(look, Map.of("pairing", p.path("pairing").asText()));
        if (said.has("note")) System.out.println(said.path("note").asText());
        while (!said.path("answered").asBoolean()) {
            Thread.sleep(1500);
            said = ask(look, Map.of("pairing", p.path("pairing").asText()));
            if (said.has("note")) System.out.println(said.path("note").asText());
        }
        signed(said);
    }

    private static void page(List<String> words, Map<String, String> options) throws IOException {
        if (words.size() > 2) throw new Usage("hermod page <machine>, or hermod page for this one");
        at(words, "page", (name, i) -> i.page(name, options));
    }

    /** Somebody's rooms on the machines that give them, as they see it. */
    static String room(JsonNode all) { return room(all, false); }

    /** @param probe when true and a room has both a home and an outside address, put whichever answers right now first */
    static String room(JsonNode all, boolean probe) {
        var out = new StringBuilder();
        for (var m : all.path("machines")) {
            var name = m.path("machine").asText();
            if (!m.path("room").asBoolean()) {
                out.append("you have no room on ").append(name).append(m.path("free").asInt() > 0 ? ". To have one: hermod room --open --on " + name + "\n" : ", and all of its rooms are taken\n");
                continue;
            }
            out.append("your room on ").append(name).append(m.path("runs").asBoolean() ? " runs" : " is stopped; hermod room --open starts it again").append(": ").append(m.path("cpus").asInt()).append(" processors, ")
                .append(memory(m.path("megabytes").asLong())).append(" of memory, ").append(m.path("gigabytes").asLong()).append(" GB of disk").append(m.path("card").asBoolean() ? ", and the card of " + name : "").append('\n');
            if (m.path("runs").asBoolean()) {
                var home = m.path("address").asText();
                var outside = m.path("outside").asText();
                int port = m.path("port").asInt();
                var user = m.path("user").asText();
                boolean preferOutside = probe && !outside.isEmpty() && outside.equals(Reachable.pick(List.of(home, outside), port));
                out.append("  to come in:  ssh -p ").append(port).append(' ').append(user).append('@').append(preferOutside ? outside : home)
                    .append(outside.isEmpty() ? "" : (preferOutside ? "\n  at home:     ssh -p " : "\n  not at home: ssh -p ") + port + ' ' + user + '@' + (preferOutside ? home : outside))
                    .append(m.path("key").asText().isEmpty() ? "" : "\n  The first time, ssh shows the key of what answers. Yours is " + m.path("key").asText())
                    .append("\n  It reaches the internet, and nothing of the house. Whoever runs ").append(name).append(" can see what runs in it.\n");
            }
        }
        return out.toString();
    }

    /** What became of borrowing a device, or of giving it back. */
    static String use(JsonNode u) {
        var name = u.path("name").asText();
        var machine = u.path("machine").asText();
        if (!u.path("borrowed").asBoolean()) {
            if (machine.isEmpty()) return "given back here; the machines that lend " + name + " were told\n";
            if (!u.path("back").asBoolean(true) && List.of("speakers", "screen").contains(u.path("sort").asText())) return "given back to " + machine + ", but what plays or shows there has not ended yet; that machine goes on trying to end it\n";
            if (!u.path("back").asBoolean(true)) return "given back to " + machine + ", which has not let go of it yet: leave " + name + " plugged in there for a while. hermod mine, typed there, says when it can be pulled out\n";
            if (u.path("told").asBoolean() && u.path("unknown").asBoolean()) return "given back; whether " + machine + " has let go of it is not known: leave " + name + " plugged in there. hermod mine, typed there, says when it can be pulled out\n";
            if (u.path("unplug").asBoolean()) return "given back to " + machine + ". It can be pulled out there now\n";
            return u.path("told").asBoolean() ? "given back to " + machine + "\n" : "given back here; " + machine + " could not be told, and takes it back when its time is over\n";
        }
        return name + " of " + machine + " is yours until " + u.path("ends").asText() + ". Whoever is at " + machine + " can take it back before.\n"
            + switch (u.path("sort").asText()) {
                case "printer" -> "  To print on it: hermod print <file> --to " + name + " --on " + machine + "\n";
                case "speakers" -> "  To play on them: hermod play <file> --to " + name + " --on " + machine + "\n";
                case "screen" -> "  To show something on it: hermod show <file> --to " + name + " --on " + machine + "\n";
                case "storage" -> "  To see what is on it: hermod files --from " + name + " --on " + machine + "\n  To copy from it, or to it: hermod fetch <file> --from " + name + ", hermod put <file> --to " + name + "\n";
                case "scanner" -> "  To scan a page: hermod scan <file.png> --from " + name + " --on " + machine + "\n";
                case "camera" -> "  To see through it: hermod see " + name + " --on " + machine + "\n";
                case "microphone" -> "  To hear through it: hermod hear " + name + " --on " + machine + "\n";
                default -> "";
            }
            + "  To give it back: hermod use " + name + " --on " + machine + " --stop\n";
    }

    /** What this machine lends, and what was borrowed here. */
    static String devices(JsonNode d) {
        var out = new StringBuilder();
        for (var x : d.path("lends")) {
            out.append(x.path("name").asText()).append(", ").append(x.path("yours").asBoolean() ? "your " + x.path("sort").asText() : Devices.kind(x.path("sort").asText())).append(x.has("whose") ? " of " + x.path("whose").asText() + "'s own" : "").append(": ").append(x.path("state").asText());
            if (x.has("person")) out.append(", to ").append(x.path("person").asText()).append(" at ").append(x.path("machine").asText()).append(" until ").append(x.path("until").asText());
            out.append('\n');
        }
        if (d.path("lends").isEmpty()) out.append(d.has("at") ? d.path("at").asText() + " lends no device that you may use, and none of yours is there\n" : "this machine lends no device\n");
        for (var x : d.path("borrowed")) {
            out.append("borrowed").append(x.has("person") ? " by " + x.path("person").asText() : "").append(": ").append(x.path("name").asText()).append(" of ").append(x.path("machine").asText())
                .append(" until ").append(x.path("until").asText()).append("; to give it back: hermod use ").append(x.path("name").asText()).append(" --on ").append(x.path("machine").asText()).append(" --stop\n");
        }
        return out.toString();
    }

    /** Who asks for a camera or a microphone of whoever looks, and how to say yes. */
    static String asks(JsonNode a) {
        var out = new StringBuilder();
        for (var x : a.path("asks")) {
            var who = x.path("program").asText();
            out.append(who).append(", at ").append(x.path("from").asText()).append(", asks to ").append(Senses.verb(x.path("sort").asText())).append(" your ").append(x.path("sort").asText()).append(' ').append(x.path("name").asText()).append(" of ").append(x.path("machine").asText())
                .append(" (").append(x.path("ago").asText()).append(" ago)\n  to say yes, for ten minutes: hermod allow ").append(x.path("typed").asText()).append(' ').append(x.path("machine").asText()).append('/').append(x.path("name").asText()).append(" --once\n");
        }
        out.append(out.isEmpty() ? "nobody asks for a camera or a microphone of yours\n" : "Not to answer is no. They are told nothing either way.\n");
        if (!a.path("silent").isEmpty()) {
            var silent = new ArrayList<String>();
            a.path("silent").forEach(m -> silent.add(m.asText()));
            out.append("Gave no answer that could be used, so what waits there is not known: ").append(String.join(", ", silent)).append('\n');
        }
        if (!a.path("again").isEmpty()) out.append("You gave this before you were out of the house, and since you were let in again it counts again:\n");
        for (var x : a.path("again")) out.append("  ").append(x.path("text").asText()).append("; to end it: hermod stop ").append(x.path("id").asText()).append('\n');
        return out.toString();
    }

    /** Memory is counted in powers of two, as its makers do: 4096 megabytes are 4 GB. */
    static String memory(long megabytes) { return megabytes % 1024 == 0 ? megabytes / 1024 + " GB" : megabytes + " MB"; }

    private static void rooms(List<String> words, Map<String, String> options) throws IOException {
        if (!options.containsKey("not") && !options.containsKey("up-to") && (words.size() == 1 || options.containsKey("drop"))) { // at the machine itself: whose rooms there are, and never what is in one
            boolean root = System.getProperty("user.name").equals("root");
            if (options.containsKey("drop")) {
                if (words.size() != 2) throw new Usage("hermod rooms --drop <whose it is, or the room's own name>");
                options.put("drop", words.get(1));
                if (!line("That room and everything in it will be gone for ever. (yes) ").equals("yes")) { System.out.println("left as it was"); return; }
                if (!root) options.put("pin", secret("Your PIN: "));
                System.out.println(ask("rooms", options).path("text").asText());
                return;
            }
            if (!root) options.put("pin", secret("Your PIN: "));
            var here = ask("rooms", options);
            if (here.path("rooms").isEmpty()) System.out.println("nobody has a room here; there may be " + here.path("most").asInt());
            for (var r : here.path("rooms")) {
                System.out.println(r.path("name").asText() + (r.path("runs").asBoolean() ? "  runs" : "  stopped") + (r.path("card").asBoolean() ? ", with the card" : "") + ", since " + r.path("since").asText().substring(0, 10)
                    + (r.path("ended").asText().isEmpty() ? "" : "; may have none since " + r.path("ended").asText().substring(0, 10) + ", and it is taken away two weeks after") + "  (" + r.path("room").asText() + ")");
            }
            for (var s : here.path("strangers")) System.out.println("a room that nobody here knows of, stopped: " + s.asText() + ". To take it away: hermod rooms --drop " + s.asText());
            if (!here.path("problem").asText().isEmpty()) System.out.println("not everything is as it should be: " + here.path("problem").asText());
            return;
        }
        if (words.size() > 2 || !options.containsKey("not") && !options.containsKey("up-to")) throw new Usage("hermod rooms <machine> --up-to 3 [--cpus 2] [--memory 4G] [--disk 20G] [--card]\n       hermod rooms [--drop <whose>]     at that machine");
        at(words, "rooms", (name, i) -> i.rooms(name, options));
    }

    /** What somebody's own devices carry to the machines of the house, as they see it. */
    static String folders(JsonNode all) {
        var out = new StringBuilder();
        for (var m : all.path("machines")) {
            var name = m.path("machine").asText();
            var addresses = new ArrayList<String>();
            if (!m.path("at").asText().isEmpty()) addresses.add(m.path("at").asText());
            if (m.path("also").isArray()) m.path("also").forEach(a -> { if (a.isTextual() && !a.asText().isEmpty()) addresses.add(a.asText()); });
            var atText = String.join(", ", addresses);
            out.append(name).append(" carries folders of your own devices, locked: it cannot read them.\n");
            if (m.path("devices").isEmpty()) {
                out.append("\nTo begin, with the Syncthing app on your phone (Syncthing-Fork on Android, Synctrain on an iPhone) or Syncthing on a computer:\n")
                    .append("  1. Say here which device is yours:  hermod folders --device <the id that the app shows as its own>\n")
                    .append("  2. In the app, add this machine as a device, at the address ").append(atText).append(", and mark it there as an untrusted device:\n\n     ").append(m.path("id").asText()).append("\n\n")
                    .append(Qr.text(m.path("id").asText()).indent(5))
                    .append("  3. In the app, share a folder with it, and type a password where the app asks for an encryption password for it.\n     Keep the password: with it and the folder's id, a new phone gets everything back.\n");
            } else {
                out.append("  it is ").append(m.path("id").asText()).append(" at ").append(atText).append('\n');
                out.append("  your devices:\n");
                for (var d : m.path("devices")) out.append("    ").append(d.path("id").asText()).append(d.path("here").asBoolean() ? "   here now" : "   not here now").append('\n');
            }
            if (!m.path("folders").isEmpty()) out.append("  your folders:\n");
            for (var f : m.path("folders")) {
                out.append(String.format("    %-24s %10s   %s%s   (%s)%n", f.path("label").asText().isEmpty() ? "(no name)" : f.path("label").asText(), Operations.amount(f.path("bytes").asLong()),
                    f.path("devices").asInt() == 1 ? "one device" : f.path("devices").asInt() + " devices", f.path("wants").asLong() > 0 ? ", " + Operations.amount(f.path("wants").asLong()) + " still to come" : "", f.path("folder").asText()));
                if (f.path("stopped").asBoolean()) out.append("      stopped: what your devices say they have of it does not fit, and the list alone took too much.\n      Take things out of it on your device, and then: hermod folders --again\n");
                for (var g : f.path("given")) out.append("      given to ").append(g.path("name").asText()).append(" until ").append(g.path("until").asText()).append("; to end that: hermod stop ").append(g.path("id").asText()).append('\n');
            }
            if (!m.path("shared").isEmpty()) out.append("  given to you by others:\n");
            for (var g : m.path("shared")) {
                out.append("    a folder of ").append(g.path("of").asText()).append(", with the id ").append(g.path("id").asText()).append(g.path("joined").asBoolean() ? ": a device of yours has it\n"
                    : ": on your device, add a folder with that id for this machine,\n      as an untrusted device, and type the password that " + g.path("of").asText() + " tells you\n");
            }
            for (var r : m.path("refused")) out.append("  not taken: ").append(r.path("label").asText().isEmpty() ? "a folder" : r.path("label").asText()).append(": ").append(r.path("why").asText()).append('\n');
            if (m.has("waiting")) {
                out.append("  waiting: ").append(Operations.amount(m.path("waiting").path("wants").asLong())).append(" wants to come, and you may keep ").append(Operations.amount(m.path("waiting").path("room").asLong()))
                    .append(" more. Nothing of it comes until it fits: take something out on your device, or ask for more.\n");
            }
            long may = m.path("may").asLong();
            out.append("  you keep ").append(Operations.amount(m.path("kept").asLong())).append(may == Long.MAX_VALUE ? "" : " of the " + Operations.amount(may) + " that you may").append(" on ").append(name).append(", copies and folders together\n");
        }
        return out.toString();
    }

    private static void space(List<String> words, Map<String, String> options) throws IOException {
        if (words.size() > 2 || !options.containsKey("not") && (!options.containsKey("in") || !options.containsKey("up-to"))) throw new Usage("hermod space <machine> --in <folder> --up-to 2T");
        if (options.containsKey("up-to")) Operations.bytes(options.get("up-to"));
        at(words, "space", (name, i) -> i.space(name, options));
    }

    private interface There { void does(String name, Install i) throws IOException; }

    /** Something that root does on a machine, this one or another that was installed from here. */
    private static void at(List<String> words, String command, There does) throws IOException {
        atHost(words, command, (name, shell) -> does.does(name, new Install(shell, Hermod::ask, Hermod::typed, System.out::println, Map.of())));
    }

    /** A machine by its name in the house: this one, or one that was installed from here. */
    private static Moving.At machine(String name) throws IOException {
        for (var m : ask("status", Map.of()).path("machines")) if (m.path("here").asBoolean() && m.path("name").asText().equalsIgnoreCase(name)) return new Moving.At(name, Install.local(), List.of("sh", "-c"));
        for (var h : ask("hosts", Map.of()).path("hosts")) {
            if (h.path("name").asText().equalsIgnoreCase(name)) return new Moving.At(name, Install.ssh(h.path("host").asText()), List.of("ssh", "-o", "BatchMode=yes", "-o", "ConnectTimeout=10", h.path("host").asText()));
        }
        throw new IllegalArgumentException("'" + name + "' was not installed from here, so it cannot be reached");
    }

    private interface Reaches { void does(String name, Install.Shell shell) throws IOException; }

    private static void atHost(List<String> words, String command, Reaches does) throws IOException {
        var name = words.size() == 2 ? words.get(1) : "";
        var host = "";
        for (var h : ask("hosts", Map.of()).path("hosts")) if (h.path("name").asText().equalsIgnoreCase(name)) host = h.path("host").asText();
        for (var m : ask("status", Map.of()).path("machines")) if (m.path("here").asBoolean() && m.path("name").asText().equalsIgnoreCase(name)) name = "";
        if (!name.isEmpty() && host.isEmpty()) throw new IllegalArgumentException("'" + name + "' was not installed from here, so it cannot be reached. There: hermod " + command);
        if (name.isEmpty()) sudoFirst();
        does.does(name, name.isEmpty() ? Install.local() : Install.ssh(host));
    }

    /** Say what will change, and sign it when the person types their PIN. */
    private static void change(String change, Map<String, String> options) throws IOException {
        options.put("change", change);
        signed(ask("plan", options));
    }

    private static void signed(JsonNode p) throws IOException {
        p.path("says").forEach(l -> System.out.println(l.asText()));
        var needs = p.path("needs").asText();
        if (needs.equals("nothing")) return;
        var with = new java.util.HashMap<String, String>(Map.of("plan", p.path("plan").asText()));
        if (p.has("theirs")) { // it is their key that is on this computer. Which account it is in is not said: they know theirs
            var name = p.path("theirs").asText();
            with.put("account", line(name + ", which account on this computer is yours? Or nothing to leave it: "));
            if (with.get("account").isEmpty()) { System.out.println("left as it was"); return; }
            with.put("their-pin", secret(name + ", your PIN for it, or nothing to leave it: "));
            if (with.get("their-pin").isEmpty()) { System.out.println("left as it was"); return; }
        }
        var typed = secret(needs.equals("pin") ? "Your PIN to sign this, or nothing to leave it: " : "The passphrase of the house to sign this, or nothing to leave it: ");
        if (typed.isEmpty()) { System.out.println("left as it was"); return; }
        with.put(needs, typed);
        System.out.println(ask("sign", with).path("text").asText());
    }

    /** A shell on each carrier, to keep their firewalls in line when one comes or goes. */
    private static Map<String, Install.Shell> others() {
        var all = new TreeMap<String, Install.Shell>();
        try {
            for (var c : ask("carriers", Map.of()).path("carriers")) if (!c.path("host").asText().isEmpty()) all.put(c.path("host").asText(), Install.ssh(c.path("host").asText()));
        } catch (IOException | IllegalArgumentException e) { /* there is no house yet */ }
        return all;
    }

    private static String typed(String question) {
        try { return question.contains("passphrase") ? secret(question) : line(question); } catch (IOException e) { return ""; }
    }

    /**
     * Where sudo wants a password it is asked for once, at the start, while a person is at the keyboard. Where it
     * wants none, nothing is asked: asked from something that has no terminal, sudo would say that it needs one,
     * and that reads like a failure where there is none.
     */
    private static void sudoFirst() throws IOException {
        try {
            if (new ProcessBuilder("sudo", "-n", "/bin/sh", "-c", ":").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0) return;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        new ProcessBuilder("sudo", "-v").inheritIO().start().onExit().join();
    }

    private static void install(List<String> words, Map<String, String> options) throws IOException {
        boolean here = options.containsKey("here");
        if (here == (words.size() == 2) || words.size() > 2) throw new Usage("hermod install --here, or hermod install <ssh name>");
        var host = here ? "" : words.get(1);
        if (here) sudoFirst();
        var shells = others();
        if (!here) shells.put(host, Install.ssh(host));
        var cannot = here ? null : Install.cannotInstallFrom(System.getProperty("os.name", ""));
        if (cannot != null) throw new IOException(cannot);
        new Install(here ? Install.local() : shells.get(host), Hermod::ask, Hermod::typed, System.out::println, shells).install(Install.dist(), options, host, here);
        if (here) System.out.println("Now: hermod house create, if there is no house yet");
    }

    private static void uninstall(List<String> words, Map<String, String> options) throws Exception {
        if (options.containsKey("here")) {
            if (!typed("Take hermod off this machine, with everything it kept here? (yes) ").equals("yes")) return;
            var command = new ArrayList<>(List.of("sudo", "/bin/sh", "/opt/hermod/uninstall.sh"));
            if (options.containsKey("with-the-house-key")) command.add("--with-the-house-key");
            System.exit(new ProcessBuilder(command).inheritIO().start().waitFor());
        }
        if (words.size() != 2) throw new Usage("hermod uninstall <machine>, or hermod uninstall --here");
        var host = "";
        for (var h : ask("hosts", Map.of()).path("hosts")) if (h.path("name").asText().equalsIgnoreCase(words.get(1))) host = h.path("host").asText();
        boolean lost = options.containsKey("lost");
        if (host.isEmpty() && !lost) throw new IllegalArgumentException("it was not installed from here, so it cannot be reached. There: sudo /bin/sh /opt/hermod/uninstall.sh; and here: hermod uninstall " + words.get(1) + " --lost");
        new Install(lost ? (c, in) -> "" : Install.ssh(host), Hermod::ask, Hermod::typed, System.out::println, others()).uninstall(words.get(1), lost, options.getOrDefault("without", ""));
    }

    private static void create(Map<String, String> options) throws IOException {
        if (ask("status", Map.of()).path("house").asText("").length() > 0) throw new IllegalArgumentException("this machine belongs to a house already");
        options.put("house", options.containsKey("house") ? options.get("house") : line("What is the house called? "));
        options.put("name", options.containsKey("name") ? options.get("name") : line("And you? "));
        if (!options.containsKey("machine")) options.put("machine", java.net.InetAddress.getLocalHost().getHostName().split("\\.")[0]);
        options.put("passphrase", twice("A passphrase for the key of the house, " + LockedSecret.SHORTEST + " characters or more: "));
        options.put("pin", twice("A PIN for you from day to day, four digits or more: "));
        var a = ask("house-create", options);
        paper(a.path("words"), "the house and you");
        System.out.println(a.path("text").asText());
    }

    private static void restore(Map<String, String> options) throws IOException {
        if (!options.containsKey("from")) throw new Usage("say from which machine of the house the list comes: --from <ssh name>");
        if (ask("status", Map.of()).path("house").asText("").length() > 0) throw new IllegalArgumentException("this machine belongs to a house already");
        options.put("given", Install.ssh(options.remove("from")).run("sudo -n /opt/hermod/bin/hermod list", new byte[0]));
        if (!options.containsKey("machine")) options.put("machine", java.net.InetAddress.getLocalHost().getHostName().split("\\.")[0]);
        options.put("words", secret("The 24 words from the paper: "));
        OwnerSecret.fromWords(options.get("words")); // a word that was written wrong is better found now
        options.put("look", "yes");
        var first = ask("house-restore", options).path("text").asText();
        options.remove("look");
        if (!first.isEmpty()) {
            System.out.println(first);
            if (!line("Is that right? (yes) ").equals("yes")) { System.out.println("left as it was"); return; }
        }
        options.put("passphrase", twice("A passphrase for the key of the house, " + LockedSecret.SHORTEST + " characters or more: "));
        options.put("pin", twice("A PIN for you from day to day, four digits or more: "));
        System.out.println(ask("house-restore", options).path("text").asText());
    }

    private static void paper(JsonNode words, String of) {
        System.out.println("\nWrite these 24 words on paper, now. They are the only thing that brings the keys of " + of + " back,\nwhoever has them can do all you can, and they are not shown again.\n");
        for (int i = 0; i < words.size(); i++) System.out.printf("%4d. %-10s%s", i + 1, words.get(i).asText(), i % 4 == 3 ? "\n" : "");
        System.out.println();
    }

    /** On Linux the system writes down when each line came. launchd on a Mac puts what is said into a file as it is, so there each line says it itself. Before the first line of the log. */
    static void timesInTheLog() {
        if (!OnAMac.here()) return;
        System.setProperty("org.slf4j.simpleLogger.showDateTime", "true");
        System.setProperty("org.slf4j.simpleLogger.dateTimeFormat", "yyyy-MM-dd HH:mm:ss");
    }

    // ── typing ──

    private static java.io.BufferedReader in;

    /** From the terminal, without showing it; from a pipe when there is no terminal. */
    private static String secret(String prompt) throws IOException {
        var c = System.console();
        if (c == null) return line(prompt);
        var typed = c.readPassword("%s", prompt);
        return typed == null ? "" : new String(typed);
    }

    private static String twice(String prompt) throws IOException {
        var one = secret(prompt);
        if (!one.equals(secret("Once more: "))) throw new IllegalArgumentException("those were not the same");
        return one;
    }

    private static String line(String prompt) throws IOException {
        System.out.print(prompt);
        System.out.flush();
        if (in == null) in = new java.io.BufferedReader(new java.io.InputStreamReader(System.in));
        var l = in.readLine();
        if (System.console() == null) System.out.println();
        return l == null ? "" : l.strip();
    }

    // ── showing ──

    static String status(JsonNode s) {
        var runs = "";
        for (var k : Kind.values()) if (k.word.equals(s.path("runs").asText())) runs = "Hermod runs " + k.how + " here.\n";
        if (s.path("house").asText().isEmpty()) return "this machine belongs to no house yet: hermod house create\n" + runs;
        var rows = new ArrayList<String[]>();
        for (var m : s.path("machines")) {
            boolean there = m.path("there").asBoolean();
            var name = m.path("name").asText() + (m.path("here").asBoolean() ? " (here)" : "");
            if (!there) {
                rows.add(new String[]{name, "", "away" + (m.has("heard") ? ", last heard " + m.path("heard").asText() : "")});
                continue;
            }
            if (m.path("offers").isEmpty()) rows.add(new String[]{name, "", "here"});
            boolean first = true;
            for (var o : m.path("offers")) {
                rows.add(new String[]{first ? name : "", o.path("what").asText(), o.path("state").asText() + (first && m.has("mine") ? " (yours " + m.path("mine").asText() + ")" : "")});
                first = false;
            }
        }
        int a = rows.stream().mapToInt(r -> r[0].length()).max().orElse(0);
        int b = rows.stream().mapToInt(r -> r[1].length()).max().orElse(0);
        var out = new StringBuilder();
        rows.forEach(r -> out.append(String.format("%-" + (a + 2) + "s%-" + (b + 2) + "s%s%n", r[0], r[1], r[2])));
        for (var x : s.path("senses")) out.append("A ").append(x.asText()).append(" of this machine is being used through Hermod. To end it: hermod mine\n");
        if (s.path("person").asText().isEmpty()) out.append("The house does not know you on this machine, so this is all you see: hermod hello <your name>\n");
        if (s.path("carrier").asText().isEmpty()) out.append(s.path("carriers").asInt() == 0 ? "No machine carries messages for the house yet, so the others cannot be heard.\n" : "No message server answers, so the others cannot be heard now.\n");
        return out.append(runs).toString();
    }

    /** Digits in fours, so that two people can read them to each other. */
    static String digits(String all) { return all.replaceAll("(.{4})(?=.)", "$1 "); }

    /** Who is in the house: their name, the first sixteen digits by which the house knows them, which a phone shows too, and their groups. */
    static String people(JsonNode p) {
        var out = new StringBuilder();
        int a = 0;
        var twins = new ArrayList<String>();
        boolean open = false;
        for (var x : p.path("people")) a = Math.max(a, x.path("name").asText().length());
        for (var x : p.path("people")) {
            var groups = new ArrayList<String>();
            x.path("groups").forEach(g -> groups.add(g.asText()));
            out.append(String.format("%-" + (a + 2) + "s%s  %s%n", x.path("name").asText(), digits(x.path("digits").asText()), (groups.isEmpty() ? "in no group" : String.join(", ", groups)) + (x.path("program").asBoolean() ? "; a program" : x.path("confirmed").asBoolean() ? "" : "; not confirmed by the house")));
            open |= !x.path("program").asBoolean() && !x.path("confirmed").asBoolean();
            if (x.path("twin").asBoolean()) twins.add(x.path("name").asText());
        }
        if (p.path("further").asBoolean()) out.append("The key on this computer is a further one of yours. ").append(p.path("youAre").asText()).append('\n');
        else if (!p.path("you").asText().isEmpty()) out.append("You are ").append(digits(p.path("you").asText())).append(", by the key on this computer. ").append(p.path("youAre").asText()).append('\n');
        if (!twins.isEmpty()) out.append("These have the same name as somebody else, or one that looks the same: ").append(String.join(", ", twins)).append(". Say whom you mean by their digits, such as ").append(Names.DIGITS).append("1f3a99c2, and have one called otherwise: hermod rename <person> <name>\n");
        if (open) out.append("Whom the house has not confirmed can be given no camera and no microphone. Whoever has its passphrase confirms them once, at the computer with its key: hermod confirm <person>\n");
        for (var w : p.path("waiting")) out.append(w.path("name").asText()).append(" asks to be let in: hermod let-in ").append(w.path("name").asText()).append('\n');
        return out.toString();
    }

    static String used(JsonNode u) {
        var out = new StringBuilder();
        for (var x : u.path("used")) {
            var on = new ArrayList<String>();
            x.path("on").forEach(m -> on.add(m.asText()));
            var rooms = new ArrayList<String>();
            x.path("roomOn").forEach(m -> rooms.add(m.asText()));
            var besides = new ArrayList<String>();
            if (x.path("room").asLong() != 0) besides.add("a room on " + String.join(" and ", rooms) + " for " + lasted(x.path("room").asLong()) + (x.path("roomCard").asLong() == 0 ? "" : ", " + lasted(x.path("roomCard").asLong()) + " of it with a card"));
            for (var d : x.path("devices")) {
                long documents = d.path("documents").asLong();
                besides.add((d.path("yours").asBoolean() ? "your " + d.path("sort").asText() : Devices.kind(d.path("sort").asText())) + " of " + d.path("machine").asText() + " for " + lasted(d.path("seconds").asLong()) + (documents == 0 ? "" : ", " + documents + (documents == 1 ? " document" : " documents")));
            }
            var more = String.join("; and ", besides);
            if (x.path("requests").asLong() == 0 && !more.isEmpty()) out.append(x.path("name").asText()).append(": ").append(more).append('\n');
            else out.append(String.format(java.util.Locale.ROOT, "%s: %,d tokens in %,d requests, on %s; the last on %s%s%n", x.path("name").asText(), x.path("tokens").asLong(), x.path("requests").asLong(), String.join(" and ", on), x.path("last").asText(), more.isEmpty() ? "" : "; and " + more));
        }
        return out.isEmpty() ? "nothing in " + u.path("days").asInt() + " days\n" : out.toString();
    }

    /** How long something ran, in the words of a clock: 3 h 20 min, 45 min, less than a minute. */
    static String lasted(long seconds) {
        long minutes = seconds / 60;
        return minutes == 0 ? "less than a minute" : minutes < 60 ? minutes + " min" : minutes / 60 + " h" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + " min");
    }

    static String updates(JsonNode u) {
        var out = new StringBuilder();
        for (var m : u.path("machines")) out.append(m.path("name").asText()).append(": ").append(m.path("says").asText()).append('\n');
        return out.isEmpty() ? "no machine may be asked that\n" : out.toString();
    }

    static String kept(JsonNode k) {
        var out = new StringBuilder();
        for (var x : k.path("kept")) out.append(x.path("name").asText()).append("  ").append(x.path("size").asText()).append(x.has("last") ? ", the last time " + x.path("last").asText() : "").append(x.path("may").asBoolean() ? "" : ", and may keep nothing new").append('\n');
        return out.append(out.isEmpty() ? "nobody keeps anything there yet; " : "").append("free for the house: ").append(Operations.amount(Math.max(0, k.path("free").asLong()))).append('\n').toString();
    }

    static String phones(JsonNode p) {
        var out = new StringBuilder();
        for (var x : p.path("phones")) out.append(x.path("id").asText()).append("  ").append(x.path("name").asText()).append(", until ").append(x.path("until").asText()).append('\n');
        return out.isEmpty() ? "none yet: hermod phone add\n" : out.toString();
    }

    static String lines(JsonNode l, String none) {
        var out = new StringBuilder();
        for (var x : l.path("lines")) out.append(x.path("id").asText()).append("  ").append(x.path("text").asText()).append('\n');
        return out.isEmpty() ? none + "\n" : out.toString();
    }

    static String cards(JsonNode c) {
        var out = new StringBuilder();
        for (var x : c.path("cards")) {
            out.append(x.path("number").asInt()).append("  ").append(x.path("name").asText()).append(", ").append(x.path("size").asText()).append(x.path("shared").asBoolean() ? ", shared" : ", not shared").append('\n');
            for (var r : x.path("computing")) out.append("   ").append(r.path("name").asText()).append(" computes on it, ").append(r.path("megabytes").asLong()).append(" MB").append(r.path("mayStay").asBoolean() ? ", and may stay" : "").append('\n');
        }
        return out.isEmpty() ? "no NVIDIA card here\n" : out.toString();
    }
}
