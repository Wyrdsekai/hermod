package org.wyrdsekai.hermod.node;

import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.TaskExecutor;

/**
 * What the other machines ask of the one with the page: to keep a place for a phone that is about to scan a QR code, and
 * whether it has answered. An offer of kind {@code service} named {@code page}, which everybody in a new house may use.
 */
final class PageWork implements TaskExecutor {

    static final String WHAT = "page";
    static final String OPEN = "hermod.pair.open";
    static final String LOOK = "hermod.pair.look";
    /** The pairing is done with: its place is free for the next one of whoever opened it. */
    static final String DONE = "hermod.pair.done";

    private final Pairings pairings;
    private final Home.ServedPage page;
    private final java.util.function.Function<String, byte[]> authorityAt;

    /**
     * @param page        nothing at a machine that serves none: there a code to confirm by waits for somebody who types it
     * @param authorityAt for one of the page's addresses, the authority that the house made for it; nothing where the
     *                    page is served there under a certificate that is not the house's own
     */
    PageWork(Pairings pairings, Home.ServedPage page, java.util.function.Function<String, byte[]> authorityAt) {
        this.pairings = pairings;
        this.page = page;
        this.authorityAt = authorityAt;
    }

    /** By what a phone knows the house at first sight: it goes into the link with the code. Empty where there is none. */
    private String print(String at) {
        var der = authorityAt.apply(at);
        return der == null ? "" : Pairings.print(der);
    }

    @Override
    public boolean handles(String taskType) { return taskType.equals(OPEN) || taskType.equals(LOOK) || taskType.equals(DONE); }

    @Override
    public TaskResult execute(Job j) {
        var e = j.request();
        var id = e.params().getOrDefault("id", "");
        try {
            var o = LocalSocket.JSON.createObjectNode();
            if (e.taskType().equals(OPEN)) {
                // What is typed waits at every machine, and what is brought to the page only at the page.
                if (page == null != e.params().getOrDefault("kind", "").equals("type")) throw new IllegalArgumentException(page == null ? "that is asked of the page" : "that is not asked of the page");
                pairings.open(id, e.personId(), e.params().getOrDefault("kind", ""), e.params().getOrDefault("name", ""));
                if (page == null) return TaskResult.ok(e.envelopeId(), "{}", 0);
                var at = page.addresses();
                o.put("url", page.url()).put("outside", page.outside()).put("print", print(at.get(0))).put("outsidePrint", print(at.get(at.size() - 1)));
            } else if (e.taskType().equals(DONE)) {
                pairings.close(id, e.personId(), e.params().getOrDefault("key", ""));
            } else {
                var s = pairings.slot(id);
                if (s == null || !s.personId().equals(e.personId())) throw new IllegalArgumentException("that QR code is good no more; show a new one");
                Pairings.write(o, s);
            }
            return TaskResult.ok(e.envelopeId(), o.toString(), 0);
        } catch (IllegalArgumentException wrong) {
            return TaskResult.fail(e.envelopeId(), wrong.getMessage());
        }
    }
}
