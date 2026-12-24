package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The rules for folders, with a part that only remembers what it was told. The same with the real one is in {@link APersonsDevicesCarryTheirFoldersHereLockedTest}. */
class FoldersAreDecidedHereAndOnlyCarriedByAPartTest {

    private static final String KIM = "ab".repeat(32);
    private static final String LEE = "cd".repeat(32);
    // Ids that a real Syncthing made, of keys that were thrown away.
    private static final String HOUSE = "AYHBWCV-QYZ5QGH-LQU442T-O6W2PNX-Y4TXYGG-XT3N75B-XZ5KVGL-KLI6TQV";
    private static final String PHONE = "ZMRPCW7-NSS4DB6-6QDXHBU-F3LOUAA-DAHU5OO-5UZY3DS-UJMRWT4-YNKT2QI";
    private static final String TABLET = "ZUEG5AY-56KERYN-ZL4WL5W-7LYNUCZ-45S3SF5-5DI5UCR-OEKCDPU-ZGUZ4QD";

    /** Does what it is told, and nothing by itself. */
    private static final class Told implements Folders.Part {
        final Set<String> devices = new TreeSet<>();
        final List<Folders.Offered> offered = new ArrayList<>();
        final Map<String, Folders.Kept> folders = new LinkedHashMap<>();
        final Map<String, Long> received = new HashMap<>();
        final Map<String, Folders.Wanted> wants = new HashMap<>();
        /** Folders that it cannot do anything with. */
        final Set<String> broken = new HashSet<>();
        int marks;
        private void can(String id) throws IOException { if (broken.contains(id)) throw new IOException("it answers 307"); }
        @Override public boolean alive() { return true; }
        @Override public String id() { return HOUSE; }
        @Override public Set<String> devices() { return new TreeSet<>(devices); }
        @Override public void know(String d) { devices.add(d); }
        @Override public void forget(String d) { devices.remove(d); folders.replaceAll((id, f) -> { var with = new TreeSet<>(f.devices()); with.remove(d); return new Folders.Kept(f.at(), with, f.still(), f.below(), f.locked()); }); }
        @Override public List<Folders.Offered> offered() { return offered.stream().filter(o -> devices.contains(o.deviceId())).toList(); }
        @Override public Map<String, Folders.Kept> folders() { return new LinkedHashMap<>(folders); }
        @Override public void keep(String id, Path at, Set<String> with) throws IOException { can(id); folders.put(id, new Folders.Kept(at, new TreeSet<>(with), false, folders.containsKey(id) ? folders.get(id).below() : Long.MAX_VALUE, true)); }
        @Override public void hold(String id, long below) throws IOException { can(id); marks++; var f = folders.get(id); folders.put(id, new Folders.Kept(f.at(), f.devices(), f.still(), below, f.locked())); }
        @Override public void still(String id, boolean still) throws IOException { can(id); var f = folders.get(id); folders.put(id, new Folders.Kept(f.at(), f.devices(), still, f.below(), f.locked())); }
        @Override public void drop(String id) throws IOException { can(id); folders.remove(id); }
        @Override public Map<String, Long> received() { return new HashMap<>(received); }
        @Override public Folders.Wanted wants(String id) { return wants.getOrDefault(id, new Folders.Wanted(0, 0, 0)); }
    }

    @TempDir Path dir;
    private final Told part = new Told();
    private final Set<String> inTheHouse = new HashSet<>(Set.of(KIM, LEE));
    private final Map<String, Long> room = new HashMap<>(Map.of(KIM, 1_000_000L, LEE, 1_000_000L));
    private Folders folders;
    /** Who has given their folders to whom: "owner>person". And by which names folders were asked after. */
    private final Set<String> gave = new HashSet<>();
    private final Set<String> askedAfter = new TreeSet<>();

    private static final long FREE = 50_000_000_000L;
    private final Trial.Shifting clock = new Trial.Shifting();

    private Folders made() throws IOException {
        var f = new Folders(part, dir.resolve("folders"), dir.resolve("known.json"), new Folders.Rights() {
            @Override public boolean isIn(String person) { return inTheHouse.contains(person); }
            @Override public long room(String person) { return inTheHouse.contains(person) ? room.getOrDefault(person, 0L) - (folders == null ? 0 : folders.kept().getOrDefault(person, 0L)) : -1; }
            @Override public boolean shared(String owner, String folder, String person) { askedAfter.add(folder); return gave.contains(owner + ">" + person); }
        }, clock);
        f.free = () -> FREE;
        return f;
    }

    private static Folders.Wanted bytes(long n) { return new Folders.Wanted(n, 0, 0); }

    @BeforeEach void start() throws IOException { folders = made(); }

    @Test
    void the_id_of_a_device_is_checked_before_anything_is_done_with_it() {
        for (var id : List.of(HOUSE, PHONE, TABLET)) assertThat(Folders.isDevice(id)).isTrue();
        assertThat(Folders.device(PHONE.toLowerCase().replace("-", ""))).as("as somebody pastes it").isEqualTo(PHONE);
        assertThat(Folders.device("  " + PHONE.replace("-", " ") + "\n")).isEqualTo(PHONE);
        assertThat(Folders.isDevice(PHONE.replaceFirst("Z", "Y"))).as("one letter is wrong, and the four that check the others say so").isFalse();
        assertThat(Folders.isDevice(PHONE.substring(0, 55))).isFalse();
        assertThatThrownBy(() -> folders.mine(KIM, PHONE.replaceFirst("Z", "Y"))).hasMessageContaining("not the id of a device");
        assertThatThrownBy(() -> folders.mine(KIM, "../../etc/passwd")).hasMessageContaining("not the id of a device");
        assertThatThrownBy(() -> folders.mine(KIM, HOUSE)).hasMessageContaining("the id of this machine");
        assertThat(part.devices).isEmpty();
    }

    @Test
    void a_folder_is_taken_from_a_device_that_somebody_named_if_it_is_locked_and_nobody_elses() throws Exception {
        part.offered.add(new Folders.Offered("papers", PHONE, "Papers\u0007 of mine", true));
        part.know(PHONE); // as if somebody had told the part behind this program's back
        folders.look();
        assertThat(part.devices).as("what the part knows and was not told here is taken out of it").isEmpty();
        assertThat(part.folders).isEmpty();

        folders.mine(KIM, PHONE);
        folders.look();
        assertThat(part.folders).containsOnlyKeys("papers");
        var kept = part.folders.get("papers");
        assertThat(kept.devices()).containsExactly(PHONE);
        assertThat(kept.at().toString()).as("where it lies says neither whose folder nor which").startsWith(dir.resolve("folders").resolve(KIM).toString()).doesNotContain("papers");
        assertThat(folders.of(KIM).path("folders").get(0).path("label").asText()).as("what a device calls it is shown, without what does not belong in a line").isEqualTo("Papers  of mine");

        part.offered.add(new Folders.Offered("films", PHONE, "Films", false));
        part.offered.add(new Folders.Offered("papers", TABLET, "Papers", true));
        folders.mine(LEE, TABLET);
        folders.look();
        assertThat(part.folders).containsOnlyKeys("papers");
        assertThat(part.folders.get("papers").devices()).containsExactly(PHONE);
        assertThat(folders.of(KIM).path("refused").toString()).contains("Films", "not locked");
        assertThat(folders.of(LEE).path("refused").toString()).contains("somebody else has a folder with the same id");
        assertThat(folders.of(LEE).toString()).as("nobody is told of what is another's").doesNotContain("of mine").doesNotContain(PHONE);

        folders.notMine(LEE, TABLET);
        assertThatThrownBy(() -> folders.notMine(LEE, PHONE)).hasMessageContaining("not a device of yours");
        folders.mine(KIM, TABLET);
        folders.look();
        assertThat(part.folders.get("papers").devices()).as("a second device of the same person joins it").containsExactlyInAnyOrder(PHONE, TABLET);

        part.folders.put("stray", new Folders.Kept(dir.resolve("elsewhere"), new TreeSet<>(Set.of(PHONE)), false, 0, true));
        part.folders.put("papers", new Folders.Kept(part.folders.get("papers").at(), new TreeSet<>(Set.of(PHONE, TABLET)), false, 0, false));
        folders.look();
        assertThat(part.folders).as("a folder that the part has by itself goes").containsOnlyKeys("papers");
        assertThat(part.folders.get("papers").locked()).as("and one that it would write readably is made anew").isTrue();
    }

    @Test
    void nothing_begins_unless_all_that_wants_to_come_fits_and_a_device_of_theirs_is_here() throws Exception {
        part.offered.add(new Folders.Offered("papers", PHONE, "Papers", true));
        folders.mine(KIM, PHONE);
        folders.look();
        assertThat(part.folders.get("papers").below()).as("closed: nothing wants to come").isEqualTo(Long.MAX_VALUE);

        part.wants.put("papers", bytes(400_000));
        folders.look();
        assertThat(part.folders.get("papers").below()).as("closed: none of their devices is here").isEqualTo(Long.MAX_VALUE);

        part.received.put(PHONE, 10L);
        folders.look();
        assertThat(part.folders.get("papers").below()).as("open by their room and no more, though a little more than wants to come would be let in for what others write").isEqualTo(FREE - (1_000_000 - Folders.A_DIRECTORY)); // the directory of the folder is hers already
        room.put(KIM, 500_000_000L);
        int asIs = part.marks;
        part.received.put(PHONE, 12L);
        folders.look();
        assertThat(part.marks).as("she is given more room: what wants to come could come before, so nothing is begun anew for it").isEqualTo(asIs);
        part.wants.put("papers", bytes(0));
        part.received.put(PHONE, 13L);
        folders.look();
        assertThat(part.folders.get("papers").below()).as("closed again: nothing wants to come").isEqualTo(Long.MAX_VALUE);
        part.wants.put("papers", bytes(400_000));
        part.received.put(PHONE, 15L);
        folders.look();
        assertThat(part.folders.get("papers").below()).as("with much room, open by what wants to come and sixteen megabytes for others").isEqualTo(FREE - 400_000 - (16L << 20));
        int marks = part.marks;
        part.received.put(PHONE, 16L);
        folders.look();
        assertThat(part.marks).as("and the part is not told the same again").isEqualTo(marks);
        part.wants.put("papers", new Folders.Wanted(400_000, 100, 100));
        part.received.put(PHONE, 17L);
        folders.look();
        assertThat(folders.of(KIM).path("folders").get(0).path("wants").asLong()).as("a hundred files need directories, which take room too").isEqualTo(400_000 + 100 * Folders.A_DIRECTORY);
        room.put(KIM, 1_000_000L);

        part.received.put(PHONE, 20L);
        part.wants.put("papers", bytes(1_000_001));
        folders.look();
        assertThat(part.folders.get("papers").below()).as("closed: a byte more than may be kept").isEqualTo(Long.MAX_VALUE);
        assertThat(folders.of(KIM).path("waiting").path("wants").asLong()).isEqualTo(1_000_001L);
        assertThat(part.folders.get("papers").still()).isFalse();
        assertThat(folders.of(KIM).path("waiting").path("room").asLong()).isEqualTo(1_000_000L - Folders.A_DIRECTORY);

        // Something had begun to come when it was seen not to fit: that is stopped, and what had come of it goes.
        var at = part.folders.get("papers").at();
        Files.write(at.resolve(".syncthing.half-a-film.tmp"), new byte[5000]);
        Files.write(at.resolve("whole"), new byte[300]);
        part.received.put(PHONE, 30L);
        folders.look();
        assertThat(Files.exists(at.resolve(".syncthing.half-a-film.tmp"))).isFalse();
        assertThat(Files.exists(at.resolve("whole"))).isTrue();
        assertThat(part.folders.get("papers").still()).as("and it goes on, closed").isFalse();
        assertThat(folders.kept()).as("what is whole, and the directory that it is in").containsEntry(KIM, 300L + Folders.A_DIRECTORY);
    }

    /** A device says how large its files are, and the sum of what it says decides what begins. */
    @Test
    void what_a_device_says_of_sizes_is_not_believed_beyond_what_can_be() throws Exception {
        part.offered.add(new Folders.Offered("one", PHONE, "One", true));
        part.offered.add(new Folders.Offered("two", PHONE, "Two", true));
        folders.mine(KIM, PHONE);
        part.received.put(PHONE, 10L);
        folders.look();
        for (var lie : List.of(new long[]{1L << 62, 1L << 62}, new long[]{Long.MIN_VALUE + 5, 0}, new long[]{-1, 10}, new long[]{Long.MAX_VALUE, Long.MAX_VALUE})) {
            part.wants.put("one", bytes(lie[0]));
            part.wants.put("two", bytes(lie[1]));
            part.received.merge(PHONE, 1L, Long::sum);
            folders.look();
            assertThat(part.folders.get("one").below()).as("sizes that add up to less than nothing, or to more than there is").isEqualTo(Long.MAX_VALUE);
            assertThat(part.folders.get("two").below()).isEqualTo(Long.MAX_VALUE);
        }
        part.wants.put("one", bytes(300_000));
        part.wants.put("two", bytes(0));
        part.received.merge(PHONE, 1L, Long::sum);
        folders.look();
        assertThat(part.folders.get("one").below()).as("and what is open is never open by more than their room").isEqualTo(FREE - (1_000_000 - 2 * Folders.A_DIRECTORY));
        part.wants.put("one", new Folders.Wanted(10, Long.MAX_VALUE / 2, Long.MAX_VALUE / 2));
        part.received.merge(PHONE, 1L, Long::sum);
        folders.look();
        assertThat(part.folders.get("one").below()).as("more files than can be: closed").isEqualTo(Long.MAX_VALUE);
        assertThat(part.folders.get("one").still()).as("and stopped, for the list alone is more than she may keep").isTrue();
    }

    @Test
    void a_folder_whose_id_the_part_would_misread_is_not_taken() throws Exception {
        folders.mine(KIM, PHONE);
        for (var id : List.of("..", ".", "a/b", "../../etc", "x y", "%2e%2e", "", "a".repeat(65), "ordner-\u00e4")) part.offered.add(new Folders.Offered(id, PHONE, "Odd", true));
        part.offered.add(new Folders.Offered("abcde-fghij.2_x", PHONE, "Fine", true));
        folders.look();
        assertThat(part.folders).containsOnlyKeys("abcde-fghij.2_x");
        assertThat(folders.of(KIM).path("refused")).hasSize(9);
        assertThat(folders.of(KIM).path("refused").get(0).path("why").asText()).contains("an id of letters, digits and dashes");
    }

    @Test
    void one_folder_that_cannot_be_dealt_with_does_not_hold_up_anybody_else() throws Exception {
        part.offered.add(new Folders.Offered("kims", PHONE, "Kim's", true));
        part.offered.add(new Folders.Offered("lees", TABLET, "Lee's", true));
        folders.mine(KIM, PHONE);
        folders.mine(LEE, TABLET);
        folders.look();
        part.broken.add("kims");
        part.wants.put("kims", bytes(1000));
        part.wants.put("lees", bytes(1000));
        part.received.put(PHONE, 1L);
        part.received.put(TABLET, 1L);
        var before = folders.looked();
        clock.pass(java.time.Duration.ofSeconds(2));
        assertThatThrownBy(() -> folders.look()).as("it is said that something is wrong").hasMessageContaining("cannot be held to what they may keep");
        assertThat(part.folders.get("lees").below()).as("and Lee's folder is open all the same").isLessThan(Long.MAX_VALUE);
        assertThat(folders.looked()).as("and it has looked at everything").isAfter(before);

        // Something of Kim's had begun to come, and no longer fits: what is under way is cut, although the part gives trouble.
        part.broken.clear();
        part.received.put(PHONE, 2L);
        folders.look();
        Files.write(part.folders.get("kims").at().resolve(".syncthing.half.tmp"), new byte[900_000]);
        part.wants.put("kims", bytes(2_000_000));
        part.received.put(PHONE, 3L);
        folders.look();
        assertThat(part.folders.get("kims").still()).as("a folder that was stopped for a moment goes on").isFalse();
        assertThat(part.folders.get("kims").below()).isEqualTo(Long.MAX_VALUE);

        part.broken.add("kims");
        assertThatThrownBy(() -> folders.drop(KIM, folders.of(KIM).path("folders").get(0).path("folder").asText())).isInstanceOf(IOException.class);
        assertThat(folders.of(KIM).path("folders")).as("what the part does not let go is still known here").hasSize(1);
    }

    @Test
    void a_folder_that_was_taken_away_is_not_taken_again_until_its_owner_says_so() throws Exception {
        part.offered.add(new Folders.Offered("papers", PHONE, "Papers", true));
        folders.mine(KIM, PHONE);
        folders.look();
        folders.drop(KIM, folders.of(KIM).path("folders").get(0).path("folder").asText());
        folders.look();
        folders.look();
        assertThat(part.folders).as("the device still offers it").isEmpty();
        assertThat(folders.of(KIM).path("refused").get(0).path("why").asText()).contains("you had it taken away from here", "hermod folders --again");
        assertThat(made().of(KIM).path("folders")).as("also after a new start").isEmpty();
        assertThatThrownBy(() -> folders.again(LEE)).hasMessageContaining("nothing of yours");
        folders.again(KIM);
        folders.look();
        assertThat(part.folders).containsOnlyKeys("papers");
    }

    /** A closed folder takes no files, but what its devices say they have is still written down, and directories are made for it. */
    @Test
    void whoever_has_more_than_they_may_and_whose_list_still_grows_is_stopped() throws Exception {
        part.offered.add(new Folders.Offered("papers", PHONE, "Papers", true));
        folders.mine(KIM, PHONE);
        folders.look();
        room.put(KIM, 1000L);
        long files = 0;
        for (int i = 0; i < 6 && !part.folders.get("papers").still(); i++) {
            files += 3000; // each look, three thousand more files that will never fit
            part.wants.put("papers", new Folders.Wanted(files * 10, files, files));
            part.received.put(PHONE, files);
            folders.look();
        }
        assertThat(part.folders.get("papers").still()).as("stopped: nothing of it is heard any more").isTrue();
        assertThat(files * Folders.A_LINE).as("after no more than a few megabytes of list").isLessThanOrEqualTo(Folders.LIST_WHILE_CLOSED + 2 * 3000 * Folders.A_LINE);
        assertThat(folders.of(KIM).path("folders").get(0).path("stopped").asBoolean()).isTrue();
        assertThat(made().of(KIM).path("folders").get(0).path("stopped").asBoolean()).as("also after a new start").isTrue();
        assertThatThrownBy(() -> folders.again(KIM)).as("each try costs the machine something").hasMessageContaining("try again when it is 10");
        folders.look();
        assertThat(part.folders.get("papers").still()).isTrue();
        clock.pass(Folders.BEFORE_AGAIN);
        folders.again(KIM);
        part.wants.put("papers", bytes(0));
        part.received.put(PHONE, files + 1);
        folders.look();
        assertThat(part.folders.get("papers").still()).isFalse();

        // Somebody whose amount was made smaller keeps what they have, and is not stopped for it.
        part.offered.add(new Folders.Offered("lees", TABLET, "Lee's", true));
        folders.mine(LEE, TABLET);
        folders.look();
        Files.write(part.folders.get("lees").at().resolve("kept"), new byte[500_000]);
        room.put(LEE, 100L);
        for (int i = 0; i < 5; i++) { part.received.put(TABLET, (long) i); folders.look(); }
        assertThat(part.folders.get("lees").still()).isFalse();
        assertThat(Files.exists(part.folders.get("lees").at().resolve("kept"))).isTrue();
    }

    @Test
    void who_is_in_the_house_no_more_has_no_device_here_and_what_they_had_is_still_counted() throws Exception {
        part.offered.add(new Folders.Offered("papers", PHONE, "Papers", true));
        folders.mine(KIM, PHONE);
        folders.look();
        Files.write(part.folders.get("papers").at().resolve("something"), new byte[1234]);
        part.received.put(PHONE, 10L);
        folders.look();
        assertThat(folders.kept()).containsEntry(KIM, 1234L + Folders.A_DIRECTORY);

        inTheHouse.remove(KIM);
        folders.look();
        assertThat(part.devices).isEmpty();
        assertThat(part.folders.get("papers").devices()).isEmpty();
        assertThat(part.folders.get("papers").below()).isEqualTo(Long.MAX_VALUE);
        assertThat(folders.kept()).as("it still takes room on the disk").containsEntry(KIM, 1234L + Folders.A_DIRECTORY);
        assertThatThrownBy(() -> folders.mine(KIM, PHONE)).hasMessageContaining("does not know you");

        var again = made();
        assertThat(again.kept()).as("and is counted again after a new start").containsEntry(KIM, 1234L + Folders.A_DIRECTORY);
        folders.dropAll(KIM);
        assertThat(folders.kept()).isEmpty();
        assertThat(part.folders).isEmpty();
        assertThat(Files.exists(dir.resolve("folders").resolve(KIM))).isFalse();
    }

    /** The owner of a machine has somebody's things gone while nothing carries folders there, such as after it was switched off. */
    @Test
    void what_somebody_had_can_be_taken_from_the_disk_while_nothing_carries_folders() throws Exception {
        part.offered.add(new Folders.Offered("kims", PHONE, "Kim's", true));
        part.offered.add(new Folders.Offered("lees", TABLET, "Lee's", true));
        folders.mine(KIM, PHONE);
        folders.mine(LEE, TABLET);
        folders.look();
        Files.write(part.folders.get("kims").at().resolve("something"), new byte[10]);
        Files.write(part.folders.get("lees").at().resolve("something"), new byte[10]);
        Folders.dropAll(dir.resolve("folders"), dir.resolve("known.json"), KIM);
        assertThatThrownBy(() -> Folders.dropAll(dir.resolve("folders"), dir.resolve("known.json"), "../" + LEE)).hasMessageContaining("nobody");
        part.devices.clear();
        part.folders.clear();
        var again = made();
        again.look();
        assertThat(part.devices).containsExactly(TABLET);
        assertThat(part.folders).containsOnlyKeys("lees");
        assertThat(again.kept()).containsOnlyKeys(LEE);
        assertThat(Files.exists(dir.resolve("folders").resolve(KIM))).isFalse();
    }

    @Test
    void what_is_known_is_told_again_to_a_part_that_begins_anew() throws Exception {
        part.offered.add(new Folders.Offered("papers", PHONE, "Papers", true));
        folders.mine(KIM, PHONE);
        folders.look();
        part.devices.clear();
        part.folders.clear();
        part.offered.clear();
        var again = made();
        again.look();
        assertThat(part.devices).containsExactly(PHONE);
        assertThat(part.folders.get("papers").devices()).containsExactly(PHONE);
        assertThat(again.of(KIM).path("folders").get(0).path("label").asText()).isEqualTo("Papers");
        assertThat(java.nio.file.Files.getPosixFilePermissions(dir.resolve("known.json"))).as("whose devices and folders they are is this program's to read").hasSize(2);
    }

    @Test
    void nobody_has_more_than_some_devices_and_folders_here_and_a_device_has_one_owner() throws Exception {
        folders.mine(KIM, PHONE);
        folders.mine(KIM, PHONE);
        assertThatThrownBy(() -> folders.mine(LEE, PHONE)).hasMessageContaining("somebody else has said that this device is theirs");
        for (int i = 0; i < Folders.MOST_FOLDERS + 3; i++) part.offered.add(new Folders.Offered("f" + i, PHONE, "Folder " + i, true));
        folders.look();
        assertThat(part.folders).hasSize(Folders.MOST_FOLDERS);
        assertThat(folders.of(KIM).path("refused")).hasSize(3);
        assertThat(folders.of(KIM).path("refused").get(0).path("why").asText()).contains("take one away first");

        room.put(LEE, 0L);
        folders.mine(LEE, TABLET);
        part.offered.add(new Folders.Offered("lees", TABLET, "Lee's", true));
        folders.look();
        assertThat(folders.of(LEE).path("refused").toString()).as("whoever may keep nothing brings nothing").contains("you may keep no more here");
    }

    @Test
    void a_folder_goes_to_another_persons_device_only_while_its_owner_gives_it_to_them() throws Exception {
        folders.mine(KIM, PHONE);
        folders.mine(LEE, TABLET);
        part.offered.add(new Folders.Offered("papers", PHONE, "Papers", true));
        folders.look();
        var its = folders.of(KIM).path("folders").get(0).path("folder").asText();

        // Lee's tablet names the same folder, with the password or without. Nobody has given it to Lee.
        part.offered.add(new Folders.Offered("papers", TABLET, "Kim's papers", true));
        folders.look();
        assertThat(part.folders.get("papers").devices()).containsExactly(PHONE);
        assertThat(folders.of(LEE).path("refused").get(0).path("why").asText()).contains("somebody else has a folder with the same id here");
        assertThat(folders.of(LEE).path("shared")).isEmpty();

        // Kim gives it to Lee. Lee is told by which id a device has to name it, and whose it is, and not what Kim calls it.
        gave.add(KIM + ">" + LEE);
        var told = folders.of(LEE).path("shared");
        assertThat(told).hasSize(1);
        assertThat(told.get(0).path("id").asText()).isEqualTo("papers");
        assertThat(told.get(0).path("of").asText()).isEqualTo(KIM);
        assertThat(told.get(0).path("folder").asText()).isEqualTo(its);
        assertThat(told.get(0).path("joined").asBoolean()).isFalse();
        assertThat(folders.of(LEE).toString()).doesNotContain("Papers");
        assertThat(askedAfter).as("it is given by the name of its directory, which says nothing").containsExactly(its);

        folders.look();
        assertThat(part.folders.get("papers").devices()).containsExactlyInAnyOrder(PHONE, TABLET);
        assertThat(folders.of(LEE).path("shared").get(0).path("joined").asBoolean()).isTrue();
        assertThat(folders.of(LEE).path("refused")).isEmpty();
        assertThat(folders.of(LEE).path("folders")).as("it is not Lee's, and is not counted as Lee's").isEmpty();
        assertThat(folders.of(KIM).path("folders").get(0).path("devices").asInt()).isEqualTo(2);
        assertThat(folders.of(KIM).path("folders").get(0).path("label").asText()).as("what Lee's device calls it changes nothing").isEqualTo("Papers");
        assertThat(part.folders.get("papers").at().toString()).as("it lies where Kim's folders lie").startsWith(dir.resolve("folders").resolve(KIM).toString());
        Files.write(part.folders.get("papers").at().resolve("something"), new byte[1234]);
        clock.pass(java.time.Duration.ofMinutes(2));
        folders.look();
        assertThat(folders.kept()).as("and it counts against Kim alone, whoever's device brought what").containsOnlyKeys(KIM).containsEntry(KIM, 1234L + Folders.A_DIRECTORY);

        // Taken back: at the next look Lee's device is out of it, and asking again is refused as before.
        gave.clear();
        folders.look();
        assertThat(part.folders.get("papers").devices()).containsExactly(PHONE);
        assertThat(folders.of(LEE).path("shared")).isEmpty();
        assertThat(folders.of(LEE).path("refused").get(0).path("why").asText()).contains("somebody else has a folder with the same id here");
        assertThat(folders.of(KIM).path("folders").get(0).path("devices").asInt()).isEqualTo(1);
    }

    @Test
    void what_was_given_is_still_only_taken_locked_and_not_from_whoever_is_put_out() throws Exception {
        folders.mine(KIM, PHONE);
        folders.mine(LEE, TABLET);
        part.offered.add(new Folders.Offered("papers", PHONE, "Papers", true));
        folders.look();
        gave.add(KIM + ">" + LEE);
        part.offered.add(new Folders.Offered("papers", TABLET, "", false)); // Lee's device was given no password for this machine
        folders.look();
        assertThat(part.folders.get("papers").devices()).containsExactly(PHONE);
        assertThat(folders.of(LEE).path("refused").get(0).path("why").asText()).contains("it is not locked");

        part.offered.removeIf(o -> o.deviceId().equals(TABLET));
        part.offered.add(new Folders.Offered("papers", TABLET, "", true));
        folders.look();
        assertThat(part.folders.get("papers").devices()).containsExactlyInAnyOrder(PHONE, TABLET);

        inTheHouse.remove(LEE);
        folders.look();
        assertThat(part.folders.get("papers").devices()).as("Kim still gives it to Lee, and Lee is in the house no more").containsExactly(PHONE);
        assertThat(part.devices).containsExactly(PHONE);

        // And Kim's own folder is not somebody's who was given it: Lee cannot take it away.
        inTheHouse.add(LEE);
        folders.mine(LEE, TABLET);
        folders.look();
        assertThatThrownBy(() -> folders.drop(LEE, folders.of(KIM).path("folders").get(0).path("folder").asText())).hasMessageContaining("you have no folder");
        assertThat(part.folders).containsKey("papers");
    }

    /**
     * What Syncthing had of folders and devices stays in its settings when it is started again: begun without them it
     * forgets what it has, and fetches and keeps everything a second time. Its own name for itself, and whatever else
     * stood in the settings, is written anew.
     */
    @Test
    void the_folders_and_devices_that_the_part_had_are_in_its_settings_when_it_begins_again() {
        var own = "HOUSE77-HOUSE77-HOUSE77-HOUSE77-HOUSE77-HOUSE77-HOUSE77-HOUSE77";
        var had = """
            <configuration version="52">
                <folder id="abcde-fghij" label="" path="/pool/folders/kim/1" type="receiveencrypted" rescanIntervalS="86400">
                    <device id="PHONE11-PHONE11" introducedBy=""><encryptionPassword></encryptionPassword></device>
                    <minDiskFree unit="%%">100</minDiskFree>
                </folder>
                <device id="%s" name="house"><address>dynamic</address></device>
                <device id="PHONE11-PHONE11" name="" untrusted="false"><address>dynamic</address></device>
                <gui enabled="true"><apikey>the key of the last time</apikey><address>127.0.0.1:1</address></gui>
                <options><listenAddress>tcp://10.0.0.1:1</listenAddress></options>
            </configuration>
            """.formatted(own);
        var carried = Syncthing.carried(had, own);
        assertThat(carried).contains("<folder id=\"abcde-fghij\"", "type=\"receiveencrypted\"", "<minDiskFree unit=\"%\">100</minDiskFree>", "<device id=\"PHONE11-PHONE11\" name=\"\"");
        assertThat(carried).as("the device inside the folder comes with its folder, and once beside it").containsOnlyOnce("introducedBy").containsOnlyOnce("untrusted=");
        assertThat(carried).doesNotContain(own, "the key of the last time", "listenAddress", "<gui");

        var now = Syncthing.settings(own, "10.0.0.9", 22000, 4711, "$2a$hashed", "a new key", carried);
        assertThat(now).contains("<folder id=\"abcde-fghij\"", "<apikey>a new key</apikey>", "<listenAddress>tcp://10.0.0.9:22000</listenAddress>").containsOnlyOnce("name=\"house\"").doesNotContain("the key of the last time");
        assertThat(Syncthing.carried(now, own)).as("and so again the next time").isEqualTo(carried);

        assertThat(Syncthing.carried("<configuration><folder id=", own)).as("settings that cannot be read: it begins with nothing").isEmpty();
        assertThat(Syncthing.carried("<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><configuration><folder id=\"&e;\"/></configuration>", own)).isEmpty();
        assertThat(Syncthing.settings(own, "10.0.0.9", 22000, 4711, "h", "k")).as("a first start has none").doesNotContain("<folder");
    }
}
