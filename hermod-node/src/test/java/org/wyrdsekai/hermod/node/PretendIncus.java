package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

/**
 * A program in the place of Incus, for tests: it remembers in files what it was told, and answers as Incus does. What
 * the real one makes of the same words is tried on a real machine.
 */
final class PretendIncus implements AutoCloseable {

    private static final String SCRIPT = """
        #!/bin/sh
        D=%s
        echo "$*" >> "$D/said"
        [ ! -f "$D/fails" ] || case " $* " in *" $(cat "$D/fails") "*) echo "Error: it was told to fail" >&2; exit 1 ;; esac
        case "$1" in
          version) echo "Client version: 6.0.5"; echo "Server version: $(cat "$D/version")" ;;
          list)
            printf '['; sep=""
            for f in "$D"/rooms/*; do
              [ -e "$f" ] || continue
              devs=""
              for d in "$f"/devices/*; do [ -e "$d" ] || continue; devs="$devs,\\"$(basename "$d")\\":{\\"type\\":\\"gpu\\",\\"pci\\":\\"$(cat "$d")\\"}"; done
              printf '%%s{"name":"%%s","status":"%%s","expanded_devices":{"eth0":{"type":"nic"},"root":{"type":"disk"}%%s}}' "$sep" "$(basename "$f")" "$(cat "$f/status")" "$devs"
              sep=","
            done
            printf ']' ;;
          launch) mkdir -p "$D/rooms/$3/devices"; echo Running > "$D/rooms/$3/status" ;;
          exec) [ -d "$D/rooms/$2" ] || exit 1; case "$*" in *authorized_keys*) cat > "$D/rooms/$2/key" ;; *ssh_host_ed25519_key.pub*) echo "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIRoomsOwnKeyRoomsOwnKeyRoomsOwnKeyRoomsOwnKey0 root@room" ;; esac ;;
          config) if [ "$3" = add ]; then echo "${7#pci=}" > "$D/rooms/$4/devices/$5"; else rm -f "$D/rooms/$4/devices/$5"; fi ;;
          start) echo Running > "$D/rooms/$2/status" ;;
          stop) echo Stopped > "$D/rooms/$2/status" ;;
          delete) rm -rf "$D/rooms/$2" ;;
        esac
        """;

    final Path dir;
    private final Path before = Incus.program;
    private final Nvidia.Run asked = Incus.cards;

    PretendIncus(Path dir) throws IOException {
        this.dir = dir;
        Files.createDirectories(dir.resolve("rooms"));
        Files.writeString(dir.resolve("version"), "6.0.5");
        Files.writeString(dir.resolve("said"), "");
        var script = dir.resolve("incus");
        Files.writeString(script, SCRIPT.formatted(dir));
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        Incus.program = script;
        Incus.cards = c -> "GPU-1, 00000000:01:00.0\nGPU-2, 00000000:02:00.0\n";
    }

    static boolean can() { return Files.isExecutable(Path.of("/bin/sh")); }

    /** Everything that it was told, a line each. */
    List<String> said() throws IOException { return Files.readAllLines(dir.resolve("said")); }

    void forget() throws IOException { Files.writeString(dir.resolve("said"), ""); }

    boolean runs(String name) throws IOException { return Files.readString(dir.resolve("rooms").resolve(name).resolve("status")).strip().equals("Running"); }

    boolean has(String name) { return Files.isDirectory(dir.resolve("rooms").resolve(name)); }

    /** The places of the cards that are in a room. */
    List<String> cards(String name) throws IOException {
        try (var s = Files.list(dir.resolve("rooms").resolve(name).resolve("devices"))) {
            return s.map(p -> { try { return Files.readString(p).strip(); } catch (IOException e) { return "?"; } }).sorted().toList();
        }
    }

    String key(String name) throws IOException { return Files.readString(dir.resolve("rooms").resolve(name).resolve("key")).strip(); }

    /** From now on whatever it is told that has this word in it fails; null for nothing. */
    void fails(String word) throws IOException {
        if (word == null) Files.deleteIfExists(dir.resolve("fails")); else Files.writeString(dir.resolve("fails"), word);
    }

    @Override public void close() {
        Incus.program = before;
        Incus.cards = asked;
    }
}
