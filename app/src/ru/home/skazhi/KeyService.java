package ru.home.skazhi;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The whole app: an accessibility service that turns the remote's voice button into
 * voice commands.
 *
 * <p>Hold the button: the remote mic is recorded. Release: the audio goes to the
 * skazhi server, which transcribes it, matches it against its commands.json and
 * answers with an action that runs here. The server is found on the LAN by
 * {@link Discovery} (or set over adb with {@link SetServer}); its address and the
 * button's scancode are kept in shared preferences, so voice control works right
 * after a reboot.
 *
 * <p>The key is NOT consumed ({@link #onKeyEvent} returns {@code false}): the firmware
 * streams the remote audio only while it thinks its own assistant is listening; that
 * (disabled) XiaoAI assistant then fails harmlessly.
 *
 * <p>Other remote buttons can be bound to actions in the server's commands.json
 * ({@code buttons}); those keys are consumed and their action runs with no voice.
 */
public class KeyService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {
    static final String TAG = "skazhi";
    /**
     * Shared preferences file: {@code server} (base URL), {@code trigger_scan_code} and
     * {@code buttons} (the server's buttons JSON array, cached so they work with the server down).
     */
    static final String PREFS = "skazhi";
    /** Scancode of the voice button on the Xiaomi remote, used until the server says otherwise. */
    static final int DEFAULT_SCAN_CODE = 63;

    private final Recorder recorder = new Recorder();
    private volatile boolean recording;
    private volatile String server;
    private volatile int triggerScan = DEFAULT_SCAN_CODE;
    /** Bound remote buttons: scancode to action. Replaced whole, never mutated. */
    private volatile Map<Integer, Asr.Result> buttons = Collections.emptyMap();
    /** A config fetch is in flight. */
    private final AtomicBoolean refreshing = new AtomicBoolean();
    private SharedPreferences prefs;
    private Discovery discovery;
    private Handler main;

    /** Instantiated by the system when the service is enabled in accessibility settings. */
    public KeyService() {}

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    /** Restores the remembered server and starts looking for it on the LAN. */
    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        if (discovery != null) return;  // rebind: already set up
        main = new Handler(getMainLooper());
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        server = prefs.getString("server", null);
        triggerScan = prefs.getInt("trigger_scan_code", DEFAULT_SCAN_CODE);
        buttons = parseButtons(prefs.getString("buttons", "[]"));
        Log.i(TAG, "remembered server=" + server + " scan=" + triggerScan + " buttons=" + buttons);
        prefs.registerOnSharedPreferenceChangeListener(this);
        discovery = new Discovery(this, this::onServerFound);
        discovery.start();
    }

    /** {@link Discovery} found the server (on an NSD thread). */
    private void onServerFound(String url) {
        if (url.equals(server)) refreshConfig();  // same address: prefs won't fire, refresh by hand
        else prefs.edit().putString("server", url).apply();  // -> onSharedPreferenceChanged
    }

    /** Keeps the fields in sync with prefs; a new server (found or set by hand) gets its config fetched. */
    @Override public void onSharedPreferenceChanged(SharedPreferences p, String key) {
        if ("server".equals(key)) {
            server = p.getString(key, null);
            Log.i(TAG, "server=" + server);
            refreshConfig();
        } else if ("trigger_scan_code".equals(key)) {
            triggerScan = p.getInt(key, DEFAULT_SCAN_CODE);
        } else if ("buttons".equals(key)) {
            buttons = parseButtons(p.getString(key, "[]"));
            Log.i(TAG, "buttons=" + buttons);
        }
    }

    /**
     * Fetches the voice scancode and the bound buttons from the server, off the calling
     * thread. An unreachable server leaves the cached config as it is. Only one fetch runs
     * at a time, so an older reply can't overwrite a newer one; a call during a fetch is dropped.
     */
    private void refreshConfig() {
        String s = server;
        if (s == null || !refreshing.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                JSONObject c = Asr.config(s);
                if (c == null) return;
                SharedPreferences.Editor ed = prefs.edit();
                int scan = c.optInt("trigger_scan_code", -1);
                if (scan > 0) ed.putInt("trigger_scan_code", scan);
                JSONArray b = c.optJSONArray("buttons");  // absent on an older server
                ed.putString("buttons", b == null ? "[]" : b.toString()).apply();
            } finally {
                refreshing.set(false);
            }
        }, "skazhi-config").start();
    }

    /**
     * Builds the scancode-to-action map from the cached {@code buttons} JSON.
     *
     * @param json the server's {@code buttons} array, as a string
     * @return scancode to action; empty if the JSON is broken
     */
    private static Map<Integer, Asr.Result> parseButtons(String json) {
        Map<Integer, Asr.Result> m = new HashMap<>();
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                m.put(o.getInt("scan_code"), new Asr.Result(o));
            }
        } catch (JSONException e) {
            Log.e(TAG, "bad buttons config: " + json, e);
            return Collections.emptyMap();
        }
        return m;
    }

    /**
     * A bound button runs its action on the first key-down and is consumed. The voice
     * button starts recording on key-down and hands the result to a worker thread on
     * key-up. The firmware repeats key-down while a button is held; only the first one counts.
     *
     * @return {@code true} for a bound button; {@code false} for the voice button, so the
     *     firmware keeps streaming the remote mic, and for everything else
     */
    @Override protected boolean onKeyEvent(KeyEvent e) {
        // The voice button first: a binding must never take it over.
        if (e.getScanCode() == triggerScan) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                if (!recording) { recording = true; recorder.start(); Log.i(TAG, "listening..."); }
            } else if (e.getAction() == KeyEvent.ACTION_UP) {
                if (recording) { recording = false; new Thread(this::finish, "skazhi-finish").start(); }
            }
            return false;
        }
        Asr.Result bound = buttons.get(e.getScanCode());
        if (bound == null) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            Log.i(TAG, "button " + e.getScanCode() + " -> " + bound);
            // Off the key filter: the system waits ~500 ms for our answer and passes the key on after that.
            main.post(() -> {
                try { run(bound); } catch (Exception ex) { Log.e(TAG, "run " + bound, ex); toast("Ошибка: " + bound); }
            });
            refreshConfig();  // an edited commands.json applies from the next press
        }
        return true;
    }

    /** Worker thread: stop recording, send to the server, run its answer. Reports failures as toasts. */
    private void finish() {
        byte[] pcm = recorder.stop();
        Log.i(TAG, "pcm=" + pcm.length + " bytes (" + (pcm.length / (double) Recorder.BYTES_PER_SEC) + "s)");
        String s = server;
        if (s == null) { toast("Сервер skazhi не найден в сети"); discovery.start(); return; }
        Asr.Result r = Asr.recognize(s, pcm);
        if (r == null) {
            toast("Сервер распознавания недоступен");
            discovery.start();  // it may have moved to another address
            return;
        }
        Log.i(TAG, "heard='" + r.text + "' free='" + r.free + "' -> " + r);
        refreshConfig();  // the server is up: pick up an edited commands.json
        if (r.action == null) { toast(r.free.isEmpty() ? "Не расслышал" : "Не понял: " + r.free); return; }
        try { run(r); } catch (Exception e) { Log.e(TAG, "run " + r, e); toast("Ошибка: " + r); }
    }

    /** Executes the server's answer. */
    private void run(Asr.Result r) {
        AudioManager am = getSystemService(AudioManager.class);
        switch (r.action) {
            case "launch": launch(r.arg); break;
            case "search": search(r.arg, r.query); break;
            case "volume": {
                int dir = r.arg.equals("up") ? AudioManager.ADJUST_RAISE
                        : r.arg.equals("down") ? AudioManager.ADJUST_LOWER : AudioManager.ADJUST_TOGGLE_MUTE;
                // One voice command = several remote clicks, otherwise the change is barely audible.
                int steps = dir == AudioManager.ADJUST_TOGGLE_MUTE ? 1 : 3;
                for (int k = 0; k < steps; k++)
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI);
                break;
            }
            case "key": {
                int code = KeyEvent.keyCodeFromString(r.arg);
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
                break;
            }
            case "global":
                performGlobalAction(r.arg.equals("home") ? GLOBAL_ACTION_HOME
                        : r.arg.equals("back") ? GLOBAL_ACTION_BACK : GLOBAL_ACTION_LOCK_SCREEN);
                break;
            default:
                toast("Неизвестное действие: " + r.action);  // server newer than the app
        }
    }

    /** Opens an app, falling back to its Android TV (leanback) entry, e.g. for TV settings. */
    private void launch(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) i = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) { toast("Нет приложения: " + pkg); return; }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        startActivity(i);
    }

    /**
     * Sends {@code ACTION_SEARCH} with a {@code query} extra to {@code pkg}. The target
     * activity is resolved explicitly: Lampa's SEARCH filter lacks
     * {@code CATEGORY_DEFAULT}, so an implicit start finds nothing.
     */
    private void search(String pkg, String query) {
        Intent i = new Intent(Intent.ACTION_SEARCH).setPackage(pkg).putExtra("query", query);
        List<ResolveInfo> ri = getPackageManager().queryIntentActivities(i, 0);
        if (ri.isEmpty()) { toast("Поиск не поддерживается: " + pkg); return; }
        i.setClassName(pkg, ri.get(0).activityInfo.name);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        toast("Ищу: " + query);
    }

    /** Shows a short toast from any thread. */
    private void toast(String msg) {
        main.post(() -> Toast.makeText(this, "skazhi: " + msg, Toast.LENGTH_SHORT).show());
    }
}
