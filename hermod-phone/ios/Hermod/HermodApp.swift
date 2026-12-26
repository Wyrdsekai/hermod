import AVFoundation
import CoreImage.CIFilterBuiltins
import HermodPhone
import SwiftUI
import WebKit

/// The whole app: an iPhone becomes a phone of a house, sees what the house has free, keeps a card for its person and
/// gives it back, asks a model, gives and takes back, and lets somebody in. Everything that it asks, it signs with a
/// key of its own, and it reads what it signs. It is one screen that changes; the library decides everything.
@main
struct HermodApp: App {
    @StateObject private var house = House()
    @Environment(\.scenePhase) private var phase
    var body: some Scene {
        WindowGroup { Screen().environmentObject(house).onAppear { house.begin() } }
            .onChange(of: phase) { _, now in house.onScreen(now == .active) } // it lends its model only while it is on the screen
    }
}

/// One thing on the screen.
enum Item {
    case title(String), heading(String), text(String), small(String), words(String)
    case button(String, () -> Void)
    case field(String, String)               // under which name what is typed is kept, and what it asks for
    case choice(String, String, [(String, String)]) // the same, a heading, and what there is to choose: as it is shown, and as it is said to the house
    case picture(UIImage)
    case waiting                             // what the library says while it waits
    case growing                             // what was written so far of an answer that is read as it is written
    case own(String, String)                 // what a program says in its own words: its heading, and the words
    case framed(String, (String, @escaping (String) -> Void) -> Void) // a program's own page as it wrote it; and what to do with what the page says, with the way to hand it a script back
}

/// A page of a program's own, shut in: the library writes into it the rule that lets it load nothing, and here it is
/// given a web view that keeps nothing and goes nowhere. What it says is handed on, and nothing else leaves it.
struct FramedPage: UIViewRepresentable {
    let page: String
    let said: (String, @escaping (String) -> Void) -> Void

    func makeCoordinator() -> Door { Door() }

    func makeUIView(context: Context) -> WKWebView {
        let made = WKWebViewConfiguration()
        made.websiteDataStore = .nonPersistent()
        made.userContentController.add(context.coordinator, name: Framed.shared.HANDLER)
        let web = WKWebView(frame: .zero, configuration: made)
        web.navigationDelegate = context.coordinator
        context.coordinator.web = web
        return web
    }

    func updateUIView(_ web: WKWebView, context: Context) {
        context.coordinator.said = said
        if context.coordinator.page != page { // another page of the program's takes its place
            context.coordinator.page = page
            context.coordinator.loading = true
            web.loadHTMLString(Framed.shared.page(html: page), baseURL: nil)
        }
    }

    final class Door: NSObject, WKScriptMessageHandler, WKNavigationDelegate {
        weak var web: WKWebView?
        var page: String?
        var loading = false
        var said: ((String, @escaping (String) -> Void) -> Void)?

        func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
            guard let text = message.body as? String else { return }
            said?(text) { script in self.web?.evaluateJavaScript(script, completionHandler: nil) }
        }

        /// It is loaded as it was handed over, and wherever it would go after that, it does not.
        func webView(_ web: WKWebView, decidePolicyFor action: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            if loading, action.targetFrame?.isMainFrame == true { loading = false; decisionHandler(.allow) } else { decisionHandler(.cancel) }
        }
    }
}

struct Screen: View {
    @EnvironmentObject var house: House

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                ForEach(Array(house.items.enumerated()), id: \.offset) { _, item in row(item) }
            }.padding(20).frame(maxWidth: .infinity, alignment: .leading)
        }.scrollDismissesKeyboard(.immediately).sheet(isPresented: $house.scanning) {
            #if DEBUG && targetEnvironment(simulator)
            Typed { code in house.scanned(code) } // a simulator has no camera
            #else
            Scanner { code in house.scanned(code) }
            #endif
        }
    }

    @ViewBuilder private func row(_ item: Item) -> some View {
        switch item {
        case .title(let s): Text(s).font(.largeTitle).bold()
        case .heading(let s): Text(s).font(.title3).bold().padding(.top, 8)
        case .framed(let page, let said): FramedPage(page: page, said: said).frame(height: 420).border(Color.secondary, width: 2)
        case .growing: Text(house.growing).font(.body)
        case .waiting: if !house.waiting.isEmpty { Text(house.waiting).font(.body) }
        case .own(let heading, let words): // in a dress that nothing of the house's own has
            VStack(alignment: .leading, spacing: 6) {
                Text(heading).font(.headline).foregroundStyle(Color.purple)
                Text("In its own words, not the house\u{2019}s:").font(.footnote).foregroundStyle(.secondary)
                Text(words).font(.body).textSelection(.enabled)
            }.padding(12).frame(maxWidth: .infinity, alignment: .leading)
                .overlay(RoundedRectangle(cornerRadius: 10).strokeBorder(Color.purple, style: StrokeStyle(lineWidth: 2, dash: [7, 4])))
        case .text(let s): Text(s).font(.body).textSelection(.enabled)
        case .small(let s): Text(s).font(.footnote).foregroundStyle(.secondary).textSelection(.enabled)
        case .words(let s): Text(s).font(.system(.title3, design: .monospaced))
        case .button(let s, let on): Button(action: on) { Text(s).frame(maxWidth: .infinity) }.buttonStyle(.bordered).controlSize(.large)
        case .field(let name, let asks):
            TextField(asks, text: Binding(get: { house.typed[name] ?? "" }, set: { house.typed[name] = $0 }), axis: .vertical)
                .textFieldStyle(.roundedBorder).textInputAutocapitalization(.never).autocorrectionDisabled().accessibilityIdentifier(name)
        case .choice(let name, let heading, let all):
            VStack(alignment: .leading, spacing: 6) {
                Text(heading).font(.title3).bold()
                ForEach(all, id: \.1) { shown, said in
                    Button { house.typed[name] = said } label: { Label(shown, systemImage: (house.typed[name] ?? all.first?.1) == said ? "largecircle.fill.circle" : "circle") }
                        .buttonStyle(.plain).padding(.vertical, 4)
                }
            }
        case .picture(let image): Image(uiImage: image).interpolation(.none).resizable().scaledToFit().frame(maxWidth: 300)
        }
    }
}

final class House: ObservableObject {
    @Published var items: [Item] = []
    @Published var typed: [String: String] = [:]
    @Published var waiting = "" // while a machine takes nothing yet, and is asked once more
    @Published var growing = "" // what was written so far of an answer that is read as it is written
    @Published var scanning = false

    private let kept = UserDefaults.standard
    private let work = DispatchQueue(label: "org.wyrdsekai.hermod.phone")
    /// Counts the screens: what was begun for an earlier one says nothing once another is shown.
    private var shown = 0
    private var scanFor: ((String) -> Void)?
    private let signs = Saying()
    /// Last reachable page base URL in this session, so navigation does not re-probe a blackholed network.
    private var lastEndpoint: String?
    /// Lending this phone's own model: whether its person switched it on, what it lends, and how that goes.
    private var lends = false
    private var isOnScreen = true
    private var lending = false
    private var answered = 0
    private var lendingStopped = ""
    private var lent: PhoneModel?

    /// What this phone signed, in words, for its person to see. Whether it signs, the library says before this is asked.
    private final class Saying: NSObject, Signs {
        var last = ""
        func refuses(q: Question) -> String? {
            let now = HeldKt.inWords(asked: q.asked)
            last = q.what == "sign" && !last.isEmpty ? last + "; " + now : now
            return nil
        }
    }

    /// What the library says while it waits before it asks a machine once more.
    private final class Waiting: NSObject, PhoneWaits {
        let tell: (String) -> Void
        init(_ tell: @escaping (String) -> Void) { self.tell = tell }
        func says(text: String) { tell(text) }
    }

    /// Where the library keeps what this phone knows by itself: whom it has looked at, and what it signed. It goes with
    /// the house, and into no backup: it says who may see through which camera. It is written before the signature leaves.
    private final class Knows: NSObject, Keeps {
        private static let file = URL.applicationSupportDirectory.appending(path: "knows.json")
        func kept() -> String { (try? String(contentsOf: Self.file, encoding: .utf8)) ?? "" }
        func keep(text: String) {
            var file = Self.file
            try? FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
            try? Data(text.utf8).write(to: file, options: [.atomic, .completeFileProtection])
            var here = URLResourceValues(); here.isExcludedFromBackup = true
            try? file.setResourceValues(here)
        }
        static func forget() { try? FileManager.default.removeItem(at: file) }
    }

    private func giving(_ phone: Phone) -> Giving { Giving(phone: phone, checks: Keys.checks, keeps: Knows()) }

    // ── what is kept ──

    private var who: Identity? { (kept.string(forKey: "who")).flatMap { try? Identity.companion.from(kept: $0) } }
    private var base: String { kept.string(forKey: "base") ?? "" }
    private var authority: Data? { kept.data(forKey: "authority") }
    private var fromWords: Bool { kept.bool(forKey: "fromWords") }

    private var endpoints: [Endpoint] {
        let saved = Endpoint.companion.fromKept(text: kept.string(forKey: "endpoints") ?? "")
        if !saved.isEmpty { return saved }
        return base.isEmpty ? [] : [Endpoint(base: base, authorityBase64: authority?.base64EncodedString())]
    }

    private func keep(_ who: Identity, _ base: String, _ authority: Data?, fromWords: Bool) {
        Keys.keep()
        kept.set(who.kept(), forKey: "who"); kept.set(base, forKey: "base"); kept.set(false, forKey: "known"); kept.set(fromWords, forKey: "fromWords")
        kept.removeObject(forKey: "endpoints")
        lastEndpoint = nil
        if let authority { kept.set(authority, forKey: "authority") } else { kept.removeObject(forKey: "authority") }
    }

    private func forget() {
        Keys.forget()
        Knows.forget()
        for name in ["who", "base", "authority", "endpoints", "known", "fromWords"] { kept.removeObject(forKey: name) }
        signs.last = ""
        lastEndpoint = nil
        welcome()
    }

    private func phone(_ who: Identity, _ key: PhoneKey) -> Phone {
        let transport = HeldKt.failoverTransport(
            endpoints: endpoints,
            connect: { ep in Page(base: ep.base, authority: ep.authorityBase64.flatMap { Data(base64Encoded: $0) }, connectTimeout: self.endpoints.count > 1 ? 4.0 : nil).transport },
            onUpdated: { fresh in self.kept.set(Endpoint.companion.kept(endpoints: fresh), forKey: "endpoints") },
            preferredBase: lastEndpoint,
            onReached: { ep in self.lastEndpoint = ep.base }
        )
        let phone = HeldKt.phone(identity: who, key: key, transport: transport, signs: signs)
        phone.waits = Waiting { text in DispatchQueue.main.async { self.waiting = text } }
        return phone
    }

    // ── the screens ──

    func begin() {
        if kept.bool(forKey: "fresh") { Keys.forget(); Knows.forget(); for name in ["who", "base", "authority", "endpoints", "known", "fromWords"] { kept.removeObject(forKey: name) } } // as a phone that has never seen a house: for trying it
        if let link = kept.string(forKey: "link"), who == nil { handed(link); return } // handed over when it was started, as if it had been scanned
        guard let who, let key = Keys.held() else { welcome(); return }
        if kept.bool(forKey: "known") { house(who, key) } else { waiting(who, key) }
    }

    func scanned(_ code: String) {
        scanning = false
        let use = scanFor
        scanFor = nil
        if let use { use(code) } else { found(code) }
    }

    private func welcome() {
        show([.title("Hermod"), .text("Somebody of the house shows a QR code: at a computer with \"hermod phone add\", or on a phone that is theirs already."),
              .button("Scan the code") { self.scanFor = nil; self.scanning = true },
              .field("link", "or the link that it stands for"), .button("Go on with the link") { self.handed(self.typed["link"] ?? "") },
              .button("I have my 24 words") { self.comingBack() }])
    }

    private struct Found { let link: String; let base: String; let authority: Data?; let named: Bool; let slot: Slot }

    private func page(_ f: Found) -> Page { Page(base: f.base, authority: f.authority) }

    /// The authority of the house at an address: the one that the link names, and no other; or, for a link that names none, the one that is shown.
    private func believed(_ link: String) throws -> (String, Data?, Bool) {
        let whole = link.trimmingCharacters(in: .whitespacesAndNewlines)
        let base = try Pairing.shared.base(link: whole.contains("#") ? whole : whole + "/#")
        let print = whole.contains("#") ? try Pairing.shared.print(link: whole) : nil
        let authority = Page.shown(base)
        if let print {
            // The first time, the iPhone asks whether this app may reach the network at home, and until that is answered nothing is reached.
            guard let authority else { throw Said("The machine with the page was not reached. If the iPhone has just asked about the local network, allow it and try again.") }
            guard HeldKt.printOf(authority: authority) == print else { throw Said("The machine at that address is not the one that the code is from.") }
        }
        return (base, authority, print != nil)
    }

    /// What was typed, or came when it was started: a link of the house, and never a picture that is for this app's own camera.
    private func handed(_ link: String) {
        do { found(try Pairing.shared.typed(link: link)) } catch { show([.title("That did not work"), .text(error.said), .button("Back") { self.welcome() }]) }
    }

    private func read(_ link: String) throws -> Found {
        let (base, authority, named) = try believed(link)
        let slot = try Pairing.shared.look(transport: Page(base: base, authority: authority).transport, link: link.trimmingCharacters(in: .whitespacesAndNewlines))
        return Found(link: link, base: base, authority: authority, named: named, slot: slot)
    }

    private func found(_ link: String) {
        attempt("Looking at the house…", { try self.read(try Pairing.shared.toJoin(text: link)) }, then: { f in self.confirm(f) }, back: { self.welcome() })
    }

    /// A picture that the house shows to somebody who is in it: whoever has its key asks whether this phone is their own.
    private func pictured(_ who: Identity, _ key: PhoneKey) {
        let back = Item.button("Back to the house") { self.house(who, key) }
        scanFor = { read in
            self.attempt("Looking at the picture…", { () -> Found in
                try Confirming.shared.check(text: read, me: who)
                return try self.read(read)
            }, then: { f in
                let asks = Confirming.shared.asking(slot: f.slot, me: who, key: key.spki)
                if !asks.isAnswerable { self.show([.title("This phone cannot answer"), .text(asks.says), back]); return }
                self.show([.title("Is this phone yours?"), .text(asks.says),
                           .button(asks.yes) {
                               self.attempt("Answering…", { try self.giving(self.phone(who, key)).answers(transport: self.page(f).transport, slot: f.slot) }, then: { refused in
                                   self.awaited(who, key, refused)
                               }, wrong: { error in self.no(error, who, key) })
                           }, .button("No") { self.house(who, key) }])
            }, wrong: { error in self.no(error, who, key) })
        }
        scanning = true
    }

    /// Whether the house confirmed this phone is read in the house's own line, and not taken from whoever passed the answer on.
    private func awaited(_ who: Identity, _ key: PhoneKey, _ refused: String) {
        let back = Item.button("Back to the house") { self.house(who, key) }
        let mine = show([.title(refused.isEmpty ? Confirming.shared.WAITS_HEADING : Confirming.shared.REFUSED_HEADING), .text(refused.isEmpty ? Confirming.shared.WAITS : refused), back])
        let giving = giving(phone(who, key))
        work.async {
            let until = Date().addingTimeInterval(60)
            var seen = Confirming.shared.NOTHING
            while self.isShown(mine), !seen.isSettled, Date() < until {
                Thread.sleep(forTimeInterval: 3)
                seen = giving.looks(justNow: true)
            }
            DispatchQueue.main.async {
                guard self.shown == mine else { return }
                var lines: [Item] = [.title(Confirming.shared.heading(seen: seen)), .text(Confirming.shared.says(seen: seen))]
                if !refused.isEmpty, !seen.isSettled { lines.append(.text(refused)) }
                if !seen.isConfirmed { lines.append(.button("Look again") { self.awaited(who, key, refused) }) }
                self.show(lines + [back])
            }
        }
    }

    private func confirm(_ f: Found) {
        let slot = f.slot
        if slot.kind != "phone" { invited(f); return }
        typed["name"] = slot.person + "'s phone"
        var lines: [Item] = [.title("The house \"\(slot.house)\""), .text("This will be a further phone of \(slot.person). It gets a key of its own, and \(slot.person) signs for it where the code was shown.")]
        if !f.named, let authority = f.authority { lines.append(.text("The code did not say by what the house is known. Compare this with what the computer shows for the page:\n" + Page.print(authority))) }
        lines += [.text("What this phone is called:"), .field("name", "its name"),
                  .button("This is my phone") {
                      let name = self.typed["name"] ?? ""
                      self.attempt("Asking the house…", {
                          let key = Keys.maker.fresh()
                          let who = try Pairing.shared.answer(transport: self.page(f).transport, slot: slot, key: key, name: name)
                          self.keep(who, f.base, f.authority, fromWords: false)
                          return (who, key)
                      }, then: { who, key in self.waiting(who, key) }, back: { self.confirm(f) })
                  },
                  .button("Not this house") { self.welcome() }]
        show(lines)
    }

    // ── somebody who has only this phone ──

    private func invited(_ f: Found) {
        let slot = f.slot
        var lines: [Item] = [.title("The house \"\(slot.house)\""), .text(slot.invites + " You will be somebody of the house with this phone alone, so your key has to come back from paper if the phone is lost: 24 words, which are shown next. Have a pen.")]
        if !f.named, let authority = f.authority { lines.append(.text("The code did not say by what the house is known. Compare this with what the computer shows for the page:\n" + Page.print(authority))) }
        lines += [.button("Show my words") {
            self.attempt("Making your key…", {
                guard let file = self.page(f).words() else { throw Said("The machine with the page was not reached.") }
                return try HeldKt.somebodyNew(keys: Keys.maker, list: try Words.shared.list(file: file))
            }, then: { new in self.words(f, new) }, back: { self.invited(f) })
        }, .button("Not now") { self.welcome() }]
        show(lines)
    }

    private func words(_ f: Found, _ new: NewPerson) {
        let asked = Int.random(in: 1...24)
        typed["word"] = ""
        func screen(_ wrong: String) {
            show([.title("Write these words on paper"), .text("They are the only thing that brings your key back if this phone is lost. Whoever has them can do all you can. They are not shown again."),
                  .words(new.words.enumerated().map { "\($0.offset + 1). \($0.element)" }.joined(separator: "\n")),
                  .text("When you have them: what is word \(asked)?"), .field("word", "word \(asked)"), .small(wrong),
                  .button("I have them") {
                      if (self.typed["word"] ?? "").trimmingCharacters(in: .whitespaces).lowercased() != new.words[asked - 1] { screen("That is not word \(asked)"); return }
                      self.attempt("Asking the house…", {
                          var refused = ""
                          let me: Identity
                          do { me = try Pairing.shared.answer(transport: self.page(f).transport, slot: f.slot, who: new) } catch {
                              guard let no = error.kotlin as? Refused else { throw error }
                              refused = Confirming.shared.invitationRefused(e: no); me = Pairing.shared.wouldBe(slot: f.slot, who: new)
                          }
                          self.keep(me, f.base, f.authority, fromWords: true)
                          return (me, refused)
                      }, then: { me, refused in self.waiting(me, new.key, refused) }, back: { self.welcome() })
                  }])
        }
        screen("")
    }

    private func comingBack() {
        show([.title("Your 24 words"), .text("For somebody who was let into a house with only a phone, and has another phone now. Where is the house? Somebody of it can show a code, or tell the address of its page."),
              .field("where", "a link of the house, or the address of its page"),
              .button("Scan a code for the address") { self.scanFor = { self.typed["where"] = $0 }; self.scanning = true },
              .field("words", "your 24 words"),
              .button("Come back") { self.back(self.typed["where"] ?? "", self.typed["words"] ?? "", compared: false) }, .button("Not now") { self.welcome() }])
    }

    private func back(_ here: String, _ words: String, compared: Bool) {
        attempt("Looking for you in the house…", { () -> (Identity, PhoneKey)? in
            let (base, authority, named) = try self.believed(here)
            if !named, authority != nil, !compared { self.typed["print"] = Page.print(authority!); return nil }
            let page = Page(base: base, authority: authority)
            guard let file = page.words() else { throw Said("The machine with the page was not reached.") }
            let pair = try Pairing.shared.back(transport: page.transport, typed: words, list: try Words.shared.list(file: file), keys: Keys.maker)
            guard let who = pair.first, let key = pair.second else { throw Said("That did not work.") }
            let phone = HeldKt.phone(identity: who, key: key, transport: page.transport, signs: self.signs)
            if try !phone.isKnown() { Keys.forget(); throw Said("The house does not know whoever these words belong to") }
            self.keep(who, base, authority, fromWords: true)
            self.kept.set(true, forKey: "known")
            return (who, key)
        }, then: { found in
            if let (who, key) = found { self.house(who, key) } else {
                self.show([.title("Is this the house?"), .text("Nothing said by what this house is known. Compare this with what the computer shows for the page:\n" + (self.typed["print"] ?? "")),
                           .button("It is the same") { self.back(here, words, compared: true) }, .button("It is not") { self.welcome() }])
            }
        }, back: { self.welcome() })
    }

    private func waiting(_ who: Identity, _ key: PhoneKey, _ refused: String = "") {
        let mine = show([.title(refused.isEmpty ? "Almost" : Confirming.shared.REFUSED_HEADING), .text(refused), .text("Now this phone has to be signed for, where the code was shown. If digits are shown there, these are the ones of this phone:"), .heading(Ids.shared.toCompare(id: who.key)), .text("It waits."), .text(who.first ? Confirming.shared.STILL_WAITING : ""), .text("Or whoever signs scans this:"), .picture(Self.code(Codes.shared.ofKey(me: who)) ?? UIImage()), .button("Forget this house") { self.forget() }])
        let phone = phone(who, key)
        work.async {
            let until = Date().addingTimeInterval(25 * 60)
            while self.isShown(mine), Date() < until {
                do {
                    if try phone.isKnown() {
                        self.kept.set(true, forKey: "known")
                        DispatchQueue.main.async { if self.shown == mine { self.house(who, key) } }
                        return
                    }
                } catch {
                    if !(error.kotlin is Unreachable) { // the house is not reached now: it is asked again; anything else is said
                        DispatchQueue.main.async { if self.shown == mine { self.show([.title("That did not work"), .text(error.said), .button("Begin again") { self.forget() }]) } }
                        return
                    }
                }
                Thread.sleep(forTimeInterval: 2)
            }
        }
    }

    private func isShown(_ screen: Int) -> Bool { DispatchQueue.main.sync { shown == screen } }

    private func house(_ who: Identity, _ key: PhoneKey) {
        let phone = phone(who, key)
        attempt("Asking the house…", { () -> ([String: Any], [String: Any], [[String: Any]], [[String: Any]], [Sense], String) in
            // What programs of this person ask for comes from each machine where they live; one that is away says nothing.
            let asks = (try? json(phone.call(what: "proposals", args: [:])))?["proposals"] as? [[String: Any]] ?? []
            // And so does what programs have told them and ask them, of those that they said may.
            let told = (try? json(phone.call(what: "told", args: [:])))?["told"] as? [[String: Any]] ?? []
            // Their own cameras and microphones, of which nobody else is told.
            let senses = (try? self.giving(phone).senses()) ?? []
            return (try json(phone.call(what: "me", args: [:])), try json(phone.call(what: "status", args: [:])), asks, told, senses,
                    Confirming.shared.standing(me: who, key: key.spki, seen: self.giving(phone).looks(justNow: false)))
        }, then: { me, status, asks, told, senses, standing in
            var lines: [Item] = [.title(status["house"] as? String ?? ""), .text((me["name"] as? String ?? "") + ", by this phone"),
                                 .button("Scan a picture of the house") { self.pictured(who, key) }]
            if !standing.isEmpty { lines.append(.small(standing)) }
            for t in told {
                let program = t["program"] as? String ?? ""
                let answers = t["answers"] as? [String] ?? []
                // A program's own words, and marked as that: nothing in it is the house's, and nothing in the house changes by it.
                lines.append(.own(answers.isEmpty ? "A note from \(program)" : "A question from \(program)", t["text"] as? String ?? ""))
                for a in answers { lines.append(.button("Answer: \(a)") { self.answering(phone, who, key, t, answers, a) }) }
                if let opens = t["opens"] as? String {
                    lines.append(.button("Open \(program)") {
                        self.attempt("Asking \(program)…", { try json(phone.call(what: "say", args: ["program": program, "frame": opens])) }, then: { a in self.talk(phone, who, key, program, a) }, back: { self.house(who, key) })
                    })
                }
                lines.append(.button(answers.isEmpty ? "Put away" : "No answer") {
                    self.attempt("Telling the house…", { try self.giving(phone).call(what: "told-done", args: ["machine": t["machine"] as? String ?? "", "id": t["id"] as? String ?? ""]) }, then: { _ in self.house(who, key) }, back: { self.house(who, key) })
                })
            }
            for x in asks {
                let number = "\(x["number"] ?? "")"
                let done = ["machine": x["machine"] as? String ?? "", "number": number]
                let change = x["change"] as? String ?? "allow"
                var args = ["change": change]
                for (name, value) in x["args"] as? [String: Any] ?? [:] { args[name] = "\(value)" }
                lines += [.heading((x["program"] as? String ?? "") + " asks"), .text(x["says"] as? String ?? "")]
                if x["where"] as? String == "computer" {
                    // What is done at a computer is shown here, and done there by somebody who could have typed it.
                    lines.append(.small("This is done at a computer: at \(x["machine"] as? String ?? ""), hermod yes \(number)"))
                } else if change == "invite" {
                    // An invitation is shown to whoever it is for, as if it had been made here; and the proposal is done with.
                    lines.append(.button("Look at it: \(number)") {
                        var invitation = args; invitation["change"] = nil; invitation["invite"] = "yes"
                        var shownWith = done; shownWith["done"] = "yes"
                        self.attempt("Asking the house…", { try self.giving(phone).call(what: "decline", args: shownWith) }, then: { _ in self.showing(phone, who, key, invitation, (args["name"] ?? "") + "'s phone") }, wrong: { error in self.no(error, who, key) })
                    })
                } else if change == "update" || change == "restart" {
                    // What a machine does for itself is asked of that machine, and the proposal is done.
                    var doneWith = done; doneWith["done"] = "yes"
                    lines.append(.button("Look at it: \(number)") { self.itself(phone, who, key, args["machine"] ?? "", change, args["all"] != nil, doneWith) })
                } else if x["asking"] as? Bool ?? false, !(x["confirmed"] as? Bool ?? false) {
                    // To somebody whom the house has not confirmed no camera is given: what is said of it says what is to be done, and by whom.
                    lines.append(.small("No app can confirm anybody. That is done at a computer."))
                } else {
                    var signedWith = done; signedWith["signed"] = "yes" // once it is signed, the program is told so
                    lines.append(.button("Look at it: \(number)") { self.planned(phone, who, key, args, done: signedWith) })
                }
                if x["asking"] as? Bool ?? false { // somebody asks for a camera or a microphone of this person's: there is no no, not to answer is one
                    lines.append(.small("Not to answer is no. They are told nothing either way."))
                    continue
                }
                lines += [// Signed or not, the proposal is done with.
                          .button("No: \(number)") { self.attempt("Asking the house…", { try self.giving(phone).call(what: "decline", args: done) }, then: { _ in self.house(who, key) }, wrong: { error in self.no(error, who, key) }) }]
            }
            var models = false
            let machines = status["machines"] as? [[String: Any]] ?? []
            for m in machines {
                let name = m["name"] as? String ?? ""
                let there = m["there"] as? Bool ?? false
                lines.append(.heading(name + (there ? "" : "  (away)")))
                var card = false
                var rooms = false // a machine that gives rooms says so among what it offers, to whoever may have one
                var upkeep = false
                var programs: [String] = []
                for o in m["offers"] as? [[String: Any]] ?? [] {
                    let kind = o["kind"] as? String ?? ""
                    lines.append(.text(kind + "  " + (o["what"] as? String ?? "") + "  —  " + (o["state"] as? String ?? "")))
                    card = card || kind == "card"
                    rooms = rooms || (kind == "service" && o["what"] as? String == "rooms")
                    upkeep = upkeep || (kind == "service" && o["what"] as? String == "upkeep")
                    if kind == "service", there, let what = o["what"] as? String, what.hasPrefix("program ") { programs.append(String(what.dropFirst(8))) }
                    models = models || (kind == "model" && there)
                }
                if m["hand"] as? Bool ?? false, there {
                    if card {
                        lines.append(.button("Mine now: \(name)") { self.ask(phone, who, key, "mine", ["machine": name, "minutes": "120"]) })
                        lines.append(.button("Give back: \(name)") { self.ask(phone, who, key, "mine", ["machine": name, "release": "yes"]) })
                    }
                    lines.append(.button("Look at \(name)") { self.ask(phone, who, key, "look", ["machine": name]) })
                }
                if rooms, there { lines.append(.button("Your room: \(name)") { self.room(phone, who, key, name, [:], card) }) }
                // A program of the house that answers its people is among what its machine offers, to whoever may talk with it.
                for program in programs { lines.append(.button("Talk with \(program)") { self.talk(phone, who, key, program, nil) }) }
                // A machine that was told to brings itself up to date and starts again when asked: for whoever was given that.
                if upkeep, there {
                    lines.append(.button("Bring up to date: \(name)") { self.itself(phone, who, key, name, "update", false, nil) })
                    lines.append(.button("Start again: \(name)") { self.itself(phone, who, key, name, "restart", false, nil) })
                }
            }
            if machines.isEmpty { lines.append(.text("Nothing in the house is for you now.")) }
            // A camera or a microphone is one person's own: they see here that it is there, and who has it now.
            if !senses.isEmpty { lines.append(.heading("Your cameras and microphones")) }
            for one in senses {
                lines += [.text(one.words), .small(one.now), .button("Give: \(one.name) of \(one.machine)") { self.givingOwn(phone, who, key, me, one) }]
            }
            lines.append(.button("Folders") { self.folders(phone, who, key, [:]) })
            lines.append(.button("This phone's model") { self.ownModel(phone, who, key) })
            if models {
                self.typed["prompt"] = ""
                lines += [.heading("Ask"), .field("prompt", "a question for a model of the house"),
                          .button("Ask a model") { let prompt = self.typed["prompt"] ?? ""; if !prompt.isEmpty { self.ask(phone, who, key, "ask", ["prompt": prompt]) } }]
            }
            lines.append(.small(self.fromWords ? "This phone's key follows from your 24 words. It is kept in the keychain of this iPhone alone."
                                : "This phone's key is kept in the keychain of this iPhone alone, and in no backup."))
            lines.append(.heading("Giving"))
            if me["lends"] as? Bool ?? false || me["letsIn"] as? Bool ?? false { lines.append(.button("Give the use of something") { self.giving(phone, who, key, machines) }) }
            lines.append(.button("What I gave") { self.gave(phone, who, key) }) // everybody may have given something of their own
            if me["letsIn"] as? Bool ?? false { lines.append(.button("Invite somebody") { self.inviting(phone, who, key) }) }
            // A further phone is signed for with the key that its person's others follow from, and a phone has that only if it is their first.
            if who.first { lines.append(.button("A further phone of mine") { self.showing(phone, who, key, [:], "your other phone") }) }
            if !self.signs.last.isEmpty { lines.append(.small("This phone signed last: " + self.signs.last)) }
            lines += [.button("Ask again") { self.house(who, key) },
                      .button("Forget this house") { self.show([.text("This phone will be nobody to the house any more. Its key is deleted; to come back, a new code is needed."), .button("Yes") { self.forget() }, .button("No") { self.house(who, key) }]) }]
            self.show(lines)
        }, wrong: { error in
            if error.kotlin is Refused, error.said.contains("does not know this phone") {
                self.show([.title("The house does not know this phone any more"), .text("It was removed, its year has ended, or its person is no longer in the house. If the house shows a picture for you, scan it with this phone before you begin again: with its key you come back as the one you were. To begin again is to forget, too, whom this phone knew and what it signed."), .button("Scan a picture of the house") { self.pictured(who, key) }, .button("Begin again") { self.forget() }])
            } else {
                self.show([.title("The house is not reached"), .text(error.said), .button("Ask again") { self.house(who, key) }, .button("Forget this house") { self.forget() }])
            }
        })
    }

    private func ask(_ phone: Phone, _ who: Identity, _ key: PhoneKey, _ what: String, _ args: [String: String]) {
        // What a model answers is read as it is written; the whole takes its place when it is there.
        var asked = args
        if what == "ask" { asked["pieces"] = "yes" }
        attemptReading("Asking the house…", { more in try json(what == "ask" ? HeldKt.callReading(phone: phone, what: what, args: asked, more: more) : self.giving(phone).call(what: what, args: args))["text"] as? String ?? "" }, then: { said in
            self.show([.text(said), .small(self.signs.last.isEmpty ? "" : "This phone signed: " + self.signs.last), .button("Back to the house") { self.house(who, key) }])
        }, wrong: { error in self.no(error, who, key) })
    }

    private func no(_ error: Error, _ who: Identity, _ key: PhoneKey) {
        // What the library says of what was chosen, such as an hour that is none, is no word of the house.
        let title = error.kotlin is SignedAlready ? "This phone signed, and then something went wrong" : error.kotlin is NotSigned ? "This phone did not sign" : HeldKt.isOfWhatWasChosen(thrown: error.kotlin) ? "That cannot be done so" : "The house said no"
        show([.title(title), .text(error.said), .button("Back to the house") { self.house(who, key) }])
    }

    // ── somebody's own room on a machine: opening it, where it is and how to come in, and stopping it ──

    /// A room is opened with the key for SSH of the computer that its person will come in from, and taken away at a computer.
    /// - Parameter card: whether that machine has a card that might come with the room
    private func room(_ phone: Phone, _ who: Identity, _ key: PhoneKey, _ machine: String, _ said: [String: String], _ card: Bool) {
        attempt("Asking the house…", { () -> [String: Any] in
            (try json(self.giving(phone).call(what: "room", args: said.merging(["machine": machine]) { _, new in new }))["machines"] as? [[String: Any]])?.first ?? [:]
        }, then: { m in
            var lines: [Item] = [.title("Your room on \(machine)")]
            let megabytes = (m["megabytes"] as? NSNumber)?.intValue ?? 0
            let has = "\((m["cpus"] as? NSNumber)?.intValue ?? 0) processors, " + (megabytes % 1024 == 0 ? "\(megabytes / 1024) GB" : "\(megabytes) MB") + " of memory, \((m["gigabytes"] as? NSNumber)?.intValue ?? 0) GB of disk"
                + (m["card"] as? Bool ?? false ? ", and the card of \(machine)" : "") + "."
            let field = "key:" + machine
            let opens = { (label: String) -> [Item] in
                self.typed[field] = ""
                let mine = { (self.typed[field] ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
                var form: [Item] = [.text("Whoever has the key that you put here comes into the room. It is the public key for SSH of the computer that you will come in from. There, this shows it, in one line: cat ~/.ssh/id_ed25519.pub"),
                                    .field(field, "ssh-ed25519 AAAA…"),
                                    .button(label) { self.room(phone, who, key, machine, ["key": mine()], card) }]
                if card { form.append(.button("\(label), with the card of \(machine)") { self.room(phone, who, key, machine, ["key": mine(), "card": ""], card) }) }
                return form
            }
            let free = (m["free"] as? NSNumber)?.intValue ?? 0
            if !(m["room"] as? Bool ?? false) {
                lines.append(.text("You have no room on \(machine)" + (free > 0 ? "." : ", and all of its rooms are taken.")))
                if free > 0 { lines += opens("Open a room") }
            } else if !(m["runs"] as? Bool ?? false) {
                lines.append(.text("It is stopped, and what is in it is still there. It has " + has))
                lines += opens("Start it again")
            } else {
                lines += [.text("It runs: " + has), .text("To come in, from that computer:"),
                          .text("ssh -p \((m["port"] as? NSNumber)?.intValue ?? 0) \(m["user"] as? String ?? "")@\(m["address"] as? String ?? "")")]
                if let outside = m["outside"] as? String, !outside.isEmpty { // a second address of the machine, for whoever is not at home
                    lines += [.text("When you are not at home:"), .text("ssh -p \((m["port"] as? NSNumber)?.intValue ?? 0) \(m["user"] as? String ?? "")@\(outside)")]
                }
                if let its = m["key"] as? String, !its.isEmpty { lines.append(.text("The first time, ssh shows the key of what answers. Yours is " + its)) }
                lines += [.text("It reaches the internet, and nothing of the house. Whoever runs \(machine) can see what runs in it. It is taken away at a computer: hermod room --drop"),
                          .button("Stop the room") {
                              self.show([.title("Stop your room on \(machine)?"), .text("What runs in it ends. What is in it stays, and it can be started again."),
                                         .button("Stop it") { self.room(phone, who, key, machine, ["close": "yes"], card) }, .button("Leave it") { self.room(phone, who, key, machine, [:], card) }])
                          }]
            }
            lines.append(.button("Back to the house") { self.house(who, key) })
            self.show(lines)
        }, wrong: { error in
            // Something that was said is refused: why is said, and the room is a tap away again.
            if said.isEmpty { self.no(error, who, key) } else {
                self.show([.title("The house said no"), .text(error.said.prefix(1).uppercased() + error.said.dropFirst()), .button("Back to the room") { self.room(phone, who, key, machine, [:], card) }])
            }
        })
    }

    // ── folders of one's own devices, which a machine of the house carries locked ──

    private func size(_ bytes: Double) -> String { bytes >= 1e9 ? String(format: "%.1f GB", bytes / 1e9) : String(format: "%.1f MB", bytes / 1e6) }

    /// - Parameter said: what is said to the house with the question: a device that is one's own, one to forget, or to try again
    private func folders(_ phone: Phone, _ who: Identity, _ key: PhoneKey, _ said: [String: String]) {
        attempt("Asking the house…", { try json(self.giving(phone).call(what: "folders", args: said)) }, then: { all in
            var lines: [Item] = [.title("Folders")]
            let machines = all["machines"] as? [[String: Any]] ?? []
            if machines.isEmpty { lines.append(.text("No machine of the house carries folders for you now.")) }
            for m in machines {
                let name = m["machine"] as? String ?? ""
                let may = (m["may"] as? NSNumber)?.doubleValue ?? 0
                lines += [.heading(name), .text("\(name) keeps folders of your devices, locked. You keep " + self.size((m["kept"] as? NSNumber)?.doubleValue ?? 0) + (may > 9e18 ? "" : " of the " + self.size(may) + " that you may") + " there.")]
                let kept = m["folders"] as? [[String: Any]] ?? []
                for f in kept {
                    let label = (f["label"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "A folder"
                    let wants = (f["wants"] as? NSNumber)?.doubleValue ?? 0
                    lines.append(.text(label + "  —  " + (f["stopped"] as? Bool ?? false ? "stopped" : self.size((f["bytes"] as? NSNumber)?.doubleValue ?? 0) + (wants > 0 ? ", " + self.size(wants) + " still to come" : ""))))
                    // A folder of one's own can be given to somebody else of the house, and that ended again.
                    let its = f["folder"] as? String ?? ""
                    lines.append(.button("Give: \(label)") { self.give(phone, who, key, name, its, label) })
                    for to in f["given"] as? [[String: Any]] ?? [] {
                        let whom = to["name"] as? String ?? ""
                        let id = to["id"] as? String ?? ""
                        lines += [.text("given to \(whom) until \(to["until"] as? String ?? "")"), .button("End it: \(whom)") { self.planned(phone, who, key, ["change": "stop", "id": id]) }]
                    }
                }
                let shared = m["shared"] as? [[String: Any]] ?? []
                if !shared.isEmpty { lines.append(.text("Given to you by others:")) }
                for g in shared {
                    let of = g["of"] as? String ?? ""
                    if g["joined"] as? Bool ?? false { lines.append(.text("A folder of \(of), on a device of yours")) } else {
                        lines += [.text("A folder of \(of), not on a device of yours yet. In the app on your device, add a folder with this id, for this machine as an untrusted device, and type the password that \(of) tells you:"), .text(g["id"] as? String ?? "")]
                    }
                }
                let refused = m["refused"] as? [[String: Any]] ?? []
                let stopped = kept.contains { $0["stopped"] as? Bool ?? false }
                if stopped || refused.contains(where: { ($0["why"] as? String ?? "").contains("taken away") }) {
                    lines += [.text(stopped ? "What your devices say they have of a folder does not fit, and the list alone took too much, so it was stopped. Take things out of it on your device first." : "A folder that you had taken away is not taken again by itself."),
                              .button("Try again: \(name)") { self.folders(phone, who, key, ["machine": name, "again": "yes"]) }]
                }
                for r in refused {
                    let label = (r["label"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "a folder"
                    let why = r["why"] as? String ?? ""
                    lines.append(.text("Not taken: \(label). " + why.prefix(1).uppercased() + why.dropFirst() + "."))
                }
                if let waiting = m["waiting"] as? [String: Any] {
                    lines.append(.text(self.size((waiting["wants"] as? NSNumber)?.doubleValue ?? 0) + " wants to come, and you may keep " + self.size((waiting["room"] as? NSNumber)?.doubleValue ?? 0) + " more. Nothing of it comes until it fits."))
                }
                for d in m["devices"] as? [[String: Any]] ?? [] {
                    let id = d["id"] as? String ?? ""
                    lines += [.text(id.prefix(7) + "…  " + (d["here"] as? Bool ?? false ? "here now" : "not here now")),
                              .button("Forget " + id.prefix(7)) { self.folders(phone, who, key, ["machine": name, "forget": id]) }]
                }
                let field = "device:" + name
                self.typed[field] = ""
                lines += [.text("1. Get the app Synctrain. In it, copy the id of this phone, and put it here:"), .field(field, "the id of this phone, from the app"),
                          .button("This device is mine: \(name)") { self.folders(phone, who, key, ["machine": name, "device": self.typed[field] ?? ""]) },
                          .text("2. In the app, add a device with this id, and mark it there as an untrusted device:"), .text(m["id"] as? String ?? ""),
                          .text("and with this address:"), .text(m["at"] as? String ?? ""),
                          .text("3. In the app, share a folder with that device, and type a password where the app asks for an encryption password for it. Keep the password: with it, a new phone gets everything back.")]
            }
            lines.append(.button("Back to the house") { self.house(who, key) })
            self.show(lines)
        }, wrong: { error in
            // Something that was said is refused: why is said, and the folders are a tap away again.
            if said.isEmpty { self.no(error, who, key) } else {
                self.show([.title("The house said no"), .text(error.said.prefix(1).uppercased() + error.said.dropFirst()), .button("Back to the folders") { self.folders(phone, who, key, [:]) }])
            }
        })
    }

    /// A line for the house list, signed like any other: the machine then lets their devices have the folder. The password they hear from its owner.
    /// An answer to a program's question, before it is signed: the program's words once more, and the answer chosen.
    /// This phone signs exactly those, with the answers that were offered and the moment, and the program is handed
    /// that. Nothing in the house changes by it, and it looks like nothing that the house asks to have signed.
    private func answering(_ phone: Phone, _ who: Identity, _ key: PhoneKey, _ t: [String: Any], _ answers: [String], _ chosen: String) {
        let program = t["program"] as? String ?? ""
        let words = t["text"] as? String ?? ""
        show([.own("A question from \(program)", words), .text("Your answer: \(chosen)"),
              .small("This phone signs the question and your answer, and \(program) is handed that. Nothing in the house changes by it."),
              .button("Sign my answer") {
                  self.attempt("Signing your answer…", { try self.giving(phone).answer(machine: t["machine"] as? String ?? "", id: t["id"] as? String ?? "", programId: t["programId"] as? String ?? "", program: program, words: words, answers: answers, chosen: chosen) },
                               then: { _ in self.house(who, key) }, back: { self.house(who, key) })
              },
              .button("Leave it") { self.house(who, key) }])
    }

    /// A machine is asked to bring itself up to date, or to start again. Said once more before it is asked: it cannot
    /// be taken back. The machine's own door decides, and writes down who asked.
    /// - Parameter proposal: the proposal that this does, to say so afterwards; or nothing
    private func itself(_ phone: Phone, _ who: Identity, _ key: PhoneKey, _ machine: String, _ what: String, _ all: Bool, _ proposal: [String: String]?) {
        show([.title(what == "update" ? "Bring \(machine) up to date" : "Start \(machine) again"),
              .text(what == "restart" ? "This ends whatever runs on \(machine), also what the house does there. Work on its cards is given its notice first."
                    : all ? "It asks its archives for news and brings up to date everything that is installed on it, also the kernel, the drivers, docker and systemd. Work on its cards is given its notice first."
                    : "It asks its archives for news and brings up to date what is installed on it. The kernel, the drivers, docker and systemd are left out."),
              .button(what == "update" ? "Bring it up to date" : "Start it again") {
                  self.attempt("Asking \(machine)…", { () -> String in
                      let said = try json(self.giving(phone).call(what: what, args: all ? ["machine": machine, "all": "yes"] : ["machine": machine]))["text"] as? String ?? ""
                      if let proposal { _ = try self.giving(phone).call(what: "decline", args: proposal) }
                      return said
                  }, then: { said in
                      self.show([.text("\(machine): \(said)"), .small(self.signs.last.isEmpty ? "" : "This phone signed: " + self.signs.last), .button("Back to the house") { self.house(who, key) }])
                  }, wrong: { error in self.no(error, who, key) })
              },
              .button("Leave it") { self.house(who, key) }])
    }

    // ── talking with a program of the house ──

    /// What is said goes to the program as this phone's person, signed like any other question. What it answers is its own words.
    private func talk(_ phone: Phone, _ who: Identity, _ key: PhoneKey, _ name: String, _ answer: [String: Any]?) {
        typed["said"] = ""
        var lines: [Item] = [.title(name), .small("A program of the house. What it answers is its own.")]
        if let text = answer?["text"] as? String, !text.isEmpty { lines.append(.text(text)) }
        if let page = answer?["page"] as? String, !page.isEmpty {
            // A page of the program's own, under a bar that is the app's. Nothing that the house asks for is ever asked in there.
            // What it says goes to its program as this phone's person, signed like any other question, one thing at a time; an answer that is a page takes its place.
            lines.append(.small("A page of \(name)'s own. The house asks you for nothing in here: no PIN, and nothing to sign."))
            var busy = false
            lines.append(.framed(page) { message, back in
                guard let said = Framed.shared.said(message: message) else { return }
                if busy { back(Framed.shared.failed(id: said.id, why: "one thing at a time")); return }
                busy = true
                let mine = self.shown
                self.work.async {
                    do {
                        let a = try json(phone.call(what: "say", args: ["program": name, "frame": said.text]))
                        DispatchQueue.main.async {
                            busy = false
                            guard self.shown == mine else { return }
                            if let next = a["page"] as? String, !next.isEmpty { self.talk(phone, who, key, name, a) } else { back(Framed.shared.answered(id: said.id, text: a["text"] as? String ?? "")) }
                        }
                    } catch {
                        DispatchQueue.main.async { busy = false; if self.shown == mine { back(Framed.shared.failed(id: said.id, why: error.said)) } }
                    }
                }
            })
        }
        lines += [.field("said", "say something to \(name)"),
                  .button("Say") {
                      let said = (self.typed["said"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                      if said.isEmpty { return }
                      // What the program writes is read as it writes it, if it answers in pieces.
                      self.attemptReading("Asking \(name)…", { more in try json(HeldKt.callReading(phone: phone, what: "say", args: ["program": name, "text": said, "pieces": "yes"], more: more)) },
                                          then: { a in self.talk(phone, who, key, name, a) },
                                          wrong: { error in self.show([.title("That did not work"), .text(error.said), .button("Back") { self.talk(phone, who, key, name, nil) }]) })
                  },
                  .button("Back to the house") { self.house(who, key) }]
        show(lines)
    }

    // ── this phone's own model, lent to the house ──

    private func ownModel(_ phone: Phone, _ who: Identity, _ key: PhoneKey) {
        let pretend = kept.string(forKey: "model") == "pretend" // only a build for trying out listens to that
        attempt("Looking at this phone…", { self.lent.map { OwnModel.Found(model: $0, why: "") } ?? OwnModel.look(pretend: pretend) }, then: { found in
            var lines: [Item] = [.title("This phone's model")]
            if let model = found.model {
                lines.append(.text("It has \(model.name), which answers on the phone itself."))
                if self.lends {
                    lines += [.text("It lends now, for as long as this app is on the screen. Questions answered: \(self.answered)"),
                              .button("Stop lending") { self.lends = false; self.ownModel(phone, who, key) }]
                } else {
                    if !self.lendingStopped.isEmpty { lines.append(.small("It stopped: " + self.lendingStopped)) }
                    lines += [.text("Lent, the house can ask it while this app is on the screen: you from wherever you are in the house, and whoever you give it to. Nobody else, and what the house allows for its models holds for it too."),
                              .button("Lend it") { self.lent = model; self.lendingStopped = ""; self.lends = true; self.lendOn(); self.ownModel(phone, who, key) }]
                }
                self.typed["given"] = ""; self.typed["given-for"] = "7d"
                lines += [.heading("Give the use of it"), .field("given", "their name in the house"),
                          .choice("given-for", "For how long", [("a week", "7d"), ("a day", "1d"), ("a month", "30d"), ("a year", "")]),
                          .button("Read what would be signed") {
                              var args = ["change": "allow", "who": (self.typed["given"] ?? "").trimmingCharacters(in: .whitespaces), "what": "phone:" + String(who.key.prefix(16))]
                              if let long = self.typed["given-for"], !long.isEmpty { args["for"] = long }
                              self.planned(phone, who, key, args)
                          },
                          .small("To end it: What I gave, on the first screen.")]
            } else {
                lines.append(.text("This phone has no model of its own to lend."))
                if !found.why.isEmpty { lines.append(.small(found.why)) }
            }
            lines.append(.button("Back to the house") { self.house(who, key) })
            self.show(lines)
        }, back: { self.house(who, key) })
    }

    /// The system lets its model answer for an app that is on the screen, so the phone lends only then.
    func onScreen(_ now: Bool) {
        isOnScreen = now
        if now { lendOn() }
    }

    /// Lend, if its person said so and the app is on the screen: ask the house for questions, one round after the other.
    private func lendOn() {
        guard lends, isOnScreen, !lending, let model = lent, let who, let key = Keys.held() else { return }
        lending = true
        UIApplication.shared.isIdleTimerDisabled = true // a phone that lends is left lying, and must stay awake for it
        // A phone of its own for it: a round waits for a question, and the screen is not to wait with it.
        let rounds = Lending(phone: phone(who, key), model: model)
        Thread.detachNewThread {
            while DispatchQueue.main.sync(execute: { self.lends && self.isOnScreen }) {
                let said = HeldKt.lendRound(lending: rounds)
                if said == "answered" {
                    DispatchQueue.main.async { self.answered += 1 }
                } else if said == "unreached" {
                    Thread.sleep(forTimeInterval: 5)
                } else if said.hasPrefix("refused: ") { // the house does not know this phone any more, or will not have its model
                    DispatchQueue.main.sync { self.lendingStopped = String(said.dropFirst(9)); self.lends = false }
                }
            }
            HeldKt.lendStop(lending: rounds)
            DispatchQueue.main.async {
                self.lending = false
                if self.lends && self.isOnScreen { self.lendOn() } else { UIApplication.shared.isIdleTimerDisabled = false }
            }
        }
    }

    private func give(_ phone: Phone, _ who: Identity, _ key: PhoneKey, _ machine: String, _ folder: String, _ label: String) {
        typed["given"] = ""; typed["given-for"] = "7d"
        show([.title("Give \(label) to somebody"),
              .text("Their devices then have it too, through \(machine). You tell them the id of the folder, as your app shows it, and its password. Whoever has the password reads and changes what is in it."),
              .text("When you end it, nothing new comes to them. What they have by then stays on their devices."),
              .field("given", "their name in the house"), .choice("given-for", "For how long", [("a week", "7d"), ("a day", "1d"), ("a month", "30d"), ("a year", "")]),
              .button("Read what would be signed") {
                  var args = ["change": "allow", "who": (self.typed["given"] ?? "").trimmingCharacters(in: .whitespaces), "what": "folder:" + folder, "called": label]
                  if let long = self.typed["given-for"], !long.isEmpty { args["for"] = long }
                  self.planned(phone, who, key, args)
              }, .button("Back to the folders") { self.folders(phone, who, key, [:]) }])
    }

    // ── giving, and taking back: a change to the house list, read before it is signed ──

    private func giving(_ phone: Phone, _ who: Identity, _ key: PhoneKey, _ machines: [[String: Any]]) {
        attempt("Asking the house…", { try self.giving(phone).whom() }, then: { people in
            var whom = [("everyone of the house", "everyone")]
            for g in Set(people.flatMap { $0.groups }).sorted() where g != "admins" && g != "owners" { whom.append(("whoever is in \(g)", "group:\(g)")) }
            for p in people { whom.append((p.words, p.said)) }
            var things = [("the models of the house", "models")]
            for m in machines {
                let name = m["name"] as? String ?? ""
                let kinds = Set((m["offers"] as? [[String: Any]] ?? []).map { $0["kind"] as? String ?? "" })
                if kinds.contains("card") { things.append(("the cards of \(name)", "\(name)/cards")) }
                if kinds.contains("storage") { things.append(("space on \(name)", "\(name)/storage")) }
            }
            self.typed["who"] = "everyone"; self.typed["what"] = "models"; self.typed["long"] = "1d"
            self.show([.title("Give the use of something"), .choice("who", "To whom", whom), .choice("what", "What", things),
                       .choice("long", "For how long", [("a day", "1d"), ("three hours", "3h"), ("a week", "7d"), ("a month", "30d"), ("a year", "")]),
                       .button("Read what would be signed") {
                           var args = ["change": "allow", "who": self.typed["who"] ?? "everyone", "what": self.typed["what"] ?? "models"]
                           if let p = people.first(where: { $0.said == args["who"] }) { args["named"] = p.name } // the name that stood here is under the signature
                           if let long = self.typed["long"], !long.isEmpty { args["for"] = long }
                           self.planned(phone, who, key, args)
                       }, .button("Back to the house") { self.house(who, key) }])
        }, wrong: { error in self.no(error, who, key) })
    }

    /// One of this person's own cameras or microphones, to one person: a group or everybody is not offered. For ten
    /// minutes unless they choose otherwise. Whoever may not read who is in the house types whom they mean. Whom the
    /// house has not confirmed is not offered: the machine would open it to nobody else, and no app can confirm anybody.
    private func givingOwn(_ phone: Phone, _ who: Identity, _ key: PhoneKey, _ me: [String: Any], _ one: Sense) {
        let known = me["lends"] as? Bool ?? false || me["letsIn"] as? Bool ?? false
        attempt("Asking the house…", { known ? try self.giving(phone).whom().filter { !$0.isMe } : [] }, then: { all in
            let people = all.filter { $0.mayHave }, others = all.filter { !$0.mayHave }
            self.typed["own-to"] = people.first?.said ?? ""; self.typed["own-for"] = "once"; self.typed["own-days"] = ""; self.typed["own-from"] = ""; self.typed["own-till"] = ""
            var lines: [Item] = [.title("Give \(one.name) of \(one.machine)"), .text("Whoever you give it to " + (one.sort == "camera" ? "sees what your camera sees" : "hears what your microphone hears") + ", and can keep it."),
                                 all.isEmpty ? .field("own-to", "their name in the house") : people.isEmpty ? .text("There is nobody yet to whom it can be given.") : .choice("own-to", "To whom", people.map { ($0.forCamera, $0.said) })]
            if !others.isEmpty { lines.append(.text("Not offered here: " + others.map { $0.forCamera }.joined(separator: "; ") + ".")) }
            lines.append(.button("How somebody is confirmed") { self.show([.title("How somebody is confirmed"), .text(Confirming.shared.HOW), .button("Back") { self.givingOwn(phone, who, key, me, one) }]) })
            if all.isEmpty || !people.isEmpty {
                lines += [.choice("own-for", "For how long", [("ten minutes", "once"), ("three hours", "3h"), ("a day", "1d"), ("a week", "7d"), ("a month", "30d")]),
                          .choice("own-days", "On", [("every day", ""), ("weekdays", "mon,tue,wed,thu,fri"), ("weekends", "sat,sun"), ("Mondays", "mon"), ("Tuesdays", "tue"), ("Wednesdays", "wed"), ("Thursdays", "thu"), ("Fridays", "fri"), ("Saturdays", "sat"), ("Sundays", "sun")]),
                          .field("own-from", "from, such as 09:00; or leave it empty"), .field("own-till", "until, such as 18:00"),
                          .button("Read what would be signed") {
                              let said = self.typed
                              let named = people.first { $0.said == said["own-to"] }?.name ?? ""
                              self.read(phone, who, key) { giving in
                                  let own = try giving.own(shown: one)
                                  let to = try giving.somebody(who: said["own-to"] ?? "", named: named)
                                  return try giving.planned(given: try giving.given(own: own, to: to, lasts: said["own-for"] ?? "", days: said["own-days"] ?? "", from: said["own-from"] ?? "", till: said["own-till"] ?? ""))
                              }
                          }]
            }
            self.show(lines + [.button("Back to the house") { self.house(who, key) }])
        }, wrong: { error in self.no(error, who, key) })
    }

    /// Every change is thought through by the library first: the sentence that is read here and the line that is signed are made from the same.
    private func read(_ phone: Phone, _ who: Identity, _ key: PhoneKey, done: [String: String]? = nil, _ what: @escaping (Giving) throws -> Giving.Planned) {
        let giving = giving(phone)
        attempt("Asking the house…", { try what(giving) }, then: { planned in
            guard let look = planned.look else { self.signing(phone, who, key, giving, planned, done: done); return }
            self.looking(who, key, planned, look) { self.signing(phone, who, key, giving, planned, done: done) }
        }, wrong: { error in self.no(error, who, key) })
    }

    /// What comes before a change is signed: a name that moved is read; of another phone it is said first whether it uses
    /// the app, and then its code is scanned, or its digits compared.
    private func looking(_ who: Identity, _ key: PhoneKey, _ planned: Giving.Planned, _ look: Look, goOn: @escaping () -> Void) {
        let no = Item.button("No") { self.house(who, key) }
        if look.digits.isEmpty { show([.title("Look at this first"), .text(look.says), .button(look.yes) { planned.looked(); goOn() }, no]); return }
        func app(_ wrong: String) {
            show([.title("Look at this first"), .text(look.scan), .text(wrong),
                  .button("Scan its code") {
                      self.scanFor = { read in
                          do { try planned.scanned(text: read); goOn() } catch { if planned.isOver { self.no(error, who, key) } else { app(error.said) } }
                      }
                      self.scanning = true
                  },
                  .button("Compare the digits") {
                      self.show([.title("Compare the digits"), .heading(look.digits), .text(look.then), .button(look.yes) { planned.looked(); goOn() }, .button("Scan it after all") { app("") }, no])
                  }, no])
        }
        show([.title("Look at this first"), .text(look.says),
              .button("In the Hermod app") { app("") },
              .button("In a browser") {
                  self.show([.title("There is nothing to compare"), .text(look.browser), .button("Go on all the same") { planned.lookedWithoutComparing(); goOn() }, no])
              }, no])
    }

    private func gave(_ phone: Phone, _ who: Identity, _ key: PhoneKey) {
        attempt("Asking the house…", { try self.giving(phone).gave() }, then: { all in
            var lines: [Item] = [.title("What I gave")]
            if all.isEmpty { lines.append(.text("Nothing.")) }
            for it in all {
                let id = it.id
                if it.isMissing {
                    lines += [.text("This phone signed, and the machine with the page does not show it: " + it.mine), .small("If you took it back elsewhere, that is why. If not, look at a computer: hermod can"),
                              .button("I know: \(id)") { self.giving(phone).forget(id: id); self.gave(phone, who, key) }]
                } else if it.words.isEmpty {
                    lines += [.text("This phone took this back " + it.tookBack + " ago: " + it.mine), .small("That the house has heard of it, a phone cannot know. A computer shows what counts: hermod can"),
                              .button("I know: \(id)") { self.giving(phone).forget(id: id); self.gave(phone, who, key) }]
                } else {
                    lines.append(.text(it.words))
                    if !it.mine.isEmpty { lines.append(.small("What this phone signed: " + it.mine)) }
                    if !it.tookBack.isEmpty { lines.append(.small("This phone took it back " + it.tookBack + " ago, and the machine with the page still shows it.")) }
                    lines.append(.button("Take back: \(id)") { self.planned(phone, who, key, ["change": "stop", "id": id]) })
                }
            }
            lines.append(.button("Back to the house") { self.house(who, key) })
            self.show(lines)
        }, wrong: { error in self.no(error, who, key) })
    }

    /// A change as it was chosen on a screen here, or as a program proposes it.
    private func planned(_ phone: Phone, _ who: Identity, _ key: PhoneKey, _ args: [String: String], done: [String: String]? = nil) {
        read(phone, who, key, done: done) { try $0.change(args: args) }
    }

    /// - Parameter done: a proposal that is done with once this is signed: where it waits, and its number
    private func signing(_ phone: Phone, _ who: Identity, _ key: PhoneKey, _ giving: Giving, _ planned: Giving.Planned, done: [String: String]?) {
        var lines: [Item] = [.title("Sign this?")]
        for line in planned.says { lines.append(.text(line)) }
        lines += [.small("Signed with this phone's key, in your name. The phone signs this and nothing else, and only now that you say so."),
                  .button("Sign") {
                      self.signs.last = ""
                      self.attempt("Signing…", { () -> (String, String) in
                          let said = try json(giving.sign(planned: planned))["text"] as? String ?? ""
                          let lines = self.signs.last // what is said afterwards is the change that was signed, and not the errand that clears the proposal away
                          // Whatever becomes of that errand, the change is signed, and that is what is said first.
                          var left = ""
                          if let done { do { _ = try self.giving(phone).call(what: "decline", args: done) } catch { left = "What was asked of you could not be put away, and may be shown once more: " + error.said } }
                          self.signs.last = lines
                          return (said, left)
                      }, then: { said, left in
                          self.show([.text(said), .small("This phone signed: " + self.signs.last), .small(left), .button("Back to the house") { self.house(who, key) }])
                      }, wrong: { error in self.no(error, who, key) })
                  }]
        show(lines + [.button("No") { self.house(who, key) }])
    }

    // ── letting somebody in: this phone shows the code, and signs for whoever answers it ──

    private func inviting(_ phone: Phone, _ who: Identity, _ key: PhoneKey) {
        typed["invited"] = ""; typed["group"] = "household"; typed["for"] = ""
        show([.title("Invite somebody"), .text("Somebody who has a phone and nothing else of the house. Their phone reads a code from this one, they write down 24 words, and you sign for them here."),
              .small("To invite somebody is not to confirm them. Before a camera or a microphone can be given to them, the house confirms them, at the computer that has its key; or invite them there: hermod invite <name> --confirm"),
              .field("invited", "their name"), .choice("group", "In which group", [("household", "household"), ("friends", "friends"), ("guests", "guests")]),
              .choice("for", "For how long", [("a year", ""), ("a day", "1d"), ("three days", "3d"), ("a week", "7d"), ("a month", "30d")]),
              .button("Show them a code") {
                  let name = (self.typed["invited"] ?? "").trimmingCharacters(in: .whitespaces).precomposedStringWithCanonicalMapping // as the house writes it down
                  if name.isEmpty { return }
                  var args = ["invite": "yes", "name": name, "groups": self.typed["group"] ?? "household"]
                  if let long = self.typed["for"], !long.isEmpty { args["for"] = long }
                  self.showing(phone, who, key, args, name + "'s phone")
              }, .button("Back to the house") { self.house(who, key) }])
    }

    private func showing(_ phone: Phone, _ who: Identity, _ key: PhoneKey, _ args: [String: String], _ whose: String) {
        attempt("Asking the house…", { try json(phone.call(what: "pair", args: args)) }, then: { shown in
            let link = shown["url"] as? String ?? ""
            var lines: [Item] = [.title("Show this to \(whose)")]
            if let picture = Self.code(link) { lines.append(.picture(picture)) }
            lines += [.small(link), .text("It is good for ten minutes and for one phone. This waits for it."), .button("Not now") { self.house(who, key) }]
            let mine = self.show(lines)
            self.work.async {
                let until = Date().addingTimeInterval(10 * 60)
                while self.isShown(mine), Date() < until {
                    do {
                        let text = try phone.call(what: "paired", args: ["pairing": shown["pairing"] as? String ?? ""])
                        let answer = try json(text)
                        if answer["answered"] as? Bool ?? false { DispatchQueue.main.async { if self.shown == mine { self.read(phone, who, key) { try $0.paired(args: args, answer: text) } } }; return }
                    } catch {
                        if !(error.kotlin is Unreachable) { DispatchQueue.main.async { if self.shown == mine { self.no(error, who, key) } }; return }
                    }
                    Thread.sleep(forTimeInterval: 1.5)
                }
            }
        }, wrong: { error in self.no(error, who, key) })
    }

    private static func code(_ link: String) -> UIImage? {
        let make = CIFilter.qrCodeGenerator()
        make.message = Data(link.utf8)
        guard let small = make.outputImage?.transformed(by: CGAffineTransform(scaleX: 8, y: 8)), let picture = CIContext().createCGImage(small, from: small.extent) else { return nil }
        return UIImage(cgImage: picture)
    }

    // ── what is under the screens ──

    @discardableResult
    private func show(_ items: [Item]) -> Int {
        self.items = items
        shown += 1
        return shown
    }

    /// Do something that takes a moment away from the screen, and come back with it.
    private func attempt<T>(_ saying: String, _ what: @escaping () throws -> T, then: @escaping (T) -> Void, wrong: @escaping (Error) -> Void) {
        waiting = ""
        let mine = show([.text(saying), .waiting])
        work.async {
            do {
                let got = try what()
                DispatchQueue.main.async { if self.shown == mine { then(got) } }
            } catch {
                DispatchQueue.main.async { if self.shown == mine { wrong(error) } }
            }
        }
    }

    /// The same, for an answer that is read as it is written: what was written so far is shown below, until the whole is there.
    private func attemptReading<T>(_ saying: String, _ what: @escaping (@escaping (String) -> String) throws -> T, then: @escaping (T) -> Void, wrong: @escaping (Error) -> Void) {
        growing = ""; waiting = ""
        let mine = show([.text(saying), .waiting, .growing])
        work.async {
            do {
                let got = try what { more in
                    DispatchQueue.main.async { if self.shown == mine { self.growing += more } }
                    return ""
                }
                DispatchQueue.main.async { if self.shown == mine { then(got) } }
            } catch {
                DispatchQueue.main.async { if self.shown == mine { wrong(error) } }
            }
        }
    }

    /// The same, and what goes wrong is shown with a way back.
    private func attempt<T>(_ saying: String, _ what: @escaping () throws -> T, then: @escaping (T) -> Void, back: @escaping () -> Void) {
        attempt(saying, what, then: then, wrong: { error in self.show([.title("That did not work"), .text(error.said), .button("Back") { back() }]) })
    }
}

/// Something that the app itself has to say no to.
struct Said: Error { let words: String; init(_ words: String) { self.words = words } }

extension Error {
    /// What the library threw, if it was the library.
    var kotlin: Any? { (self as NSError).userInfo["KotlinException"] }
    /// Why not, in words.
    var said: String { (self as? Said)?.words ?? (kotlin as? KotlinThrowable)?.message ?? localizedDescription }
}

private func json(_ text: String) throws -> [String: Any] {
    guard let object = try JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any] else { throw Said("What the house said was not understood.") }
    return object
}

#if DEBUG && targetEnvironment(simulator)
/// In the place of the camera, in a simulator and in a build for trying out only: what it would read is typed.
struct Typed: View {
    let found: (String) -> Void
    @State private var text = ""
    var body: some View {
        VStack(spacing: 20) {
            TextField("what the camera would read", text: $text).textFieldStyle(.roundedBorder).textInputAutocapitalization(.never).autocorrectionDisabled().accessibilityIdentifier("scanned")
            Button("The camera read this") { found(text) }.buttonStyle(.bordered)
        }.padding(20)
    }
}
#endif

/// The camera, reading one QR code.
struct Scanner: UIViewControllerRepresentable {
    let found: (String) -> Void

    func makeUIViewController(context: Context) -> UIViewController {
        let screen = UIViewController()
        let session = AVCaptureSession()
        guard let camera = AVCaptureDevice.default(for: .video), let input = try? AVCaptureDeviceInput(device: camera), session.canAddInput(input) else { return screen }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        session.addOutput(output)
        output.setMetadataObjectsDelegate(context.coordinator, queue: .main)
        output.metadataObjectTypes = [.qr]
        let picture = AVCaptureVideoPreviewLayer(session: session)
        picture.videoGravity = .resizeAspectFill
        picture.frame = UIScreen.main.bounds
        screen.view.layer.addSublayer(picture)
        context.coordinator.session = session
        DispatchQueue.global().async { session.startRunning() }
        return screen
    }

    func updateUIViewController(_ screen: UIViewController, context: Context) {}

    func makeCoordinator() -> Reader { Reader(found) }

    final class Reader: NSObject, AVCaptureMetadataOutputObjectsDelegate {
        let found: (String) -> Void
        var session: AVCaptureSession?
        init(_ found: @escaping (String) -> Void) { self.found = found }
        func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput objects: [AVMetadataObject], from connection: AVCaptureConnection) {
            guard let code = (objects.first as? AVMetadataMachineReadableCodeObject)?.stringValue else { return }
            session?.stopRunning()
            found(code)
        }
    }
}
