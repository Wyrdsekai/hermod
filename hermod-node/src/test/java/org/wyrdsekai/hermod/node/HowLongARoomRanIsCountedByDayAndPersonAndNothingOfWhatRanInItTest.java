package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A machine that gives rooms counts how long each person's ran, day by day, and how much of that with a card: seconds
 * that it saw, and nothing of what ran in a room. What it did not see, it does not count.
 */
class HowLongARoomRanIsCountedByDayAndPersonAndNothingOfWhatRanInItTest {

    private static final String KIM = "ab".repeat(32);
    private static final String LEE = "cd".repeat(32);
    private static final String KEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIPretendKeyPretendKeyPretendKeyPretendKeyPretend";

    /** Does what it is told, and nothing by itself. */
    private static final class Told implements Rooms.Part {
        final Map<String, Rooms.There> rooms = new TreeMap<>();
        @Override public void ready() { }
        @Override public synchronized Map<String, Rooms.There> rooms() { return new TreeMap<>(rooms); }
        @Override public synchronized void make(String name, int cpus, long megabytes, String address, boolean forCard) { rooms.put(name, new Rooms.There(true, Set.of())); }
        @Override public void key(String name, String key) { }
        @Override public String itsKey(String name) { return ""; }
        @Override public synchronized void cards(String name, Map<String, String> wanted) { rooms.put(name, new Rooms.There(rooms.get(name).runs(), Set.copyOf(wanted.keySet()))); }
        @Override public synchronized void start(String name) { rooms.put(name, new Rooms.There(true, rooms.get(name).cards())); }
        @Override public synchronized void stop(String name) { rooms.put(name, new Rooms.There(false, rooms.get(name).cards())); }
        @Override public synchronized void drop(String name) { rooms.remove(name); }
    }

    @TempDir Path dir;
    private final Told part = new Told();
    private final Trial.Shifting clock = new Trial.Shifting();
    private final Map<String, List<String>> theirCards = new HashMap<>();
    private Rooms rooms;

    private Rooms made() throws IOException {
        return new Rooms(part, dir.resolve("rooms.json"), new Home.SharedRooms(2, 2, 4096, 20, "10.0.0.5", 22800, true, "10.77.80.1", ""), new Rooms.Rights() {
            @Override public boolean may(String person) { return true; }
            @Override public List<String> cards(String person) { return theirCards.getOrDefault(person, List.of()); }
        }, clock);
    }

    @BeforeEach void start() throws IOException { rooms = made(); }

    private LocalDate today() { return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC); }

    /** Looked at as the program does: every five seconds. */
    private void looks(int times) throws IOException {
        for (int i = 0; i < times; i++) { clock.pass(Rooms.LOOKS_EVERY); rooms.look(); }
    }

    private long ran(String person) { return rooms.ran(today().minusDays(200)).stream().filter(t -> t.person().equals(person)).mapToLong(RoomsRan.Total::seconds).sum(); }

    private long withCard(String person) { return rooms.ran(today().minusDays(200)).stream().filter(t -> t.person().equals(person)).mapToLong(RoomsRan.Total::withCard).sum(); }

    /** Well away from midnight, so that a test that is not about days stays within one. */
    private void atNoon() { clock.pass(Duration.between(clock.instant(), today().plusDays(1).atTime(12, 0).toInstant(ZoneOffset.UTC))); }

    @Test
    void a_room_is_counted_while_it_runs_and_each_persons_by_itself() throws Exception {
        atNoon();
        rooms.open(KIM, KEY, false);
        rooms.look(); // from here on it is seen
        looks(12);
        assertThat(ran(KIM)).isEqualTo(60);
        assertThat(ran(LEE)).isZero();
        rooms.open(LEE, KEY, false);
        looks(6);
        assertThat(ran(KIM)).isEqualTo(90);
        assertThat(ran(LEE)).isEqualTo(30);
        assertThat(withCard(KIM) + withCard(LEE)).isZero();
    }

    @Test
    void a_stopped_room_is_not_counted_and_one_that_is_started_again_is() throws Exception {
        atNoon();
        rooms.open(KIM, KEY, false);
        rooms.look();
        looks(4);
        rooms.close(KIM);
        looks(20);
        assertThat(ran(KIM)).isEqualTo(20);
        rooms.open(KIM, KEY, false);
        looks(2);
        assertThat(ran(KIM)).isEqualTo(30);
    }

    @Test
    void the_time_with_a_card_in_it_is_counted_beside_the_whole() throws Exception {
        atNoon();
        theirCards.put(KIM, List.of("GPU-1"));
        rooms.open(KIM, KEY, true);
        rooms.look();
        looks(6);
        assertThat(ran(KIM)).isEqualTo(30);
        assertThat(withCard(KIM)).isEqualTo(30);
        theirCards.remove(KIM); // the card is taken back: the room goes on without it
        looks(1);
        looks(6);
        assertThat(ran(KIM)).isEqualTo(65);
        assertThat(withCard(KIM)).as("the look that took the card out still saw it in").isEqualTo(35);
    }

    @Test
    void a_time_when_nobody_looked_is_not_counted() throws Exception {
        atNoon();
        rooms.open(KIM, KEY, false);
        rooms.look();
        looks(2);
        clock.pass(Duration.ofHours(3)); // the program was not there: the room may have run, or been stopped and started
        rooms.look();
        assertThat(ran(KIM)).isEqualTo(10);
        looks(2);
        assertThat(ran(KIM)).isEqualTo(20);
    }

    @Test
    void each_day_has_its_own_count() throws Exception {
        clock.pass(Duration.between(clock.instant(), today().plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)).minusSeconds(32));
        var first = today();
        rooms.open(KIM, KEY, false);
        rooms.look();
        looks(12); // 30 seconds before midnight, 30 after
        var days = new TreeMap<LocalDate, Long>();
        rooms.ran(first.minusDays(1)).forEach(t -> days.put(t.day(), t.seconds()));
        assertThat(days).containsOnlyKeys(first, first.plusDays(1));
        assertThat(days.get(first) + days.get(first.plusDays(1))).isEqualTo(60);
        assertThat(days.get(first)).isBetween(25L, 35L);
        assertThat(rooms.ran(first.plusDays(1))).as("asked from a day on").extracting(RoomsRan.Total::day).containsExactly(first.plusDays(1));
    }

    @Test
    void it_is_written_down_and_read_again_and_says_nothing_but_days_people_and_seconds() throws Exception {
        atNoon();
        theirCards.put(KIM, List.of("GPU-1"));
        rooms.open(KIM, KEY, true);
        rooms.look();
        looks(13); // more than a minute: it is written down by itself by then
        var file = dir.resolve("rooms-ran.json");
        assertThat(file).exists();
        rooms.close();
        var written = LocalSocket.JSON.readTree(Files.readAllBytes(file));
        assertThat(written.toString()).isEqualTo("{\"" + today() + "\":{\"" + KIM + "\":{\"seconds\":65,\"card\":65}}}");
        assertThat(written.toString()).doesNotContain(Rooms.name(KIM), "ssh-", "GPU");
        rooms = made();
        assertThat(ran(KIM)).isEqualTo(65);
        rooms.look();
        looks(1);
        assertThat(ran(KIM)).as("and it goes on from there").isEqualTo(70);
    }

    @Test
    void what_is_older_than_three_months_goes_and_a_count_that_cannot_be_read_is_begun_anew() throws Exception {
        var file = dir.resolve("some/rooms-ran.json");
        Files.createDirectories(file.getParent());
        var ran = new RoomsRan(file);
        var today = LocalDate.of(2027, 3, 1);
        ran.add(today.minusDays(93), KIM, 100, false);
        ran.add(today.minusDays(92), KIM, 200, true);
        ran.add(today, KIM, 300, false);
        ran.add(today, LEE, 0, false);
        ran.keep(Instant.parse("2027-03-01T10:00:00Z"), today, true);
        assertThat(new RoomsRan(file).since(today.minusDays(400))).containsExactly(new RoomsRan.Total(KIM, today.minusDays(92), 200, 200), new RoomsRan.Total(KIM, today, 300, 0));

        Files.writeString(file, "{\"not a day\": 5");
        assertThat(new RoomsRan(file).since(today.minusDays(400))).isEmpty();
    }
}
