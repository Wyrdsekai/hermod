import Foundation
import HermodPhone
#if canImport(FoundationModels)
import FoundationModels
#endif

/// The model that this iPhone has of its own, where it has one: Apple's, which the system keeps and which answers on
/// the iPhone itself. Only some iPhones have it, from iOS 26, and only with Apple Intelligence switched on. Nothing is
/// fetched from anywhere but what the system fetches for itself.
enum OwnModel {

    /// What there is: a model to lend, or none, and then why.
    struct Found { let model: PhoneModel?; let why: String }

    /// - Parameter pretend: in a build for trying out, a model that is none, so that lending can be walked through on
    ///   an iPhone or a simulator without one. A build that is given to people does not know of it.
    static func look(pretend: Bool) -> Found {
        #if DEBUG
        if pretend { return Found(model: HeldModel(name: "pretend-phone") { _, prompt, _ in Told(text: "the phone says: " + prompt, tokens: 9, failed: nil) }, why: "") }
        #endif
        #if canImport(FoundationModels)
        if #available(iOS 26.0, *) {
            switch SystemLanguageModel.default.availability {
            case .available:
                return Found(model: HeldModel(name: "apple-on-device") { system, prompt, most in answer(system, prompt, most.intValue) }, why: "")
            case .unavailable(.deviceNotEligible): return Found(model: nil, why: "This iPhone is not one that has Apple's model.")
            case .unavailable(.appleIntelligenceNotEnabled): return Found(model: nil, why: "Apple Intelligence is switched off in the Settings of this iPhone.")
            case .unavailable(.modelNotReady): return Found(model: nil, why: "The system has not made its model ready yet. Look again in a while.")
            case .unavailable: return Found(model: nil, why: "The system says that its model cannot be used now.")
            }
        }
        #endif
        return Found(model: nil, why: "It takes iOS 26 and an iPhone that has Apple's model.")
    }

    #if canImport(FoundationModels)
    /// The library waits for an answer, and the system's model says when it has one.
    @available(iOS 26.0, *)
    private static func answer(_ system: String, _ prompt: String, _ most: Int) -> Told {
        let done = DispatchSemaphore(value: 0)
        let box = Box()
        Task.detached {
            do {
                // A session for each question: nothing of one is remembered for the next, which may be somebody else's.
                let session = system.isEmpty ? LanguageModelSession() : LanguageModelSession(instructions: system)
                let said = try await session.respond(to: prompt, options: GenerationOptions(maximumResponseTokens: most))
                box.told = Told(text: said.content, tokens: -1, failed: nil) // this system does not say how many tokens it took
            } catch {
                box.told = Told(text: nil, tokens: -1, failed: inWords(error))
            }
            done.signal()
        }
        done.wait()
        return box.told
    }

    private final class Box: @unchecked Sendable { var told = Told(text: nil, tokens: -1, failed: "the phone's model did not answer") }

    /// Why not, for whoever asked: the kind of trouble, and nothing of this iPhone.
    @available(iOS 26.0, *)
    private static func inWords(_ error: Error) -> String {
        guard let e = error as? LanguageModelSession.GenerationError else { return "the phone's model could not be asked" }
        switch e {
        case .exceededContextWindowSize: return "the question is too long for the phone's model"
        case .guardrailViolation: return "the phone's model would not answer that"
        case .rateLimited: return "the phone has answered as much as its system lets it for now"
        case .unsupportedLanguageOrLocale: return "the phone's model does not answer in that language"
        case .assetsUnavailable: return "the phone's model is not ready"
        default: return "the phone's model failed"
        }
    }
    #endif
}
