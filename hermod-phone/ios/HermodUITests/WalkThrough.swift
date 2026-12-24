import CoreImage
import CryptoKit
import XCTest

/// The app walked through as its owner would with a finger, against a pretend house (private/rehearsal/phones/Rig.java)
/// whose page and whose own port are reachable from where this runs: HERMOD_RIG says where the rig is.
final class WalkThrough: XCTestCase {

    private let rig = ProcessInfo.processInfo.environment["HERMOD_RIG"] ?? "http://127.0.0.1:24944"
    private var app: XCUIApplication!
    /// Whether the iPhone's own model is asked for, and not the one that is none: where a phone or a Mac has one.
    private let real = ProcessInfo.processInfo.environment["HERMOD_MODEL"] == "real"

    private func op(_ user: String, _ what: String, _ args: [String: String] = [:]) throws -> [String: Any] {
        var request = URLRequest(url: URL(string: rig + "/")!, timeoutInterval: 60)
        request.httpMethod = "POST"
        request.httpBody = try JSONSerialization.data(withJSONObject: ["user": user, "what": what, "args": args])
        var got: (Int, Data)?
        let done = DispatchSemaphore(value: 0)
        URLSession.shared.dataTask(with: request) { data, answer, _ in
            if let data, let answer = answer as? HTTPURLResponse { got = (answer.statusCode, data) }
            done.signal()
        }.resume()
        done.wait()
        guard let (status, data) = got else { throw NSError(domain: "rig", code: 0, userInfo: [NSLocalizedDescriptionKey: "the rig was not reached at \(rig)"]) }
        guard status == 200, let object = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw NSError(domain: "rig", code: status, userInfo: [NSLocalizedDescriptionKey: what + ": " + String(decoding: data, as: UTF8.self)])
        }
        return object
    }

    /// Wait until some text with this in it is on the screen, and give it back.
    @discardableResult
    private func until(_ part: String, _ seconds: TimeInterval = 60, file: StaticString = #filePath, line: UInt = #line) -> String {
        let found = app.staticTexts.containing(NSPredicate(format: "label CONTAINS[c] %@", part)).firstMatch
        XCTAssertTrue(found.waitForExistence(timeout: seconds), "never on the screen: \(part). There is: \(all().prefix(400))", file: file, line: line)
        return found.exists ? found.label : ""
    }

    private func all() -> String { app.staticTexts.allElementsBoundByIndex.map(\.label).joined(separator: " | ") }

    private func tap(_ label: String, file: StaticString = #filePath, line: UInt = #line) {
        let button = app.buttons.containing(NSPredicate(format: "label CONTAINS[c] %@", label)).firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: 30), "nothing to tap that says: \(label). There is: \(all().prefix(300))", file: file, line: line)
        for _ in 0..<8 where !button.isHittable { app.swipeUp() }
        button.tap()
    }

    private func type(_ name: String, _ text: String) {
        let field = app.descendants(matching: .any).matching(identifier: name).firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 30), "no field \(name)")
        for _ in 0..<8 where !field.isHittable { app.swipeUp() }
        field.tap()
        field.typeText(text)
    }

    private func start(_ link: String?) {
        app = XCUIApplication()
        // A build for trying out has a model that is none, to lend. With HERMOD_MODEL=real the iPhone's own is asked for.
        app.launchArguments = (link == nil ? [] : ["-fresh", "YES", "-link", link!]) + (real ? [] : ["-model", "pretend"])
        app.launch()
    }

    private func signedFor(_ pairing: String) throws {
        var plan: [String: Any] = [:]
        for _ in 0..<40 {
            plan = try op("sam", "paired", ["pairing": pairing])
            if plan["answered"] as? Bool ?? false { break }
            sleep(1)
        }
        XCTAssertTrue(plan["answered"] as? Bool ?? false, "the house takes the seal and the proof that the app made")
        let needs = plan["needs"] as? String ?? "passphrase"
        _ = try op("sam", "sign", ["plan": plan["plan"] as? String ?? "", needs: needs == "passphrase" ? "correct horse battery" : "2468"])
    }

    /// The same, for a sentence that the phone made: with the digits of whom it is about.
    @discardableResult
    private func reads(_ pattern: String, _ seconds: TimeInterval = 60, file: StaticString = #filePath, line: UInt = #line) -> String {
        let found = app.staticTexts.matching(NSPredicate(format: "label MATCHES %@", "(?s).*" + pattern + ".*")).firstMatch
        XCTAssertTrue(found.waitForExistence(timeout: seconds), "never on the screen: \(pattern). There is: \(all().prefix(400))", file: file, line: line)
        return found.exists ? found.label : ""
    }
    private let robinsName = "Robin \\([0-9a-f]{4} [0-9a-f]{4}\\)"
    private let keepersName = "keeper \\([0-9a-f]{4} [0-9a-f]{4}\\), a program of the house,"

    /// A change at the computer, and what was read there before it was signed.
    @discardableResult
    private func change(_ user: String, _ secret: String, _ what: String, _ args: [String: String]) throws -> String {
        let plan = try op(user, "plan", args.merging(["change": what]) { old, _ in old })
        // A key that was made on the desk: the house asks which account is theirs and does not say it, and takes that and their PIN together with the passphrase.
        var said = ["plan": plan["plan"] as? String ?? "", plan["needs"] as? String ?? "pin": secret]
        if let theirs = plan["theirs"] as? String { said["account"] = theirs.lowercased(); said["their-pin"] = ["robin": "3333", "quinn": "5555"][theirs.lowercased()] ?? "" }
        _ = try op(user, "sign", said)
        return "\(plan)"
    }

    /// The digits that somebody's own phone shows of them.
    private func you(_ user: String) throws -> String {
        let id = Array(((try op(user, "me"))["person"] as? String ?? "").prefix(16))
        return stride(from: 0, to: id.count, by: 4).map { String(id[$0..<min($0 + 4, id.count)]) }.joined(separator: " ")
    }

    /// What another phone's camera reads off this screen: a picture of it, read by the system and by nothing of the app's.
    private func reads() -> String {
        guard let picture = CIImage(data: XCUIScreen.main.screenshot().pngRepresentation) else { return "" }
        let found = CIDetector(ofType: CIDetectorTypeQRCode, context: nil, options: [CIDetectorAccuracy: CIDetectorAccuracyHigh])?.features(in: picture) ?? []
        return (found.first as? CIQRCodeFeature)?.messageString ?? ""
    }

    /// A simulator has no camera: a build for trying out has what it would read typed in its place, and everything after that is the app's.
    private func scanned(_ code: String, _ button: String) {
        tap(button); type("scanned", code); app.buttons["The camera read this"].tap()
    }

    /// Somebody new joins with this phone: the words, one of them typed back, and the answer.
    private func joins() throws {
        tap("Show my words"); until("Write these words on paper")
        let words = until("1. ").split(separator: "\n").compactMap { $0.split(separator: " ").last.map(String.init) }
        let which = Int(until("what is word").filter(\.isNumber)) ?? 1
        type("word", words[which - 1]); tap("I have them"); until("Almost")
    }

    /// Another phone, which the rig plays, answers the code that this one shows; both show the same digits.
    private func anotherPhoneAnswers(_ name: String) throws -> String {
        let shown = reads("https://127\\.0\\.0\\.1:[0-9]+/#[A-Za-z0-9_-]{22}\\.[A-Za-z0-9_-]{43}")
        let digits = (try op("sam", "another-phone", ["link": shown, "name": name]))["digits"] as? String ?? "none"
        until("How did it read your code: in the Hermod app, or in a browser?")
        return digits
    }

    /// Whether Robin gets sam's camera, or somebody else: then it is given back at once.
    private func robinGetsIt(_ user: String = "robin", _ pin: String = "3333") throws -> Bool {
        do { _ = try op(user, "use", ["name": "eye", "machine": "desk", "sort": "camera", "pin": pin]) } catch {
            guard error.localizedDescription.contains("that is not yours to use now") else { throw error }
            return false
        }
        _ = try op(user, "use", ["name": "eye", "machine": "desk", "stop": "yes"])
        return true
    }

    /// The grants on it that Robin has.
    private func eyes() throws -> [String: String] {
        let lines = (try op("sam", "can", ["person": "Robin"]))["lines"] as? [[String: Any]] ?? []
        return Dictionary(uniqueKeysWithValues: lines.map { ($0["id"] as? String ?? "", $0["text"] as? String ?? "") }.filter { $0.1.contains("your camera eye of desk") })
    }

    /// A camera of sam's own, and one of Robin's that sam is told nothing of. Neither is there; what would open one says that it did.
    private func aCameraOfOnesOwn(_ house: String) throws {
        XCTAssertFalse(all().contains("confirmed"), "a phone that was added later says nothing of being confirmed")
        until("Your cameras and microphones"); until("eye, a camera of desk")
        XCTAssertFalse(all().contains("door"), "sam is told nothing of the camera that is Robin's")
        XCTAssertFalse(try robinGetsIt(), "Robin asks for it, and does not get it")
        tap("Ask again"); until("Robin asks"); until("to see through your camera eye of desk for ten minutes"); until("Not to answer is no")
        XCTAssertEqual(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "No: ")).count, 0, "there is no no to tap")
        // The house has confirmed Robin: nothing stands before the yes, and nobody is asked to compare anything.
        tap("Look at it"); until("Sign this?"); XCTAssertFalse(all().contains(try you("robin")) || all().contains("ompare"))
        app.buttons["No"].firstMatch.tap(); until("by this phone"); XCTAssertFalse(try robinGetsIt(), "a no there signs nothing")
        tap("Look at it")
        until("Sign this?"); reads(robinsName + " may see through your camera eye of desk for ten minutes from now")
        XCTAssertFalse(try robinGetsIt(), "nothing is given by looking at it")
        tap("Sign"); until("This phone signed: a line for the house list, a grant")
        XCTAssertTrue(try robinGetsIt(), "signed, Robin has it")
        _ = try op("robin", "use", ["name": "eye", "machine": "desk", "sort": "camera", "pin": "3333"])
        tap("Back to the house"); until("by this phone"); tap("Ask again"); until("Robin has it now, at desk, until")
        XCTAssertFalse(all().contains("Robin asks"), "and nobody asks any more")
        _ = try op("robin", "use", ["name": "eye", "machine": "desk", "stop": "yes"])
        let had = Set(try eyes().keys)
        _ = try op("quinn", "hello", ["name": "Quinn", "pin": "5555"]); try change("sam", "2468", "let-in", ["name": "Quinn"]) // somebody whom the house has not confirmed
        tap("Give: eye of desk"); until("To whom"); reads("Not offered here: .*Quinn, not confirmed by the house")
        XCTAssertFalse(app.buttons.containing(NSPredicate(format: "label CONTAINS %@", "Quinn")).firstMatch.exists, "whom the house has not confirmed is not offered")
        tap("How somebody is confirmed"); until("No app can do that."); until("it shows a picture"); tap("Back"); until("To whom")
        XCTAssertFalse(app.buttons["everyone of the house"].exists || app.buttons.containing(NSPredicate(format: "label CONTAINS %@", "whoever is in")).firstMatch.exists, "no group and not everybody is offered")
        tap("Robin"); tap("Sundays"); tap("Read what would be signed"); until("Ten minutes are from now: leave the days and the hours out")
        tap("Back to the house"); until("by this phone"); tap("Give: eye of desk"); until("To whom")
        tap("Robin"); tap("a week"); tap("Sundays"); type("own-from", "09:00"); type("own-till", "18:00"); tap("Read what would be signed")
        until("Sign this?"); reads(robinsName + " may see through your camera eye of desk for a week from now, on Sundays, 09:00 to 18:00 by the clock of the house \\(UTC\\)")
        XCTAssertEqual(Set(try eyes().keys), had, "not given before it is signed")
        tap("Sign"); until("This phone signed: a line for the house list, a grant")
        let new = try eyes().filter { !had.contains($0.key) }
        XCTAssertEqual(new.count, 1); XCTAssertTrue(new.first?.value.contains("on Sundays, 09:00 to 18:00, until") ?? false, "the house has it as it was chosen: \(new)")
        tap("Back to the house"); until("by this phone")
        for id in try eyes().keys {
            tap("What I gave"); until("Robin may see through your camera eye of desk"); reads("What this phone signed: " + robinsName); tap("Take back: \(id)")
            reads("This ends: " + robinsName + " may see through your camera eye of desk"); tap("Sign"); until("This phone signed: a line for the house list, a revocation")
            tap("Back to the house"); until("by this phone")
        }
        // A program of the house proposes that it is given the camera: the phone thinks it through as if sam had chosen it.
        _ = try op("keeper", "propose", ["change": "allow", "who": "keeper", "what": "desk/eye", "for": "2d", "to": "sam"])
        tap("Ask again"); until("keeper asks"); tap("Look at it"); until("Sign this?"); reads(keepersName + " may see through your camera eye of desk for 2 days from now")
        app.buttons["No"].firstMatch.tap(); until("by this phone"); tap("No:"); until("by this phone"); sleep(2)
        XCTAssertFalse(all().contains("keeper asks"), "and put away")
        // Quinn asks for it, whom the house has not confirmed: no app can change that, and whoever has the passphrase does at a computer.
        XCTAssertFalse(try robinGetsIt("quinn", "5555")); tap("Ask again"); until("Quinn asks"); until("the house itself has not confirmed Quinn"); until("No app can confirm anybody")
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Look at it")).firstMatch.exists, "there is nothing to sign")
        XCTAssertTrue(try change("sam", "correct horse battery", "confirm", ["person": "Quinn"]).contains("made on this computer"), "Quinn has their key at the desk: there is no picture and nothing to compare")
        tap("Ask again"); until("Quinn asks"); tap("Look at it"); until("Sign this?"); tap("Sign"); until("This phone signed: a line for the house list, a grant")
        XCTAssertTrue(try robinGetsIt("quinn", "5555"), "confirmed there, they are given it here"); tap("Back to the house"); until("by this phone")
        try change("sam", "correct horse battery", "rename", ["person": "Quinn", "name": "Quill"]); XCTAssertTrue("\(try op("sam", "can", ["person": "Quill"]))".contains("it counts no more"), "called otherwise, they have it no more") // and do not ask again: that would wait on the phone through what follows
        tap("What I gave"); until("But it was given to 'Quinn', and the house calls them Quill now: it counts no more"); tap("Back to the house"); until("by this phone")
        // Somebody new is invited from the app, and let in once the digits were compared.
        tap("Invite somebody"); type("invited", "Alex"); tap("Show them a code")
        let digits = try anotherPhoneAnswers("Alex")
        XCTAssertFalse(all().contains(digits), "before there is anything to scan it is asked: in the app, or in a browser")
        tap("In the Hermod app"); scanned("https://10.0.0.2:4243/#AbCdEfGhIjKlMnOpQrSt-_", "Scan its code"); until("That is a code by which a phone, or somebody new, comes into a house")
        tap("Compare the digits"); until("Does the other phone show the same, in the app?"); until(digits)
        let there = { () -> Bool in (((try self.op("sam", "people"))["people"] as? [[String: Any]]) ?? []).contains { $0["name"] as? String == "Alex" } }
        XCTAssertFalse(try there(), "nobody is in the house before they were compared")
        tap("Yes, they are the same"); until("Sign this?"); until("Alex (\(digits.prefix(9))) will be in the house for a year from now"); until("Alex will be in household")
        tap("Sign"); until("This phone signed: a line for the house list, a person"); XCTAssertTrue(try there(), "signed, Alex is in the house")
        tap("Back to the house"); until("by this phone")
        // The house wants to confirm Alex, and shows a picture. This phone is one that was added to sam's: it cannot answer.
        let asked = try op("sam", "confirm", ["person": "Alex"]); let url = asked["url"] as? String ?? ""
        XCTAssertNotNil(url.range(of: "^hermod:confirm:127\\.0\\.0\\.1:[0-9]+/" + house + "#[A-Za-z0-9_-]{22}\\.[A-Za-z0-9_-]{43}$", options: .regularExpression), "the picture holds the house, and is no link: \(url)")
        scanned(url, "Scan a picture of the house"); until("This phone cannot answer"); until("the phone with which Alex joined"); XCTAssertFalse(app.buttons["Yes"].exists)
        XCTAssertEqual((try op("sam", "confirmed", ["pairing": asked["pairing"] as? String ?? ""]))["answered"] as? Bool, false, "the computer has heard nothing")
        tap("Back to the house"); until("by this phone")
        XCTAssertTrue(try eyes().isEmpty, "taken back, Robin has it no more") // and does not ask again here: that would wait on the phone through all that follows
    }

    func testAPhoneOfTheHouseAndSomebodyWhoHasOnlyAPhone() throws {
        continueAfterFailure = false
        let before = Set(((try op("sam", "phones"))["phones"] as? [[String: Any]] ?? []).compactMap { $0["id"] as? String })
        var shown = try op("sam", "pair")
        let link = shown["url"] as? String ?? ""
        XCTAssertNotNil(link.range(of: #"^https://127\.0\.0\.1:\d+/#[A-Za-z0-9_-]{22}\.[A-Za-z0-9_-]{43}$"#, options: .regularExpression), "the house shows a link that says by what it is known")
        start(link)
        until("This will be a further phone of sam")
        tap("This is my phone")
        until("Almost")
        let waits = reads()
        XCTAssertNotNil(waits.range(of: "^hermod:key/[0-9a-f]{64}/[0-9a-f]{64}$", options: .regularExpression), "while it waits it shows its new key as a code")
        try signedFor(shown["pairing"] as? String ?? "")
        until("sam, by this phone")
        let mine = ((try op("sam", "phones"))["phones"] as? [[String: Any]] ?? []).filter { !before.contains($0["id"] as? String ?? "") }
        XCTAssertEqual(mine.count, 1, "the house lists it among the phones of sam")

        tap("Mine now: desk")
        until("yours for 2 hours")
        XCTAssertTrue(all().contains("This phone signed: a request to a machine of the house"), "the app says what it signed for that")
        let state = ((try op("sam", "status"))["machines"] as? [[String: Any]] ?? []).flatMap { $0["offers"] as? [[String: Any]] ?? [] }.first { $0["kind"] as? String == "card" }?["state"] as? String
        XCTAssertNotEqual(state, "free", "the desk has the card as kept")
        tap("Back to the house"); until("by this phone"); tap("Give back: desk"); until("released")
        tap("Back to the house"); until("by this phone"); tap("Look at desk"); until("memory")
        tap("Back to the house"); until("by this phone")

        // Giving: the house says in words what would be signed, and only then the phone signs.
        let had = ((try op("sam", "who", ["machine": "desk"]))["lines"] as? [Any] ?? []).count
        let gave = { Set(((try self.op("sam", "who", ["machine": "desk"]))["lines"] as? [[String: Any]] ?? []).compactMap { $0["id"] as? String }) }
        let gaveBefore = try gave()
        tap("Give the use of something"); tap("Read what would be signed")
        until("Sign this?"); until("may use any model of the house")
        tap("Sign"); until("This phone signed: a line for the house list, a grant")
        XCTAssertEqual(((try op("sam", "who", ["machine": "desk"]))["lines"] as? [Any] ?? []).count, had + 1, "signed by the phone, and the house has it")
        tap("Back to the house"); until("by this phone"); tap("What I gave")
        // The house may have given other things before, and lists them in no order of time: this one is the one that is new.
        let new = try gave().subtracting(gaveBefore)
        XCTAssertEqual(new.count, 1, "what was given is in the list of what sam gave")
        tap("Take back: \(new.first ?? "none")"); until("Sign this?"); tap("Sign"); until("This phone signed")
        XCTAssertEqual(((try op("sam", "who", ["machine": "desk"]))["lines"] as? [Any] ?? []).count, had, "and taken back the same way")
        tap("Back to the house"); until("by this phone")

        try aCameraOfOnesOwn(waits.split(separator: "/").map(String.init)[1])

        // What a program of sam's asks for waits on sam's phone: looked at and signed, or declined.
        _ = try op("sam", "propose", ["as": "library", "who": "library", "what": "models", "tokens": "5000"])
        tap("Ask again"); until("library asks"); until("Library may use any model of the house, 5,000 tokens a day")
        let lent = ((try op("sam", "who", ["machine": "desk"]))["lines"] as? [Any] ?? []).count
        tap("Look at it"); until("Sign this?"); tap("Sign"); until("This phone signed: a line for the house list, a grant")
        XCTAssertEqual(((try op("sam", "who", ["machine": "desk"]))["lines"] as? [Any] ?? []).count, lent + 1, "looked at and signed, the house has it")
        tap("Back to the house"); until("by this phone")
        XCTAssertFalse(all().contains("library asks"), "the proposal is done with")
        _ = try op("sam", "propose", ["as": "library", "who": "library", "what": "models", "tokens": "7000"])
        tap("Ask again"); until("library asks"); tap("No:"); until("by this phone"); sleep(2)
        XCTAssertFalse(all().contains("library asks"), "another one declined: it is gone")
        // A program of the house proposes more than a grant: a place in a group, which is signed here; that a machine
        // bring itself up to date, which that machine does when this phone asks it; and something that is done at a
        // computer, which is shown here and done there.
        _ = try op("keeper", "propose", ["change": "group-add", "group": "friends", "person": "Robin"])
        let updating = "\((try op("keeper", "propose", ["change": "update", "machine": "desk"]))["number"] ?? "")"
        let renewing = "\((try op("keeper", "propose", ["change": "renew", "within": "400d"]))["number"] ?? "")"
        tap("Ask again"); until("keeper asks"); until("Robin will be in friends"); until("bring desk up to date"); until("This is done at a computer: at desk, hermod yes \(renewing)")
        let looks = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Look at it: "))
        XCTAssertEqual(looks.count, 2, "what is done at a computer has nothing to look at here")
        looks.firstMatch.tap(); until("Sign this?"); reads(robinsName + " will be in friends"); tap("Sign"); until("This phone signed")
        let robin = ((try op("sam", "people"))["people"] as? [[String: Any]] ?? []).first { $0["name"] as? String == "Robin" }
        XCTAssertTrue((robin?["groups"] as? [String] ?? []).contains("friends"), "proposed by a program and signed on the phone, it is done")
        // The desk was told to bring itself up to date when asked, and sam runs it: the proposal is said once more, and then the phone asks the desk.
        tap("Back to the house"); until("by this phone"); tap("Look at it: \(updating)"); until("Bring desk up to date"); until("The kernel, the drivers, docker and systemd are left out.")
        tap("Bring it up to date"); until("desk: begun"); until("This phone signed: a request to a machine of the house")
        var went = ""
        for _ in 0..<40 {
            went = (((try op("sam", "updates"))["machines"] as? [[String: Any]] ?? []).first?["says"] as? String) ?? ""
            if went.contains("1 was brought up to date") { break }
            sleep(1)
        }
        XCTAssertTrue(went.contains("asked by the house") && went.contains("1 was brought up to date") && went.contains("left out, because somebody should be there for them: 1"), "the desk brought itself up to date and left the kernel out: \(went)")
        tap("Back to the house"); until("by this phone"); tap("No: \(renewing)"); until("by this phone"); sleep(2)
        let proposed = (try op("keeper", "proposed"))["proposed"] as? [[String: Any]] ?? []
        let became = Dictionary(uniqueKeysWithValues: proposed.map { ("\($0["number"] ?? "")", $0["became"] as? String ?? "") })
        XCTAssertEqual(became[updating], "done"); XCTAssertEqual(became[renewing], "put away")
        XCTAssertTrue(became.values.contains("signed"), "the program is told what became of each: \(became)")
        XCTAssertFalse(all().contains("keeper asks"), "and nothing of it waits any more")
        // And without a proposal: the machine says that it does this for itself, to whoever was given that; starting again is said once more first.
        tap("Start again: desk"); until("This ends whatever runs on desk"); tap("Start it again"); until("desk: begun")
        for _ in 0..<40 {
            went = (((try op("sam", "updates"))["machines"] as? [[String: Any]] ?? []).first?["says"] as? String) ?? ""
            if went.contains("it was told to start again") { break }
            sleep(1)
        }
        XCTAssertTrue(went.contains("it was told to start again"), "a person starts a machine again from the phone")
        tap("Back to the house"); until("by this phone")
        // A program of the house that answers its people: what is said goes to it as this phone's person, and it is told who that is.
        tap("Talk with keeper"); until("A program of the house. What it answers is its own.")
        type("said", "hello keeper"); tap("Say")
        // The rig's program answers in pieces, slowly: what it has written so far is on the screen while the app still waits for the whole.
        let sofar = until("keeper heard:")
        XCTAssertFalse(sofar.contains("from sam"), "what a program writes is read as it writes it, before it is whole")
        until("keeper heard: hello keeper, from sam")
        // A page of the program's own: in a web view under a bar that the app draws, and shut in. The page itself tries what it must not be able to do.
        type("said", "show me"); tap("Say")
        until("A page of keeper's own. The house asks you for nothing in here"); until("keeper's own page")
        until("no page around it; nothing of the phone; no network; no picture from anywhere")
        tap("Press"); until("keeper was told by its page: pressed, by sam")
        tap("Another page"); until("keeper's second page"); until("for sam")
        tap("Back to the house"); until("by this phone")
        // What a program tells this phone's person, and asks them: only with their own leave, which the program proposes to them and they sign.
        XCTAssertThrowsError(try op("keeper", "tell", ["to": "sam", "text": "last night's copy of the papers failed"]), "a program that was not given leave tells nobody anything")
        _ = try op("keeper", "propose", ["change": "allow", "who": "keeper", "what": "notices", "times": "5", "to": "sam"])
        tap("Ask again"); until("keeper asks"); tap("Look at it"); until("Sign this?"); reads(keepersName + " may tell you things and ask you questions, 5 times a day")
        tap("Sign"); until("This phone signed"); tap("Back to the house"); until("by this phone")
        let note = ((try op("keeper", "tell", ["to": "sam", "text": "last night's copy of the papers failed", "opens": "another"]))["told"] as? [[String: Any]] ?? []).first?["id"] as? String ?? ""
        let askedOfSam = ((try op("keeper", "tell", ["to": "sam", "text": "pay the electricity bill, 84 dollars?", "answers": "yes, no"]))["told"] as? [[String: Any]] ?? []).first?["id"] as? String ?? ""
        tap("Ask again"); until("A note from keeper"); until("last night's copy of the papers failed"); until("In its own words, not the house")
        tap("Open keeper"); until("keeper's second page")
        tap("Back to the house"); until("A note from keeper"); tap("Put away"); until("by this phone"); sleep(2)
        XCTAssertFalse(all().contains("A note from keeper"), "put away, it is gone")
        XCTAssertEqual((try op("keeper", "told", ["id": note]))["done"] as? Bool, true, "and the program is told so")
        until("A question from keeper"); until("pay the electricity bill, 84 dollars?")
        tap("Answer: yes"); until("This phone signs the question and your answer, and keeper is handed that"); until("Your answer: yes")
        XCTAssertFalse(all().contains("Sign this?"), "it is not shown as something of the house's to sign")
        XCTAssertEqual((try op("keeper", "told", ["id": askedOfSam]))["waiting"] as? Bool, true, "nothing is signed before the person says so")
        tap("Sign my answer"); until("by this phone"); sleep(1)
        // The program checks what it holds by means of its own: with the key that the house's list names for this phone, over bytes that hold the words as they were shown.
        let held = try op("keeper", "told", ["id": askedOfSam])
        XCTAssertEqual(held["answer"] as? String, "yes")
        let people = (try op("keeper", "list"))["people"] as? [[String: Any]] ?? []
        let keys = people.first { $0["id"] as? String == held["person"] as? String }?["keys"] as? [[String: Any]] ?? []
        let named = keys.first { $0["id"] as? String == held["key"] as? String }
        XCTAssertNotNil(named?["name"], "it was signed by a phone's key")
        let signed = Data(base64Encoded: held["signed"] as? String ?? "") ?? Data()
        let spki = Data(base64Encoded: named?["key"] as? String ?? "") ?? Data()
        let theirs = try Curve25519.Signing.PublicKey(rawRepresentation: spki.suffix(32))
        XCTAssertTrue(theirs.isValidSignature(Data(base64Encoded: held["signature"] as? String ?? "") ?? Data(), for: signed), "the answer is signed by this phone's own key")
        XCTAssertNotNil(signed.range(of: Data("pay the electricity bill, 84 dollars?".utf8)), "for exactly the words that were shown")
        XCTAssertFalse(all().contains("A question from keeper"), "and answered, the question waits no more")
        XCTAssertEqual(((try op("sam", "who", ["machine": "desk"]))["lines"] as? [Any] ?? []).count, lent + 1, "and nothing was signed")

        // Folders of one's own devices, where the house carries them: what the app says of the machine, and a device named as one's own.
        // The house itself is asked whether it does, so that nothing has to reach this test from outside for this part to run.
        let carries = !(((try? op("sam", "folders"))?["machines"] as? [Any]) ?? []).isEmpty
        XCTContext.runActivity(named: carries ? "The house carries folders: that part is walked through" : "The house carries no folders: that part is left out") { _ in }
        if carries {
            tap("Folders"); until("keeps folders of your devices, locked")
            XCTAssertNotNil(all().range(of: #"([A-Z2-7]{7}-){7}[A-Z2-7]{7}"#, options: .regularExpression), "it says which device to add in the Syncthing app")
            type("device:desk", "not an id"); tap("This device is mine"); until("not the id of a device")
            tap("Back to the folders"); until("keeps folders of your devices, locked")
            type("device:desk", "zmrpcw7nss4db66qdxhbuf3louaadahu5oo5uzy3dsujmrwt4ynkt2qi"); tap("This device is mine")
            until("ZMRPCW7"); until("not here now")
            tap("Forget ZMRPCW7"); until("keeps folders of your devices, locked"); sleep(1)
            XCTAssertFalse(all().contains("ZMRPCW7"), "and forgotten again")
            // A folder of sam's is there, brought by a device that the rig plays. From the app it is given to Robin, and that ended again.
            let robins = { () -> [[String: Any]] in ((((try? self.op("robin", "folders"))?["machines"] as? [[String: Any]])?.first)?["shared"] as? [[String: Any]]) ?? [] }
            tap("Give: Papers"); until("Whoever has the password reads and changes")
            type("given", "Robin"); tap("Read what would be signed"); reads(robinsName + " may read and change your folder Papers")
            tap("Sign"); until("This phone signed: a line for the house list, a grant")
            XCTAssertEqual(robins().first?["id"] as? String, "papers-of-sam", "given from the phone: the house tells Robin by which id to have it")
            XCTAssertEqual(robins().first?["of"] as? String, "sam")
            tap("Back to the house"); until("by this phone"); tap("Folders"); until("given to Robin until")
            tap("End it: Robin"); until("Sign this?"); tap("Sign"); until("This phone signed")
            XCTAssertTrue(robins().isEmpty, "and that is ended again from the phone")
            tap("Back to the house"); until("by this phone"); tap("Folders"); until("keeps folders of your devices, locked")
            tap("Back to the house"); until("by this phone")
        }

        // A room of one's own, where the house gives them: opened from the app with a key for SSH, shown with the way in, stopped, and started again.
        let gives = !(((try? op("sam", "room"))?["machines"] as? [Any]) ?? []).isEmpty
        XCTContext.runActivity(named: gives ? "The house gives rooms: that part is walked through" : "The house gives no rooms: that part is left out") { _ in }
        if gives {
            let mine = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIPretendKeyPretendKeyPretendKeyPretendKeyPre"
            let room = { () -> [String: Any] in (((try? self.op("sam", "room"))?["machines"] as? [[String: Any]])?.first) ?? [:] }
            tap("Your room"); until("You have no room on desk.")
            type("key:desk", "open sesame"); tap("Open a room"); until("not a public key for SSH")
            XCTAssertEqual(room()["room"] as? Bool, false, "what is no key opens nothing")
            tap("Back to the room"); until("You have no room on desk.")
            type("key:desk", mine); tap("Open a room"); until("ssh -p 22800 guest@10.0.0.5"); until("It runs: 2 processors, 2 GB of memory, 4 GB of disk")
            until("When you are not at home:"); until("ssh -p 22800 guest@100.64.0.5") // the pretend house's desk has a second address
            XCTAssertEqual(room()["runs"] as? Bool, true, "opened from the phone with the key that was typed")
            tap("Stop the room"); until("What runs in it ends"); tap("Leave it"); until("ssh -p 22800 guest@10.0.0.5")
            XCTAssertEqual(room()["runs"] as? Bool, true, "left as it was, it still runs")
            tap("Stop the room"); until("What runs in it ends"); tap("Stop it"); until("It is stopped, and what is in it is still there")
            XCTAssertEqual(room()["runs"] as? Bool, false, "stopped from the phone, and the house says so too")
            XCTAssertFalse(app.buttons["Stop the room"].exists, "a stopped room has nothing to stop")
            type("key:desk", mine); tap("Start it again"); until("ssh -p 22800 guest@10.0.0.5")
            XCTAssertEqual(room()["runs"] as? Bool, true, "and started again from the phone")
            tap("Back to the house"); until("by this phone")
        }

        // The phone's own model, lent to the house: sam asks it from the computer, Robin only once sam has given it, and
        // nobody once it lends no more.
        tap("This phone's model")
        XCTAssertTrue(app.buttons["Back to the house"].waitForExistence(timeout: 90), "nothing was said of this phone's model")
        let ofIt = all()
        let model = ofIt.range(of: #"It has [a-z0-9._-]+"#, options: .regularExpression).map { String(ofIt[$0].dropFirst(7)) }
        if let model {
            let asks = { (user: String) -> String in
                do { return (try self.op(user, "ask", ["prompt": self.real ? "Say hello to " + user + " in a few words." : "hello from " + user, "model": model, "tokens": "200"]))["text"] as? String ?? "" } catch { return "no: " + error.localizedDescription }
            }
            let answered = { (user: String, said: String) -> Bool in self.real ? !said.hasPrefix("no:") && !said.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty : said == "the phone says: hello from " + user }
            let soon = { (what: String, holds: () -> Bool) in
                for _ in 0..<30 where !holds() { Thread.sleep(forTimeInterval: 1) }
                XCTAssertTrue(holds(), what + ". The house says: " + asks("sam") + ". On the phone: " + self.all().prefix(400))
            }
            XCTAssertFalse(ofIt.contains("It lends now"), "it lends only when its person says so")
            XCTAssertTrue(asks("sam").hasPrefix("no: ask: there is no model"), "before that the house knows of none")
            tap("Lend it"); until("It lends now")
            var said = ""
            soon("lent, its person asks it from a computer of the house, and the phone answers") { said = asks("sam"); return answered("sam", said) }
            print("HERMOD: \(model) answered sam: \(said.prefix(120))")
            XCTAssertTrue(asks("robin").hasPrefix("no: ask: there is no model"), "and nobody else does, whatever the house allows for its models")
            type("given", "Robin"); tap("Read what would be signed"); until("Sign this?"); reads(robinsName + " may ask the model on this phone of yours")
            tap("Sign"); until("This phone signed: a line for the house list, a grant")
            said = asks("robin")
            XCTAssertTrue(answered("robin", said), "given by its person, Robin asks it too, while the phone showed another screen: " + said)
            tap("Back to the house"); until("by this phone"); tap("This phone's model"); until("It lends now"); until("Questions answered: ")
            tap("Stop lending"); until("Lent, the house can ask it")
            soon("switched off at the phone, the model is gone from the house") { asks("sam").hasPrefix("no: ask: there is no model") }
            tap("Back to the house"); until("by this phone"); tap("What I gave")
            // What was given is taken back like anything else: the button that follows its line.
            let line = app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "ask the model on sam's phone")).firstMatch
            XCTAssertTrue(line.waitForExistence(timeout: 30), "what was given is among what sam gave")
            let backs = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Take back"))
            var back: XCUIElement?
            for i in 0..<backs.count where backs.element(boundBy: i).frame.minY > line.frame.minY { back = backs.element(boundBy: i); break }
            XCTAssertNotNil(back, "no way to take it back")
            for _ in 0..<8 where !(back?.isHittable ?? true) { app.swipeUp() }
            back?.tap(); until("Sign this?"); reads("This ends: " + robinsName + " may ask the model on a phone of yours"); tap("Sign"); until("This phone signed")
        } else {
            // Only where the phone's own model was asked for may there be none: the one that is none is always there.
            print("HERMOD: this phone says of its own model: \(ofIt.prefix(300))")
            XCTAssertTrue(real, "the model for trying out is not there: " + ofIt)
        }
        tap("Back to the house"); until("by this phone")

        // Stopped and opened again, it is the same phone: the key is in the keychain, and who it is is kept.
        app.terminate()
        start(nil)
        until("sam, by this phone")

        // Removed at the computer: the phone is told at its next question, and begins again.
        var plan = try op("sam", "plan", ["change": "phone-remove", "phone": mine[0]["name"] as? String ?? ""])
        var needs = plan["needs"] as? String ?? "passphrase"
        _ = try op("sam", "sign", ["plan": plan["plan"] as? String ?? "", needs: needs == "passphrase" ? "correct horse battery" : "2468"])
        tap("Ask again"); until("does not know this phone any more"); tap("Begin again"); until("Somebody of the house shows a QR code")
        app.terminate()

        // Somebody who has only this phone: invited, their 24 words, and back from the paper.
        shown = try op("sam", "pair", ["invite": "yes", "name": "Kim", "groups": "household"])
        start(shown["url"] as? String)
        until("invites you, as Kim"); tap("Show my words")
        until("Write these words on paper")
        let listed = until("1. ")
        let words = listed.split(separator: "\n").compactMap { $0.split(separator: " ").last.map(String.init) }
        XCTAssertEqual(words.count, 24, "it shows 24 words")
        let question = until("what is word")
        let asked = Int(question.filter(\.isNumber)) ?? 0
        type("word", "zebra"); tap("I have them"); until("That is not word")
        app.terminate() // a wrong word is not taken, and the words are not shown a second time to whoever closes the app
        shown = try op("sam", "pair", ["invite": "yes", "name": "Lee", "groups": "household"])
        start(shown["url"] as? String)
        until("invites you, as Lee"); tap("Show my words"); until("Write these words on paper")
        let mineNow = until("1. ").split(separator: "\n").compactMap { $0.split(separator: " ").last.map(String.init) }
        let which = Int(until("what is word").filter(\.isNumber)) ?? 1
        XCTAssertNotEqual(mineNow, words, "another person, other words")
        XCTAssertTrue(asked >= 1 && asked <= 24)
        type("word", mineNow[which - 1]); tap("I have them"); until("Almost")
        try signedFor(shown["pairing"] as? String ?? "")
        until("Lee, by this phone"); until("follows from your 24 words")
        XCTAssertTrue(((try op("sam", "people"))["people"] as? [[String: Any]] ?? []).contains { $0["name"] as? String == "Lee" }, "the house has Lee among its people")
        until("It is one scan, and worth doing before a phone is lost")
        // Lee's first key is in this phone, so that a further phone of Lee's is signed for here.
        tap("A further phone of mine")
        let tablet = try anotherPhoneAnswers("a tablet")
        tap("In a browser"); until("There is nothing to compare"); until("takes the word of the machine with the page for everything")
        XCTAssertFalse(all().contains(tablet), "nothing is offered to compare there"); tap("Go on all the same"); until("Sign this?"); until("'a tablet' (\(tablet.prefix(9))) will be yours for a year from now")
        tap("Sign"); until("This phone signed: a line for the house list, a key"); tap("Back to the house"); until("by this phone")
        type("prompt", "hello"); tap("Ask a model"); until("you said: hello")
        XCTAssertTrue(all().contains("This phone signed: a request to a machine of the house"))
        tap("Back to the house"); until("by this phone"); tap("Forget this house"); tap("Yes"); until("Somebody of the house shows a QR code")

        // Another phone, and the paper. Where the house is, a code of it says, with the print of its authority.
        let anyCode = (try op("sam", "pair"))["url"] as? String ?? ""
        tap("I have my 24 words"); until("Your 24 words")
        type("where", anyCode); type("words", mineNow.joined(separator: " ").uppercased())
        tap("Come back"); until("Lee, by this phone", 90); until("follows from your 24 words")
        until("may have come back by 24 words")
        var picture = try op("sam", "confirm", ["person": "Lee"]); scanned(picture["url"] as? String ?? "", "Scan a picture of the house")
        until("This phone's key came back by 24 words."); until("it will not confirm Lee by this phone, unless it had confirmed this same key as Lee before."); app.buttons["Answer"].firstMatch.tap(); until("It is not confirmed yet")
        XCTAssertThrowsError(try op("sam", "confirmed", ["pairing": picture["pairing"] as? String ?? ""]), "the computer refuses it too") { XCTAssertTrue($0.localizedDescription.contains("24 words"), $0.localizedDescription) }
        tap("Back to the house"); until("by this phone")
        tap("Forget this house"); tap("Yes"); until("Somebody of the house shows a QR code")
        tap("I have my 24 words"); until("Your 24 words")
        var swapped = mineNow; swapped.swapAt(2, 3)
        type("where", anyCode); type("words", (swapped == mineNow ? Array(mineNow.prefix(23)) : swapped).joined(separator: " "))
        tap("Come back"); until("That did not work"); tap("Back"); until("Somebody of the house shows a QR code")

        // The two pictures of the house, for the app alone. Somebody joins by the house's own, and is confirmed from the first moment.
        shown = try op("sam", "pair", ["invite": "yes", "confirm": "yes", "name": "Noor", "groups": "household"])
        type("link", shown["url"] as? String ?? ""); tap("Go on with the link"); until("scanned with the camera, in this app"); tap("Back")
        scanned(shown["url"] as? String ?? "", "Scan the code"); until("the house itself invites you, as Noor"); try joins(); try signedFor(shown["pairing"] as? String ?? "")
        until("Noor, by this phone"); until("Confirmed by the house, as Noor"); tap("Forget this house"); tap("Yes"); until("Somebody of the house shows a QR code")
        // Somebody else is picture by hermod confirm.
        shown = try op("sam", "pair", ["invite": "yes", "name": "Lou", "groups": "household"])
        scanned(shown["url"] as? String ?? "", "Scan the code"); until("sam invites you, as Lou"); try joins(); try signedFor(shown["pairing"] as? String ?? "")
        until("Lou, by this phone"); until("This phone has not seen that the house has confirmed you")
        picture = try op("sam", "confirm", ["person": "Lou"]); scanned(picture["url"] as? String ?? "", "Scan a picture of the house"); until("asks whether this phone is Lou's own."); app.buttons["No"].firstMatch.tap(); until("by this phone")
        XCTAssertEqual((try op("sam", "confirmed", ["pairing": picture["pairing"] as? String ?? ""]))["answered"] as? Bool, false, "a no sends nothing")
        scanned(picture["url"] as? String ?? "", "Scan a picture of the house"); until("asks whether this phone is Lou's own."); app.buttons["Yes"].firstMatch.tap(); until("It is not confirmed yet")
        until("It may be offline", 90); XCTAssertFalse(all().contains("nother phone"), "it has seen nothing, and accuses nobody")
        plan = try op("sam", "confirmed", ["pairing": picture["pairing"] as? String ?? ""]); XCTAssertEqual(plan["answered"] as? Bool, true)
        let last = try op("sam", "sign", ["plan": plan["plan"] as? String ?? "", "passphrase": "correct horse battery"])
        XCTAssertTrue("\(last)".contains("confirmed by the house"), "the computer names the very words that the phone then shows: \(last)")
        tap("Look again"); until("Confirmed by the house, as Lou")
        _ = plan; needs = ""
    }
}
