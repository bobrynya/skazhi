# Remote buttons → actions

## Why

The new Xiaomi remote has a TV button that does nothing on this TV (scancode 41,
`KEY_GRAVE`, Android maps it to `KEYCODE_UNKNOWN`). Artyom wants it to open Lampa
with one press, no voice, and wants the action configurable without rebuilding the APK.

## Goals / non-goals

- Goal: a button press runs any existing action (`launch`, `volume`, `key`, `global`),
  configured in `commands.json` like voice commands.
- Goal: works when the Pi is off (config cached on the TV).
- Non-goal: long press, double press, per-app bindings, a settings UI on the TV.
- Non-goal: remapping keys the firmware already uses (it's possible, but not the point).
- Anti-goal: breaking the voice button (it must stay unconsumed).

## Approaches

1. **Config on the server (picked).** `buttons` in `commands.json`, served via `/config`,
   cached by the app. Fits "commands live only on the server, the app only executes".
2. Hardcode scancode 41 → Lampa in the app. Simplest, not configurable — rejected.
3. Third-party remapper (Button Mapper). No code, but another accessibility service,
   unclear `KEYCODE_UNKNOWN` support, config apart from skazhi — rejected.

## Design

**commands.json**

```json
"buttons": [ { "scan_code": 41, "launch": "top.rootu.lampa" } ]
```

Each entry: `scan_code` (int > 0, not the voice button's) and exactly one action,
validated with the same rules as commands. A bad entry fails the config load like a
bad command does (last good config stays).

**`GET /config`** gains a list in the `/recognize` result shape, so the app parses it
with the existing `Asr.Result`:

```json
{"trigger_scan_code": 63, "buttons": [{"scan_code": 41, "action": "launch", "arg": "top.rootu.lampa"}]}
```

**App**

- `refreshConfig()` stores the `buttons` JSON in prefs next to `trigger_scan_code`;
  the service keeps a scancode → `Asr.Result` map built from it (also on start).
- `onKeyEvent`: a mapped scancode is consumed (returns `true` for down and up);
  on the first `ACTION_DOWN` (`repeatCount == 0`) it calls the existing `run(r)`.
- Config is also re-fetched in the background after each button press and voice command,
  so an edit to `commands.json` reaches the TV without restarting the service
  (applies from the next press). My call: today it's fetched only when the server is found.

**Compatibility:** old app ignores the new `/config` field; new app with an old server
gets no buttons.

## Checks

- Server: unit tests for parsing/validation of `buttons` and the `/config` payload.
- TV: TV button opens Lampa; voice button still works; editing `commands.json`
  takes effect after one press; works with the Pi stopped.
- Docs: README (commands section, how to find a scancode), CLAUDE.md protocol line.

## Left to the builder

Exact helper names, prefs key name, log lines.
