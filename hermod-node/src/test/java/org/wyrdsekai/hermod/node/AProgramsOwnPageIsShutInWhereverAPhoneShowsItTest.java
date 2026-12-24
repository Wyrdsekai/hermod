package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A program hands over a page of its own as text. A phone shows it shut in: a browser fetches it from the machine with
 * the page, which serves it with rules that give it no origin, no network and no place but inside the house's page.
 * Whoever else asks is handed the program's text as it gave it; an app shuts it in itself.
 */
class AProgramsOwnPageIsShutInWhereverAPhoneShowsItTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;
    private final AtomicBoolean serves = new AtomicBoolean(true);
    private Thread serving;
    private static final String PAGE = "<!doctype html>\n<html><head><title>library</title></head><body><p>its own page</p><script>house.say('x')</script></body></html>";

    @BeforeEach
    void aHouseWithAPageAndAProgramThatAnswersWithAPageOfItsOwn() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        desk.program.addressPort = 0;
        desk.makeHouse();
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        clock.pass(Duration.ofMinutes(1));
        serving = new Thread(() -> {
            while (serves.get()) {
                try {
                    var q = desk.says("library", "serve").path("question");
                    if (!q.isMissingNode()) desk.says("library", "answer", "id", q.path("id").asText(), "text", "here", "page", PAGE);
                } catch (Exception e) {
                    if (serves.get()) throw new IllegalStateException(e);
                }
            }
        }, "a-program-serves");
        serving.setDaemon(true);
        serving.start();
        for (int i = 0; i < 250 && !desk.program.serving().answers("library"); i++) Thread.sleep(40);
    }

    @AfterEach
    void stop() throws Exception {
        serves.set(false);
        desk.says("library", "serve", "stop", "");
        serving.join(30_000);
        desk.close();
    }

    private PretendPhone phone() throws Exception {
        var phone = new PretendPhone(desk, clock);
        var shown = desk.says("sam", "pair");
        phone.scan(shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""), "Sam's phone");
        var p = desk.says("sam", "paired", "pairing", shown.path("pairing").asText());
        desk.says("sam", "sign", "plan", p.path("plan").asText(), p.path("needs").asText(), p.path("needs").asText().equals("pin") ? "2468" : Trial.PASSPHRASE);
        return phone;
    }

    private static HttpResponse<String> get(PretendPhone phone, String path, String... wantedAs) throws Exception {
        var q = HttpRequest.newBuilder(URI.create(phone.base + path));
        if (wantedAs.length > 0) q.header("Sec-Fetch-Dest", wantedAs[0]);
        return phone.http.send(q.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void a_browser_fetches_it_under_a_name_and_is_given_it_with_rules_that_shut_it_in() throws Exception {
        var phone = phone();
        var a = phone.says("say", "program", "library", "text", "show me", "keep", "yes");
        assertThat(a.path("text").asText()).isEqualTo("here");
        assertThat(a.has("page")).as("the page is not handed to the house's page, whose scripts hold the phone's key").isFalse();
        var name = a.path("frame").asText();
        assertThat(name).matches("[A-Za-z0-9_-]{32}");

        var got = get(phone, "/frame/" + name, "iframe");
        assertThat(got.statusCode()).isEqualTo(200);
        assertThat(got.headers().firstValue("content-type")).contains("text/html; charset=utf-8");
        var rules = got.headers().firstValue("content-security-policy").orElseThrow();
        assertThat(rules).as("no origin, so nothing kept in the browser for this address is its to read; scripts, and nothing else that a frame can be let").startsWith("sandbox allow-scripts;");
        assertThat(rules).doesNotContain("allow-same-origin").doesNotContain("allow-top-navigation").doesNotContain("allow-popups").doesNotContain("allow-forms").doesNotContain("allow-modals");
        assertThat(rules).as("nothing is fetched from anywhere").contains("default-src 'none'").contains("img-src data:").doesNotContain("connect-src").doesNotContain("http");
        assertThat(rules).as("only the house's page shows it").contains("frame-ancestors 'self'");
        assertThat(rules).isEqualTo(Framed.SERVED);
        assertThat(got.headers().firstValue("cache-control")).contains("no-store");
        assertThat(got.body()).as("the rule once more, and the way to say something, before anything of the program's").startsWith("<!doctype html><meta http-equiv=\"Content-Security-Policy\" content=\"" + Framed.RULE + "\"><script>");
        assertThat(got.body()).as("and then the program's own text").endsWith("</script>" + PAGE.substring("<!doctype html>".length())).contains("window, 'house'");

        // However it is opened, it comes with those rules; and a browser that says what it wants it for is given it for a frame only.
        assertThat(get(phone, "/frame/" + name).headers().firstValue("content-security-policy")).contains(Framed.SERVED);
        for (var as : new String[] {"document", "empty", "script", "embed", "object"}) {
            var no = get(phone, "/frame/" + name, as);
            assertThat(no.statusCode()).as(as).isEqualTo(404);
            assertThat(no.body()).doesNotContain("its own page");
        }
        assertThat(get(phone, "/frame/" + name.substring(1) + "A", "iframe").statusCode()).as("a name that nobody was given").isEqualTo(404);
        assertThat(get(phone, "/frame/", "iframe").statusCode()).isEqualTo(404);

        // The house's own page shows nothing inside itself but what is from here, and is itself shown inside nothing.
        var house = get(phone, "/").headers().firstValue("content-security-policy").orElseThrow();
        assertThat(house).contains("frame-src 'self'").contains("frame-ancestors 'none'").contains("script-src 'self'").doesNotContain("unsafe-inline");

        // It is kept for two minutes, and then there is nothing.
        clock.pass(Framed.KEPT.plusSeconds(1));
        assertThat(get(phone, "/frame/" + name, "iframe").statusCode()).isEqualTo(404);
    }

    @Test
    void whoever_does_not_ask_that_it_be_kept_is_handed_it_as_the_program_gave_it() throws Exception {
        // An app, which shuts it in itself; a person at a keyboard; another program.
        var handed = phone().says("say", "program", "library", "text", "show me");
        assertThat(handed.path("page").asText()).isEqualTo(PAGE);
        assertThat(handed.has("frame")).isFalse();
        assertThat(desk.says("sam", "say", "program", "library", "text", "show me").path("page").asText()).isEqualTo(PAGE);
        assertThat(desk.says("sam", "say", "program", "library", "text", "show me", "keep", "yes").path("page").asText()).as("nothing is kept for somebody at a keyboard").isEqualTo(PAGE);
    }

    @Test
    void what_is_put_at_the_top_leaves_the_page_the_kind_of_page_that_it_was() {
        var top = "<meta http-equiv=\"Content-Security-Policy\" content=\"" + Framed.RULE + "\"><script>";
        assertThat(Framed.page("<!DOCTYPE html><p>x")).startsWith("<!DOCTYPE html>" + top).endsWith("</script><p>x");
        assertThat(Framed.page("\n <!-- a note --> <!doctype html PUBLIC \"x\">\n<p>x")).startsWith("\n <!-- a note --> <!doctype html PUBLIC \"x\">" + top);
        assertThat(Framed.page("<p>no kind said")).startsWith(top).endsWith("</script><p>no kind said");
        assertThat(Framed.page("")).startsWith(top);
        // The rule is before any script of the program's, so none of them runs without it.
        var page = Framed.page("<!doctype html><script>first()</script>");
        assertThat(page.indexOf("Content-Security-Policy")).isLessThan(page.indexOf("first()"));
        assertThat(Framed.RULE).isEqualTo("default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:");
    }

    @Test
    void few_pages_are_kept_at_once_each_under_a_name_of_its_own_and_for_a_short_while() {
        var framed = new Framed(clock);
        var names = new HashSet<String>();
        var first = framed.keep("first");
        names.add(first);
        for (int i = 1; i < Framed.MOST; i++) names.add(framed.keep("page " + i));
        assertThat(names).hasSize(Framed.MOST);
        assertThat(framed.kept(first)).contains("first");
        names.add(framed.keep("one more"));
        assertThat(framed.kept(first)).as("the oldest makes room").isEmpty();
        assertThat(names.stream().filter(n -> framed.kept(n).isPresent())).hasSize(Framed.MOST);
        clock.pass(Framed.KEPT.plusSeconds(1));
        assertThat(names.stream().filter(n -> framed.kept(n).isPresent())).isEmpty();
    }
}
