package ru.home.skazhi;

import java.nio.file.Files;
import java.nio.file.Path;
import org.json.JSONException;

/** Host-side tests against Android's org.json implementation. */
public final class CommandsTest {
    private static void expect(Commands.Hit hit, String action, String arg) {
        assert hit != null && action.equals(hit.action) && arg.equals(hit.arg) : action + " " + arg;
    }

    private static void reject(String config) {
        try {
            new Commands(config);
            throw new AssertionError("accepted " + config);
        } catch (JSONException expected) {
            // Invalid updates must be rejected before they reach preferences.
        }
    }

    public static void main(String[] args) throws Exception {
        Commands c = new Commands(Files.readString(Path.of("commands.json")));
        assert c.trigger == 63;
        expect(c.buttons.get(41), "launch", "top.rootu.lampa");
        for (String phrase : new String[]{"Запусти ютуб!", "открой ютуб", "ютуб", "YouTube"}) {
            expect(c.match(phrase), "launch", "com.google.android.youtube.tv");
        }
        Commands.Hit query = c.match("Найди  Ютуб");
        expect(query, "search", "top.rootu.lampa");
        assert "ютуб".equals(query.query);
        assert "матрица".equals(c.match("найди матрица").query);
        expect(c.match("вперед"), "key", "KEYCODE_MEDIA_NEXT");
        expect(c.match("пауза"), "key", "KEYCODE_MEDIA_PAUSE");
        expect(c.match("включи спотифай"), "launch", "com.spotify.tv.android");
        expect(c.match("громче"), "volume", "up");
        expect(c.match("выключи звук"), "volume", "mute");
        expect(c.match("включи звук"), "volume", "unmute");
        expect(c.match("домой"), "global", "home");
        for (String miss : new String[]{"", "найди", "назадний", "запусти её тут"}) {
            assert c.match(miss) == null : miss;
        }
        String base = "{\"commands\":[{\"phrases\":[\"звук\"],\"volume\":\"up\"},"
                + "{\"phrases\":[\"без звука\",\"выключи звук\"],\"volume\":\"mute\"}]}";
        expect(new Commands(base).match("ну выключи звук"), "volume", "mute");
        for (String bad : new String[]{"[]", "{}", base + "x", "{\"commands\":null}",
                base.replace("\"звук\"", "null"), base.replace("[\"звук\"]", "\"звук\""),
                base.replace("\"up\"", "\"loud\""), base.replace("\"up\"", "\"up\",\"global\":\"lock\""),
                base.replace("\"up\"", "true"), base.replace("\"phrases\"", "\"words\"")}) {
            reject(bad);
        }
        reject(base.replace("\"volume\":\"up\"", "\"key\":\"KEYCODE_MEDIA_PUASE\""));
        String button = "{\"scan_code\":41,\"global\":\"home\"}";
        for (String field : new String[]{"\"trigger_scan_code\":true", "\"trigger_scan_code\":-1",
                "\"search\":{}", "\"buttons\":null", "\"buttons\":[null]",
                "\"buttons\":[" + button + "," + button + "]", "\"buttons\":[" + button.replace("41","63") + "]",
                "\"buttons\":[" + button.replace("41","\"41\"") + "]"}) {
            reject("{" + field + "," + base.substring(1));
        }
    }
}
