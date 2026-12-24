package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** PROTOCOL.md §1, "The same name": by what a name is compared, so that one that only looks like another is that other. */
class NamesThatLookAlikeAreOneNameTest {

    private static void same(String one, String... others) { for (var n : others) assertThat(NameKey.same(one, n) && NameKey.same(n, one)).as(one + " and " + n).isTrue(); }

    private static void two(String one, String... others) { for (var n : others) assertThat(NameKey.same(one, n) || NameKey.same(n, one)).as(one + " and " + n).isFalse(); }

    @Test
    void by_its_letters_and_not_by_how_they_are_written() {
        same("Kim", "Kim", "kim", "KIM", " K-i.m ", "'Kim'", "Kim\u200b", "K\u00adim", "Kim\ufe0f", "Kim \ud83d\ude42");
        same("José", "Jose\u0301", "JOSE");
        same("Straße", "STRASSE");
        same("Ian", "ian", "IAN");
        two("Kim", "Kim B.", "Kim 2");
    }

    @Test
    void a_letter_of_another_alphabet_is_the_one_that_it_looks_like() {
        same("Kim", "Кіm", "ΚΙΜ", "Kım", "𝗞𝗶𝗺", "𝗞𝗜𝗠", "Ｋｉｍ", "ＫＩＭ", "\u212aim", "ᴋɪᴍ");
        same("Eva", "Еvа", "ΕVΑ", "Eνa", "EVA");
        same("Anna", "Αnna", "Άννα", "ΑΝΝΑ", "Аnnа");
        same("Νίκος", "ΝΙΚΟΣ"); // by its letters
        same("Nina", "Νιηα"); // by what it looks like, though it is all Greek
        same("Lucy", "Lυcy", "LUCY");
    }

    @Test
    void and_so_is_one_that_looks_like_it_in_the_same_alphabet() {
        same("Paul", "PauI", "Pau1", "Pau|", "Pau\u2223", "Pau\u2502", "Pau\uff5c", "Pau\u01c0", "PAUL");
        same("Oliver", "0liver", "OIiver");
        same("Ivan", "1van", "lvan");
        same("Kim", "Kirn");
        same("wade", "vvade");
    }

    @Test
    void a_small_i_and_a_capital_l_are_themselves_so_that_real_names_stay_two() {
        two("Ella", "Eila");
        two("Mila", "Miia");
        two("Kai", "Kal");
        two("Ali", "All");
        two("Ian", "Lan");
        two("Lee", "Iee");
        two("Clara", "Dara");
    }

    @Test
    void a_name_of_nothing_is_no_name_and_like_none() {
        for (var none : List.of("", " ", "...", "🙂", "\u0301", "\u200d", "—", "♥♥")) {
            assertThat(NameKey.isName(none)).as(none).isFalse();
            assertThat(NameKey.same(none, none)).as(none).isFalse();
            assertThat(NameKey.same("Kim", none)).as(none).isFalse();
        }
    }

    @Test
    void of_every_other_alphabet_each_letter_is_itself() {
        for (var n : List.of("김", "キム", "राम", "رام", "משה", "陳")) for (var key : List.of(NameKey.byLetters(n), NameKey.byLook(n))) assertThat(key).as(n).isEqualTo(n);
        two("राम", "रोम"); // the marks of such an alphabet count
        same("Արամ", "ԱՐԱՄ");
        // A letter that some later Unicode has, and this Java perhaps not: the same everywhere.
        assertThat(NameKey.byLetters(Character.toString(0x3FFFD))).isEqualTo(Character.toString(0x3FFFD));
        // What the paper says that it does not find.
        two("Kim", "ꓗꓲꓟ", "Ꮶim", "\u202emiK");
        two("김", "\u1100\u1175\u11b7");
        two("PAUL", "PauI");
    }

    /** Whoever writes it again has only the paper. */
    @Test
    void the_table_is_the_one_of_the_paper() throws Exception {
        var paper = Files.readString(Path.of("../PROTOCOL.md"));
        assertThat(block(paper, "letters")).isEqualTo(NameKey.TABLE.strip());
        assertThat(block(paper, "left out")).isEqualTo(NameKey.LEFT_OUT.strip());
        assertThat(paper).contains("| `" + String.join("` | `", NameKey.GREEK.split("")) + "` |").contains("| `" + String.join("` | `", NameKey.AS_A_LETTER.split("")) + "` |").contains("| `" + String.join("` | `", NameKey.AS_IT_LOOKS.split("")) + "` |");
    }

    /** What a letter is taken for is taken for itself: else a name and the same name written out would be two. */
    @Test
    void each_letter_of_the_table_is_what_it_is_taken_for() {
        for (var line : NameKey.TABLE.strip().split("\n")) {
            var to = line.substring(0, line.indexOf(' '));
            var from = line.substring(line.indexOf(' ') + 1).codePoints().toArray();
            for (int i = 0; i < from.length; i += to.equals("+") ? 2 : 1) {
                var it = to.equals("+") ? Character.toString(from[i + 1]) : to;
                assertThat(NameKey.byLetters(Character.toString(from[i]))).as(line).isEqualTo(NameKey.byLetters(it)).isNotEmpty();
                assertThat(NameKey.byLook(Character.toString(from[i]))).as(line).isEqualTo(NameKey.byLook(it));
            }
        }
    }

    private static String block(String paper, String name) {
        var begins = "```" + "text " + name + "\n";
        assertThat(paper).contains(begins);
        var rest = paper.substring(paper.indexOf(begins) + begins.length());
        return rest.substring(0, rest.indexOf("\n```"));
    }

    @Test
    void a_name_that_was_read_is_somebodys_only_by_its_letters_and_by_its_look() {
        for (var kim : List.of("Kim", "kim", "K. i-m", "\u041a\u0456m")) assertThat(NameKey.isOf(kim, "Kim") && NameKey.isOf("Kim", kim)).as(kim).isTrue();
        for (var other : List.of("KIM", "Kirn", "Klm", "Kim B.", "")) assertThat(NameKey.isOf(other, "Kim") || NameKey.isOf("Kim", other)).as(other).isFalse();
        assertThat(NameKey.isOf("lan", "Lan") || NameKey.isOf("lan", "Ian")).isFalse();
        assertThat(NameKey.isOf("PAUL", "Paul")).as("which is given anew").isFalse();
        assertThat(NameKey.isOf("", "")).isFalse();
    }
}
