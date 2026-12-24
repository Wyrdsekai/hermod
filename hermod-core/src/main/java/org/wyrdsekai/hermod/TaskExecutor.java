package org.wyrdsekai.hermod;

/** What runs an admitted task on this machine. Hermod defines the seam; a program binds it to whatever does the work. */
public interface TaskExecutor {

    /**
     * How a task went.
     *
     * @param id         the request or task this is the result of
     * @param ok         whether it succeeded
     * @param output     the result, when it did
     * @param error      what went wrong, when it did not
     * @param tokens     how many tokens it used, read and written; -1 when that is not known, and then it counts with its
     *                   whole budget
     */
    record TaskResult(String id, boolean ok, String output, String error, long tokens) {
        /**
         * It ran.
         *
         * @param id  the id of the request or task
         * @param out the result
         * @return a successful result
         */
        public static TaskResult ok(String id, String out) { return new TaskResult(id, true, out, "", -1); }
        /**
         * It ran, and this is what it used.
         *
         * @param id     the id of the request or task
         * @param out    the result
         * @param tokens how many tokens it read and wrote
         * @return a successful result
         */
        public static TaskResult ok(String id, String out, long tokens) { return new TaskResult(id, true, out, "", tokens); }
        /**
         * It did not.
         *
         * @param id  the id of the request or task
         * @param err what went wrong
         * @return a failed result
         */
        public static TaskResult fail(String id, String err) { return new TaskResult(id, false, "", err, -1); }
        /**
         * It did not even begin, and used nothing.
         *
         * @param id  the id of the request or task
         * @param err what went wrong
         * @return a failed result that counts against nobody
         */
        public static TaskResult notBegun(String id, String err) { return new TaskResult(id, false, "", err, 0); }
    }

    /**
     * Whether this executor knows how to run a kind of task.
     *
     * @param taskType the task type from a request
     * @return true if it can run it
     */
    boolean handles(String taskType);

    /**
     * Whether whatever does the work counts a limit itself, so that the door need not: bytes that are kept are counted
     * for as long as they are kept, and not for each request.
     *
     * @param unit the unit of a limit, such as {@link Limit#BYTES}
     * @return true if it does; a door gives no room under a limit that nobody counts
     */
    default boolean counts(String unit) { return false; }

    /**
     * Run an admitted task.
     *
     * @param job the request, the offer it was admitted for, and a way to hear that it was cancelled
     * @return the result, good or not
     */
    TaskResult execute(Job job);
}
