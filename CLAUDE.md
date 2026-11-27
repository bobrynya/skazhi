# skazhi — notes for working on the code

Offline Russian voice commands: TV remote mic → Android accessibility service (`app/`) → Vosk HTTP server (`server/`) → action on the TV. Architecture and user docs: README.md.

## Check before committing

```bash
python3 -m unittest discover -s server                     # tests
cd server && mypy --strict asr_server.py commands.py && ruff check .
app/build.sh                                               # javac (-Xlint:all, doclint for public/protected, -Werror) + d8 must pass
```

Release: push a `v*` tag → `.github/workflows/release.yml` builds and signs `skazhi.apk` (secrets `KEYSTORE_B64`, `KS_PASS`) and attaches it to a GitHub release. Locally `build.sh` signs with the debug key, so a release APK won't install over a local build without `adb uninstall ru.home.skazhi`.

## Protocol (server ↔ app)

- `GET /health` → `{"ok": true}`
- `GET /config` → `{"trigger_scan_code": 63, "buttons": [{"scan_code": 41, "action": "launch", "arg": "top.rootu.lampa"}]}`; the app caches it in prefs and re-fetches it after each bound-button press and each voice command the server answered
- `POST /recognize` (raw PCM 16 kHz mono s16le, ≤60 s) → `{"text", "free", "action", "arg", "query"}`; 400 on bad input
- Server announces `_skazhi._tcp` over mDNS (python-zeroconf); app finds it with NsdManager. Manual fallback: `adb shell am broadcast -n ru.home.skazhi/.SetServer --es url http://<ip>:2700` (receiver protected by `android.permission.DUMP`, i.e. adb only).
- Commands live only on the server (`commands.json`, reloaded on mtime change; a broken edit keeps the last good config). The app only executes actions: `launch`, `search`, `volume`, `key`, `global`.

## Non-obvious things that already bit us

**Android / build**
- d8 from build-tools 34 + a recent JDK crashes on anonymous AND nested/member classes. Use top-level classes (`final class Foo` in the same file); lambdas are fine.
- NsdManager keeps discovery and resolve listeners in one map: reusing a listener object throws "listener already in use". New `DiscoveryResolver` per `resolveService`. `stopServiceDiscovery` is async — clear the `active` flag only in NSD callbacks.
- `resolveService`/`getHost` are deprecated in API 34, but the replacement is 34+ only (minSdk 28) — suppressed on purpose.
- `SharedPreferences` change listeners don't fire when the value is unchanged (hence `refreshConfig()` by hand in `onServerFound`).
- Package visibility: `<queries><intent><action MAIN/></intent></queries>` covers all launchable apps.
- Lampa's SEARCH filter lacks `CATEGORY_DEFAULT`: resolve with `queryIntentActivities` and start with `setClassName`, extra `query`.
- TV settings and some TV apps need `getLeanbackLaunchIntentForPackage` as a fallback.

**Audio**
- The remote mic is only `AUDIO_SOURCE_VOICE_RECOGNITION` (6), only while the button is held. `MIC` gives the TV's own near-silent mic. No explicit device selection — the firmware routes it.
- The TV key on the new Xiaomi remote is scanCode 41 with `KEYCODE_UNKNOWN`: the system ignores it, but the accessibility key filter still gets it, so it's safe to bind and consume.
- The voice key (scanCode 63 on Xiaomi) must NOT be consumed (`onKeyEvent` returns false), or the firmware stops streaming.
- BLE audio arrives in bursts: the recorder pads gaps with silence by wall clock; plain reads squash speech.
- On-device Vosk broke the TV's video pipeline — that's why recognition is on a separate server.

**Vosk**
- Model `vosk-model-small-ru-0.22`. Two passes: grammar (JSON array + `"[unk]"`) for commands, free-form for «найди ‹title›».
- Grammar keeps raw spelling (`вперёд`); words missing from the model vocabulary are silently dropped. Check with `model.vosk_model_find_word`. «спотифай» isn't in it → written as «спот и фай».

**Server host**
- nftables with policy drop: needs both tcp/2700 and udp/5353 (mDNS) open to the LAN, or the service is only visible from announcement caches. `install.sh` inserts the rules (`nft insert`, before any trailing drop).
- SIGTERM → `sys.exit` so `finally` unregisters the mDNS service (goodbye packet).
- `pkill -f pattern` inside `ssh host '...'` kills its own `bash -c`; use `pkill -f "[v]osk/..."`-style patterns.

## Conventions

- Python: typed (`mypy --strict`), Google-style docstrings (ruff D, google convention), `logging` (`skazhi` logger), no print.
- Java: Javadoc on classes and non-trivial methods, minSdk 28, Java 11 source, no Gradle.
- Public repo: no secrets, no public IPs.
