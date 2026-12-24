package org.wyrdsekai.hermod.phone

/**
 * When two names are the same name, exactly as the machines of a house have it: PROTOCOL.md §1, "The same name", writes it
 * out. Each name has two keys, one by its letters and one by what it looks like. There are two questions: [same] and [isOf].
 * It is made from nothing but what stands here, since what is a letter differs between the systems of phones; and a test
 * asks this and the one of the machines for every letter that there is.
 */
object NameKey {

    /** What each letter is taken for, first in its line; and in the lines that begin with a plus, pairs of a capital and its small letter. */
    private const val TABLE = """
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
        """

    /** What is left out. A letter of the table that lies in it is not. */
    private const val LEFT_OUT = """
        0000-002F 003A-0040 005B-0060 007B-00BF 00D7 00F7 02B0-036F 0374-0375 037A 037E 0384-0385 0387 0482-0489
        055A-055F 0589-058F 0591-05C7 05F3-05F4 0600-061F 0640 064B-065F 066A-066D 0670 06D4 06D6-06ED 115F-1160 17B4-17B5
        180B-180F 1AB0-1AFF 1DC0-1DFF 1FBD 1FBF-1FC1 1FCD-1FCF 1FDD-1FDF 1FED-1FEF 1FFD-1FFE 2000-2BFF 2E00-2E7F 3000-3004
        3008-3020 302A-3030 303D-303F 30FB 3164 A700-A71F D800-F8FF FD3E-FD3F FE00-FE1F FE20-FE6F FEFF FF01-FF0F FF1A-FF20
        FF3B-FF40 FF5B-FF65 FFA0 FFE0-FFFF 1D000-1D24F 1F000-1FAFF E0000-10FFFF
        """

    /** Whole runs of letters: from, to, and what the first is taken for. The next in the run is taken for the next. */
    private val RUNS = listOf(Triple(0xFF10, 0xFF19, 0x30), Triple(0xFF41, 0xFF5A, 0x61), Triple(0x0531, 0x0556, 0x0561), Triple(0x1C90, 0x1CBF, 0x10D0))

    /** Six small Greek letters: what each is as a letter, and what it looks like. */
    private const val GREEK = "\u03B3\u03B7\u03BC\u03BD\u03C5\u03C9"
    private const val AS_A_LETTER = "\u03B3hmny\u03C9"
    private const val AS_IT_LOOKS = "ynuvuw"

    private val takenFor: Map<Int, String> = buildMap {
        for (line in TABLE.trim().lines().map { it.trim() }) {
            val to = line.substringBefore(' ')
            val from = points(line.substringAfter(' '))
            if (to == "+") for (i in from.indices step 2) put(from[i], text(from[i + 1])) else for (c in from) put(c, to)
        }
    }
    private val out: List<IntRange> = LEFT_OUT.trim().split(Regex("\\s+")).map { r -> r.substringBefore('-').toInt(16)..r.substringAfter('-').toInt(16) }

    /** The key of a name by its letters: in capitals or not, with marks or without, is one. */
    fun byLetters(name: String): String = greek(letters(name), AS_A_LETTER).replace('I', 'i').replace('L', 'l')

    /** The key of a name by what it looks like: a capital I, a small l and a one are one stroke, a nought is an o, and two letters side by side can look like a third. */
    fun byLook(name: String): String = greek(letters(name), AS_IT_LOOKS).replace('I', 'l').replace('1', 'l').replace('0', 'o').replace("rn", "m").replace("vv", "w")

    /** Whether there is a letter or a digit in it. Else it is no name, and nothing can be given to whoever is called so. */
    fun isName(name: String): Boolean = letters(name).isNotEmpty()

    /** Whether two names could be taken for one another: either key. One that is no name is the same as none, not even as itself. */
    fun same(one: String, another: String): Boolean = isName(one) && (byLetters(one) == byLetters(another) || byLook(one) == byLook(another))

    /**
     * Whether a name that was read is the name that somebody has: both keys. [same] finds whoever could be taken for
     * somebody, and does not carry over: `lan` is the same as `Ian` by its look and as `Lan` by its letters, and those are two.
     */
    fun isOf(read: String, has: String): Boolean = isName(read) && byLetters(read) == byLetters(has) && byLook(read) == byLook(has)

    private fun letters(name: String): String = points(name).joinToString("") { taken(it) }

    private fun greek(letters: String, taken: String): String = letters.map { c -> GREEK.indexOf(c).let { if (it < 0) c else taken[it] } }.joinToString("")

    /** The code points of a text; half a pair stands for itself, and is left out like all that is no letter. */
    private fun points(s: String): List<Int> = buildList {
        var i = 0
        while (i < s.length) {
            val c = s[i++]
            if (c.isHighSurrogate() && i < s.length && s[i].isLowSurrogate()) add(0x10000 + ((c.code - 0xD800) shl 10) + (s[i++].code - 0xDC00)) else add(c.code)
        }
    }

    private fun text(c: Int): String = if (c < 0x10000) c.toChar().toString() else charArrayOf((0xD800 + ((c - 0x10000) shr 10)).toChar(), (0xDC00 + ((c - 0x10000) and 0x3FF)).toChar()).concatToString()

    /** A capital Latin letter is its small one, but for the two. */
    private fun capital(c: Int): String = text(if (c == 'I'.code || c == 'L'.code) c else c + 32)

    private fun taken(c: Int): String {
        if (c in 0x61..0x7A || c in 0x30..0x39) return text(c)
        if (c in 0x41..0x5A) return capital(c)
        takenFor[c]?.let { return it }
        for ((from, to, first) in RUNS) if (c in from..to) return text(first + c - from)
        if (c in 0xFF21..0xFF3A) return capital(c - 0xFF21 + 0x41)
        // The Latin letters and the digits of mathematics: thirteen alphabets, capitals and then small ones, and five rows of digits.
        if (c in 0x1D400..0x1D6A3) { val at = (c - 0x1D400) % 52; return if (at < 26) capital(0x41 + at) else text(0x61 + at - 26) }
        if (c in 0x1D7CE..0x1D7FF) return text(0x30 + (c - 0x1D7CE) % 10)
        return if (out.any { c in it }) "" else text(c)
    }
}
