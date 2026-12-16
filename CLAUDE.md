# Working on skazhi

One Android TV APK. Read README.md for install and commands. The app must work
without network permission, cloud services or a running companion computer.

## Checks

Run `app/build.sh` from the repository root with JDK 17 and Android SDK 34.
It checks dependency hashes, runs CommandsTest with Android-compatible org.json,
compiles Java 11 with lint and doclint, runs D8, signs and verifies the APK.
The build uses the pinned D8 from R8 because the SDK 34 version crashes on
some nested dependency classes. Keep downloaded binaries out of Git.

On a TV, verify a cold start, a cached button before model readiness, one
voice launch, a title containing an app name, media playback, sleep/wake and
a rejected settings update. Never publish device addresses, keys or speech logs.

A v* tag triggers .github/workflows/release.yml. GitHub signs with KEYSTORE_B64
and KS_PASS. Local builds use the debug key. Replacing a different signature
requires uninstalling first and loses local data.

## Invariants

- KeyService lets the firmware receive the voice key (scan 63 on the tested
  Xiaomi). Consuming it stops the remote's audio stream. The TV key (41)
  arrives as KEYCODE_UNKNOWN. Match by scan code, including key-up.
- Recorder uses VOICE_RECOGNITION (6). MIC picks the TV's quiet built-in mic.
  BLE delivers bursts. Preserve silence padding and the ten-second limit.
- Asr loads one Russian Zipformer per service on a single worker. Open one
  stream per completed utterance and release it, even on failure. Keep the
  service responsive during model initialization and native calls.
- Commands parses the bundled app/commands.json and validated local overrides.
  SetCommands is protected by android.permission.DUMP. Keep search priority
  over phrases in movie titles. Match whole words and prefer longer phrases.
- Lampa lacks CATEGORY_DEFAULT on its SEARCH filter. Resolve the activity
  and use an explicit intent with the query extra. TV settings may require
  the leanback launch fallback. Keep MAIN in the manifest queries.
- Min SDK 28. Document non-trivial Java methods, avoid logging transcripts
  or queries and keep the key filter fast.
