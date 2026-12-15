package io.github.wszqkzqk.pvzportable;

// PVZU: restart the whole app so the game reloads its files and settings (after a mod import, or an Options toggle
// from the game: PvZPortableActivity.pvzuRestartApp). RestartActivity, in its own process, kills this process and
// starts the game activity fresh. Call on the UI thread; the caller should have saved what it needs (the process is
// killed, nothing runs at exit).

import android.content.Context;
import android.content.Intent;
import android.os.Process;
import android.util.Log;

final class AppRestart {
    private AppRestart() {}

    private static volatile boolean sScheduled;

    /** True when the restart is under way (also when an earlier call already started it). */
    static boolean restart(Context ctx) {
        if (sScheduled) return true;
        Intent next = new Intent(ctx, PvZPortableActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        Intent phoenix = new Intent(ctx, RestartActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(RestartActivity.EXTRA_MAIN_PID, Process.myPid())
            .putExtra(RestartActivity.EXTRA_NEXT, next);
        try {
            ctx.startActivity(phoenix);
            sScheduled = true;
            return true;
        } catch (RuntimeException e) {
            Log.e("PvZPortable", "restart failed", e);
            return false;
        }
    }
}
