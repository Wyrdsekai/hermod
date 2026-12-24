package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An asker who asks for it is sent what is written of the answer as it comes, before the answer. Each piece is signed
 * by the machine that was asked, names the request, and has its number: whoever carries messages, or can send to where
 * the answer goes, puts nothing into what somebody reads. Nobody who did not ask is sent any, and the answer is whole
 * either way.
 */
class APieceOfAnAnswerCountsOnlyFromTheMachineThatWritesItAndInItsTurnTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey desk = house.machine("desk");
    private final SigningKey box = house.machine("box");
    private final SigningKey other = house.machine("other");
    private final SigningKey me = house.owner();
    private final Offer offer = Offer.of(Offer.MODEL, "m");

    /** Work that writes its answer in three pieces, and says so to whoever wants to read along. */
    private static TaskExecutor writes() {
        return new TaskExecutor() {
            @Override public boolean handles(String t) { return true; }
            @Override public TaskResult execute(Job j) {
                for (var word : List.of("forty", "-", "two")) j.piece(word);
                j.piece(""); // nothing written is no piece
                return TaskResult.ok(j.request().envelopeId(), "forty-two" + (j.wantsPieces() ? "" : ", whole"));
            }
        };
    }

    private static Task inPieces() { return Task.of("inference.chat", Offer.MODEL, "", Map.of("prompt", "hello", "model", "m", Protocol.PIECES, "yes"), 100); }

    @Test
    void whoever_asks_for_pieces_is_sent_them_signed_and_numbered_before_the_answer_and_nobody_else_is() {
        var door = house.lender(box, offer).door(writes());
        var request = house.request(inPieces(), me, desk, box, offer);
        var sent = new ArrayList<Piece>();
        var answer = door.answer(request, sent::add);
        assertThat(answer.answers(request, house.list, house.clock.now)).isTrue();
        assertThat(answer.output()).as("the answer is whole, whatever was sent before it").isEqualTo("forty-two");
        assertThat(sent).extracting(Piece::text).containsExactly("forty", "-", "two");
        assertThat(sent).extracting(Piece::number).containsExactly(0L, 1L, 2L);
        for (int i = 0; i < sent.size(); i++) assertThat(sent.get(i).continues(request, i, house.list, house.clock.now)).as("piece %d", i).isTrue();

        // A request that does not ask for them is sent none, and the work answers whole as it always did.
        var plain = house.request(TestHouse.chat(), me, desk, box, offer);
        var none = new ArrayList<Piece>();
        assertThat(door.answer(plain, none::add).output()).isEqualTo("forty-two, whole");
        assertThat(none).isEmpty();
        // Nor is a request that was refused, or one where there is no way to send them.
        var stranger = SigningKey.generate();
        assertThat(door.answer(TaskEnvelope.seal(inPieces(), house.id(), stranger.id(), stranger, desk, box.id(), offer.id(), house.clock.now), none::add).admitted()).isFalse();
        assertThat(none).isEmpty();
        assertThat(door.answer(house.request(inPieces(), me, desk, box, offer)).output()).isEqualTo("forty-two, whole");
    }

    @Test
    void a_piece_from_anybody_else_or_changed_or_of_another_request_or_out_of_turn_is_none() {
        var request = house.request(inPieces(), me, desk, box, offer);
        var good = Piece.of(request, box, 0, "forty");
        assertThat(good.continues(request, 0, house.list, house.clock.now)).isTrue();
        // Signed by a stranger, or by another machine of the same house, also under the name of the one that was asked.
        assertThat(Piece.of(request, SigningKey.generate(), 0, "a stranger's").continues(request, 0, house.list, house.clock.now)).isFalse();
        var others = Piece.of(request, other, 0, "another machine's");
        assertThat(others.continues(request, 0, house.list, house.clock.now)).isFalse();
        assertThat(new Piece(others.version(), others.houseId(), others.answersTo(), box.id(), 0, others.text(), others.signature()).continues(request, 0, house.list, house.clock.now)).isFalse();
        // Other words under the same signature, or another number.
        assertThat(new Piece(good.version(), good.houseId(), good.answersTo(), good.machineId(), 0, "fifty", good.signature()).continues(request, 0, house.list, house.clock.now)).isFalse();
        assertThat(new Piece(good.version(), good.houseId(), good.answersTo(), good.machineId(), 1, "forty", good.signature()).continues(request, 1, house.list, house.clock.now)).isFalse();
        // A piece of the answer to something else that the same machine was asked, even by the same person.
        var another = house.request(inPieces(), me, desk, box, offer);
        assertThat(Piece.of(another, box, 0, "forty").continues(request, 0, house.list, house.clock.now)).isFalse();
        // Its own piece, and not the next one: one twice, or one after a gap.
        assertThat(good.continues(request, 1, house.list, house.clock.now)).isFalse();
        assertThat(Piece.of(request, box, 2, "two").continues(request, 1, house.list, house.clock.now)).isFalse();
        // A machine that the house put out writes nothing that counts.
        house.revoke(RecordBody.MACHINE, box.id());
        assertThat(good.continues(request, 0, house.list, house.clock.now)).isFalse();
    }

    @Test
    void through_the_house_the_pieces_reach_the_asker_in_order_and_the_whole_after_them() {
        var table = new OfferTable(house.list);
        table.hear(house.announcement(box, offer), house.clock.now);
        house.clock.pass(java.time.Duration.ofMillis(1));
        var door = house.lender(box, offer).door(writes());
        var read = new ArrayList<String>();
        var mesh = new Mesh(house.list, new DefaultRouter(table, house.clock), id -> door,
            (t, to) -> TaskEnvelope.seal(t, house.id(), me.id(), me, desk, to.machineId(), to.offer().id(), house.clock.now), house.clock);
        var whole = mesh.submit(inPieces(), read::add);
        assertThat(read).containsExactly("forty", "-", "two");
        assertThat(whole.output()).isEqualTo("forty-two");
        // Without the word in the request no pieces are asked for, whoever would listen; and with it, but nobody listening, neither.
        read.clear();
        assertThat(mesh.submit(TestHouse.chat(), read::add).output()).isEqualTo("forty-two, whole");
        assertThat(mesh.submit(inPieces()).output()).isEqualTo("forty-two, whole");
        assertThat(read).isEmpty();
        // A way to a door that carries no pieces answers whole.
        Mesh.Door plain = e -> new Mesh.Answered(door.answer(e));
        var plainMesh = new Mesh(house.list, new DefaultRouter(table, house.clock), id -> plain,
            (t, to) -> TaskEnvelope.seal(t, house.id(), me.id(), me, desk, to.machineId(), to.offer().id(), house.clock.now), house.clock);
        assertThat(plainMesh.submit(inPieces(), read::add).output()).isEqualTo("forty-two, whole");
        assertThat(read).isEmpty();
    }

    @Test
    void work_that_was_stopped_hands_no_more_pieces_on() {
        var sent = new ArrayList<String>();
        var job = new Job(house.request(inPieces(), me, desk, box, offer), offer, sent::add);
        job.piece("forty");
        job.stop("cancelled");
        job.piece("-two");
        assertThat(sent).containsExactly("forty");
        assertThat(new Job(house.request(TestHouse.chat(), me, desk, box, offer), offer).wantsPieces()).isFalse();
    }
}
