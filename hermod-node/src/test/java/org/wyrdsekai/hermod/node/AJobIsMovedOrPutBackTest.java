package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Two machines that answer as docker compose does. The same was tried with real jobs by hand. */
class AJobIsMovedOrPutBackTest {

    private final List<String> ran = new ArrayList<>();
    private final List<String> said = new ArrayList<>();
    private String job = "{\"name\":\"films\",\"services\":{\"web\":{\"ports\":[{\"published\":\"8096\"}],\"volumes\":[{\"type\":\"bind\",\"source\":\"/srv/films/config\"},{\"type\":\"volume\",\"source\":\"cache\"},{\"type\":\"bind\",\"source\":\"/etc/localtime\"}]}},\"volumes\":{\"cache\":{\"name\":\"films_cache\"}}}";
    private String state = "{\"Service\":\"web\",\"State\":\"running\",\"Health\":\"\"}";
    private String listens = "22\n";
    private String jobsThere = "other\n";
    private String free = "90000";
    private boolean thereAlready;

    private Moving.At machine(String name) {
        return new Moving.At(name, (c, in) -> {
            ran.add(name + ": " + c);
            if (c.contains("config --format json")) return job;
            if (c.contains("volume inspect")) return "/var/lib/docker/volumes/films_cache/_data\n";
            if (c.contains("du -sm")) return "1500\n";
            if (c.contains("compose version")) return "yes\n";
            if (c.startsWith("[ ! -e")) return thereAlready ? "there\n" : "";
            if (c.startsWith("df -m")) return free + "\n";
            if (c.contains("compose ls")) return jobsThere;
            if (c.startsWith("ss -ltnH")) return listens;
            if (c.equals("uname -m")) return name.equals("north") ? "aarch64\n" : "x86_64\n";
            if (c.contains("ps -a --format json")) return state + "\n";
            if (c.contains("ps -q")) return "abc\n";
            return "";
        }, List.of("ssh", name));
    }

    private void move(String answer) throws IOException {
        new Moving(machine("tv"), machine("north"), (from, writes, to, reads) -> ran.add("carried from " + from.name() + " to " + to.name()), q -> answer, said::add, 0).move("/srv/films", "");
    }

    private List<String> changes() { return ran.stream().filter(c -> c.contains("compose stop") || c.contains("compose up") || c.contains("compose start") || c.contains("compose down") || c.contains("rm -rf") || c.startsWith("carried")).map(c -> c.replaceAll("cd '/srv/films' && | 2>&1.*| >/dev/null.*", "")).toList(); }

    @Test
    void it_is_stopped_carried_with_its_volumes_and_started_and_the_old_one_stays() throws Exception {
        move("yes");
        assertThat(changes()).containsExactly("tv: docker compose stop -t 120", "carried from tv to north", "north: docker compose up --no-start", "carried from tv to north", "north: docker compose up -d");
        assertThat(said.toString()).contains("'films', 3000 MB with 1 volume, will be stopped on tv, carried to north:/srv/films", "mind: tv has a x86_64 processor and north a aarch64", "it runs on north now. On tv it is stopped and still there");
    }

    @Test
    void one_that_does_not_come_up_is_taken_away_there_and_started_where_it_was() {
        state = "{\"Service\":\"web\",\"State\":\"exited\",\"ExitCode\":1}";
        assertThatThrownBy(() -> move("yes")).hasMessage("put back: the job runs on tv as before");
        assertThat(changes()).endsWith("north: docker compose down -v --remove-orphans", "north: sudo -n rm -rf '/srv/films'", "tv: docker compose start");
        assertThat(said.toString()).contains("it did not come up on north: web is exited");
    }

    @Test
    void nothing_is_done_in_the_name_of_a_job_that_is_there_already() {
        jobsThere = "other\nfilms\n";
        assertThatThrownBy(() -> move("yes")).hasMessageContaining("put back");
        assertThat(changes()).as("its volumes would go with it").noneMatch(c -> c.contains("compose down") || c.contains("compose up"));
        assertThat(changes()).contains("north: sudo -n rm -rf '/srv/films'", "tv: docker compose start");
    }

    @Test
    void what_cannot_go_well_is_said_before_anything_is_stopped() {
        thereAlready = true;
        assertThatThrownBy(() -> move("yes")).hasMessage("there is a /srv/films on north already");
        thereAlready = false;
        free = "3000";
        assertThatThrownBy(() -> move("yes")).hasMessage("that is 3000 MB, and north has 3000 MB free there");
        free = "90000";
        listens = "22\n8096\n";
        assertThatThrownBy(() -> move("yes")).hasMessageContaining("something listens already where the job wants to: port 8096");
        listens = "22\n";
        var good = job;
        job = good.replace("/srv/films/config", "/home/sam/films");
        assertThatThrownBy(() -> move("yes")).hasMessageContaining("outside its folder, which this does not carry: /home/sam/films");
        job = good.replace("{\"name\":\"films_cache\"}", "{\"name\":\"shared\",\"external\":true}");
        assertThatThrownBy(() -> move("yes")).hasMessageContaining("which is not its own");
        job = good;
        assertThatThrownBy(() -> new Moving(machine("tv"), machine("tv"), (a, b, c, d) -> { }, q -> "yes", said::add, 0).move("/srv/films", "")).hasMessage("it is there already");
        assertThatThrownBy(() -> new Moving(machine("tv"), machine("north"), (a, b, c, d) -> { }, q -> "yes", said::add, 0).move("/srv/my films'; reboot", "")).hasMessageContaining("without spaces");
        assertThat(changes()).isEmpty();
    }

    @Test
    void and_nothing_without_a_yes() throws Exception {
        for (var answer : List.of("", "y", "no")) move(answer);
        assertThat(changes()).isEmpty();
        assertThat(said).contains("left as it was");
    }
}
