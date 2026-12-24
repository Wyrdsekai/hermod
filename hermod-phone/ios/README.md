# The app for iPhones

The same app as the one for Android phones, in Swift: an iPhone becomes a phone of a house, sees what the house has
free, keeps a card for its person and gives it back, asks a model, gives others the use of things and takes that back,
and lets somebody in. Somebody invited with only this phone gets their 24 words here, and comes back from them. What a
program of its person proposes waits in it to be looked at and signed, or declined, and it says what a machine of the
house keeps of the folders of one's own devices, and which device to add in the Synctrain app; a folder of one's own
is given to somebody else of the house there, and that is ended again. A camera or a microphone is given only to somebody
whom the house itself has confirmed, which no app can do: its person scans the picture that the computer with the
house's key shows, and says yes, on the phone with which they joined. It opens its person's
room with a public key for SSH that is typed there, says how to come in, stops the room and starts it again.
Everything that the protocol says is the library's, the same Kotlin as on every other kind of machine; what is Swift
here is the screen, the key, and the way to the page.

On a Mac with Xcode, from the top of this tree:

```bash
./gradlew :hermod-phone:linkDebugFrameworkIosSimulatorArm64        # the library, for a simulator
xcodebuild -project hermod-phone/ios/Hermod.xcodeproj -scheme Hermod -sdk iphonesimulator -destination 'platform=iOS Simulator,name=<a simulator>' build
```

For an iPhone itself the first line ends in `IosArm64`, and Xcode signs the app with whoever builds it.

The whole app was run in Apple's simulator and tested on a developer's iPhone. To install it on an iPhone of your
own, you need an Apple developer account.

The first time it reaches for the house, an iPhone asks whether the app may use the local network. Until that is
answered nothing is reached, so the first scan can fail; the app says so, and the second goes through.

The key is kept in the keychain of the iPhone: on that device alone, readable while it is unlocked, in no backup. The
guarded chip of an iPhone makes no key of the kind that a house uses, so this is less than on an Android phone, where
the phone's guarded hardware holds the key itself. A picture of the screen with the 24 words cannot be kept from being
taken on an iPhone.

This phone's model: on an iPhone that has Apple's model (iOS 26, with Apple Intelligence switched on; the framework
`FoundationModels`), its person switches lending on, and the house asks it for as long as the app is on the screen.
The app gives the use of it to somebody of the house, and that is taken back under "What I gave". An iPhone without
it says why. This system does not say how many tokens an answer took, so the whole of what a question allowed is
counted. A build for trying out has a model that is none, started with `-model pretend`; a build that is given to
people does not know of it.

`HermodUITests` walks through the whole app against a house whose page and whose own port for being told things are
reachable from the simulator; `HERMOD_RIG` says where the latter is. The parts about folders and about rooms are
walked through where that house carries folders and gives rooms. Lending is walked through with the model that is
none, or, with `HERMOD_MODEL=real` for the test (`TEST_RUNNER_HERMOD_MODEL=real` in front of `xcodebuild`), with
Apple's own where the simulator's Mac has it.

A person's own cameras and microphones: the app shows which they have and who has one now, gives one to one person for
ten minutes or longer, at set hours if they like, names it among what they gave, and takes it back. Whoever asks for
one waits above the machines; not to answer is no.

What the app signs, it makes itself from what was chosen on the screen, as on Android; see the read-me there.
