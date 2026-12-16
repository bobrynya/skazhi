package ru.home.skazhi;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.SparseBooleanArray;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.List;
import org.json.JSONException;

/** Runs remote buttons and push-to-talk commands entirely on the TV. */
public final class KeyService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {
    static final String TAG = "skazhi";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final SparseBooleanArray consumed = new SparseBooleanArray();
    private final Runnable timeout = () -> finish(false);
    private SharedPreferences prefs;
    private Commands commands;
    private Asr asr;
    private Recorder recording;
    private int voiceDown;
    private boolean loading, busy, destroyed;

    /** Instantiated by Android when the accessibility service is enabled. */
    public KeyService() {}

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    /** Make buttons available immediately while the model loads in the background. */
    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        if (prefs != null) return;
        prefs = getSharedPreferences(SetCommands.PREFS, MODE_PRIVATE);
        prefs.registerOnSharedPreferenceChangeListener(this);
        onSharedPreferenceChanged(prefs, SetCommands.KEY);
        if (commands == null) {
            try (DataInputStream in = new DataInputStream(getAssets().open("commands.json"))) {
                byte[] data = new byte[in.available()];
                in.readFully(data);
                commands = new Commands(new String(data, StandardCharsets.UTF_8));
            } catch (IOException | JSONException e) {
                Log.e(TAG, "Cannot load bundled commands", e);
                toast("Ошибка конфигурации");
                return;
            }
        }
        loadModel();
    }

    /** Keep the last working mapping if an old override no longer validates. */
    @Override public void onSharedPreferenceChanged(SharedPreferences p, String key) {
        if (!SetCommands.KEY.equals(key)) return;
        String json = p.getString(key, null);
        if (json == null) return;
        try {
            commands = new Commands(json);
        } catch (JSONException e) {
            Log.w(TAG, "Ignoring invalid commands override");
        }
    }

    private void loadModel() {
        loading = true;
        worker.execute(() -> {
            long start = SystemClock.elapsedRealtime();
            try {
                asr = new Asr(getAssets());
                Log.i(TAG, "Model ready in " + (SystemClock.elapsedRealtime() - start) + " ms");
            } catch (RuntimeException | LinkageError e) {
                Log.e(TAG, "Cannot load recognition model", e);
            } finally {
                main.post(() -> loading = false);
            }
        });
    }

    /**
     * Never consume the voice key: the firmware needs it to stream BLE audio.
     * Remember which keys we took on DOWN even if the mapping changes before UP.
     *
     * @return true only for bound non-voice buttons
     */
    @Override protected boolean onKeyEvent(KeyEvent e) {
        int scan = e.getScanCode();
        if (commands == null || scan == 0) return false;
        if (e.getAction() == KeyEvent.ACTION_UP) {
            if (scan == voiceDown) finish(!e.isCanceled());
            boolean handled = consumed.get(scan);
            consumed.delete(scan);
            return handled;
        }
        if (e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() != 0) return consumed.get(scan);
        consumed.delete(scan);
        if (scan == commands.trigger) {
            if (recording != null || busy) return false;
            if (loading) {
                toast("Распознавание загружается. Попробуй чуть позже");
            } else if (asr == null) {
                toast("Не удалось загрузить модель. Пробую снова");
                loadModel();
            } else {
                voiceDown = scan;
                recording = new Recorder();
                recording.start();
                main.postDelayed(timeout, Recorder.MAX_MS);
            }
            return false;
        }
        Commands.Hit hit = commands.buttons.get(scan);
        if (hit == null) return false;
        consumed.put(scan, true);
        main.post(() -> run(hit));
        return true;
    }

    /** Serialize stop and decode. A lost or canceled key-up must not execute a partial command. */
    private void finish(boolean recognize) {
        if (recording == null) return;
        main.removeCallbacks(timeout);
        voiceDown = 0;
        Recorder recorder = recording;
        recording = null;
        busy = true;
        Commands snapshot = commands;
        worker.execute(() -> {
            try {
                byte[] pcm = recorder.stop();
                if (!recognize) return;
                String text = asr.recognize(pcm);
                Commands.Hit hit = snapshot.match(text);
                main.post(() -> {
                    if (hit != null) run(hit);
                    else toast(text.isEmpty() ? "Не расслышал" : "Не понял команду");
                });
            } catch (RuntimeException | LinkageError e) {
                Log.e(TAG, "Recognition failed", e);
                main.post(() -> toast("Ошибка распознавания"));
            } finally {
                main.post(() -> busy = false);
            }
        });
    }

    @Override public void onDestroy() {
        destroyed = true;
        if (prefs != null) prefs.unregisterOnSharedPreferenceChangeListener(this);
        finish(false);
        worker.execute(() -> { if (asr != null) asr.close(); });
        worker.shutdown();
        super.onDestroy();
    }

    /** Execute a validated binding or a local recognition result on the main thread. */
    private void run(Commands.Hit hit) {
        if (destroyed) return;
        try {
            AudioManager audio = getSystemService(AudioManager.class);
            switch (hit.action) {
                case "launch": launch(hit.arg); break;
                case "search": search(hit.arg, hit.query); break;
                case "volume": {
                    int direction;
                    switch (hit.arg) {
                        case "up": direction = AudioManager.ADJUST_RAISE; break;
                        case "down": direction = AudioManager.ADJUST_LOWER; break;
                        case "mute": direction = AudioManager.ADJUST_MUTE; break;
                        case "unmute": direction = AudioManager.ADJUST_UNMUTE; break;
                        default: throw new IllegalArgumentException();
                    }
                    int steps = hit.arg.equals("up") || hit.arg.equals("down") ? 3 : 1;
                    for (int i = 0; i < steps; i++) {
                        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
                    }
                    break;
                }
                case "key": {
                    int code = KeyEvent.keyCodeFromString(hit.arg);
                    if (code == KeyEvent.KEYCODE_UNKNOWN) throw new IllegalArgumentException();
                    audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
                    audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
                    break;
                }
                case "global":
                    switch (hit.arg) {
                        case "home": performGlobalAction(GLOBAL_ACTION_HOME); break;
                        case "back": performGlobalAction(GLOBAL_ACTION_BACK); break;
                        case "lock": performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN); break;
                        default: throw new IllegalArgumentException();
                    }
                    break;
                default: throw new IllegalArgumentException();
            }
        } catch (RuntimeException e) {
            Log.e(TAG, "Action failed: " + hit.action, e);
            toast("Не удалось выполнить команду");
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

    private void toast(String msg) {
        if (!destroyed) Toast.makeText(this, "skazhi: " + msg, Toast.LENGTH_SHORT).show();
    }
}
