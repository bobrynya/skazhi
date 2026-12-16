package ru.home.skazhi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/** A validated local commands.json, replaced as a unit on configuration updates. */
final class Commands {
    /** One action for a voice command or a remote button. */
    static final class Hit {
        final String action, arg, query;

        Hit(String action, String arg, String query) {
            this.action = action;
            this.arg = arg;
            this.query = query;
        }
    }

    final int trigger;
    final Map<Integer, Hit> buttons = new HashMap<>();
    private final Map<String, Hit> phrases = new LinkedHashMap<>();
    private final List<String> prefixes = new ArrayList<>();
    private final String searchPackage;

    /** Reject malformed fields before saving an override. */
    Commands(String json) throws JSONException {
        JSONTokener input = new JSONTokener(json);
        JSONObject root = new JSONObject(input);
        if (input.nextClean() != 0) throw new JSONException("Trailing data");
        trigger = root.has("trigger_scan_code") ? scan(root, "trigger_scan_code") : 63;
        if (root.has("search")) {
            JSONObject search = root.getJSONObject("search");
            searchPackage = string(search.get("package"));
            prefixes.addAll(words(search.getJSONArray("prefixes")));
        } else {
            searchPackage = null;
        }
        JSONArray commands = root.getJSONArray("commands");
        for (int i = 0; i < commands.length(); i++) {
            JSONObject entry = commands.getJSONObject(i);
            Hit hit = action(entry);
            for (String phrase : words(entry.getJSONArray("phrases"))) {
                if (phrases.put(phrase, hit) != null) throw new JSONException("Duplicate phrase");
            }
        }
        if (!root.has("buttons")) return;
        JSONArray bindings = root.getJSONArray("buttons");
        for (int i = 0; i < bindings.length(); i++) {
            JSONObject entry = bindings.getJSONObject(i);
            int code = scan(entry, "scan_code");
            if (code == trigger || buttons.put(code, action(entry)) != null) {
                throw new JSONException("Conflicting button " + code);
            }
        }
    }

    private static int scan(JSONObject entry, String key) throws JSONException {
        Object value = entry.get(key);
        if (!(value instanceof Integer) || (int) value <= 0) throw new JSONException("Invalid " + key);
        return (int) value;
    }

    private static String string(Object value) throws JSONException {
        if (!(value instanceof String) || ((String) value).trim().isEmpty()) throw new JSONException("Expected text");
        return ((String) value).trim();
    }

    private static List<String> words(JSONArray values) throws JSONException {
        List<String> result = new ArrayList<>();
        if (values.length() == 0) throw new JSONException("Empty phrase list");
        for (int i = 0; i < values.length(); i++) {
            String phrase = norm(string(values.get(i)));
            if (phrase.isEmpty()) throw new JSONException("Empty phrase");
            result.add(phrase);
        }
        return result;
    }

    /** Buttons and phrases accept the same four action types. */
    private static Hit action(JSONObject entry) throws JSONException {
        Hit result = null;
        for (String name : new String[]{"launch", "volume", "key", "global"}) {
            if (!entry.has(name)) continue;
            String arg = string(entry.get(name));
            if (result != null) throw new JSONException("Multiple actions");
            if (name.equals("volume") && !arg.matches("up|down|mute|unmute")
                    || name.equals("global") && !arg.matches("home|back|lock")
                    || name.equals("key") && !arg.matches(
                            "KEYCODE_MEDIA_(PLAY|PAUSE|PLAY_PAUSE|STOP|NEXT|PREVIOUS|REWIND|RECORD|FAST_FORWARD)")) {
                throw new JSONException("Invalid " + name);
            }
            result = new Hit(name, arg, null);
        }
        if (result == null) throw new JSONException("Missing action");
        return result;
    }

    /** Search has priority over commands in the title. Otherwise prefer the longest whole phrase. */
    Hit match(String text) {
        String t = norm(text);
        for (String p : prefixes) {
            if (t.startsWith(p + " ")) return new Hit("search", searchPackage, t.substring(p.length() + 1));
        }
        String padded = " " + t + " ";
        String best = null;
        for (String p : phrases.keySet()) {
            if ((best == null || p.length() > best.length()) && padded.contains(" " + p + " ")) best = p;
        }
        return phrases.get(best);
    }

    private static String norm(String text) {
        return text.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^а-я0-9a-z]+", " ").trim();
    }
}
