package org.wyrdsekai.hermod.node;

import io.nats.client.Nats;
import org.wyrdsekai.hermod.DefaultRouter;
import org.wyrdsekai.hermod.Mesh;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.OfferTable;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.Task;
import org.wyrdsekai.hermod.TaskEnvelope;
import org.wyrdsekai.hermod.nats.HermodService;
import org.wyrdsekai.hermod.nats.NatsDoors;
import org.wyrdsekai.hermod.nats.NatsGossip;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * A small program that lends one model endpoint to the machines of a house, and can ask them for work.
 *
 * <pre>
 * hermod-node trial-house &lt;dir&gt; &lt;machine&gt;...
 * hermod-node run &lt;natsUrl&gt; &lt;machineDir&gt; &lt;inferenceUrl&gt; &lt;model&gt;
 * hermod-node ask &lt;natsUrl&gt; &lt;machineDir&gt; &lt;model&gt; &lt;prompt&gt;
 * </pre>
 */
public final class HermodNodeMain {

    private static final Duration PATIENCE = Duration.ofSeconds(150);

    private HermodNodeMain() {}

    /**
     * Run one of the commands.
     *
     * @param args see above
     * @throws Exception if it fails in a way that nothing sensible can be said about
     */
    public static void main(String[] args) throws Exception {
        try {
            var command = args.length == 0 ? "" : args[0];
            if (command.equals("trial-house") && args.length >= 3) {
                TrialHouse.create(Path.of(args[1]), Arrays.asList(args).subList(2, args.length), Clock.systemUTC().instant());
                System.out.println("made a trial house in " + args[1] + "; it lasts a week");
            } else if (command.equals("run") && args.length == 5) {
                run(args[1], new MachineDirectory(Path.of(args[2])), args[3], args[4]);
            } else if (command.equals("ask") && args.length == 5) {
                System.exit(ask(args[1], new MachineDirectory(Path.of(args[2])), args[3], args[4]) ? 0 : 1);
            } else {
                System.err.println("""
                    usage: hermod-node trial-house <dir> <machine>...
                           hermod-node run <natsUrl> <machineDir> <inferenceUrl> <model>
                           hermod-node ask <natsUrl> <machineDir> <model> <prompt>""");
                System.exit(2);
            }
        } catch (IOException e) {
            System.err.println("hermod-node: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void run(String natsUrl, MachineDirectory files, String inferenceUrl, String model) throws Exception {
        var clock = Clock.systemUTC();
        var list = files.houseList(clock.instant()); // first: a directory of no house gets no key
        var key = files.machineKey();
        var nats = Nats.connect(natsUrl);
        var service = new HermodService(new NatsGossip(nats, list.houseId()), list, key, list.houseId(), List.of(files.offer(Offer.MODEL, model)),
            new OpenAiChatExecutor(inferenceUrl, Duration.ofSeconds(120)), files.ledger(clock.instant()), clock);
        var doors = new NatsDoors(nats, list, key, clock, PATIENCE);
        service.remoteDoors(doors);
        doors.serve(service.door());
        service.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            service.close();
            try { nats.flush(Duration.ofSeconds(1)); } catch (Exception e) { /* the others will notice in ninety seconds */ }
        }));
        System.out.println("lending '" + model + "' as " + key.id() + " through " + natsUrl + ". Takes requests in half a minute. Ctrl-C to stop.");
        Thread.currentThread().join();
    }

    private static boolean ask(String natsUrl, MachineDirectory files, String model, String prompt) throws Exception {
        var clock = Clock.systemUTC();
        var list = files.houseList(clock.instant());
        var key = files.machineKey();
        var person = files.personKey();
        var personId = list.records(clock.instant()).stream().filter(r -> r.type().equals("person")).map(r -> list.person(r.id(), clock.instant()))
            .filter(p -> p.good() && list.keyOf(p.record().id(), person.id(), clock.instant()).isPresent()).map(p -> p.record().id()).findFirst()
            .orElseThrow(() -> new IOException("the person key here belongs to nobody in the house list"));
        // No service and no announcement: a program that lends from this same directory may be running, and speaks for it.
        try (var nats = Nats.connect(natsUrl)) {
            var table = new OfferTable(list);
            table.attach(new NatsGossip(nats, list.houseId()), clock);
            var router = new DefaultRouter(table, clock, l -> list.may(personId, l.thing(), RecordBody.Grant.USE, clock.instant()));
            var task = Task.of(OpenAiChatExecutor.TASK_TYPE, Offer.MODEL, model, Map.of("prompt", prompt), 512);
            System.err.println("waiting to hear who offers '" + model + "' ...");
            for (int i = 0; i < 70 && router.candidates(task).isEmpty(); i++) Thread.sleep(500);
            var mesh = new Mesh(list, router, new NatsDoors(nats, list, key, clock, PATIENCE), (t, to) -> TaskEnvelope.seal(t, list.houseId(), personId,
                person, key, to.machineId(), to.offer().id(), clock.instant()), clock);
            var result = mesh.submit(task);
            if (result.ok()) System.out.println(result.output());
            else System.err.println("no: " + result.error());
            return result.ok();
        }
    }
}
