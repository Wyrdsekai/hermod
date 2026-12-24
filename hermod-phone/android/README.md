# The app for Android phones

A phone becomes a phone of a house, sees what the house has free, keeps a card for its person and gives it back, asks
a model, and gives others the use of things and takes that back. It does what the page does in a browser, with two
differences: its key is made in the phone's own keystore and never leaves it, and it reads what it is asked to sign
and says so on the screen.

Somebody who is invited with only this phone gets their 24 words here, and comes back from them on another phone.
Their key follows from the words, so the keystore cannot make it; the app keeps it, locked with a key that the
keystore does make.

It is small on purpose: one screen that changes, on top of the library in `hermod-phone`, which decides everything.

```bash
ANDROID_HOME=<where the Android SDK is> ./gradlew -p hermod-phone/android :app:assembleDebug
```

from the top of this tree. The app is then at `hermod-phone/android/app/build/outputs/apk/debug/app-debug.apk`. It is a
build of its own, so that building the library and the program needs nothing of Android; it takes the library from
this tree as it stands.

Android 13 or later: from there the keystore holds the kind of key that a house uses. On a phone with guarded
hardware the key is kept in that, and the app says where it is kept.

A change to the house list is said in words first, and signed only after a tap. The phone makes the sentence and the
line itself, from what was chosen on its screen, and signs that line and no other: whom a name stands for, and which
machine, it reads in the house's list, down to the house's own key. What is given to a person is signed together with
the name that stood on the screen, and opens nothing if the house calls that person otherwise. When a name stands for
somebody else than the phone knew, it says so and waits.

A camera or a microphone is given only to somebody whom the house itself has confirmed. No app can confirm anybody:
that is done at the computer with the house's key, and nobody has to compare anything. Whoever joins by the picture of
`hermod invite <name> --confirm` is confirmed at once. Whoever is in the house already scans the picture of `hermod confirm
<name>` with "Scan a picture of the house" and says yes. The app then reads in the house's own list whether it is done.
Only the phone with which somebody joined can answer. After coming back with the 24 words it takes a new invitation.

Whoever may let people in invites somebody from the app: the phone shows the code, the other phone reads it, and shows
a code of its own while it waits. This phone scans that one before it signs, or both show digits to compare. (A phone
that uses the page in a browser has none that proves anything, so the app asks first how the other phone read the code.)
Somebody whose first key is
in the phone pairs a further phone of theirs the same way.

What a program of its person proposes waits in the app, above the machines: looked at, it is said in the app's own words
and signed like any other change, and "No" puts it away unsigned. A few changes are made at a computer or on the page
alone, such as letting somebody else manage something, and the app says so.

Under "What I gave" the app also shows what it signed itself, and says when that is missing from what the house shows.

Folders: where a machine of the house carries folders of one's own devices, the app says how much is kept there and
how much may be, which folders, what was not taken and why, and which device to add in the Syncthing-Fork app, with
its address. A device is named as one's own by its id, and forgotten again. A folder of one's own is given to
somebody else of the house and that is ended again, each said in words and signed like any other change, and the app says which folders others have given to its person, by the id to add them under. The app carries no
folder itself; that is the other app's work.

This phone's model: on a phone that has Gemini Nano, which the phone's system keeps (through ML Kit's Prompt API,
`com.google.mlkit:genai-prompt`; the system fetches the model itself, once), its person switches lending on, and the
house asks it for as long as the app is on the screen: the system lets the model answer for no app that is not. The
app says how many questions it answered, gives the use of the model to somebody of the house, and that is taken back
under "What I gave". A phone without such a model says so. A build for trying out has a model that is none, started
with `--es model pretend`, for an emulator; a build that is given to people does not know of it.

A room: where a machine gives rooms to its person, the app opens one with the public key for SSH of the computer that
they will come in from, says what it has and how to come in, stops it after asking once more, and starts it again. A
room is taken away at a computer.

What the app signs for the machine with the page, the library reads first: a request is signed only if it is the one
that the question becomes, with what was said in the app, value for value. So a room is opened with the key that was
typed and no other.

A person's own cameras and microphones: the app shows which they have and who has one now, gives one to one person for
ten minutes or longer, at set hours if they like, names it among what they gave, and takes it back. Whoever asks for
one waits above the machines; not to answer is no.
