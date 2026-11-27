# Remote Buttons Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A remote button (TV, scancode 41) runs an action from `commands.json` with one press, no voice.

**Architecture:** The server validates a `buttons` list and serves it in `/config`. The app caches it in prefs, consumes the mapped key and runs the action with the existing `run(Asr.Result)`.

**Tech Stack:** Python 3 stdlib server (unittest, mypy --strict, ruff); Android Java 11, no Gradle (`app/build.sh`).

**Spec:** `docs/superpowers/specs/2026-11-27-remote-buttons-design.md`

## Global Constraints

- Python: typed (`mypy --strict`), Google-style docstrings, `logging` (`skazhi` logger), no print.
- Java: minSdk 28, Java 11, top-level classes only (d8 crashes on nested/anonymous), lambdas ok, Javadoc on non-trivial methods, `javac -Xlint:all` clean.
- The voice key (`trigger_scan_code`) must never be consumed.
- Check before committing: `python3 -m unittest discover -s server`, `cd server && mypy --strict asr_server.py commands.py && ruff check .`, `app/build.sh`.
- TV: `adb -s 192.168.88.57:5555`, sandbox disabled for adb.

## Review Focus

- `buttons` entry reusing the voice scancode → config rejected (else the mic key gets consumed and voice dies). Test in Task 2.
- Duplicate `scan_code` in `buttons` → config rejected. Test in Task 2.
- Server unreachable on refresh → cached buttons stay, nothing cleared. Checked in Task 4 (Pi stopped).
- `/config` reply missing `buttons` (old server) → app keeps working with no buttons. Covered by `optJSONArray` null handling, Task 3.
- Held button (key-down repeats) → action runs once. Checked in Task 4.

---

### Task 1: Check that TV-button presses reach the accessibility service

No commit; a throwaway check that decides whether the rest is possible.

- [ ] **Step 1:** In `KeyService.onKeyEvent`, temporarily add as the first line `Log.i(TAG, "key scan=" + e.getScanCode() + " code=" + e.getKeyCode() + " action=" + e.getAction());`
- [ ] **Step 2:** `app/build.sh && app/deploy.sh 192.168.88.57:5555`, then `adb -s 192.168.88.57:5555 logcat -s skazhi`, Artyom presses TV.
  Expected: `key scan=41 code=0 action=0` and `action=1`. If nothing appears → stop, report to Artyom (design doesn't work as-is).
- [ ] **Step 3:** Revert the log line (`git checkout app/src/ru/home/skazhi/KeyService.java`).

### Task 2: Server — `buttons` in commands.json and `/config`

**Files:**
- Modify: `server/commands.py` (module docstring, `Commands.__init__`, new `Commands.config`)
- Modify: `server/asr_server.py:75-76`
- Modify: `server/commands.json`, `server/test_commands.py`

**Interfaces:**
- Produces: `Commands.config(self) -> dict[str, Any]` returning
  `{"trigger_scan_code": int, "buttons": [{"scan_code": int, "action": str, "arg": str}, ...]}` (in file order).
  `/config` responds with exactly this dict.

- [ ] **Step 1: Write failing tests** in `server/test_commands.py`, new `class ButtonsTest(unittest.TestCase)`:

```python
def test_config_lists_buttons(self) -> None:
    c = Commands(json.dumps({"trigger_scan_code": 63, "buttons": [{"scan_code": 41, "launch": "top.rootu.lampa"}]}))
    self.assertEqual(c.config(), {"trigger_scan_code": 63,
                                  "buttons": [{"scan_code": 41, "action": "launch", "arg": "top.rootu.lampa"}]})

def test_no_buttons_is_empty_list(self) -> None:
    self.assertEqual(Commands("{}").config(), {"trigger_scan_code": 63, "buttons": []})

def test_voice_scancode_rejected(self) -> None:
    with self.assertRaises(ValueError):
        Commands(json.dumps({"trigger_scan_code": 63, "buttons": [{"scan_code": 63, "launch": "x"}]}))

def test_duplicate_scancode_rejected(self) -> None:
    with self.assertRaises(ValueError):
        Commands(json.dumps({"buttons": [{"scan_code": 41, "launch": "x"}, {"scan_code": 41, "global": "home"}]}))

def test_bad_scancode_rejected(self) -> None:
    for bad in (0, -1, "41", None):
        with self.subTest(bad=bad), self.assertRaises(ValueError):
            Commands(json.dumps({"buttons": [{"scan_code": bad, "launch": "x"}]}))

def test_bad_action_rejected(self) -> None:
    for b in ({"scan_code": 41}, {"scan_code": 41, "volume": "loud"}, {"scan_code": 41, "launch": "x", "global": "home"}):
        with self.subTest(b=b), self.assertRaises(ValueError):
            Commands(json.dumps({"buttons": [b]}))
```
(Match the existing helper style in the file if it builds configs differently.)

- [ ] **Step 2:** `python3 -m unittest discover -s server` → the new tests FAIL (`config` missing / no ValueError).
- [ ] **Step 3: Implement.** Factor the existing "exactly one action + allowed arg" check out of the commands loop into a module function `_action(entry: dict[str, Any]) -> tuple[str, str]` (raises `ValueError`), use it for both commands and buttons. Parse `root.get("buttons", [])` into `self._buttons: list[tuple[int, str, str]]`; `scan_code` must be `int` (not bool) > 0, unique, `!= trigger_scan_code`. `config()` builds the dict. Document `buttons` in the module docstring. In `asr_server.py` `/config` → `self._json(200, commands.get().config())`.
- [ ] **Step 4:** Add `"buttons": [ { "scan_code": 41, "launch": "top.rootu.lampa" } ]` to `server/commands.json` (after `search`).
- [ ] **Step 5:** Run all checks: unittest (all pass incl. `ShippedConfigTest`), `mypy --strict asr_server.py commands.py`, `ruff check .` → clean.
- [ ] **Step 6: Commit** `server: buttons in commands.json, served by /config`.

### Task 3: App — cache buttons, consume the key, run the action

**Files:**
- Modify: `app/src/ru/home/skazhi/Asr.java` (replace `triggerScanCode` with `config`)
- Modify: `app/src/ru/home/skazhi/KeyService.java`

**Interfaces:**
- Consumes: `/config` dict from Task 2.
- Produces: `static JSONObject Asr.config(String server)` — the `/config` reply or `null` if unreachable (3 s timeout as now); `Asr.Result` constructor made package-visible use from `KeyService` (already package-private, keep).

- [ ] **Step 1:** `Asr.config(server)` replaces `triggerScanCode` (its only caller is `refreshConfig`).
- [ ] **Step 2:** In `KeyService`:
  - prefs key `"buttons"` holds the `buttons` JSON array as a string (default `"[]"`); field `volatile Map<Integer, Asr.Result> buttons` built by `private static Map<Integer, Asr.Result> parseButtons(String json)` (bad JSON → empty map, logged). Each entry becomes `new Asr.Result(entry)` (it reads `action`/`arg`).
  - load it in `onServiceConnected`, update it in `onSharedPreferenceChanged` for key `"buttons"`.
  - `refreshConfig()`: on a non-null reply, put `trigger_scan_code` (if > 0) and `buttons` (`optJSONArray`, `null` → `"[]"`) in one `edit().apply()`. On `null` change nothing.
  - `onKeyEvent`: before the trigger check, `Asr.Result r = buttons.get(e.getScanCode())`; if non-null: on `ACTION_DOWN` with `getRepeatCount() == 0` → `Log.i(TAG, "button " + scan + " -> " + r)`, `run(r)` in try/catch like `finish()` (toast on error), then `refreshConfig()`; return `true` for every event of that key. Also call `refreshConfig()` at the end of `finish()` (after a voice command, success or not).
  - Update the `PREFS` Javadoc to mention `buttons`.
- [ ] **Step 3:** `app/build.sh` → javac (`-Xlint:all`) and d8 pass with no warnings.
- [ ] **Step 4: Commit** `app: run actions bound to remote buttons`.

### Task 4: On-device check and docs

**Files:**
- Modify: `README.md` (commands section: `buttons`, how to find a scancode with `adb shell getevent -l` / `logcat`), `CLAUDE.md` (Protocol: `/config` → `{"trigger_scan_code": 63, "buttons": [...]}`)

- [ ] **Step 1:** Artyom deploys the server (`ssh -t pi 'sudo bash ~/skazhi-src/install.sh'` after syncing `server/` to `pi:~/skazhi-src/`); I deploy the app with `app/deploy.sh 192.168.88.57:5555`.
- [ ] **Step 2:** On the TV, with `logcat -s skazhi`:
  - TV button → Lampa opens, log `button 41 -> launch:top.rootu.lampa`; holding it opens once.
  - Voice button → a voice command still works.
  - Change the button to `{"scan_code": 41, "global": "home"}` on the Pi → first press still Lampa (or home), second press goes home. Revert.
  - `ssh pi sudo systemctl stop skazhi-asr` (Artyom) → TV button still opens Lampa. Start it again.
- [ ] **Step 3:** Update README and CLAUDE.md; run the full check list from Global Constraints.
- [ ] **Step 4: Commit** `docs: remote buttons`. No push without Artyom's «да».
