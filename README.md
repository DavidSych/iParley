# iParley

Parley for iPhone (and Android): a chat language tutor powered by ChatGPT.
One Kotlin code base with Compose Multiplatform. The shared app does everything
Parley does: Sign in with ChatGPT (or an API key), the language menu, chats with the
tutor's hidden notes, saved history, daily coaching note, all 12 quiz types, the mic
and reading replies aloud (with instant mute).

Not yet on iPhone (next steps): the natural Kokoro voice, and a Klingon voice
(iPhones have none, so Klingon is text-only there).

## Layout

```
composeApp/
  src/commonMain/   the shared app (screens, chat, quizzes, notes, sign-in)
    composeResources/files/quiz_templates.md   the quiz templates (read-only to the tutor)
  src/androidMain/  Android parts + the Android app (for testing on your Pixel)
  src/iosMain/      iPhone parts (Keychain, Apple voices, Apple speech recognition)
iosApp/             the small iPhone shell (Swift) + XcodeGen project + app icon
.github/workflows/build-ios.yml   builds iParley.ipa on a GitHub Mac
```

Platform differences all go through `Platform.kt` / `VoiceIO.kt` (common "expect"
declarations) with "actual" versions in androidMain and iosMain.

## Testing on Android (your computer, no Mac needed)

Open this folder in Android Studio and run "composeApp" on your phone. It installs as
"iParley" next to Parley (different app ID). This checks that the shared code builds and
works; the iPhone parts are only built on the Mac.

## Building for iPhone

iPhone apps can only be built on a Mac, so GitHub builds it:

1. Put this folder in a GitHub repository (private is fine) and push it.
2. GitHub → the repository → Actions → "Build iPhone app" runs (or press "Run workflow").
3. When it's done, download the "iParley" artifact: a zip containing iParley.ipa.
4. Install iParley.ipa on the iPhone with SideStore (signed with her Apple ID).

The .ipa is unsigned on purpose; SideStore signs it on the phone. Apps installed this
way must be refreshed in SideStore every 7 days.

## Notes

- Sign in with ChatGPT works the same as in Parley: the app runs a tiny web server on
  127.0.0.1:1455 during sign-in. On iPhone, the ChatGPT page opens in a Safari sheet
  inside the app (so the app keeps running) and closes by itself when you're done.
- Secrets (tokens, API key) are in the Android Keystore / iPhone Keychain.
- Notes and chats are files in the app's private storage (same format as Parley).
