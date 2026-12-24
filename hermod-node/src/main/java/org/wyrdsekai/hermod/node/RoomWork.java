package org.wyrdsekai.hermod.node;

import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.TaskExecutor;

import java.io.IOException;
import java.util.Map;

/**
 * What the door of a machine that gives rooms does for somebody: it opens theirs, stops it or takes it away, and says
 * how to come in. An offer of kind {@code service} named {@code rooms}; whoever may use it may have a room.
 */
final class RoomWork implements TaskExecutor {

    static final String WHAT = "rooms";
    static final String ROOM = "hermod.room";

    /** Somebody's room: what they say of it, and how it is. It answers in JSON, or says why not. */
    interface Given { String room(String personId, Map<String, String> said) throws IOException; }

    private final Given given;

    RoomWork(Given given) { this.given = given; }

    @Override
    public boolean handles(String taskType) { return taskType.equals(ROOM); }

    @Override
    public TaskResult execute(Job j) {
        var e = j.request();
        try {
            return TaskResult.ok(e.envelopeId(), given.room(e.personId(), e.params()), 0);
        } catch (IllegalArgumentException wrong) {
            return TaskResult.fail(e.envelopeId(), wrong.getMessage());
        } catch (IOException wrong) {
            return TaskResult.fail(e.envelopeId(), "the rooms of this machine cannot be looked after now");
        }
    }
}
