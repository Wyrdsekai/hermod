package org.wyrdsekai.hermod.phone.app

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONObject
import org.wyrdsekai.hermod.phone.Asked
import org.wyrdsekai.hermod.phone.Codes
import org.wyrdsekai.hermod.phone.Confirming
import org.wyrdsekai.hermod.phone.FailoverTransport
import org.wyrdsekai.hermod.phone.Framed
import org.wyrdsekai.hermod.phone.Gave
import org.wyrdsekai.hermod.phone.Giving
import org.wyrdsekai.hermod.phone.HttpsTransport
import org.wyrdsekai.hermod.phone.JdkChecks
import org.wyrdsekai.hermod.phone.Lending
import org.wyrdsekai.hermod.phone.Look
import org.wyrdsekai.hermod.phone.PhoneModel
import org.wyrdsekai.hermod.phone.Identity
import org.wyrdsekai.hermod.phone.Ids
import org.wyrdsekai.hermod.phone.NewPerson
import org.wyrdsekai.hermod.phone.Words
import org.wyrdsekai.hermod.phone.NotSigned
import org.wyrdsekai.hermod.phone.Pairing
import org.wyrdsekai.hermod.phone.Phone
import org.wyrdsekai.hermod.phone.PhoneKey
import org.wyrdsekai.hermod.phone.Refused
import org.wyrdsekai.hermod.phone.Sense
import org.wyrdsekai.hermod.phone.SignedAlready
import org.wyrdsekai.hermod.phone.Signs
import org.wyrdsekai.hermod.phone.Slot
import org.wyrdsekai.hermod.phone.Transport
import org.wyrdsekai.hermod.phone.Unreachable
import org.wyrdsekai.hermod.phone.Whom
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * The whole app: a phone becomes a phone of a house, sees what the house has free, keeps a card for its person and
 * gives it back. Everything that it asks, it signs with a key that the phone's keystore holds, and it reads what it
 * signs. It is one screen that changes; nothing here decides anything that the library does not.
 */
class MainActivity : ComponentActivity() {

    private val io = Executors.newSingleThreadExecutor()
    private val chance = SecureRandom()
    private lateinit var kept: Kept
    private lateinit var page: LinearLayout
    /** Counts the screens: what was begun for an earlier one says nothing once another is shown. */
    private var shown = 0
    /** What this phone signed last, in words, for its person to see. */
    @Volatile private var signedLast = ""
    /** Last reachable page base URL in this session, so navigation does not re-probe a blackholed network. */
    @Volatile private var lastEndpoint: String? = null

    /** Lending this phone's own model: whether its person switched it on, what it lends, and how that goes. */
    @Volatile private var lends = false
    @Volatile private var onScreen = false
    @Volatile private var answered = 0
    @Volatile private var lendingStopped = ""
    private var lent: PhoneModel? = null
    private var lender: Thread? = null
    /** In a build for trying out, started with `--es model pretend`: a model that is none (see Pretend). */
    private var pretend = false

    /** What a scanned code is for, when it is not for pairing. */
    private var scanFor: ((String) -> Unit)? = null

    /** Have a code read by the camera, for this and nothing else. */
    private fun scans(asks: String, use: (String) -> Unit) {
        Pretend.scanned()?.let { use(it); return } // only a build for trying out has anything there
        scanFor = use
        scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt(asks).setBeepEnabled(false).setOrientationLocked(false))
    }

    private val scan = registerForActivityResult(ScanContract()) { result ->
        val use = scanFor
        scanFor = null
        result.contents?.let { if (use != null) use(it) else found(it) }
    }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        kept = Kept(this)
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; val p = dp(20); setPadding(p, dp(40), p, p) }
        setContentView(ScrollView(this).apply { addView(page); fitsSystemWindows = true })
        if (!taken(intent)) begin()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        taken(intent)
    }

    override fun onDestroy() {
        shown = -1
        lends = false
        io.shutdownNow()
        super.onDestroy()
    }

    /** The phone's system lets its model answer only for an app that is on the screen, so the phone lends only then. */
    override fun onStart() {
        super.onStart()
        onScreen = true
        lendOn()
    }

    override fun onStop() {
        onScreen = false
        super.onStop()
    }

    /** A link that another app hands over, as if it had been scanned. Nothing is answered without a tap. */
    private fun taken(intent: Intent?): Boolean {
        if (intent?.getStringExtra("model") == "pretend") pretend = true
        intent?.getStringExtra("scanned")?.let { Pretend.willScan(it) }
        val link = intent?.getStringExtra("link") ?: return false
        intent.removeExtra("link")
        if (kept.who() != null) return false // this phone has a house; "Forget this house" comes first
        handed(link)
        return true
    }

    // ── the screens ──

    private fun begin() {
        val who = kept.who()
        val key = held()
        when {
            who == null || key == null -> welcome()
            !kept.known() -> waiting(who, key)
            else -> house(who, key)
        }
    }

    /** This phone's key: the one that follows from its person's words, where they have only this phone, or the one in the keystore. */
    private fun held(): PhoneKey? = kept.lockedKey()?.let { SeedKeys.opened(it) } ?: KeystoreKeys.held()

    private fun welcome() {
        val link = EditText(this).apply { hint = "or the link that it stands for"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI; setSingleLine() }
        show(title("Hermod"), text("Somebody of the house shows a QR code: at a computer with \"hermod phone add\", or on a phone that is theirs already."),
            button("Scan the code") { scans("The code of the house") { found(it) } },
            link, button("Go on with the link") { handed(link.text.toString()) },
            button("I have my 24 words") { comingBack() })
    }

    private class Found(val base: String, val authority: ByteArray?, val named: Boolean, val slot: Slot)

    /** What was typed, or came from another app: a link of the house, and never a picture that is for this app's own camera. */
    private fun handed(link: String) { try { found(Pairing.typed(link)) } catch (e: IllegalArgumentException) { show(title("That did not work"), text(e.message.orEmpty()), button("Back") { welcome() }) } }

    private fun found(link: String) = workOrBack("Looking at the house…", { read(Pairing.toJoin(link)) }, { f: Found -> confirm(f) }, { welcome() })

    private fun read(link: String): Found {
        val base = Pairing.base(link)
        val print = Pairing.print(link)
        // The link names the authority of the house: only that one is believed. An older house names none, and then
        // the one that is shown is taken, and its print is shown here to compare.
        val authority = if (print != null) HttpsTransport.known(base, print) else HttpsTransport.atFirstSight(base)
        val slot = Pairing.look(HttpsTransport(base, authority?.let { HttpsTransport.authority(it) }), link)
        return Found(base, authority, print != null, slot)
    }

    /** A picture that the house shows to somebody who is in it: whoever has its key asks whether this phone is their own. */
    private fun pictured(who: Identity, key: PhoneKey) = scans("The picture on the computer of the house") { read ->
        val back = button("Back to the house") { house(who, key) }
        work("Looking at the picture…", { Confirming.check(read, who); read(read) }, { f: Found ->
            val asks = Confirming.asking(f.slot, who, key.spki)
            if (!asks.isAnswerable) { show(title("This phone cannot answer"), text(asks.says), back); return@work }
            show(title("Is this phone yours?"), text(asks.says),
                button(asks.yes) {
                    work("Answering…", { giving(phone(who, key)).answers(https(f), f.slot) }, { refused: String ->
                        awaited(who, key, refused)
                    }, { e: Exception -> no(e, who, key) })
                }, button("No") { house(who, key) })
        }, { e: Exception -> no(e, who, key) })
    }

    /** Whether the house confirmed this phone is read in the house's own line, and not taken from whoever passed the answer on. */
    private fun awaited(who: Identity, key: PhoneKey, refused: String) {
        val back = { button("Back to the house") { house(who, key) } }
        val mine = show(title(if (refused.isEmpty()) Confirming.WAITS_HEADING else Confirming.REFUSED_HEADING), text(refused.ifEmpty { Confirming.WAITS }), back())
        val giving = giving(phone(who, key))
        io.execute {
            val until = System.currentTimeMillis() + 60_000
            var seen = Confirming.NOTHING
            while (shown(mine) && !seen.isSettled && System.currentTimeMillis() < until) {
                try { Thread.sleep(3000) } catch (e: InterruptedException) { return@execute }
                seen = giving.looks(true)
            }
            runOnUiThread {
                if (!shown(mine)) return@runOnUiThread
                val lines = mutableListOf<View>(title(Confirming.heading(seen)), text(Confirming.says(seen)))
                if (refused.isNotEmpty() && !seen.isSettled) lines += text(refused)
                if (!seen.isConfirmed) lines += button("Look again") { awaited(who, key, refused) }
                show(*(lines + back()).toTypedArray())
            }
        }
    }

    private fun confirm(f: Found) {
        val slot = f.slot
        if (slot.kind != "phone") { invited(f); return }
        val name = EditText(this).apply { setText("${slot.person}'s phone"); setSingleLine() }
        val lines = mutableListOf<View>(title("The house \"${slot.house}\""), text("This will be a further phone of ${slot.person}. It gets a key that never leaves this phone, and ${slot.person} signs for it where the code was shown."))
        if (!f.named && f.authority != null) lines += text("The code did not say by what the house is known. Compare this with what the computer shows for the page:\n" + HttpsTransport.print(f.authority))
        lines += text("What this phone is called:")
        lines += name
        lines += button("This is my phone") {
            workOrBack("Asking the house…", {
                val key = KeystoreKeys.fresh()
                val who = Pairing.answer(HttpsTransport(f.base, f.authority?.let { HttpsTransport.authority(it) }), slot, key, name.text.toString())
                kept.keep(who, f.base, f.authority)
                lastEndpoint = null
                who to key
            }, { made: Pair<Identity, PhoneKey> -> waiting(made.first, made.second) }, { confirm(f) })
        }
        lines += button("Not this house") { welcome() }
        show(*lines.toTypedArray())
    }

    // ── somebody who has only this phone ──

    private fun https(f: Found) = HttpsTransport(f.base, f.authority?.let { HttpsTransport.authority(it) })

    private fun invited(f: Found) {
        val slot = f.slot
        val lines = mutableListOf<View>(title("The house \"${slot.house}\""), text(slot.invites + " You will be somebody of the house with this phone alone, so your key has to come back from paper if the phone is lost: 24 words, which are shown next. Have a pen."))
        if (!f.named && f.authority != null) lines += text("The code did not say by what the house is known. Compare this with what the computer shows for the page:\n" + HttpsTransport.print(f.authority))
        lines += button("Show my words") {
            workOrBack("Making your key…", {
                NewPerson.make({ n -> ByteArray(n).also(chance::nextBytes) }, SeedKeys, Words.list(https(f).words()))
            }, { who: NewPerson -> words(f, who) }, { invited(f) })
        }
        lines += button("Not now") { welcome() }
        show(*lines.toTypedArray())
    }

    private fun words(f: Found, who: NewPerson) {
        val asked = 1 + chance.nextInt(24)
        val typed = EditText(this).apply { hint = "word $asked"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD; setSingleLine() }
        val wrong = small("")
        show(title("Write these words on paper"), text("They are the only thing that brings your key back if this phone is lost. Whoever has them can do all you can. They are not shown again."),
            TextView(this).apply { text = who.words.mapIndexed { i, w -> "${i + 1}. $w" }.joinToString("\n"); textSize = 19f; setTypeface(Typeface.MONOSPACE) },
            text("When you have them: what is word $asked?"), typed, wrong,
            button("I have them") {
                if (typed.text.toString().trim().lowercase() != who.words[asked - 1]) { wrong.text = "That is not word $asked"; return@button }
                workOrBack("Asking the house…", {
                    var refused = ""
                    val me = try { Pairing.answer(https(f), f.slot, who) } catch (e: Refused) { refused = Confirming.invitationRefused(e); Pairing.wouldBe(f.slot, who) }
                    kept.keep(me, f.base, f.authority, SeedKeys.locked(who.key))
                    lastEndpoint = null
                    me to refused
                }, { (me, refused): Pair<Identity, String> -> waiting(me, who.key, refused) }, { welcome() })
            })
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) // no picture of this screen, and none in the list of open apps
    }

    private fun comingBack() {
        val where = EditText(this).apply { hint = "a link of the house, or the address of its page"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI; setSingleLine() }
        val words = EditText(this).apply { hint = "your 24 words"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD; minLines = 4 }
        show(title("Your 24 words"), text("For somebody who was let into a house with only a phone, and has another phone now. Where is the house? Somebody of it can show a code, or tell the address of its page."),
            where, button("Scan a code for the address") { scans("A code of the house") { where.setText(it) } },
            words, button("Come back") { back(where.text.toString(), words.text.toString(), false) }, button("Not now") { welcome() })
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private class Back(val base: String, val authority: ByteArray?, val who: Identity?, val key: PhoneKey?)

    /** @param compared whether its person has compared the print of a house that no code named */
    private fun back(where: String, typed: String, compared: Boolean) {
        work("Looking for you in the house…", {
            val link = where.trim()
            val base = Pairing.base(if (link.contains('#')) link else "$link/#")
            val print = if (link.contains('#')) Pairing.print(link) else null
            val authority = if (print != null) HttpsTransport.known(base, print) else HttpsTransport.atFirstSight(base)
            if (print == null && authority != null && !compared) Back(base, authority, null, null) else {
                val page = HttpsTransport(base, authority?.let { HttpsTransport.authority(it) })
                val (who, key) = Pairing.back(page, typed, Words.list(page.words()), SeedKeys)
                kept.keep(who, base, authority, SeedKeys.locked(key))
                lastEndpoint = null
                if (!phone(who, key).isKnown()) { kept.forget(); SeedKeys.forget(); throw IllegalArgumentException("The house does not know whoever these words belong to") }
                kept.isKnown()
                Back(base, authority, who, key)
            }
        }, { b: Back ->
            if (b.who == null) {
                show(title("Is this the house?"), text("Nothing said by what this house is known. Compare this with what the computer shows for the page:\n" + HttpsTransport.print(b.authority!!)),
                    button("It is the same") { back(where, typed, true) }, button("It is not") { welcome() })
            } else house(b.who, b.key!!)
        }, { e: Exception -> show(title("That did not work"), text(e.message ?: e.toString()), button("Back") { welcome() }) })
    }

    private fun waiting(who: Identity, key: PhoneKey, refused: String = "") {
        val mine = show(title(if (refused.isEmpty()) "Almost" else Confirming.REFUSED_HEADING), text(refused), text("Now this phone has to be signed for, where the code was shown. If digits are shown there, these are the ones of this phone:"), heading(Ids.toCompare(who.key)), text("It waits."), text(if (who.first) Confirming.STILL_WAITING else ""), text("Or whoever signs scans this:"), picture(Codes.ofKey(who)), button("Forget this house") { forget() })
        val phone = phone(who, key)
        io.execute {
            val until = System.currentTimeMillis() + 25 * 60_000
            while (shown == mine && System.currentTimeMillis() < until) {
                try {
                    if (phone.isKnown()) { kept.isKnown(); runOnUiThread { if (shown == mine) house(who, key) }; return@execute }
                } catch (e: Unreachable) { /* the house is not reached now; it is asked again */ } catch (e: Exception) {
                    runOnUiThread { if (shown == mine) show(title("That did not work"), text(e.message ?: e.toString()), button("Begin again") { forget() }) }
                    return@execute
                }
                try { Thread.sleep(2000) } catch (e: InterruptedException) { return@execute }
            }
        }
    }

    private fun house(who: Identity, key: PhoneKey) {
        val phone = phone(who, key)
        var told: org.json.JSONArray? = null
        var senses = emptyList<Sense>()
        var standing = ""
        work("Asking the house…", {
            // What programs of this person ask for comes from each machine where they live; one that is away says nothing.
            val asks = try { JSONObject(phone.call("proposals")).optJSONArray("proposals") } catch (e: Exception) { null }
            // And so does what programs have told them and ask them, of those that they said may.
            told = try { JSONObject(phone.call("told")).optJSONArray("told") } catch (e: Exception) { null }
            // Their own cameras and microphones, of which nobody else is told.
            senses = try { giving(phone).senses() } catch (e: Exception) { emptyList() } // whatever is said of them, the rest is still shown
            standing = Confirming.standing(who, key.spki, giving(phone).looks(false))
            Triple(JSONObject(phone.call("me")), JSONObject(phone.call("status")), asks)
        }, { said: Triple<JSONObject, JSONObject, org.json.JSONArray?> ->
            val me = said.first
            val status = said.second
            val lines = mutableListOf<View>(title(status.optString("house")), text(me.optString("name") + ", by this phone"),
                button("Scan a picture of the house") { pictured(who, key) })
            if (standing.isNotEmpty()) lines += small(standing)
            for (i in 0 until (told?.length() ?: 0)) {
                val t = told!!.getJSONObject(i)
                val program = t.optString("program")
                val answers = t.optJSONArray("answers")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
                // A program's own words, and marked as that: nothing in it is the house's, and nothing in the house changes by it.
                lines += own(if (answers.isEmpty()) "A note from $program" else "A question from $program", t.optString("text"))
                for (a in answers) lines += button("Answer: $a") { answering(phone, who, key, t, answers, a) }
                if (t.has("opens")) lines += button("Open $program") {
                    work("Asking $program…", { JSONObject(phone.call("say", mapOf("program" to program, "frame" to t.optString("opens")))) }, { a: JSONObject -> talk(phone, who, key, program, a) }, { e: Exception -> no(e, who, key) })
                }
                lines += button(if (answers.isEmpty()) "Put away" else "No answer") {
                    work("Telling the house…", { giving(phone).call("told-done", mapOf("machine" to t.optString("machine"), "id" to t.optString("id"))) }, { _: String -> house(who, key) }, { e: Exception -> no(e, who, key) })
                }
            }
            val asks = said.third
            for (i in 0 until (asks?.length() ?: 0)) {
                val x = asks!!.getJSONObject(i)
                val done = mapOf("machine" to x.optString("machine"), "number" to x.optString("number"))
                lines += heading(x.optString("program") + " asks")
                lines += text(x.optString("says"))
                val change = x.optString("change", "allow")
                val given = x.optJSONObject("args")
                val args = mutableMapOf("change" to change)
                for (name in given?.keys() ?: emptyList<String>().iterator()) args[name] = given!!.optString(name)
                when {
                    // What is done at a computer is shown here, and done there by somebody who could have typed it.
                    x.optString("where") == "computer" -> lines += small("This is done at a computer: at " + x.optString("machine") + ", hermod yes " + x.optString("number"))
                    change == "invite" -> lines += button("Look at it: " + x.optString("number")) {
                        // An invitation is shown to whoever it is for, as if it had been made here; and the proposal is done with.
                        work("Asking the house…", { giving(phone).call("decline", done + ("done" to "yes")) }, { _: String -> showing(phone, who, key, (args - "change") + ("invite" to "yes"), args["name"].orEmpty() + "'s phone") }, { e: Exception -> no(e, who, key) })
                    }
                    // What a machine does for itself is asked of that machine, and the proposal is done.
                    change == "update" || change == "restart" -> lines += button("Look at it: " + x.optString("number")) { itself(phone, who, key, args["machine"].orEmpty(), change, args.containsKey("all"), done + ("done" to "yes")) }
                    // To somebody whom the house has not confirmed no camera is given: what is said of it says what is to be done, and by whom.
                    x.optBoolean("asking") && !x.optBoolean("confirmed") -> lines += small("No app can confirm anybody. That is done at a computer.")
                    else -> lines += button("Look at it: " + x.optString("number")) { planned(phone, who, key, args, done + ("signed" to "yes")) } // once it is signed, the program is told so
                }
                // Somebody asks for a camera or a microphone of this person's: there is no no, not to answer is one.
                if (x.optBoolean("asking")) lines += small("Not to answer is no. They are told nothing either way.")
                // Signed or not, the proposal is done with.
                if (!x.optBoolean("asking")) lines += button("No: " + x.optString("number")) { work("Asking the house…", { giving(phone).call("decline", done) }, { _: String -> house(who, key) }, { e: Exception -> no(e, who, key) }) }
            }
            val machines = status.optJSONArray("machines")
            var models = false
            for (i in 0 until (machines?.length() ?: 0)) {
                val m = machines!!.getJSONObject(i)
                val name = m.optString("name")
                lines += heading(name + if (m.optBoolean("there")) "" else "  (away)")
                val offers = m.optJSONArray("offers")
                var card = false
                var rooms = false // a machine that gives rooms says so among what it offers, to whoever may have one
                var upkeep = false
                val programs = mutableListOf<String>()
                for (j in 0 until (offers?.length() ?: 0)) {
                    val o = offers!!.getJSONObject(j)
                    lines += text(o.optString("kind") + "  " + o.optString("what") + "  —  " + o.optString("state"))
                    card = card || o.optString("kind") == "card"
                    rooms = rooms || o.optString("kind") == "service" && o.optString("what") == "rooms"
                    upkeep = upkeep || o.optString("kind") == "service" && o.optString("what") == "upkeep"
                    if (o.optString("kind") == "service" && o.optString("what").startsWith("program ") && m.optBoolean("there")) programs += o.optString("what").substring(8)
                    models = models || o.optString("kind") == "model" && m.optBoolean("there")
                }
                if (m.optBoolean("hand") && m.optBoolean("there")) {
                    if (card) {
                        lines += button("Mine now: $name") { ask(phone, who, key, "mine", mapOf("machine" to name, "minutes" to "120")) }
                        lines += button("Give back: $name") { ask(phone, who, key, "mine", mapOf("machine" to name, "release" to "yes")) }
                    }
                    lines += button("Look at $name") { ask(phone, who, key, "look", mapOf("machine" to name)) }
                }
                if (rooms && m.optBoolean("there")) lines += button("Your room: $name") { room(phone, who, key, name, emptyMap(), card) }
                // A program of the house that answers its people is among what its machine offers, to whoever may talk with it.
                for (program in programs) lines += button("Talk with $program") { talk(phone, who, key, program, null) }
                // A machine that was told to brings itself up to date and starts again when asked: for whoever was given that.
                if (upkeep && m.optBoolean("there")) {
                    lines += button("Bring up to date: $name") { itself(phone, who, key, name, "update", false, null) }
                    lines += button("Start again: $name") { itself(phone, who, key, name, "restart", false, null) }
                }
            }
            if ((machines?.length() ?: 0) == 0) lines += text("Nothing in the house is for you now.")
            // A camera or a microphone is one person's own: they see here that it is there, and who has it now.
            if (senses.isNotEmpty()) lines += heading("Your cameras and microphones")
            for (one in senses) {
                lines += text(one.words)
                lines += small(one.now)
                lines += button("Give: ${one.name} of ${one.machine}") { givingOwn(phone, who, key, me, one) }
            }
            lines += button("Folders") { folders(phone, who, key, emptyMap()) }
            if (models) {
                val prompt = EditText(this).apply { hint = "a question for a model of the house"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE; minLines = 2 }
                lines += heading("Ask")
                lines += prompt
                lines += button("Ask a model") { if (prompt.text.isNotBlank()) ask(phone, who, key, "ask", mapOf("prompt" to prompt.text.toString())) }
            }
            lines += small(if (kept.lockedKey() != null) "This phone's key follows from your 24 words. It is kept by the app, locked with a key of the phone's keystore."
                else "This phone's key never leaves it. It is kept by " + KeystoreKeys.guardedBy() + ".")
            lines += heading("Giving")
            if (me.optBoolean("lends") || me.optBoolean("letsIn")) lines += button("Give the use of something") { giving(phone, who, key, status) }
            lines += button("What I gave") { gave(phone, who, key) } // everybody may have given something of their own
            lines += button("This phone's model") { ownModel(phone, who, key) }
            if (me.optBoolean("letsIn")) lines += button("Invite somebody") { inviting(phone, who, key) }
            // A further phone is signed for with the key that its person's others follow from, and a phone has that only if it is their first.
            if (who.first) lines += button("A further phone of mine") { showing(phone, who, key, emptyMap(), "your other phone") }
            if (signedLast.isNotEmpty()) lines += small("This phone signed last: $signedLast")
            lines += button("Ask again") { house(who, key) }
            lines += button("Forget this house") { sure("This phone will be nobody to the house any more. Its key is deleted; to come back, a new code is needed.") { forget() } }
            show(*lines.toTypedArray())
        }, { e: Exception ->
            if (e is Refused && e.message.orEmpty().contains("does not know this phone")) {
                show(title("The house does not know this phone any more"), text("It was removed, its year has ended, or its person is no longer in the house. If the house shows a picture for you, scan it with this phone before you begin again: with its key you come back as the one you were. To begin again is to forget, too, whom this phone knew and what it signed."), button("Scan a picture of the house") { pictured(who, key) }, button("Begin again") { forget() })
            } else {
                show(title("The house is not reached"), text(e.message ?: e.toString()), button("Ask again") { house(who, key) }, button("Forget this house") { sure("Its key is deleted; to come back, a new code is needed.") { forget() } })
            }
        })
    }

    /**
     * An answer to a program's question, before it is signed: the program's words once more, and the answer chosen.
     * This phone signs exactly those, with the answers that were offered and the moment, and the program is handed
     * that. Nothing in the house changes by it, and it looks like nothing that the house asks to have signed.
     */
    private fun answering(phone: Phone, who: Identity, key: PhoneKey, t: JSONObject, answers: List<String>, chosen: String) {
        val program = t.optString("program")
        show(own("A question from $program", t.optString("text")), text("Your answer: $chosen"),
            small("This phone signs the question and your answer, and $program is handed that. Nothing in the house changes by it."),
            button("Sign my answer") {
                work("Signing your answer…", { giving(phone).answer(t.optString("machine"), t.optString("id"), t.optString("programId"), program, t.optString("text"), answers, chosen) }, { _: String -> house(who, key) }, { e: Exception -> no(e, who, key) })
            },
            button("Leave it") { house(who, key) })
    }

    /**
     * A machine is asked to bring itself up to date, or to start again. Said once more before it is asked: it cannot
     * be taken back. The machine's own door decides, and writes down who asked.
     *
     * @param proposal the proposal that this does, to say so afterwards; or nothing
     */
    private fun itself(phone: Phone, who: Identity, key: PhoneKey, machine: String, what: String, all: Boolean, proposal: Map<String, String>?) {
        show(title(if (what == "update") "Bring $machine up to date" else "Start $machine again"),
            text(if (what == "restart") "This ends whatever runs on $machine, also what the house does there. Work on its cards is given its notice first."
                else if (all) "It asks its archives for news and brings up to date everything that is installed on it, also the kernel, the drivers, docker and systemd. Work on its cards is given its notice first."
                else "It asks its archives for news and brings up to date what is installed on it. The kernel, the drivers, docker and systemd are left out."),
            button(if (what == "update") "Bring it up to date" else "Start it again") {
                work("Asking $machine…", {
                    val said = JSONObject(giving(phone).call(what, if (all) mapOf("machine" to machine, "all" to "yes") else mapOf("machine" to machine))).optString("text")
                    if (proposal != null) giving(phone).call("decline", proposal)
                    said
                }, { said: String -> show(text("$machine: $said"), if (signedLast.isEmpty()) text("") else small("This phone signed: $signedLast"), button("Back to the house") { house(who, key) }) }, { e: Exception -> no(e, who, key) })
            },
            button("Leave it") { house(who, key) })
    }

    /** What a program says in its own words: in a dress that nothing of the house's own has. */
    private fun own(heading: String, words: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val colour = 0xFF7A3FA0.toInt()
        background = android.graphics.drawable.GradientDrawable().apply { setStroke(dp(2), colour, dp(7).toFloat(), dp(4).toFloat()); cornerRadius = dp(10).toFloat() }
        setPadding(dp(12), dp(10), dp(12), dp(10))
        addView(TextView(context).apply { text = heading; textSize = 19f; setTypeface(typeface, Typeface.BOLD); setTextColor(colour) })
        addView(TextView(context).apply { text = "In its own words, not the house\u2019s:"; textSize = 13f })
        addView(TextView(context).apply { text = words; textSize = 17f; setTextIsSelectable(true) })
    }

    private fun no(e: Exception, who: Identity, key: PhoneKey) {
        // What the library says of what was chosen, such as an hour that is none, is no word of the house.
        val title = if (e is SignedAlready) "This phone signed, and then something went wrong" else if (e is NotSigned) "This phone did not sign" else if (e is IllegalArgumentException) "That cannot be done so" else "The house said no"
        show(title(title), text(e.message ?: e.toString()), button("Back to the house") { house(who, key) })
    }

    // ── somebody's own room on a machine: opening it, where it is and how to come in, and stopping it ──

    /**
     * A room is opened with the key for SSH of the computer that its person will come in from, and taken away at a computer.
     *
     * @param card whether that machine has a card that might come with the room
     */
    private fun room(phone: Phone, who: Identity, key: PhoneKey, machine: String, said: Map<String, String>, card: Boolean) {
        work("Asking the house…", { JSONObject(giving(phone).call("room", mapOf("machine" to machine) + said)).optJSONArray("machines")?.optJSONObject(0) ?: JSONObject() }, { m: JSONObject ->
            val lines = mutableListOf<View>(title("Your room on $machine"))
            val megabytes = m.optLong("megabytes")
            val has = m.optInt("cpus").toString() + " processors, " + (if (megabytes % 1024 == 0L) "${megabytes / 1024} GB" else "$megabytes MB") + " of memory, " + m.optLong("gigabytes") + " GB of disk" +
                (if (m.optBoolean("card")) ", and the card of $machine" else "") + "."
            fun opens(label: String) {
                val mine = EditText(this).apply { hint = "ssh-ed25519 AAAA…"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD; setSingleLine() }
                lines += text("Whoever has the key that you put here comes into the room. It is the public key for SSH of the computer that you will come in from. There, this shows it, in one line: cat ~/.ssh/id_ed25519.pub")
                lines += mine
                lines += button(label) { room(phone, who, key, machine, mapOf("key" to mine.text.toString().trim()), card) }
                if (card) lines += button("$label, with the card of $machine") { room(phone, who, key, machine, mapOf("key" to mine.text.toString().trim(), "card" to ""), card) }
            }
            if (!m.optBoolean("room")) {
                lines += text("You have no room on $machine" + if (m.optInt("free") > 0) "." else ", and all of its rooms are taken.")
                if (m.optInt("free") > 0) opens("Open a room")
            } else if (!m.optBoolean("runs")) {
                lines += text("It is stopped, and what is in it is still there. It has $has")
                opens("Start it again")
            } else {
                lines += text("It runs: $has")
                lines += text("To come in, from that computer:")
                lines += text("ssh -p " + m.optInt("port") + " " + m.optString("user") + "@" + m.optString("address"))
                if (m.optString("outside").isNotEmpty()) { // a second address of the machine, for whoever is not at home
                    lines += text("When you are not at home:")
                    lines += text("ssh -p " + m.optInt("port") + " " + m.optString("user") + "@" + m.optString("outside"))
                }
                if (m.optString("key").isNotEmpty()) lines += text("The first time, ssh shows the key of what answers. Yours is " + m.optString("key"))
                lines += text("It reaches the internet, and nothing of the house. Whoever runs $machine can see what runs in it. It is taken away at a computer: hermod room --drop")
                lines += button("Stop the room") {
                    show(title("Stop your room on $machine?"), text("What runs in it ends. What is in it stays, and it can be started again."),
                        button("Stop it") { room(phone, who, key, machine, mapOf("close" to "yes"), card) }, button("Leave it") { room(phone, who, key, machine, emptyMap(), card) })
                }
            }
            lines += button("Back to the house") { house(who, key) }
            show(*lines.toTypedArray())
        }, { e: Exception ->
            // Something that was said is refused: why is said, and the room is a tap away again.
            if (said.isEmpty()) no(e, who, key) else show(title(if (e is NotSigned) "This phone did not sign" else "The house said no"), text((e.message ?: e.toString()).replaceFirstChar { it.uppercase() }),
                button("Back to the room") { room(phone, who, key, machine, emptyMap(), card) })
        })
    }

    // ── folders of one's own devices, which a machine of the house carries locked ──

    private fun size(bytes: Long) = if (bytes >= 1_000_000_000L) "%.1f GB".format(java.util.Locale.ROOT, bytes / 1e9) else "%.1f MB".format(java.util.Locale.ROOT, bytes / 1e6)

    /** @param said what is said to the house with the question: a device that is one's own, one to forget, or to try again */
    private fun folders(phone: Phone, who: Identity, key: PhoneKey, said: Map<String, String>) {
        work("Asking the house…", { JSONObject(giving(phone).call("folders", said)) }, { all: JSONObject ->
            val lines = mutableListOf<View>(title("Folders"))
            val machines = all.optJSONArray("machines")
            if ((machines?.length() ?: 0) == 0) lines += text("No machine of the house carries folders for you now.")
            for (i in 0 until (machines?.length() ?: 0)) {
                val m = machines!!.getJSONObject(i)
                val name = m.optString("machine")
                lines += heading(name)
                lines += text("$name keeps folders of your devices, locked. You keep " + size(m.optLong("kept")) + (if (m.optDouble("may") > 9e18) "" else " of the " + size(m.optLong("may")) + " that you may") + " there.")
                val kept = m.optJSONArray("folders")
                var stopped = false
                for (j in 0 until (kept?.length() ?: 0)) {
                    val f = kept!!.getJSONObject(j)
                    stopped = stopped || f.optBoolean("stopped")
                    lines += text(f.optString("label").ifEmpty { "A folder" } + "  —  " + (if (f.optBoolean("stopped")) "stopped" else size(f.optLong("bytes")) + (if (f.optLong("wants") > 0) ", " + size(f.optLong("wants")) + " still to come" else "")))
                    // A folder of one's own can be given to somebody else of the house, and that ended again.
                    val label = f.optString("label").ifEmpty { "A folder" }
                    val its = f.optString("folder")
                    lines += button("Give: $label") { give(phone, who, key, name, its, label) }
                    val given = f.optJSONArray("given")
                    for (g in 0 until (given?.length() ?: 0)) {
                        val to = given!!.getJSONObject(g)
                        lines += text("given to " + to.optString("name") + " until " + to.optString("until"))
                        lines += button("End it: " + to.optString("name")) { planned(phone, who, key, mapOf("change" to "stop", "id" to to.optString("id"))) }
                    }
                }
                val shared = m.optJSONArray("shared")
                if ((shared?.length() ?: 0) > 0) lines += text("Given to you by others:")
                for (j in 0 until (shared?.length() ?: 0)) {
                    val g = shared!!.getJSONObject(j)
                    val of = g.optString("of")
                    lines += text("A folder of $of" + if (g.optBoolean("joined")) ", on a device of yours" else ", not on a device of yours yet. In the app on your device, add a folder with this id, for this machine as an untrusted device, and type the password that $of tells you:")
                    if (!g.optBoolean("joined")) lines += text(g.optString("id"))
                }
                val refused = m.optJSONArray("refused")
                var takenAway = false
                for (j in 0 until (refused?.length() ?: 0)) takenAway = takenAway || refused!!.getJSONObject(j).optString("why").contains("taken away")
                if (stopped || takenAway) {
                    lines += text(if (stopped) "What your devices say they have of a folder does not fit, and the list alone took too much, so it was stopped. Take things out of it on your device first." else "A folder that you had taken away is not taken again by itself.")
                    lines += button("Try again: $name") { folders(phone, who, key, mapOf("machine" to name, "again" to "yes")) }
                }
                for (j in 0 until (refused?.length() ?: 0)) {
                    val r = refused!!.getJSONObject(j)
                    lines += text("Not taken: " + r.optString("label").ifEmpty { "a folder" } + ". " + r.optString("why").replaceFirstChar { it.uppercase() } + ".")
                }
                m.optJSONObject("waiting")?.let { lines += text(size(it.optLong("wants")) + " wants to come, and you may keep " + size(it.optLong("room")) + " more. Nothing of it comes until it fits.") }
                val devices = m.optJSONArray("devices")
                for (j in 0 until (devices?.length() ?: 0)) {
                    val d = devices!!.getJSONObject(j)
                    val id = d.optString("id")
                    lines += text(id.take(7) + "…  " + if (d.optBoolean("here")) "here now" else "not here now")
                    lines += button("Forget " + id.take(7)) { folders(phone, who, key, mapOf("machine" to name, "forget" to id)) }
                }
                val mine = EditText(this).apply { hint = "the id of this phone, from the app"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD; setSingleLine() }
                lines += text("1. Get the app Syncthing-Fork. In it, copy the id of this phone, and put it here:")
                lines += mine
                lines += button("This device is mine: $name") { folders(phone, who, key, mapOf("machine" to name, "device" to mine.text.toString())) }
                lines += text("2. In the app, add a device with this id, and mark it there as an untrusted device:")
                lines += text(m.optString("id"))
                lines += text("and with this address:")
                lines += text(m.optString("at"))
                lines += text("3. In the app, share a folder with that device, and type a password where the app asks for an encryption password for it. Keep the password: with it, a new phone gets everything back.")
            }
            lines += button("Back to the house") { house(who, key) }
            show(*lines.toTypedArray())
        }, { e: Exception ->
            // Something that was said is refused: why is said, and the folders are a tap away again.
            if (said.isEmpty()) no(e, who, key) else show(title("The house said no"), text((e.message ?: e.toString()).replaceFirstChar { it.uppercase() }), button("Back to the folders") { folders(phone, who, key, emptyMap()) })
        })
    }

    /** A line for the house list, signed like any other: the machine then lets their devices have the folder. The password they hear from its owner. */
    private fun give(phone: Phone, who: Identity, key: PhoneKey, machine: String, folder: String, label: String) {
        val whom = EditText(this).apply { hint = "their name in the house"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD; setSingleLine() }
        val (long, chosenLong) = choice("For how long", listOf("a week" to "7d", "a day" to "1d", "a month" to "30d", "a year" to ""))
        show(title("Give $label to somebody"),
            text("Their devices then have it too, through $machine. You tell them the id of the folder, as your app shows it, and its password. Whoever has the password reads and changes what is in it."),
            text("When you end it, nothing new comes to them. What they have by then stays on their devices."), whom, long,
            button("Read what would be signed") {
                val args = mutableMapOf("change" to "allow", "who" to whom.text.toString().trim(), "what" to "folder:$folder", "called" to label)
                if (chosenLong().isNotEmpty()) args["for"] = chosenLong()
                planned(phone, who, key, args)
            }, button("Back to the folders") { folders(phone, who, key, emptyMap()) })
    }

    // ── talking with a program of the house ──

    /** What is said goes to the program as this phone's person, signed like any other question. What it answers is its own words. */
    private fun talk(phone: Phone, who: Identity, key: PhoneKey, name: String, answer: JSONObject?) {
        val words = EditText(this).apply { hint = "say something to $name"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        val lines = mutableListOf<View>(title(name), small("A program of the house. What it answers is its own."))
        answer?.optString("text")?.takeIf { it.isNotEmpty() }?.let { lines += text(it) }
        answer?.optString("page")?.takeIf { it.isNotEmpty() }?.let {
            // A page of the program's own, under a bar that is the app's. Nothing that the house asks for is ever asked in there.
            lines += small("A page of $name's own. The house asks you for nothing in here: no PIN, and nothing to sign.")
            lines += framed(phone, who, key, name, it)
        }
        lines += words
        lines += button("Say") {
            val said = words.text.toString().trim()
            // What the program writes is read as it writes it, if it answers in pieces.
            if (said.isNotEmpty()) workReading("Asking $name…", { more -> JSONObject(phone.call("say", mapOf("program" to name, "text" to said, "pieces" to "yes"), more)) }, { a: JSONObject -> talk(phone, who, key, name, a) },
                { e: Exception -> show(title(if (e is NotSigned) "This phone did not sign" else "That did not work"), text(e.message ?: e.toString()), button("Back") { talk(phone, who, key, name, null) }) })
        }
        lines += button("Back to the house") { house(who, key) }
        show(*lines.toTypedArray())
    }

    /**
     * A page of a program's own, shut in: the library writes into it the rule that lets it load nothing, and here it
     * is given a web view that fetches nothing, reads no file, keeps nothing and goes nowhere. What it says goes to
     * its program as this phone's person, signed like any other question, one thing at a time; an answer that is a
     * page takes its place.
     */
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun framed(phone: Phone, who: Identity, key: PhoneKey, name: String, page: String): View {
        val web = WebView(this)
        web.settings.apply {
            javaScriptEnabled = true // its own scripts; the rule at its top lets it load no others
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            setGeolocationEnabled(false)
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true // wherever it would go, it does not
        }
        var busy = false
        web.addJavascriptInterface(object {
            @JavascriptInterface
            fun post(message: String) {
                val said = Framed.said(message) ?: return
                runOnUiThread {
                    if (!web.isAttachedToWindow) return@runOnUiThread
                    if (busy) { web.evaluateJavascript(Framed.failed(said.id, "one thing at a time"), null); return@runOnUiThread }
                    busy = true
                    io.execute {
                        try {
                            val a = JSONObject(phone.call("say", mapOf("program" to name, "frame" to said.text)))
                            runOnUiThread {
                                busy = false
                                if (!web.isAttachedToWindow) return@runOnUiThread
                                if (a.optString("page").isNotEmpty()) talk(phone, who, key, name, a) else web.evaluateJavascript(Framed.answered(said.id, a.optString("text")), null)
                            }
                        } catch (e: Exception) {
                            runOnUiThread { busy = false; if (web.isAttachedToWindow) web.evaluateJavascript(Framed.failed(said.id, e.message ?: "that did not work"), null) }
                        }
                    }
                }
            }
        }, Framed.BRIDGE)
        web.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { web.post { web.destroy() } } // it is gone with the screen that showed it
        })
        web.loadDataWithBaseURL(null, Framed.page(page), "text/html", "utf-8", null)
        return FrameLayout(this).apply {
            setBackgroundColor(0xFF888888.toInt())
            setPadding(dp(2), dp(2), dp(2), dp(2))
            addView(web, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(420)))
        }
    }

    // ── this phone's own model, lent to the house ──

    private fun ownModel(phone: Phone, who: Identity, key: PhoneKey) {
        work("Looking at this phone…", { lent?.let { OwnModel.Found(it, false, "") } ?: Pretend.model(pretend)?.let { OwnModel.Found(it, false, "") } ?: OwnModel.look() }, { found: OwnModel.Found ->
            val lines = mutableListOf<View>(title("This phone's model"))
            val model = found.model
            if (model == null) {
                lines += text(if (found.fetchable) "This phone can have a model of its own." else "This phone has no model of its own to lend.")
                if (found.why.isNotEmpty()) lines += small(found.why)
                if (found.fetchable) lines += button("Fetch it") { workOrBack("The system fetches the model. It is large, and this takes a while…", { OwnModel.fetch() }, { _: Unit -> ownModel(phone, who, key) }, { ownModel(phone, who, key) }) }
            } else {
                lines += text("It has " + model.name + ", which answers on the phone itself.")
                if (lends) {
                    lines += text("It lends now, for as long as this app is on the screen. Questions answered: $answered")
                    lines += button("Stop lending") { lendOff(); ownModel(phone, who, key) }
                } else {
                    if (lendingStopped.isNotEmpty()) lines += small("It stopped: $lendingStopped")
                    lines += text("Lent, the house can ask it while this app is on the screen: you from wherever you are in the house, and whoever you give it to. Nobody else, and what the house allows for its models holds for it too.")
                    lines += button("Lend it") { lent = model; lendingStopped = ""; lends = true; lendOn(); ownModel(phone, who, key) }
                }
                lines += heading("Give the use of it")
                val whom = EditText(this).apply { hint = "their name in the house"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD; setSingleLine() }
                val (long, chosenLong) = choice("For how long", listOf("a week" to "7d", "a day" to "1d", "a month" to "30d", "a year" to ""))
                lines += whom
                lines += long
                lines += button("Read what would be signed") {
                    val args = mutableMapOf("change" to "allow", "who" to whom.text.toString().trim(), "what" to "phone:" + who.key.take(16))
                    if (chosenLong().isNotEmpty()) args["for"] = chosenLong()
                    planned(phone, who, key, args)
                }
                lines += small("To end it: What I gave, on the first screen.")
            }
            lines += button("Back to the house") { house(who, key) }
            show(*lines.toTypedArray())
        }, { e: Exception -> show(title("That did not work"), text(e.message ?: e.toString()), button("Back to the house") { house(who, key) }) })
    }

    /** Lend, if its person said so and the app is on the screen: ask the house for questions, one round after the other. */
    private fun lendOn() {
        val model = lent ?: return
        val who = kept.who() ?: return
        val key = held() ?: return
        if (!lends || !onScreen || lender?.isAlive == true) return
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // a phone that lends is left lying, and must stay awake for it
        // A phone of its own for it: a round waits for a question, and the screen is not to wait with it.
        val lending = Lending(phone(who, key), model)
        lender = Thread({
            while (lends && onScreen) {
                try {
                    if (lending.round()) answered++
                } catch (e: Unreachable) {
                    try { Thread.sleep(5000) } catch (i: InterruptedException) { break }
                } catch (e: Exception) {
                    lendingStopped = e.message ?: e.toString() // the house said no: it does not know this phone any more, or will not have its model
                    lends = false
                }
            }
            try { lending.stop() } catch (e: Exception) { /* the house notices by itself within a minute */ }
            runOnUiThread { if (!lends || !onScreen) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }, "lends").apply { isDaemon = true; start() }
    }

    private fun lendOff() { lends = false }

    private fun ask(phone: Phone, who: Identity, key: PhoneKey, what: String, args: Map<String, String>) {
        // What a model answers is read as it is written; the whole takes its place when it is there.
        val reads = what == "ask"
        workReading("Asking the house…", { more -> JSONObject(if (reads) phone.call(what, args + ("pieces" to "yes"), more) else giving(phone).call(what, args)).optString("text") }, { said: String ->
            show(text(said), if (signedLast.isEmpty()) text("") else small("This phone signed: $signedLast"), button("Back to the house") { house(who, key) })
        }, { e: Exception ->
            show(title(if (e is NotSigned) "This phone did not sign" else "The house said no"), text(e.message ?: e.toString()), button("Back to the house") { house(who, key) })
        })
    }

    // ── giving, and taking back: a change to the house list, read before it is signed ──

    private fun choice(label: String, choices: List<Pair<String, String>>): Pair<View, () -> String> {
        val group = RadioGroup(this)
        choices.forEachIndexed { i, c -> group.addView(RadioButton(this).apply { text = c.first; textSize = 17f; id = 1000 + i; tag = c.second }) }
        group.check(1000)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(heading(label)); addView(group) }
        return box to { group.findViewById<RadioButton>(group.checkedRadioButtonId).tag as String }
    }

    private fun giving(phone: Phone, who: Identity, key: PhoneKey, status: JSONObject) {
        work("Asking the house…", { giving(phone).whom() }, { people: List<Whom> ->
            val whom = mutableListOf("everyone of the house" to "everyone")
            val groups = people.flatMap { it.groups }.toSortedSet()
            for (g in groups) if (g != "admins" && g != "owners") whom += "whoever is in $g" to "group:$g"
            for (p in people) whom += p.words to p.said
            val things = mutableListOf("the models of the house" to "models")
            val machines = status.optJSONArray("machines")
            for (i in 0 until (machines?.length() ?: 0)) {
                val m = machines!!.getJSONObject(i)
                val kinds = sortedSetOf<String>()
                val offers = m.optJSONArray("offers")
                for (j in 0 until (offers?.length() ?: 0)) kinds += offers!!.getJSONObject(j).optString("kind")
                if ("card" in kinds) things += "the cards of ${m.optString("name")}" to m.optString("name") + "/cards"
                if ("storage" in kinds) things += "space on ${m.optString("name")}" to m.optString("name") + "/storage"
            }
            val (toWhom, chosenWho) = choice("To whom", whom)
            val (what, chosenWhat) = choice("What", things)
            val (long, chosenLong) = choice("For how long", listOf("a day" to "1d", "three hours" to "3h", "a week" to "7d", "a month" to "30d", "a year" to ""))
            show(title("Give the use of something"), toWhom, what, long,
                button("Read what would be signed") {
                    val args = mutableMapOf("change" to "allow", "who" to chosenWho(), "what" to chosenWhat())
                    people.firstOrNull { it.said == args["who"] }?.let { args["named"] = it.name } // the name that stood here is under the signature
                    if (chosenLong().isNotEmpty()) args["for"] = chosenLong()
                    planned(phone, who, key, args)
                }, button("Back to the house") { house(who, key) })
        }, { e: Exception -> show(title("The house said no"), text(e.message ?: e.toString()), button("Back to the house") { house(who, key) }) })
    }

    /**
     * One of this person's own cameras or microphones, to one person: a group or everybody is not offered. For ten minutes
     * unless they choose otherwise. Whoever may not read who is in the house types whom they mean. Whom the house has not
     * confirmed is not offered: the machine would open it to nobody else, and no app can confirm anybody.
     */
    private fun givingOwn(phone: Phone, who: Identity, key: PhoneKey, me: JSONObject, one: Sense) {
        val known = me.optBoolean("lends") || me.optBoolean("letsIn")
        work("Asking the house…", { if (known) giving(phone).whom().filter { !it.isMe } else emptyList() }, { all: List<Whom> ->
            val people = all.filter { it.mayHave }; val others = all.filter { !it.mayHave }
            val typed = EditText(this).apply { hint = "their name in the house"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD; setSingleLine() }
            val (toWhom, chosenWho) = if (all.isEmpty()) typed to { typed.text.toString() } else if (people.isEmpty()) text("There is nobody yet to whom it can be given.") to { "" } else choice("To whom", people.map { it.forCamera to it.said })
            val (long, chosenLong) = choice("For how long", listOf("ten minutes" to "once", "three hours" to "3h", "a day" to "1d", "a week" to "7d", "a month" to "30d"))
            val (days, chosenDays) = choice("On", listOf("every day" to "", "weekdays" to "mon,tue,wed,thu,fri", "weekends" to "sat,sun", "Mondays" to "mon", "Tuesdays" to "tue", "Wednesdays" to "wed", "Thursdays" to "thu", "Fridays" to "fri", "Saturdays" to "sat", "Sundays" to "sun"))
            fun hour(asks: String) = EditText(this).apply { hint = asks; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD; setSingleLine() }
            val from = hour("from, such as 09:00; or leave it empty")
            val till = hour("until, such as 18:00")
            val lines = mutableListOf<View>(title("Give ${one.name} of ${one.machine}"), text("Whoever you give it to " + (if (one.sort == "camera") "sees what your camera sees" else "hears what your microphone hears") + ", and can keep it."), toWhom)
            if (others.isNotEmpty()) lines += text("Not offered here: " + others.joinToString("; ") { it.forCamera } + ".")
            lines += button("How somebody is confirmed") { show(title("How somebody is confirmed"), text(Confirming.HOW), button("Back") { givingOwn(phone, who, key, me, one) }) }
            if (all.isEmpty() || people.isNotEmpty()) lines += listOf(long, days, from, till,
                button("Read what would be signed") {
                    val whom = chosenWho(); val named = people.firstOrNull { it.said == whom }?.name.orEmpty(); val lasts = chosenLong(); val on = chosenDays(); val begins = from.text.toString(); val ends = till.text.toString()
                    read(phone, who, key) { it.planned(it.given(it.own(one), it.somebody(whom, named), lasts, on, begins, ends)) }
                })
            lines += button("Back to the house") { house(who, key) }
            show(*lines.toTypedArray())
        }, { e: Exception -> no(e, who, key) })
    }

    private fun giving(phone: Phone) = Giving(phone, JdkChecks, kept)

    /** Every change is thought through by the library first: the sentence that is read here and the line that is signed are made from the same. */
    private fun read(phone: Phone, who: Identity, key: PhoneKey, done: Map<String, String>? = null, what: (Giving) -> Giving.Planned) {
        val giving = giving(phone)
        work("Asking the house…", { what(giving) }, { planned: Giving.Planned ->
            if (planned.look == null) signing(phone, who, key, giving, planned, done) else looking(who, key, planned, planned.look!!) { signing(phone, who, key, giving, planned, done) }
        }, { e: Exception -> no(e, who, key) })
    }

    /** What comes before a change is signed: a name that moved is read; of another phone it is said first whether it uses the app, and then its code is scanned, or its digits compared. */
    private fun looking(who: Identity, key: PhoneKey, planned: Giving.Planned, look: Look, goOn: () -> Unit) {
        val no = button("No") { house(who, key) }
        val yes = { planned.looked(); goOn() }
        if (look.digits.isEmpty()) { show(title("Look at this first"), text(look.says), button(look.yes) { yes() }, no); return }
        fun app(wrong: String) {
            show(title("Look at this first"), text(look.scan), text(wrong),
                button("Scan its code") {
                    scans("The code on the other phone") { read ->
                        try { planned.scanned(read); goOn() } catch (e: NotSigned) { if (planned.isOver) no(e, who, key) else app(e.message.orEmpty()) }
                    }
                },
                button("Compare the digits") { show(title("Compare the digits"), heading(look.digits), text(look.then), button(look.yes) { yes() }, button("Scan it after all") { app("") }, no) }, no)
        }
        show(title("Look at this first"), text(look.says),
            button("In the Hermod app") { app("") },
            button("In a browser") { show(title("There is nothing to compare"), text(look.browser), button("Go on all the same") { planned.lookedWithoutComparing(); goOn() }, no) }, no)
    }

    private fun gave(phone: Phone, who: Identity, key: PhoneKey) {
        work("Asking the house…", { giving(phone).gave() }, { all: List<Gave> ->
            val lines = mutableListOf<View>(title("What I gave"))
            if (all.isEmpty()) lines += text("Nothing.")
            for (it in all) {
                if (it.isMissing) {
                    lines += text("This phone signed, and the machine with the page does not show it: " + it.mine)
                    lines += small("If you took it back elsewhere, that is why. If not, look at a computer: hermod can")
                    lines += button("I know: " + it.id) { giving(phone).forget(it.id); gave(phone, who, key) }
                } else if (it.words.isEmpty()) {
                    lines += text("This phone took this back " + it.tookBack + " ago: " + it.mine)
                    lines += small("That the house has heard of it, a phone cannot know. A computer shows what counts: hermod can")
                    lines += button("I know: " + it.id) { giving(phone).forget(it.id); gave(phone, who, key) }
                } else {
                    lines += text(it.words)
                    if (it.mine.isNotEmpty()) lines += small("What this phone signed: " + it.mine)
                    if (it.tookBack.isNotEmpty()) lines += small("This phone took it back " + it.tookBack + " ago, and the machine with the page still shows it.")
                    lines += button("Take back: " + it.id) { planned(phone, who, key, mapOf("change" to "stop", "id" to it.id)) }
                }
            }
            lines += button("Back to the house") { house(who, key) }
            show(*lines.toTypedArray())
        }, { e: Exception -> no(e, who, key) })
    }

    // ── letting somebody in: this phone shows the code, and signs for whoever answers it ──

    private fun inviting(phone: Phone, who: Identity, key: PhoneKey) {
        val name = EditText(this).apply { hint = "their name"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS; setSingleLine() }
        val (group, chosenGroup) = choice("In which group", listOf("household" to "household", "friends" to "friends", "guests" to "guests"))
        val (long, chosenLong) = choice("For how long", listOf("a year" to "", "a day" to "1d", "three days" to "3d", "a week" to "7d", "a month" to "30d"))
        show(title("Invite somebody"), text("Somebody who has a phone and nothing else of the house. Their phone reads a code from this one, they write down 24 words, and you sign for them here."),
            small("To invite somebody is not to confirm them. Before a camera or a microphone can be given to them, the house confirms them, at the computer that has its key; or invite them there: hermod invite <name> --confirm"),
            name, group, long,
            button("Show them a code") {
                if (name.text.isBlank()) return@button
                val called = java.text.Normalizer.normalize(name.text.toString().trim(), java.text.Normalizer.Form.NFC) // as the house writes it down
                val args = mutableMapOf("invite" to "yes", "name" to called, "groups" to chosenGroup())
                if (chosenLong().isNotEmpty()) args["for"] = chosenLong()
                showing(phone, who, key, args, called + "'s phone")
            }, button("Back to the house") { house(who, key) })
    }

    private fun showing(phone: Phone, who: Identity, key: PhoneKey, args: Map<String, String>, whose: String) {
        work("Asking the house…", { JSONObject(phone.call("pair", args)) }, { shown: JSONObject ->
            val link = shown.optString("url")
            val mine = show(title("Show this to $whose"), picture(link), small(link), text("It is good for ten minutes and for one phone. This waits for it."), button("Not now") { house(who, key) })
            io.execute {
                val until = System.currentTimeMillis() + 10 * 60_000
                while (shown(mine) && System.currentTimeMillis() < until) {
                    try {
                        val answer = JSONObject(phone.call("paired", mapOf("pairing" to shown.optString("pairing"))))
                        if (answer.optBoolean("answered")) { runOnUiThread { if (shown(mine)) read(phone, who, key) { it.paired(args, answer.toString()) } }; return@execute }
                    } catch (e: Unreachable) { /* the house is not reached now; it is asked again */ } catch (e: Exception) {
                        runOnUiThread { if (shown(mine)) show(title("The house said no"), text(e.message ?: e.toString()), button("Back to the house") { house(who, key) }) }
                        return@execute
                    }
                    try { Thread.sleep(1500) } catch (e: InterruptedException) { return@execute }
                }
            }
        }, { e: Exception -> show(title("The house said no"), text(e.message ?: e.toString()), button("Back to the house") { house(who, key) }) })
    }

    private fun shown(screen: Int) = shown == screen

    /** A code for another phone to read. */
    private fun picture(code: String): View = ImageView(this).apply { setImageBitmap(BarcodeEncoder().encodeBitmap(code, BarcodeFormat.QR_CODE, dp(300), dp(300))); adjustViewBounds = true; contentDescription = "a code for another phone" }

    /** A change as it was chosen on a screen here, or as a program proposes it. */
    private fun planned(phone: Phone, who: Identity, key: PhoneKey, args: Map<String, String>, done: Map<String, String>? = null) = read(phone, who, key, done) { it.change(args) }

    /** @param done a proposal that is done with once this is signed: where it waits, and its number */
    private fun signing(phone: Phone, who: Identity, key: PhoneKey, giving: Giving, planned: Giving.Planned, done: Map<String, String>?) {
        run {
            val lines = mutableListOf<View>(title("Sign this?"))
            for (line in planned.says) lines += text(line)
            lines += small("Signed with this phone's key, in your name. The phone signs this and nothing else, and only now that you say so.")
            lines += button("Sign") {
                signedLast = ""
                work("Signing…", {
                    val said = JSONObject(giving.sign(planned)).optString("text")
                    val lines = signedLast // what is said afterwards is the change that was signed, and not the errand that clears the proposal away
                    // Whatever becomes of that errand, the change is signed, and that is what is said first.
                    val left = try { if (done != null) giving(phone).call("decline", done); "" } catch (e: Exception) { "What was asked of you could not be put away, and may be shown once more: " + e.message }
                    signedLast = lines
                    said to left
                }, { (said, left): Pair<String, String> ->
                    show(text(said), small("This phone signed: $signedLast"), small(left), button("Back to the house") { house(who, key) })
                }, { e: Exception -> no(e, who, key) })
            }
            lines += button("No") { house(who, key) }
            show(*lines.toTypedArray())
        }
    }

    private fun forget() {
        KeystoreKeys.forget()
        SeedKeys.forget()
        kept.forget()
        signedLast = ""
        lastEndpoint = null
        welcome()
    }

    // ── what is under the screens ──

    private fun phone(who: Identity, key: PhoneKey): Phone {
        val endpoints = kept.endpoints()
        val transport = FailoverTransport(
            initial = endpoints,
            connect = { HttpsTransport.forEndpoint(it, if (kept.endpoints().size > 1) 4_000 else 10_000) },
            onUpdated = { kept.keepEndpoints(it) },
            preferredBase = lastEndpoint,
            onReached = { lastEndpoint = it.base },
        )
        // What the library would sign is written down in words before it is signed, so that it can be shown.
        val signs = Signs { q -> signedLast = if (q.what == "sign" && signedLast.isNotEmpty()) signedLast + "; " + inWords(q.asked) else inWords(q.asked); null }
        return Phone(who, key, transport, now = System::currentTimeMillis, random = { n -> ByteArray(n).also(chance::nextBytes) }, pause = Thread::sleep, signs = signs)
            .apply { waits = Phone.Waits { runOnUiThread { waiting?.text = it } } }
    }

    private fun inWords(asked: Asked): String = when (asked) {
        is Asked.Record -> "a line for the house list, a " + asked.type + " (" + asked.body.keys.joinToString(", ") + ")"
        is Asked.Request -> "a request to a machine of the house: " + asked.taskType + (if (asked.params.isEmpty()) "" else ", with " + asked.params.joinToString(", "))
    }

    /** What the screen says while something is waited for: the library says it, when a machine takes nothing yet. */
    private var waiting: TextView? = null

    /** Do something that takes a moment away from the screen, and come back with it; what goes wrong is said. */
    private fun <T> work(saying: String, what: () -> T, then: (T) -> Unit, wrong: (Exception) -> Unit) {
        val words = text(saying)
        val mine = show(words)
        waiting = words
        io.execute {
            try {
                val got = what()
                runOnUiThread { if (shown == mine) then(got) }
            } catch (e: Exception) {
                runOnUiThread { if (shown == mine) wrong(e) }
            }
        }
    }

    /** The same, for an answer that is read as it is written: what was written so far is shown below, until the whole is there. */
    private fun <T> workReading(saying: String, what: ((String) -> Unit) -> T, then: (T) -> Unit, wrong: (Exception) -> Unit) {
        val growing = text("")
        val words = text(saying)
        val mine = show(words, growing)
        waiting = words
        io.execute {
            try {
                val got = what { more -> runOnUiThread { if (shown == mine) growing.append(more) } }
                runOnUiThread { if (shown == mine) then(got) }
            } catch (e: Exception) {
                runOnUiThread { if (shown == mine) wrong(e) }
            }
        }
    }

    /** The same, and what goes wrong is shown with a way back. */
    private fun <T> workOrBack(saying: String, what: () -> T, then: (T) -> Unit, back: () -> Unit) =
        work(saying, what, then) { e: Exception -> show(title("That did not work"), text(e.message ?: e.toString()), button("Back") { back() }) }

    private fun show(vararg views: View): Int {
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) // a screen that must not be pictured says so after this
        page.removeAllViews()
        for (v in views) page.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
        return ++shown
    }

    private fun sure(what: String, then: () -> Unit) {
        AlertDialog.Builder(this).setMessage(what).setPositiveButton("Yes") { _, _ -> then() }.setNegativeButton("No", null).show()
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun title(s: String) = TextView(this).apply { text = s; textSize = 26f; setTypeface(typeface, Typeface.BOLD) }
    private fun heading(s: String) = TextView(this).apply { text = s; textSize = 19f; setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(10), 0, 0) }
    private fun text(s: String) = TextView(this).apply { text = s; textSize = 17f; setTextIsSelectable(true) }
    private fun small(s: String) = TextView(this).apply { text = s; textSize = 13f }
    private fun button(s: String, on: () -> Unit) = Button(this).apply { text = s; isAllCaps = false; textSize = 17f; setOnClickListener { on() } }
}
