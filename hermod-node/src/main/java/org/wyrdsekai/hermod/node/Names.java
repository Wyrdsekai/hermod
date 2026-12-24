package org.wyrdsekai.hermod.node;

import java.lang.Character.UnicodeScript;
import java.text.Normalizer;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Names of people as they are typed, given and shown. A record of the house's list may say any name; what is given here is
 * only one that whoever reads it can read for certain, and that nothing else can be meant by.
 */
final class Names {

    /**
     * Before the digits of an id, wherever digits are typed, handed on or shown to be copied. A colon is in no name that is
     * given here; and what begins so is never looked up as a name, also where somebody has it for one.
     */
    static final String DIGITS = "id:";
    private static final Pattern SOME_DIGITS = Pattern.compile("id:([0-9a-f]{6,64})");
    static final int LONGEST = 64;

    /** The alphabets of which a name may be. Not those that hold copies of Latin letters, such as Lisu, Cherokee and Coptic. */
    private static final Set<UnicodeScript> ALPHABETS = EnumSet.of(UnicodeScript.LATIN, UnicodeScript.GREEK, UnicodeScript.CYRILLIC, UnicodeScript.ARMENIAN, UnicodeScript.GEORGIAN, UnicodeScript.HEBREW, UnicodeScript.ARABIC,
        UnicodeScript.DEVANAGARI, UnicodeScript.BENGALI, UnicodeScript.GURMUKHI, UnicodeScript.GUJARATI, UnicodeScript.ORIYA, UnicodeScript.TAMIL, UnicodeScript.TELUGU, UnicodeScript.KANNADA, UnicodeScript.MALAYALAM, UnicodeScript.SINHALA,
        UnicodeScript.THAI, UnicodeScript.LAO, UnicodeScript.KHMER, UnicodeScript.MYANMAR, UnicodeScript.TIBETAN, UnicodeScript.ETHIOPIC, UnicodeScript.HANGUL, UnicodeScript.HAN, UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA);
    /** Those that are written together. */
    private static final List<Set<UnicodeScript>> TOGETHER = List.of(EnumSet.of(UnicodeScript.HAN, UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA), EnumSet.of(UnicodeScript.HAN, UnicodeScript.HANGUL));

    /** Letters that are one letter where they are written, though Unicode can take them for two: of Thai, Lao and Armenian. */
    private static final String WHOLE = "\u0E33\u0EB3\u0EDC\u0EDD\u0587";
    /** The letter of Hawaiian that looks like an apostrophe. A name can begin with it, and is not made of it alone. */
    private static final int OKINA = 0x2BB;
    /** Marks that stand by themselves on a Latin letter where there is no letter with the mark in one piece: Yoruba, Akan and Ewe need them. */
    private static final String ON_LATIN = "\u0300\u0301\u0302\u0303\u0304\u0308\u030C\u0323";
    /** Alphabets in which a sign that is not seen joins two letters or parts them, and the word is written otherwise without it. */
    private static final Set<UnicodeScript> JOINED = EnumSet.of(UnicodeScript.ARABIC, UnicodeScript.DEVANAGARI, UnicodeScript.BENGALI, UnicodeScript.GURMUKHI, UnicodeScript.GUJARATI, UnicodeScript.ORIYA, UnicodeScript.TAMIL,
        UnicodeScript.TELUGU, UnicodeScript.KANNADA, UnicodeScript.MALAYALAM, UnicodeScript.SINHALA);

    private Names() {}

    /** A name as it was typed, with each letter and its marks in one piece where there is such a piece: keyboards differ in that, and nobody sees it. */
    static String typed(String name) { return whole(name.strip()); }

    /** Thai and Lao write one vowel in one piece or in two that look the same, with the sign for the tone before, between or behind them. Unicode does not take the two for one. */
    private static String whole(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFC)
            .replaceAll("\u0E4D([\u0E48-\u0E4B]?)\u0E32", "$1\u0E33").replaceAll("\u0E33([\u0E48-\u0E4B])", "$1\u0E33")
            .replaceAll("\u0ECD([\u0EC8-\u0ECB]?)\u0EB2", "$1\u0EB3").replaceAll("\u0EB3([\u0EC8-\u0ECB])", "$1\u0EB3");
    }

    /** The digits that were typed as digits, or nothing where something else was. */
    static String digits(String typed) {
        var m = SOME_DIGITS.matcher(typed.strip().toLowerCase(Locale.ROOT));
        return m.matches() ? m.group(1) : "";
    }

    /** Whether somebody is meant by what was typed: by the digits of their id where it is written as digits, else by their name. */
    static boolean isMeant(String typed, String id, String name) {
        if (typed.strip().toLowerCase(Locale.ROOT).startsWith(DIGITS)) return !digits(typed).isEmpty() && id.startsWith(digits(typed));
        return whole(name).equalsIgnoreCase(whole(typed));
    }

    /** A name as it can be shown: a sign that moves the cursor, turns the direction of writing, or is not seen, is no part of anybody's name. */
    static String plain(String name) {
        var all = name.codePoints().toArray();
        var out = new StringBuilder();
        for (int i = 0; i < all.length; i++) if (joins(all, i) || !Character.toString(all[i]).matches("\\p{C}")) out.appendCodePoint(all[i]);
        return out.toString();
    }

    /** Whether this is one of the two signs that are not seen, and stands between two letters of an alphabet that needs it there. */
    private static boolean joins(int[] all, int i) {
        if (all[i] != 0x200C && all[i] != 0x200D || i == 0 || i + 1 == all.length || !Character.isLetter(all[i + 1])) return false;
        var of = UnicodeScript.of(all[i + 1]);
        if (!JOINED.contains(of) || UnicodeScript.of(all[i - 1]) != of) return false;
        return of == UnicodeScript.ARABIC ? all[i] == 0x200C && Character.isLetter(all[i - 1]) : Character.isLetter(all[i - 1]) || isMark(all[i - 1]);
    }

    /**
     * Why somebody cannot be given this name; empty where they can. It is of one alphabet and of its ordinary letters, with
     * digits, and a space, a dot, a hyphen, an apostrophe or an underline between them. Whoever reads it then reads what is
     * there, as far as that can be said of any name. What was typed is brought into its usual form first ({@link #typed}).
     */
    static String problem(String name) {
        if (name.isBlank()) return "a name has a letter or a digit in it";
        if (name.codePointCount(0, name.length()) > LONGEST) return "a name has at most " + LONGEST + " letters";
        if (name.equalsIgnoreCase("everyone")) return "'everyone' means everybody in the house, and is no name for one of them";
        if (name.matches("[0-9A-Fa-f]{6,}")) return "'" + name + "' could be read as the digits by which the house knows somebody";
        if (!whole(name).equals(name)) return UNUSUAL;
        var alphabets = EnumSet.noneOf(UnicodeScript.class);
        boolean some = false, okina = false;
        int before = ' ', letter = ' ', marks = 0;
        var on = new java.util.HashSet<Integer>(); // the marks on the letter before: one that is written twice lies upon itself, and is not seen
        var all = name.codePoints().toArray();
        for (int i = 0; i < all.length; i++) {
            int c = all[i];
            if (c == OKINA) {
                if (c == before) return TWICE;
                okina = true;
            } else if (Character.isLetter(c) || c == 0x30FC) {
                if (isUnusual(c)) return UNUSUAL;
                if (c != 0x30FC) alphabets.add(UnicodeScript.of(c)); // the long vowel of Japanese is of none
                if (!isOrdinary(c)) return ODD;
                some = true;
                letter = c;
                marks = 0;
                on.clear();
            } else if (c >= '0' && c <= '9') {
                some = true;
                letter = ' ';
            } else if (isMark(c)) {
                if (isUnusual(c)) return UNUSUAL;
                if (!some || !on.add(c)) return ODD;
                alphabets.add(UnicodeScript.of(c));
            } else if (isMarkOn(letter, c)) {
                if (++marks > 2 || !on.add(c)) return ODD;
            } else if (" .-'\u2019_".indexOf(c) >= 0) {
                if (!some || c == before) return TWICE;
                letter = ' ';
            } else if (!joins(all, i)) return ODD;
            before = c;
        }
        if (!some) return "a name has a letter or a digit in it";
        if (before == ' ') return "a name does not end with a space";
        if (okina && !alphabets.equals(EnumSet.of(UnicodeScript.LATIN))) return ODD;
        if (!ALPHABETS.containsAll(alphabets) || alphabets.size() > 1 && TOGETHER.stream().noneMatch(t -> t.containsAll(alphabets))) return "a name is of the letters of one alphabet, so that none of them is taken for one of another";
        return "";
    }

    private static final String ODD = "a name has letters and digits, and a space, a dot, a hyphen or an apostrophe between them";
    private static final String TWICE = "a name begins with a letter or a digit, and has no two signs of one kind side by side";
    private static final String UNUSUAL = "that name is written with letters of an unusual form, and others would read another name; type it anew";

    /**
     * Whether a letter is another way to write others: bold, wide or raised ones, the forms that Arabic letters take in a word,
     * and of the ordinary Latin ones ª º ĳ ŀ ŉ ſ and pairs such as ǆ. No keyboard needs them for a name.
     */
    private static boolean isUnusual(int c) { return WHOLE.indexOf(c) < 0 && !Normalizer.normalize(Character.toString(c), Normalizer.Form.NFKC).equals(Character.toString(c)); }

    /** A vowel or the like that belongs to one alphabet, and is written on or beside its letters. */
    private static boolean isMark(int c) {
        int type = Character.getType(c);
        return (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK) && UnicodeScript.of(c) != UnicodeScript.INHERITED;
    }

    /** A mark that Unicode counts to no alphabet, on a letter that takes it: an accent on a Latin one, a short vowel or a doubling on an Arabic one. */
    private static boolean isMarkOn(int letter, int c) {
        return UnicodeScript.of(letter) == UnicodeScript.LATIN && ON_LATIN.indexOf(c) >= 0 || UnicodeScript.of(letter) == UnicodeScript.ARABIC && c >= 0x64B && c <= 0x652;
    }

    private static boolean isOrdinary(int c) {
        return switch (UnicodeScript.of(c)) {
            // Beyond the first blocks only the small letter of a capital that is in them: ə of Ə, ɔ of Ɔ, ɓ of Ɓ.
            case LATIN -> c <= 0x24F && !(c >= 0x1C0 && c <= 0x1C3) || c >= 0x1E00 && c <= 0x1EFF || Character.toUpperCase(c) != c && Character.toUpperCase(c) <= 0x24F;
            case GREEK -> c >= 0x386 && c <= 0x3CE || c >= 0x1F00 && c <= 0x1FFF;
            case CYRILLIC -> c >= 0x400 && c <= 0x52F;
            case HANGUL -> c >= 0xAC00 && c <= 0xD7A3; // whole syllables
            case COMMON -> c == 0x30FC;
            default -> true;
        };
    }
}
