package ru.home.skazhi;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import org.json.JSONException;

/** Import a complete local config via adb. The manifest requires android.permission.DUMP. */
public final class SetCommands extends BroadcastReceiver {
    static final String PREFS = "skazhi";
    static final String KEY = "commands";

    /** Creates the receiver used by Android. */
    public SetCommands() {}

    /** Validate before replacing the current configuration. */
    @Override public void onReceive(Context context, Intent intent) {
        String encoded = intent.getStringExtra(KEY);
        try {
            if (encoded == null || encoded.length() > 65536) throw new IllegalArgumentException();
            String json = new String(Base64.decode(encoded, Base64.NO_WRAP), StandardCharsets.UTF_8);
            new Commands(json);
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, json).apply();
            setResultCode(Activity.RESULT_OK);
        } catch (JSONException | IllegalArgumentException e) {
            setResultCode(Activity.RESULT_CANCELED);
            setResultData("Invalid commands.json");
        }
    }
}
