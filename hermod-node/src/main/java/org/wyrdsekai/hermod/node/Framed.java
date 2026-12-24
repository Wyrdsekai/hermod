package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A page of a program's own, as a browser is given it. A program hands its page over as text, with its answer. A phone
 * shows it shut in: in a frame that has no way to the network, no reach into what is around it and nothing of the
 * house's in its hands, under a bar that the house draws. What the page has to say to its program it says to the
 * house, which carries it as a question in the person's name.
 *
 * An app shuts the page in itself, as it is handed it. A browser cannot: a frame made from text would live by the
 * rules of the page around it. So for a browser the machine with the page keeps the program's page for a short
 * while, under a name that nobody can guess, and serves it from there with rules of its own.
 */
final class Framed {

    /** What a program's page may load: what it brought itself, and nothing from anywhere. */
    static final String RULE = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:";
    /**
     * As it is served to a browser. Without an origin, nothing that this address keeps in the browser is its to read:
     * not the phone's key. It is shown inside the house's page and nowhere else.
     */
    static final String SERVED = "sandbox allow-scripts; " + RULE + "; base-uri 'none'; form-action 'none'; frame-ancestors 'self'";
    static final Duration KEPT = Duration.ofMinutes(2);
    static final int MOST = 16;

    private static final String SAYS;
    static {
        try (var in = Framed.class.getResourceAsStream("framed.js")) { SAYS = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }
    /** Where a page begins: after what says which kind of page it is, so that it stays that kind. */
    private static final Pattern TOP = Pattern.compile("^(?:\\s|<!--[\\s\\S]*?-->)*(?:<!doctype[^>]*>)?", Pattern.CASE_INSENSITIVE);

    /**
     * The program's page with two things put at its top: the rule above, once more, and {@code house.say(text)}, by
     * which the page tells its program something and is given the answer.
     */
    static String page(String html) {
        var m = TOP.matcher(html);
        int at = m.find() ? m.end() : 0;
        return html.substring(0, at) + "<meta http-equiv=\"Content-Security-Policy\" content=\"" + RULE + "\"><script>" + SAYS + "</script>" + html.substring(at);
    }

    private record Page(String html, Instant since) {}

    private final Map<String, Page> kept = new LinkedHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final Clock clock;

    Framed(Clock clock) { this.clock = clock; }

    /** Keep a page for a browser to fetch. @return the name that it is kept under */
    synchronized String keep(String html) {
        forget();
        while (kept.size() >= MOST) kept.remove(kept.keySet().iterator().next());
        var b = new byte[24];
        random.nextBytes(b);
        var name = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        kept.put(name, new Page(html, clock.instant()));
        return name;
    }

    synchronized Optional<String> kept(String name) {
        forget();
        return Optional.ofNullable(kept.get(name)).map(Page::html);
    }

    private void forget() { kept.values().removeIf(p -> Duration.between(p.since(), clock.instant()).compareTo(KEPT) > 0); }
}
