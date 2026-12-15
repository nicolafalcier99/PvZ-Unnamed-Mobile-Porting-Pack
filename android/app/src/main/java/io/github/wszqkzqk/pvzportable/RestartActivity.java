package io.github.wszqkzqk.pvzportable;

// PVZU: self-restart (ProcessPhoenix pattern). Runs in its own process (":restart" in the manifest), shows nothing:
// kills the app's main process, starts the game fresh, then ends its own process. Started by AppRestart.

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;

public final class RestartActivity extends Activity {
    static final String EXTRA_MAIN_PID = "pvzu_main_pid";
    static final String EXTRA_NEXT = "pvzu_next_intent";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent in = getIntent();
        int pid = in.getIntExtra(EXTRA_MAIN_PID, -1);
        if (pid > 0 && pid != Process.myPid()) Process.killProcess(pid);
        Intent next = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            ? in.getParcelableExtra(EXTRA_NEXT, Intent.class)
            : legacyNext(in);
        if (next != null) startActivity(next);
        finish();
        Runtime.getRuntime().exit(0);
    }

    @SuppressWarnings("deprecation")
    private static Intent legacyNext(Intent in) { return in.getParcelableExtra(EXTRA_NEXT); }
}
