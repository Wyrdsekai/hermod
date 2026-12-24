package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Random;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Folders in a whole house: asked for at the command line, through the door of the machine that lends the space, with the real Syncthing. */
@EnabledIfEnvironmentVariable(named = "HERMOD_TEST_SYNCTHING", matches = ".+")
class FoldersGoByWhatTheOwnerOfTheMachineGaveTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private final Path was = Syncthing.program;
    private Trial desk;
    private Syncthing phone;
    private Path pictures;
    private int port;

    private static int free() throws IOException { try (var s = new ServerSocket(0)) { return s.getLocalPort(); } }

    @BeforeEach
    void start() throws Exception {
        Syncthing.program = Path.of(System.getenv("HERMOD_TEST_SYNCTHING"));
        desk = new Trial(dir.resolve("desk"), clock);
        desk.makeHouse();
        port = free();
        var said = desk.says("sam", "share-space", "in", dir.resolve("pool").toString(), "up-to", "3G", "at", "127.0.0.1:0", "folders", Integer.toString(port), "pin", "2468");
        assertThat(said.path("text").asText()).contains("people's own devices can bring their folders there");
        clock.pass(Duration.ofMinutes(1));
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim");

        pictures = Files.createDirectories(dir.resolve("pictures"));
        phone = Syncthing.start(Syncthing.program, dir.resolve("phone-keys"), dir.resolve("phone-index"), "127.0.0.1", free());
    }

    @AfterEach
    void stop() {
        phone.close();
        desk.close();
        Syncthing.program = was;
    }

    /** What its owner would do in the app: add the machine, and share a folder with it under a password. */
    private void phoneShares(JsonNode machine) throws IOException {
        var d = LocalSocket.JSON.createObjectNode().put("deviceID", machine.path("id").asText()).put("name", "house");
        d.putArray("addresses").add(machine.path("at").asText());
        phone.tell("POST", "/rest/config/devices", d);
        var f = LocalSocket.JSON.createObjectNode().put("id", "abcde-fghij").put("label", "Camera").put("path", pictures.toString()).put("type", "sendreceive").put("fsWatcherEnabled", false);
        f.putArray("devices").addObject().put("deviceID", machine.path("id").asText()).put("encryptionPassword", "what only kim knows");
        phone.tell("POST", "/rest/config/folders", f);
    }

    private JsonNode kims() throws Exception { return desk.says("kid", "folders").path("machines").get(0); }

    private JsonNode kims(String user) throws Exception { return desk.says(user, "folders").path("machines").get(0); }

    private static void soon(String what, Callable<Boolean> done) throws Exception {
        long until = System.nanoTime() + 90_000_000_000L;
        while (!done.call()) {
            if (System.nanoTime() > until) throw new AssertionError("not within a minute and a half: " + what);
            Thread.sleep(500);
        }
    }

    @Test
    void somebody_brings_a_folder_only_where_they_may_keep_things_and_it_counts_as_theirs() throws Exception {
        assertThatThrownBy(() -> desk.says("kid", "folders")).as("nobody has given Kim anything of this machine's space").hasMessageContaining("may not ask that of desk");
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/storage", "up-to", "1G");

        var first = kims();
        assertThat(first.path("machine").asText()).isEqualTo("desk");
        assertThat(Folders.isDevice(first.path("id").asText())).isTrue();
        assertThat(first.path("at").asText()).isEqualTo("tcp://127.0.0.1:" + port);
        assertThat(Hermod.folders(desk.says("kid", "folders"))).contains("To begin", "hermod folders --device", first.path("id").asText(), "untrusted device");
        assertThatThrownBy(() -> desk.says("kid", "folders", "device", "ABCDEFG-ABCDEFG-ABCDEFG-ABCDEFG-ABCDEFG-ABCDEFG-ABCDEFG-ABCDEFG")).hasMessageContaining("not the id of a device");
        assertThatThrownBy(() -> desk.says("kid", "folders", "device", first.path("id").asText())).hasMessageContaining("the id of this machine");

        var b = new byte[700_000];
        new Random().nextBytes(b);
        Files.write(pictures.resolve("holiday.jpg"), b);
        phoneShares(first);
        assertThat(desk.says("kid", "folders", "device", phone.id()).path("machines").get(0).path("devices")).hasSize(1);
        soon("the folder is on the desk", () -> kims().path("folders").size() == 1 && kims().path("folders").get(0).path("bytes").asLong() > 700_000 && kims().path("kept").asLong() > 700_000);
        assertThat(Hermod.folders(desk.says("kid", "folders"))).contains("Camera", "one device", "here now", "of the 1.0 GB that you may on desk");
        assertThat(desk.says("sam", "kept").path("kept").toString()).as("the owner of the machine sees how much, and not what").contains("\"name\":\"Kim\"").doesNotContain("Camera");
        assertThat(desk.says("sam", "kept").path("kept").get(0).path("bytes").asLong()).isBetween(700_000L, 760_000L);
        assertThat(desk.says("sam", "folders").path("machines").get(0).path("folders")).as("and what is Kim's is not shown to anybody else").isEmpty();

        // More than she may keep wants to come: a file of 1.1 GB, which takes no room on the phone here.
        try (var big = new RandomAccessFile(pictures.resolve("film.bin").toFile(), "rw")) { big.setLength(1_100_000_000L); }
        phone.tell("POST", "/rest/db/scan?folder=abcde-fghij", null);
        soon("Kim is told that it does not fit", () -> kims().has("waiting"));
        Thread.sleep(5_000);
        assertThat(kims().path("kept").asLong()).as("nothing of it has come").isBetween(700_000L, 760_000L);
        assertThat(Hermod.folders(desk.says("kid", "folders"))).contains("waiting: 1.1 GB wants to come", "Nothing of it comes until it fits");
        Files.delete(pictures.resolve("film.bin"));
        phone.tell("POST", "/rest/db/scan?folder=abcde-fghij", null);
        soon("nothing waits any more", () -> !kims().has("waiting"));

        // What was given is taken back: nothing more comes, and the owner of the machine can have it gone.
        var id = desk.program.house().list().records(clock.instant()).stream().filter(r -> r.type().equals("grant") && !r.inNameOf().equals(r.houseId())).findFirst().orElseThrow().id();
        desk.change("sam", "2468", "stop", "id", id.substring(0, 8));
        Files.write(pictures.resolve("later.jpg"), b);
        phone.tell("POST", "/rest/db/scan?folder=abcde-fghij", null);
        assertThatThrownBy(() -> desk.says("kid", "folders")).hasMessageContaining("may not ask that of desk");
        Thread.sleep(8_000);
        assertThat(desk.says("sam", "kept").path("kept").get(0).path("bytes").asLong()).as("nothing more has come").isBetween(700_000L, 760_000L);
        desk.says("sam", "drop-kept", "person", "Kim", "pin", "2468");
        assertThat(desk.says("sam", "kept").path("kept").toString()).doesNotContain("Kim");
        soon("and her device is answered no more", () -> phone.received().isEmpty());
    }

    /** Somebody who has only a phone says on the page which device is theirs. */
    @Test
    void the_same_is_asked_and_said_from_a_phone_on_the_page_but_for_having_a_folder_gone() throws Exception {
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        clock.pass(Duration.ofMinutes(1));
        var paired = new PretendPhone(desk, clock);
        var shown = desk.says("sam", "pair");
        paired.scan(shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""), "sam's phone");
        desk.says("sam", "sign", "plan", desk.says("sam", "paired", "pairing", shown.path("pairing").asText()).path("plan").asText(), "passphrase", Trial.PASSPHRASE);

        var first = paired.says("folders").path("machines").get(0); // the desk began anew to serve the page, and what carries folders went on
        assertThat(first.path("machine").asText()).isEqualTo("desk");
        assertThat(first.path("id").asText()).isEqualTo(kims("sam").path("id").asText());
        assertThat(first.path("at").asText()).isEqualTo("tcp://127.0.0.1:" + port);
        Files.write(pictures.resolve("holiday.jpg"), new byte[300_000]);
        phoneShares(first);
        assertThat(paired.says("folders", "machine", "desk", "device", phone.id()).path("machines").get(0).path("devices")).hasSize(1);
        soon("the folder is on the desk", () -> paired.says("folders").path("machines").get(0).path("folders").size() == 1);
        var name = paired.says("folders").path("machines").get(0).path("folders").get(0).path("folder").asText();
        assertThatThrownBy(() -> paired.says("folders", "drop", name)).hasMessageContaining("that is done at a computer");
        assertThat(desk.says("sam", "folders").path("machines").get(0).path("folders")).as("what the phone said was said for its person").hasSize(1);
        assertThat(paired.says("folders", "machine", "desk", "forget", phone.id()).path("machines").get(0).path("devices")).isEmpty();

        // The space is lent no more: what carried the folders ends with it, and nothing of it is left running.
        desk.says("sam", "share-space", "not", "yes", "pin", "2468");
        assertThatThrownBy(() -> desk.says("sam", "folders")).hasMessageContaining("lends space");
        soon("its Syncthing has ended", () -> ProcessHandle.current().descendants().noneMatch(p -> p.info().commandLine().orElse("").contains(dir.resolve("desk").toString())));
    }

    @Test
    void a_folder_is_gone_only_with_the_pin_of_whoever_owns_it() throws Exception {
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/storage", "up-to", "1G");
        var b = new byte[300_000];
        new Random().nextBytes(b);
        Files.write(pictures.resolve("holiday.jpg"), b);
        phoneShares(kims());
        desk.says("kid", "folders", "device", phone.id());
        soon("the folder is on the desk", () -> kims().path("folders").size() == 1 && kims().path("kept").asLong() > 300_000);
        var name = kims().path("folders").get(0).path("folder").asText();
        assertThatThrownBy(() -> desk.says("kid", "folders", "drop", name)).hasMessageContaining("PIN");
        assertThatThrownBy(() -> desk.says("kid", "folders", "drop", name, "pin", "0000")).hasMessageContaining("PIN");
        assertThat(kims().path("folders")).hasSize(1);
        assertThat(desk.says("kid", "folders", "drop", name, "pin", "1111").path("machines").get(0).path("folders")).isEmpty();
        soon("nothing of hers is kept", () -> kims().path("kept").asLong() == 0);
        // The phone still shares it, and says so when it connects again. It is not taken until she says so.
        phone.tell("POST", "/rest/system/pause", null);
        phone.tell("POST", "/rest/system/resume", null);
        soon("she is told that it is not taken again by itself", () -> kims().path("refused").toString().contains("you had it taken away from here"));
        Thread.sleep(6_000);
        assertThat(kims().path("folders")).isEmpty();
        assertThat(Hermod.folders(desk.says("kid", "folders"))).contains("not taken: Camera: you had it taken away from here. To bring it again: hermod folders --again");
        desk.says("kid", "folders", "again", "yes");
        soon("and then it comes again", () -> kims().path("folders").size() == 1 && kims().path("kept").asLong() > 300_000);
    }

    /** One folder of Kim's, on Lee's device too: because Kim gave it, with the password that Kim told Lee, and until Kim takes it back. */
    @Test
    void a_folder_that_its_owner_gives_to_somebody_else_comes_to_their_device_through_the_machine_until_it_is_taken_back() throws Exception {
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/storage", "up-to", "1G");
        desk.says("lee", "hello", "name", "Lee", "pin", "3333");
        desk.change("sam", "2468", "let-in", "name", "Lee");
        desk.change("sam", "2468", "allow", "who", "Lee", "what", "desk/storage", "up-to", "1G");
        desk.says("kid", "folders", "device", phone.id());
        Files.write(pictures.resolve("one.jpg"), new byte[300_000]);
        phoneShares(kims());
        soon("Kim's folder is here", () -> kims().path("folders").size() == 1 && kims().path("folders").get(0).path("bytes").asLong() > 300_000);
        var its = kims().path("folders").get(0).path("folder").asText();

        // Lee's device knows the id and the password, and nobody has given Lee the folder.
        var theirs = Files.createDirectories(dir.resolve("lees-pictures"));
        var tablet = Syncthing.start(Syncthing.program, dir.resolve("tablet-keys"), dir.resolve("tablet-index"), "127.0.0.1", free());
        try {
            desk.says("lee", "folders", "device", tablet.id());
            var machine = kims("lee");
            var d = LocalSocket.JSON.createObjectNode().put("deviceID", machine.path("id").asText()).put("name", "house");
            d.putArray("addresses").add(machine.path("at").asText());
            tablet.tell("POST", "/rest/config/devices", d);
            var f = LocalSocket.JSON.createObjectNode().put("id", "abcde-fghij").put("label", "From Kim").put("path", theirs.toString()).put("type", "sendreceive").put("fsWatcherEnabled", false);
            f.putArray("devices").addObject().put("deviceID", machine.path("id").asText()).put("encryptionPassword", "what only kim knows");
            tablet.tell("POST", "/rest/config/folders", f);
            soon("Lee is told that it is somebody else's", () -> kims("lee").path("refused").size() == 1);
            assertThat(kims("lee").path("refused").get(0).path("why").asText()).contains("somebody else has a folder with the same id here");
            assertThat(theirs.resolve("one.jpg")).doesNotExist();
            assertThat(kims("lee").path("shared")).isEmpty();

            // Only its owner gives it, and to a person.
            assertThatThrownBy(() -> desk.change("lee", "3333", "allow", "who", "Lee", "what", "folder:" + its)).hasMessageContaining("it is yours already");
            assertThatThrownBy(() -> desk.change("kid", "1111", "allow", "who", "everyone", "what", "folder:" + its)).hasMessageContaining("a folder is given to one person");
            assertThatThrownBy(() -> desk.change("kid", "1111", "allow", "who", "Lee", "what", "folder:" + its, "tokens", "5")).hasMessageContaining("a folder is given whole");
            desk.change("sam", "2468", "allow", "who", "Lee", "what", "folder:" + its); // sam says so of sam's own folder of that name, which is none: it gives nothing of Kim's
            Thread.sleep(3000);
            assertThat(kims("lee").path("shared")).as("the owner of the house cannot give what is Kim's").isEmpty();

            var said = desk.change("kid", "1111", "allow", "who", "Lee", "what", "folder:" + its, "for", "3d");
            assertThat(said.toString()).contains("Lee may read and write Kim's folder " + its);
            soon("Lee is told that it was given, and by which id", () -> kims("lee").path("shared").size() == 1);
            assertThat(kims("lee").path("shared").get(0).path("id").asText()).isEqualTo("abcde-fghij");
            assertThat(kims("lee").path("shared").get(0).path("of").asText()).isEqualTo("Kim");
            assertThat(kims("lee").toString()).as("and not what Kim calls it").doesNotContain("Camera");
            soon("it has come to Lee's device, as Kim has it", () -> Files.exists(theirs.resolve("one.jpg")) && Files.size(theirs.resolve("one.jpg")) == 300_000);
            assertThat(Files.readAllBytes(theirs.resolve("one.jpg"))).isEqualTo(Files.readAllBytes(pictures.resolve("one.jpg")));
            assertThat(kims("lee").path("shared").get(0).path("joined").asBoolean()).isTrue();
            assertThat(kims("lee").path("bytes").asLong()).as("it counts against Kim, and not against Lee").isZero();
            var given = kims().path("folders").get(0).path("given");
            assertThat(given).hasSize(1);
            assertThat(given.get(0).path("name").asText()).isEqualTo("Lee");
            assertThat(Hermod.folders(desk.says("kid", "folders"))).contains("given to Lee until", "hermod stop " + given.get(0).path("id").asText());
            assertThat(Hermod.folders(desk.says("lee", "folders"))).contains("given to you by others", "a folder of Kim, with the id abcde-fghij: a device of yours has it");

            // What Lee adds comes to Kim: whoever has the password changes what is in it.
            Files.write(theirs.resolve("from-lee.jpg"), new byte[120_000]);
            tablet.tell("POST", "/rest/db/scan?folder=abcde-fghij", null);
            soon("what Lee put in it is on Kim's phone", () -> Files.exists(pictures.resolve("from-lee.jpg")) && Files.size(pictures.resolve("from-lee.jpg")) == 120_000);

            // Taken back: nothing new comes to Lee's device. What it has, it keeps.
            desk.change("kid", "1111", "stop", "id", given.get(0).path("id").asText());
            soon("Lee's device is out of it", () -> kims("lee").path("shared").isEmpty() && kims().path("folders").get(0).path("devices").asInt() == 1);
            Files.write(pictures.resolve("after.jpg"), new byte[50_000]);
            phone.tell("POST", "/rest/db/scan?folder=abcde-fghij", null);
            soon("the machine has the new one", () -> kims().path("folders").get(0).path("bytes").asLong() > 470_000);
            Thread.sleep(6000);
            assertThat(theirs.resolve("after.jpg")).doesNotExist();
            assertThat(theirs.resolve("one.jpg")).exists();
        } finally {
            tablet.close();
        }
    }
}
