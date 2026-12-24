package org.wyrdsekai.hermod.node;

import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.Limit;
import org.wyrdsekai.hermod.TaskExecutor;

import java.util.function.Supplier;

/**
 * What the door of a machine that lends space does for somebody: it gives them a pass to their own place, and takes word
 * of which devices are theirs, for the folders that those carry here. The bytes do not come through the door, and how
 * many there may be is counted where they arrive.
 */
final class SpaceWork implements TaskExecutor {

    static final String OPEN = "hermod.keep.open";
    static final String FOLDERS = "hermod.folders";

    /** Where the space is, for whoever was let in. */
    interface Way { String to(String personId, boolean writes, boolean removes); }

    /** Somebody's folders: what they say of them, and how they are. It answers in JSON, or says why not. */
    interface Carried { String folders(String personId, java.util.Map<String, String> said) throws java.io.IOException; }

    private final Supplier<Way> way;
    private final Carried carried;

    SpaceWork(Supplier<Way> way, Carried carried) {
        this.way = way;
        this.carried = carried;
    }

    @Override
    public boolean handles(String taskType) { return taskType.equals(OPEN) || taskType.equals(FOLDERS); }

    @Override
    public boolean counts(String unit) { return unit.equals(Limit.BYTES); }

    @Override
    public TaskResult execute(Job j) {
        var e = j.request();
        if (e.taskType().equals(FOLDERS)) {
            try {
                return TaskResult.ok(e.envelopeId(), carried.folders(e.personId(), e.params()), 0);
            } catch (IllegalArgumentException wrong) {
                return TaskResult.fail(e.envelopeId(), wrong.getMessage());
            } catch (java.io.IOException wrong) {
                return TaskResult.fail(e.envelopeId(), "the folders cannot be looked after now");
            }
        }
        var w = way.get();
        if (w == null) return TaskResult.notBegun(e.envelopeId(), "its disk is not there now");
        return TaskResult.ok(e.envelopeId(), w.to(e.personId(), true, e.params().containsKey("removes")), 0);
    }
}
