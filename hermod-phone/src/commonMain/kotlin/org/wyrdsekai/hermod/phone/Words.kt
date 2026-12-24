package org.wyrdsekai.hermod.phone

/**
 * The 24 words of somebody whose only device is a phone. They are 32 bytes that nobody can guess, written so that a
 * person can put them on paper: eleven bits a word, and one byte at the end that says whether a word is wrong. Their
 * key follows from the 32 bytes, so the paper brings it back on another phone, and at a computer of the house.
 *
 * The words come from the English list of BIP-39, which every house serves at `/words.txt` and which an app can bring
 * along. Whichever it is, it is checked against the published one before it is used: with another list, what somebody
 * wrote down would bring nothing back.
 */
object Words {

    private const val PUBLISHED = "2f5eed53a4727b4bf8880d8f3f199efc90e58503646d9ff8eff3a2ed3b24dbda"

    /**
     * The list, from its file as it is published: a word a line.
     *
     * @throws IllegalArgumentException if it is another list
     */
    @Throws(Exception::class)
    fun list(file: String): List<String> {
        if (Bytes.hex(Sha256.of(file.encodeToByteArray())) != PUBLISHED) throw IllegalArgumentException("that is not the list of words that everybody has")
        return file.trim().split('\n')
    }

    /** The words for 32 bytes. */
    fun of(root: ByteArray, list: List<String>): List<String> {
        require(root.size == 32 && list.size == 2048)
        val all = root + Sha256.of(root).copyOf(1)
        return List(24) { i ->
            var n = 0
            for (b in i * 11 until i * 11 + 11) n = (n shl 1) or ((all[b shr 3].toInt() shr (7 - b % 8)) and 1)
            list[n]
        }
    }

    /**
     * The 32 bytes that words stand for, as somebody typed them: in capitals or not, with anything between them.
     *
     * @throws IllegalArgumentException with what is wrong, in words for whoever typed
     */
    @Throws(Exception::class)
    fun root(typed: String, list: List<String>): ByteArray {
        require(list.size == 2048)
        val given = typed.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        if (given.size != 24) throw IllegalArgumentException("There are 24 words, and these are " + given.size)
        val all = ByteArray(33)
        given.forEachIndexed { i, word ->
            val n = list.indexOf(word)
            if (n < 0) throw IllegalArgumentException("'$word' is not one of the words that there are")
            for (b in 0 until 11) if ((n shr (10 - b)) and 1 == 1) { val at = i * 11 + b; all[at shr 3] = (all[at shr 3].toInt() or (128 shr (at % 8))).toByte() }
        }
        val root = all.copyOf(32)
        if (Sha256.of(root)[0] != all[32]) throw IllegalArgumentException("One of the words is wrong, or two are the wrong way round")
        return root
    }

    /** The key that follows from 32 bytes for somebody: the same as a computer of the house makes of them. */
    fun person(root: ByteArray, keys: KeyMaker): PhoneKey = keys.fromSeed(Sha256.hmac(root, "hermod person key".encodeToByteArray()))

    /** Whether these are the words of a house itself, which belong in no phone. */
    fun areOfTheHouse(root: ByteArray, keys: KeyMaker, houseId: String): Boolean = Ids.of(keys.fromSeed(Sha256.hmac(root, "hermod house key".encodeToByteArray())).spki) == houseId
}

/**
 * Somebody new, who has only this phone: their words, to be written on paper before anything else, and the key that
 * follows from them. An app shows the words once, has one of them typed back, and then forgets them.
 */
class NewPerson private constructor(val words: List<String>, val key: PhoneKey) {
    companion object {
        /**
         * @param random so many bytes that nobody can guess
         * @param list   from [Words.list]
         */
        @Throws(Exception::class)
        fun make(random: (Int) -> ByteArray, keys: KeyMaker, list: List<String>): NewPerson {
            val root = random(32)
            require(root.size == 32)
            return NewPerson(Words.of(root, list), Words.person(root, keys))
        }
    }
}
