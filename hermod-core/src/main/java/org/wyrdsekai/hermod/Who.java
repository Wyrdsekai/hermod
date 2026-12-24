package org.wyrdsekai.hermod;

/** Whom a grant is for. */
public sealed interface Who {

    /**
     * One person, with any of their keys. Nobody reads an id, so it says besides what whoever signs it read them to be
     * called: it is for nobody while the house calls them otherwise ({@link NameKey}). Whoever shows somebody a false name
     * beside a true id gets a signature that is good for nothing.
     *
     * @param id     the person
     * @param called what its signer read them to be called
     */
    record Person(String id, String called) implements Who {
        /** Checks the id, and that the name is one. */
        public Person {
            Protocol.needKeyId(id, "who");
            Protocol.needCalled(called);
        }
        @Override public String toString() { return "person " + id; }
    }

    /**
     * The members of a group.
     *
     * @param name the group
     */
    record Group(GroupName name) implements Who {
        @Override public String toString() { return "group " + name; }
    }

    /** Everybody who counts in the house, guests and programs too. */
    record Everyone() implements Who {
        @Override public String toString() { return "everyone"; }
    }

    /**
     * Read it.
     *
     * @param text   as {@code toString} writes it
     * @param called what a person is called in it; empty for a group and for everyone
     * @return whom it names
     * @throws IllegalArgumentException if it names nobody
     */
    static Who parse(String text, String called) {
        if (!called.isEmpty() && !text.startsWith("person ")) throw new IllegalArgumentException("only one person is called something");
        if (text.equals("everyone")) return new Everyone();
        if (text.startsWith("person ")) return new Person(text.substring(7), called);
        if (text.startsWith("group ")) return new Group(GroupName.parse(text.substring(6)));
        throw new IllegalArgumentException("'who' names nobody");
    }
}
