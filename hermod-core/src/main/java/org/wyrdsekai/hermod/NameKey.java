package org.wyrdsekai.hermod;

import java.util.HashMap;
import java.util.Map;

/**
 * When two names are the same name. Each name has two keys, one by its letters and one by what it looks like, and two names
 * are the same when either is. PROTOCOL.md §1, "The same name", writes them out, and a test compares the table there with
 * the one here.
 *
 * <p>Whatever is given to one person says what its signer read them to be called, and it counts for nothing if the house
 * calls them otherwise. The keys are made from nothing but what stands in this class: what is a letter, and which is its
 * small one, differs between the versions of Unicode that a Java, a phone and a browser have, and two copies of the house
 * list would give different answers.</p>
 *
 * <p>No such table is ever whole. It keeps honest people from having one name, and helps whoever looks. What a camera rests
 * on is that the house's own key says who is called what ({@link HouseList#confirmed}).</p>
 */
public final class NameKey {

    /**
     * What each letter is taken for: a line for each, what it is taken for first and then the letters; and in the lines
     * that begin with a plus, pairs of a capital and its small letter. A capital I and a capital L are kept apart from the
     * small ones: a capital I looks like a small l, and a capital L like neither.
     */
    static final String TABLE = """
        0 ⁰₀
        1 ¹₁
        2 ²₂
        3 ³₃
        4 ⁴₄
        5 ⁵₅
        6 ⁶₆
        7 ⁷₇
        8 ⁸₈
        9 ⁹₉
        a ªÀÁÂÃÄÅàáâãäåĀāĂăĄąǍǎǞǟǠǡǺǻȀȁȂȃȦȧɑΆΑάαАаӐӑӒӓᴀᴬᵃᵅḀḁẚẠạẢảẤấẦầẨẩẪẫẬậẮắẰằẲẳẴẵẶặἀἁἂἃἄἅἆἇἈἉἊἋἌἍἎἏὰάᾀᾁᾂᾃᾄᾅᾆᾇᾈᾉᾊᾋᾌᾍᾎᾏᾰᾱᾲᾳᾴᾶᾷᾸᾹᾺΆᾼₐÅⱭ
        b ƀɃʙΒβϐВЬвьᴮᵇᵝᵦḂḃḄḅḆḇℬ
        c ÇçĆćĈĉĊċČčϲϹСсᴄᶜḈḉℂℭⅭⅽꟲ
        d ÐðĎďĐđԀԁᴅᴰᵈᶞḊḋḌḍḎḏḐḑḒḓⅅⅆⅮⅾ
        e ÈÉÊËèéêëĒēĔĕĖėĘęĚěȄȅȆȇȨȩΈΕέεϵЀЁЕеѐёӖӗᴇᴱᵉḔḕḖḗḘḙḚḛḜḝẸẹẺẻẼẽẾếỀềỂểỄễỆệἐἑἒἓἔἕἘἙἚἛἜἝὲέῈΈₑℯℰⅇ
        f ᶠḞḟℱꜰꟳ
        g ĜĝĞğĠġĢģǦǧǴǵɡɢԌԍᴳᵍᶢḠḡℊꞬ
        h ĤĥĦħȞȟʜʰΉΗНнҺһᴴᵸḢḣḤḥḦḧḨḩḪḫẖἨἩἪἫἬἭἮἯᾘᾙᾚᾛᾜᾝᾞᾟῊΉῌₕℋℌℍℎℏꟸ
        I ÌÍÎÏĨĪĬĮİƗǏȈȊɪΊΙΪІЇӀᴵᶦḬḮỈỊἸἹἺἻἼἽἾἿῘῙῚΊℐℑⅠꞮ
        i ìíîïĩīĭįıƖǐȉȋɨɩΐίιϊіїᵢᶤᶥḭḯỉịἰἱἲἳἴἵἶἷὶίιῐῑῒΐῖῗⁱℹⅈⅰ
        j ĴĵǰȷɈɉʲͿϳЈјᴊᴶⅉⱼ
        k ĶķĸǨǩΚκϰЌКкќᴋᴷᵏḰḱḲḳḴḵₖK
        L ĹĻĽĿŁʟᴸᶫḶḸḺḼℒⅬ
        l |ĺļľŀłǀˡӏḷḹḻḽₗℓⅼ∣│｜
        m ΜМмᴍᴹᵐḾḿṀṁṂṃₘℳⅯⅿ
        n ÑñŃńŅņŇňŉǸǹɴΝᴺᶰṄṅṆṇṈṉṊṋⁿₙℕ
        o ºÒÓÔÕÖØòóôõöøŌōŎŏŐőƠơǑǒǪǫǬǭǾǿȌȍȎȏȪȫȬȭȮȯȰȱΌΟοόОоӦӧᴏᴼᵒṌṍṎṏṐṑṒṓỌọỎỏỐốỒồỔổỖỗỘộỚớỜờỞởỠỡỢợὀὁὂὃὄὅὈὉὊὋὌὍὸόῸΌₒℴ
        p ΡρϱРрᴘᴾᵖᵨṔṕṖṗῤῥῬₚℙ
        q Ԛԛℚꞯꟴ
        r ŔŕŖŗŘřƦȐȑȒȓʀʳᴿᵣṘṙṚṛṜṝṞṟℛℜℝ
        s ŚśŜŝŞşŠšſȘșˢЅѕṠṡṢṣṤṥṦṧṨṩẛₛꜱ
        t ŢţŤťŦŧȚțΤτТтᴛᵀᵗṪṫṬṭṮṯṰṱẗₜ
        u ÙÚÛÜùúûüŨũŪūŬŭŮůŰűŲųƯưǓǔǕǖǗǘǙǚǛǜȔȕȖȗᴜᵁᵘᵤᶸṲṳṴṵṶṷṸṹṺṻỤụỦủỨứỪừỬửỮữỰự
        v ƲʋѴѵѶѷᴠᵛᵥᶹṼṽṾṿⅤⅴⱽ
        w ŴŵʷԜԝᴡᵂẀẁẂẃẄẅẆẇẈẉẘ
        x ˣΧχХхᵡᵪẊẋẌẍₓⅩⅹ
        y ÝýÿŶŷŸȲȳʏʸΎΥΫϒϓϔЎУуўҮүӮӯӰӱӲӳẎẏẙỲỳỴỵỶỷỸỹὙὛὝὟῨῩῪΎ
        z ŹźŻżŽžƵƶΖζᴢᶻẐẑẒẓẔẕℤℨ
        ae ÆæǢǣǼǽᴁᴭ
        dz ǄǅǆǱǲǳ
        ff ﬀ
        ffi ﬃ
        ffl ﬄ
        fi ﬁ
        fl ﬂ
        II Ⅱ
        ii ⅱ
        III Ⅲ
        iii ⅲ
        Ij Ĳ
        ij ĳ
        Iv Ⅳ
        iv ⅳ
        Ix Ⅸ
        ix ⅸ
        Lj Ǉǈ
        lj ǉ
        nj Ǌǋǌ
        oe Œœɶꟹ
        ss ßẞ
        st ﬅﬆ
        vI Ⅵ
        vi ⅵ
        vII Ⅶ
        vii ⅶ
        vIII Ⅷ
        viii ⅷ
        xI Ⅺ
        xi ⅺ
        xII Ⅻ
        xii ⅻ
        ŋ Ŋᵑ
        ƫ ᶵ
        ǝ Ǝᴲ
        ȣ Ȣᴽ
        ɐ ᵄⱯ
        ɒ ᶛⱰ
        ɔ Ɔᵓ
        ɕ ᶝ
        ə Əᵊₔ
        ɛ Ɛᵋℇ
        ɜ ᵌᶟꞫ
        ɟ ᶡ
        ɣ Ɣˠ
        ɥ ᶣꞍ
        ɦ ʱꞪ
        ɭ ᶩ
        ɯ Ɯᵚ
        ɰ ᶭ
        ɱ ᶬⱮ
        ɲ Ɲᶮ
        ɳ ᶯ
        ɵ Ɵᶱ
        ɸ ᶲ
        ɹ ʴ
        ɻ ʵ
        ʁ ʶ
        ʂ ᶳꟅ
        ʃ Ʃᶴ
        ʉ Ʉᶶ
        ʊ Ʊᶷ
        ʌ Ʌᶺ
        ʐ ᶼ
        ʑ ᶽ
        ʒ ƷǮǯᶾ
        ʕ ˤ
        ʝ ᶨꞲ
        γ Γᵞᵧℽℾ
        δ Δᵟ
        η ήἠἡἢἣἤἥἦἧὴήᾐᾑᾒᾓᾔᾕᾖᾗῂῃῄῆῇ
        θ Θϑϴᶿ
        μ µ
        π Πϖℼℿ
        σ Σς
        υ ΰϋύὐὑὒὓὔὕὖὗὺύῠῡῢΰῦῧ
        φ Φϕᵠᵩ
        ω ΏΩώὠὡὢὣὤὥὦὧὨὩὪὫὬὭὮὯὼώᾠᾡᾢᾣᾤᾥᾦᾧᾨᾩᾪᾫᾬᾭᾮᾯῲῳῴῶῷῺΏῼΩ
        г ЃГѓ
        ж ЖӁӂӜӝ
        з ЗӞӟ
        и ЍИЙйѝӢӣӤӥ
        ч ЧӴӵ
        ы ЫӸӹ
        э ЭӬӭ
        ә ӘӚӛ
        ө ӨӪӫ
        א ℵ
        ב ℶ
        ג ℷ
        ד ℸ
        ᴂ ᵆ
        ᴖ ᵔ
        ᴗ ᵕ
        ᴝ ᵙ
        ᴥ ᵜ
        ᵻ ᶧ
        ᶅ ᶪ
        ꝯ Ꝯꝰ
        + ÞþƁɓƂƃƄƅƇƈƉɖƊɗƋƌƑƒƓɠƘƙƢƣƤƥƧƨƬƭƮʈƳƴƸƹƼƽǤǥǶƕǷƿȜȝȠƞȤȥȺⱥȻȼȽƚȾⱦɁɂɆɇɊɋɌɍɎɏͰͱͲͳͶͷΛλΞξΨψϏϗϘϙϚϛϜϝϞϟϠϡϢϣϤϥϦϧϨϩ
        + ϪϫϬϭϮϯϷϸϺϻϽͻϾͼϿͽЂђЄєЉљЊњЋћЏџБбДдЛлПпФфЦцШшЩщЪъЮюЯяѠѡѢѣѤѥѦѧѨѩѪѫѬѭѮѯѰѱѲѳѸѹѺѻѼѽѾѿҀҁҊҋҌҍҎҏҐґҒғҔҕҖҗҘҙҚқҜҝ
        + ҞҟҠҡҢңҤҥҦҧҨҩҪҫҬҭҰұҲҳҴҵҶҷҸҹҼҽҾҿӃӄӅӆӇӈӉӊӋӌӍӎӔӕӠӡӶӷӺӻӼӽӾӿԂԃԄԅԆԇԈԉԊԋԎԏԐԑԒԓԔԕԖԗԘԙԞԟԠԡԢԣԤԥԦԧԨԩԪԫԬԭԮԯỺỻỼỽỾỿ
        + ⱠⱡⱢɫⱣᵽⱤɽⱧⱨⱩⱪⱫⱬⱲⱳⱵⱶⱾȿⱿɀꜢꜣꜤꜥꜦꜧꜨꜩꜪꜫꜬꜭꜮꜯꜲꜳꜴꜵꜶꜷꜸꜹꜺꜻꜼꜽꜾꜿꝀꝁꝂꝃꝄꝅꝆꝇꝈꝉꝊꝋꝌꝍꝎꝏꝐꝑꝒꝓꝔꝕꝖꝗꝘꝙꝚꝛꝜꝝꝞꝟꝠꝡꝢꝣꝤꝥꝦꝧꝨꝩꝪꝫꝬꝭꝹꝺꝻꝼ
        + ꝽᵹꝾꝿꞀꞁꞂꞃꞄꞅꞆꞇꞋꞌꞐꞑꞒꞓꞖꞗꞘꞙꞚꞛꞜꞝꞞꞟꞠꞡꞢꞣꞤꞥꞦꞧꞨꞩꞭɬꞰʞꞱʇꞳꭓꞴꞵꞶꞷꞸꞹꞺꞻꞼꞽꞾꞿꟀꟁꟂꟃꟄꞔꟆᶎꟇꟈꟉꟊꟋɤꟌꟍꟐꟑꟖꟗꟘꟙꟚꟛꟜƛꟵꟶ
        """;

    /** What is left out: marks, spaces, signs, pictures, and what is not seen. A letter of the table that lies in it is not. */
    static final String LEFT_OUT = """
        0000-002F 003A-0040 005B-0060 007B-00BF 00D7 00F7 02B0-036F 0374-0375 037A 037E 0384-0385 0387 0482-0489
        055A-055F 0589-058F 0591-05C7 05F3-05F4 0600-061F 0640 064B-065F 066A-066D 0670 06D4 06D6-06ED 115F-1160 17B4-17B5
        180B-180F 1AB0-1AFF 1DC0-1DFF 1FBD 1FBF-1FC1 1FCD-1FCF 1FDD-1FDF 1FED-1FEF 1FFD-1FFE 2000-2BFF 2E00-2E7F 3000-3004
        3008-3020 302A-3030 303D-303F 30FB 3164 A700-A71F D800-F8FF FD3E-FD3F FE00-FE1F FE20-FE6F FEFF FF01-FF0F FF1A-FF20
        FF3B-FF40 FF5B-FF65 FFA0 FFE0-FFFF 1D000-1D24F 1F000-1FAFF E0000-10FFFF
        """;

    /** Whole runs of letters: from, to, and what the first is taken for. The next in the run is taken for the next. */
    private static final int[][] RUNS = {{0xFF10, 0xFF19, '0'}, {0xFF41, 0xFF5A, 'a'}, {0x0531, 0x0556, 0x0561}, {0x1C90, 0x1CBF, 0x10D0}};

    /** Six small Greek letters: what each is as a letter, which is what its capital is taken for; and what it looks like. */
    static final String GREEK = "γημνυω", AS_A_LETTER = "γhmnyω", AS_IT_LOOKS = "ynuvuw";

    private static final Map<Integer, String> TAKEN_FOR = new HashMap<>();
    private static final int[][] OUT;

    static {
        for (var line : TABLE.strip().split("\n")) {
            int gap = line.indexOf(' ');
            var to = line.substring(0, gap);
            var from = line.substring(gap + 1).codePoints().toArray();
            if (to.equals("+")) for (int i = 0; i < from.length; i += 2) TAKEN_FOR.put(from[i], Character.toString(from[i + 1]));
            else for (int c : from) TAKEN_FOR.put(c, to);
        }
        OUT = java.util.Arrays.stream(LEFT_OUT.strip().split("\\s+")).map(r -> r.split("-")).map(r -> new int[]{Integer.parseInt(r[0], 16), Integer.parseInt(r[r.length - 1], 16)}).toArray(int[][]::new);
    }

    private NameKey() {}

    /**
     * The key of a name by its letters: in capitals or not, with marks or without, is one.
     *
     * @param name what somebody is called
     * @return the key; empty when nothing in it is a letter or a digit
     */
    public static String byLetters(String name) { return greek(letters(name), AS_A_LETTER).replace('I', 'i').replace('L', 'l'); }

    /**
     * The key of a name by what it looks like: a capital I, a small l and a one are one stroke, a nought is an o, and two
     * letters side by side can look like a third. A small i is itself.
     *
     * @param name what somebody is called
     * @return the key; empty when nothing in it is a letter or a digit
     */
    public static String byLook(String name) { return greek(letters(name), AS_IT_LOOKS).replace('I', 'l').replace('1', 'l').replace('0', 'o').replace("rn", "m").replace("vv", "w"); }

    /**
     * Whether there is a letter or a digit in it. Else it is no name.
     *
     * @param name what somebody is called
     * @return true if it is one
     */
    public static boolean isName(String name) { return !letters(name).isEmpty(); }

    /**
     * Whether two names are the same name: by their letters, or by what they look like. One that is no name is the same as
     * none, not even as itself.
     *
     * @param one     a name
     * @param another a name
     * @return true if one of their two keys is the same
     */
    public static boolean same(String one, String another) {
        return isName(one) && (byLetters(one).equals(byLetters(another)) || byLook(one).equals(byLook(another)));
    }

    /**
     * Whether a name that was read somewhere is the name that somebody has: by their letters and by what they look like, both.
     *
     * <p>{@link #same} finds whoever could be taken for somebody, and does not carry over from one name to the next:
     * {@code lan} is the same as {@code Ian} by its look and the same as {@code Lan} by its letters, and Ian and Lan are two
     * people. Whoever chooses what stands in a grant could put {@code lan} there, for somebody who read Ian, and it would
     * be Lan's.</p>
     *
     * @param read what was read
     * @param has  what somebody is called
     * @return true if both of their keys are the same
     */
    public static boolean isOf(String read, String has) {
        return isName(read) && byLetters(read).equals(byLetters(has)) && byLook(read).equals(byLook(has));
    }

    private static String letters(String name) {
        var letters = new StringBuilder();
        name.codePoints().forEach(c -> letters.append(takenFor(c)));
        return letters.toString();
    }

    private static String greek(String letters, String as) {
        for (int i = 0; i < GREEK.length(); i++) letters = letters.replace(GREEK.charAt(i), as.charAt(i));
        return letters;
    }

    /** A capital Latin letter is its small one, but for the two. */
    private static String capital(int c) { return Character.toString(c == 'I' || c == 'L' ? c : c - 'A' + 'a'); }

    private static String takenFor(int c) {
        if (c >= 'a' && c <= 'z' || c >= '0' && c <= '9') return Character.toString(c);
        if (c >= 'A' && c <= 'Z') return capital(c);
        var known = TAKEN_FOR.get(c);
        if (known != null) return known;
        for (var r : RUNS) if (c >= r[0] && c <= r[1]) return Character.toString(r[2] + c - r[0]);
        if (c >= 0xFF21 && c <= 0xFF3A) return capital(c - 0xFF21 + 'A');
        // The Latin letters and the digits of mathematics: thirteen alphabets, capitals and then small ones, and five rows of digits.
        if (c >= 0x1D400 && c <= 0x1D6A3) { int at = (c - 0x1D400) % 52; return at < 26 ? capital('A' + at) : Character.toString('a' + at - 26); }
        if (c >= 0x1D7CE && c <= 0x1D7FF) return Character.toString('0' + (c - 0x1D7CE) % 10);
        for (var r : OUT) if (c >= r[0] && c <= r[1]) return "";
        return Character.toString(c);
    }
}
