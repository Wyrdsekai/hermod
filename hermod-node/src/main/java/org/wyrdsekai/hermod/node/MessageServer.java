package org.wyrdsekai.hermod.node;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.nats.Carriers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Runs the message server of a carrier, nats-server, as a child of this program, with settings written from the house
 * list. If it dies it is started again. When the list changes, {@link #update} tells it. Where a carrier has further
 * addresses (such as its address in Tailscale), each gets a {@link Forwarder} piping raw TLS bytes straight to the
 * primary address where {@code nats-server} listens.
 */
public final class MessageServer implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(MessageServer.class);
    private static final Duration BEFORE_ANOTHER_TRY = Duration.ofSeconds(2);

    private final Path program;
    private final Path dir;
    private final HouseList list;
    private final String machineId;
    private final ServerCertificate certificate;
    private final Clock clock;
    private final Map<String, Forwarder> forwarders = new LinkedHashMap<>();
    private Process running;
    private String settings = "";
    private String peers = "";
    private boolean wanted;

    private static final boolean WINDOWS = System.getProperty("os.name", "").startsWith("Windows");
    /** The line of nats-server that the settings written here were tried with. */
    static final String VERSION = "v2.15.";
    private boolean asked;

    /**
     * The message server of one carrier.
     *
     * @param program     nats-server
     * @param dir         where its settings are kept
     * @param list        the house list
     * @param machineId   this machine
     * @param certificate its certificate
     * @param clock       this machine's clock
     */
    public MessageServer(Path program, Path dir, HouseList list, String machineId, ServerCertificate certificate, Clock clock) {
        this.program = program;
        this.dir = dir;
        this.list = list;
        this.machineId = machineId;
        this.certificate = certificate;
        this.clock = clock;
    }

    /**
     * Bring the server in line with the house list: start it, tell it what changed, or stop it when this machine is no
     * carrier any more.
     *
     * @throws IOException if the settings cannot be written or the server does not start
     */
    public synchronized void update() throws IOException {
        var now = clock.instant();
        var self = list.machine(machineId, now);
        if (!self.good() || !self.body().carries()) {
            stop();
            return;
        }
        wanted = true;
        var file = dir.resolve("nats-server.conf");
        var peersFile = dir.resolve("carriers.crt");
        var newPeers = Carriers.certificates(list, now);
        var newSettings = Carriers.serverSettings(list, machineId, written(certificate.certificate()), written(certificate.key()), written(peersFile), now);
        boolean alive = running != null && running.isAlive();
        if (!alive || !newSettings.equals(settings) || !newPeers.equals(peers)) {
            boolean others = !newPeers.equals(peers); // a carrier that was let go would keep the connection it has, unless all begin anew
            Files.createDirectories(dir);
            Files.writeString(peersFile, newPeers);
            Files.writeString(file, newSettings);
            settings = newSettings;
            peers = newPeers;
            if (!alive || others || !tell("reload=" + running.pid())) {
                kill();
                start(file);
            }
        }
        syncForwarders(self.body().carrierAt());
    }

    private void syncForwarders(List<String> addresses) {
        var primary = addresses.get(0);
        var wantedExtras = new LinkedHashMap<String, String>();
        for (int i = 1; i < addresses.size(); i++) wantedExtras.put(addresses.get(i), primary);
        forwarders.entrySet().removeIf(e -> {
            if (primary.equals(e.getValue().targetAddress()) && wantedExtras.containsKey(e.getKey())) return false;
            e.getValue().close();
            return true;
        });
        for (var extra : wantedExtras.keySet()) {
            forwarders.computeIfAbsent(extra, a -> new Forwarder(a, primary));
        }
    }

    /** A path as the settings take it on every system: a backslash would begin something else there. */
    private static String written(Path file) { return file.toString().replace('\\', '/'); }

    private boolean tell(String signal) throws IOException {
        if (WINDOWS) return false; // there it can only be told as a service of Windows, which this one is not: it is started anew
        var p = new ProcessBuilder(program.toString(), "--signal", signal).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            return p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void start(Path file) throws IOException {
        if (!asked) {
            Parts.heldTo(program, "nats-server: " + VERSION, "./scripts/fetch-nats-server.sh, and then hermod install once more", "--version");
            asked = true;
        }
        var p = new ProcessBuilder(List.of(program.toString(), "-c", file.toString())).inheritIO().start();
        running = p;
        p.onExit().thenRun(() -> again(p));
    }

    private void again(Process ended) {
        try {
            Thread.sleep(BEFORE_ANOTHER_TRY.toMillis());
            synchronized (this) {
                if (!wanted || running != ended) return; // it was meant to stop
                log.warn("hermod: the message server stopped with {}, and is started again", ended.exitValue());
                update();
            }
        } catch (IOException e) {
            log.warn("hermod: the message server does not start: {}", e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void kill() {
        var p = running;
        running = null;
        if (p == null) return;
        p.destroy();
        try {
            if (!p.waitFor(10, TimeUnit.SECONDS)) p.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    private void stop() {
        wanted = false;
        forwarders.values().forEach(Forwarder::close);
        forwarders.clear();
        kill();
    }

    /**
     * Whether it runs.
     *
     * @return true if the server's process is there
     */
    public synchronized boolean isRunning() { return running != null && running.isAlive(); }

    @Override
    public synchronized void close() { stop(); }
}
