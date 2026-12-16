<p align="center"><img src="art/icon-256.png" width="128" alt="skazhi logo"></p>
<h1 align="center">skazhi</h1>
<p align="center"><b>Offline Russian voice commands for Android TV</b><br>
Hold the microphone button, say «запусти ютуб» and release it.</p>

**skazhi** runs entirely on the TV. One APK includes the speech model, command
list and remote button bindings. It needs no Google services, root, account or
internet permission. Apps you open, including the search app, may use the network.

Built for a Xiaomi TV with Chinese firmware and a Bluetooth voice remote.
Requires Android 9+ and firmware that exposes the remote's microphone to apps.
Button codes and microphone routing vary by TV.

## Try it

| Say or press | Result |
|---|---|
| «запусти ютуб», «открой лампу», «включи музыку» | Launch YouTube, Lampa or Spotify |
| «найди матрица», «найди ютуб» | Search for the title in Lampa |
| «громче», «тише» | Change volume by three steps |
| «выключи звук», «включи звук» | Mute or unmute |
| «пауза», «продолжи», «дальше», «предыдущий» | Send media keys |
| «домой», «назад», «выключи телевизор» | Home, Back or Lock screen |
| TV button | Open Lampa without speaking |

## Install

1. Enable network debugging on the TV. Install Android platform tools (`adb`) on your computer.
2. Download the latest [skazhi.apk](https://github.com/bobrynya/skazhi/releases/latest/download/skazhi.apk) or [build it yourself](#build-and-test).
3. Run this from the checkout, substituting your TV's ADB address. Accept the debugging prompt on the TV.

```sh
app/deploy.sh <tv-ip>:5555 path/to/skazhi.apk
```

The script grants microphone access and enables the accessibility service
alongside existing services. There is no launcher or setup screen. The service
filters remote keys and can launch apps and perform system actions. It does
not request access to window content.

Give the model time to load after installation or a service restart. On the
tested TV that took about 17 seconds on the home screen and longer during
playback. Button bindings work while it loads. Hold the mic key, speak, then
release within 10 seconds. Disable network debugging after setup.

### Upgrading

An APK signed with the same key can update the existing app in place. Local
debug and published builds use different keys. Uninstalling clears app settings,
so keep your custom JSON before switching keys.

Speech recognition runs on the TV starting with v0.2.0. If you're upgrading
from v0.1.0, copy your custom entries into the [bundled template](app/commands.json)
before importing. Keep `mute` and `unmute` separate. In v0.1.0, `mute` toggled
the sound in both directions.

## Customize commands and buttons

Copy [app/commands.json](app/commands.json), edit the copy and send the complete
file to the TV. The update takes effect without restarting or rebuilding.
A rejected configuration leaves the previous bindings in place.

```sh
cp app/commands.json my-commands.json
# Edit my-commands.json
app/configure.sh <tv-ip>:5555 my-commands.json
```

A successful import prints `result=-1`. The app stores the override locally
across restarts and upgrades. To restore the supplied settings, send the
original file. The import limit is 48 KiB.

Each entry in `commands` has a list of phrases and a single action. For example,
add this entry to open another app:

```json
{ "phrases": ["кинопоиск"], "launch": "ru.kinopoisk.tv" }
```

| Action | Argument |
|---|---|
| `launch` | Installed package name |
| `volume` | `up`, `down`, `mute` or `unmute` |
| `key` | Android media key, e.g. `KEYCODE_MEDIA_PAUSE` |
| `global` | `home`, `back` or `lock` |

A search prefix at the start of a phrase takes priority. The rest becomes
the query for `search.package`. Otherwise the longest matching whole phrase
wins. The matcher ignores case and punctuation and treats е and ё alike.
«запусти ютуб» works because it contains «ютуб». No list of launch verbs is needed.

`trigger_scan_code` is the voice button. Identify yours with `adb shell getevent`
(hex `003f` is decimal 63). The firmware must still receive this key for the mic
to work. Other keys in `buttons` use the same actions as commands, for example
`{"scan_code":41,"launch":"top.rootu.lampa"}`. Each binding takes over that key
and runs once per press. Avoid binding essential navigation keys.

## Build and test

Use Bash, JDK 17, Android SDK platform 34 and build-tools 34.0.0, plus curl,
shasum, tar with bzip2, zip and unzip. Set `ANDROID_HOME` or `ANDROID_SDK`.

```sh
app/build.sh
app/deploy.sh <tv-ip>:5555
```

The first build downloads pinned dependencies and checks SHA-256 hashes.
Later builds reuse `app/.deps/`. The script runs host tests, compiles Java
with lint and doclint, signs `app/skazhi.apk` and checks the packaged model,
native libraries and permissions. No Gradle is required.

## How it works

The service records 16 kHz mono PCM from the remote using
`VOICE_RECOGNITION`. It pads gaps in Bluetooth audio bursts with silence.
After release, [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) decodes
the buffer with a [Russian Zipformer model](https://huggingface.co/alphacep/vosk-model-small-ru).
The service keeps one model in memory, matches text locally and runs the
action. It doesn't save the audio or log transcripts. The selected search app
receives the query through an explicit Android intent.

## По-русски

**Скажи** — голосовое управление Android TV на русском. Распознавание работает
на самом телевизоре. Модель и команды уже внутри APK. Google и отдельный
компьютер для распознавания не нужны.

Скачай [skazhi.apk](https://github.com/bobrynya/skazhi/releases/latest/download/skazhi.apk),
включи сетевую отладку, установи приложение через `app/deploy.sh` и дождись
загрузки модели. Зажми микрофон на пульте, скажи «открой ютуб» и отпусти.
«Найди матрица» откроет поиск в Lampa. Кнопка TV запускает Lampa без голоса.
Свои команды можно загрузить через `app/configure.sh`. После настройки выключи ADB.

## License

[MIT](LICENSE). See [third-party notices](app/NOTICE.txt) for the model and runtime libraries.
