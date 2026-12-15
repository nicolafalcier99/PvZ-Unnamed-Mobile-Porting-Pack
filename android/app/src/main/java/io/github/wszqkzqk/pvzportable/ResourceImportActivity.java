/*
 * Copyright (C) 2026 Zhou Qiankang <wszqkzqk@qq.com>
 *
 * SPDX-License-Identifier: LGPL-3.0-or-later
 *
 * This file is part of PvZ-Portable.
 *
 * PvZ-Portable is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * PvZ-Portable is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with PvZ-Portable. If not, see <https://www.gnu.org/licenses/>.
 */

package io.github.wszqkzqk.pvzportable;

import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * PVZU: the easy-start screen. Game files missing: "Send from my computer" (Wi-Fi drop: the computer's browser opens
 * the address shown here) or "I have the files on this phone" (one picker: .zip, .7z, or a folder). Both feed the one
 * smart import (SmartImport); when the game files are in, the game starts by itself. Game files present (Manage Data
 * shortcut, the game's Options): Start Game, add the mod's art and music, back up / restore saves.
 * EXTRA_UNNAMED_ONLY (the game's Options "Import Unnamed ZIP"): goes straight to the picker for the mod (.zip or .7z),
 * reports to the game (reportUnnamedImport) and, after a successful import, restarts the app so the art loads.
 * No runtime storage permissions: files come through the system pickers (SAF) or the local Wi-Fi drop.
 */
public class ResourceImportActivity extends AppCompatActivity {
    private static final String TAG = "ResImport";
    // PVZU: set by the game's Options "Import Unnamed ZIP" (PvZPortableActivity.pvzuOpenUnnamedImport): open the
    // mod picker at once, then report to the game and go back to it.
    static final String EXTRA_UNNAMED_ONLY = "pvzu_unnamed_only";

    private static final int PORT_FIRST = 8080, PORT_LAST = 8099;
    private static final long WIFI_START_DELAY_MS = 2500; // the page polls /status; let it see "done" first
    private static final long PICK_START_DELAY_MS = 1200; // time to read "Got the game files"
    private static final long CACHE_MAX_AGE_MS = 60 * 60 * 1000L;
    private static final String[] ANY_FILE = {"*/*"};

    private enum Panel { MISSING, WIFI, NO_WIFI, READY }
    private enum From { PICKER, WIFI, OPTIONS }

    private File gameDir;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    private View content, groupMissing, groupWifi, groupNoWifi, groupReady;
    private TextView statusText, progressText, wifiAddress, wifiStatus, noWifiText, modStatus;
    private ProgressBar progressBar;
    private Button[] buttons;
    private Button btnBackup;

    private Panel panel = Panel.MISSING;
    private boolean busy;
    private boolean wifiWanted;            // the Wi-Fi panel is chosen; its server runs while this screen is started
    private volatile WifiDropServer server;
    private File staging;
    private boolean filesChanged;          // game files, mod or saves changed here: a running game must start fresh
    private boolean startPending;          // the game should start, but this screen is in the background
    private boolean reported;              // EXTRA_UNNAMED_ONLY: the result went to the game
    private boolean started;               // between onStart and onStop

    private final ActivityResultLauncher<String[]> filePicker =
        registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri != null) importUri(uri, From.PICKER);
        });

    private final ActivityResultLauncher<Uri> folderPicker =
        registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
            if (uri != null) importTree(uri);
        });

    // PVZU: "Add the mod's art and music", and the game's Options (EXTRA_UNNAMED_ONLY)
    private final ActivityResultLauncher<String[]> modPicker =
        registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri != null) importUri(uri, unnamedOnly() ? From.OPTIONS : From.PICKER);
            else if (unnamedOnly()) returnToGame(0, 0, null); // picker closed without a file
        });

    private final ActivityResultLauncher<String> saveExporter =
        registerForActivityResult(new ActivityResultContracts.CreateDocument("application/zip"), uri -> {
            if (uri != null) backupSaves(uri);
        });

    private final ActivityResultLauncher<String[]> saveZipImporter =
        registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri != null) restoreSavesZip(uri);
        });

    private final ActivityResultLauncher<Uri> saveDirImporter =
        registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
            if (uri != null) restoreSavesFolder(uri);
        });

    private final OnBackPressedCallback backCallback = new OnBackPressedCallback(true) {
        @Override public void handleOnBackPressed() {
            if (busy) return; // an import is running: stay until it ends
            if (panel == Panel.WIFI || panel == Panel.NO_WIFI) {
                closeWifi();
            } else if (unnamedOnly() && !reported) {
                returnToGame(0, 0, null);
            } else {
                finish();
            }
        }
    };

    // ---- lifecycle ----

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_resource_import);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        getOnBackPressedDispatcher().addCallback(this, backCallback);

        content = findViewById(R.id.content);
        statusText = findViewById(R.id.status_text);
        progressBar = findViewById(R.id.progress_bar);
        progressText = findViewById(R.id.progress_text);
        groupMissing = findViewById(R.id.group_missing);
        groupWifi = findViewById(R.id.group_wifi);
        groupNoWifi = findViewById(R.id.group_no_wifi);
        groupReady = findViewById(R.id.group_ready);
        wifiAddress = findViewById(R.id.wifi_address);
        wifiStatus = findViewById(R.id.wifi_status);
        noWifiText = findViewById(R.id.no_wifi_text);
        modStatus = findViewById(R.id.mod_status);
        btnBackup = findViewById(R.id.btn_backup_saves);

        Button sendWifi = onClick(R.id.btn_send_wifi, v -> openWifi());
        Button pickFile = onClick(R.id.btn_pick_file, v -> filePicker.launch(ANY_FILE));
        Button pickFolder = onClick(R.id.btn_pick_folder, v -> folderPicker.launch(null));
        Button wifiStop = onClick(R.id.btn_wifi_stop, v -> closeWifi());
        Button wifiRetry = onClick(R.id.btn_wifi_retry, v -> startWifi());
        Button pickNoWifi = onClick(R.id.btn_pick_file_no_wifi, v -> filePicker.launch(ANY_FILE));
        Button noWifiBack = onClick(R.id.btn_no_wifi_back, v -> closeWifi());
        Button launch = onClick(R.id.btn_launch_game, v -> startGameNow());
        Button addMod = onClick(R.id.btn_pick_unnamed_zip, v -> modPicker.launch(ANY_FILE)); // PVZU
        Button sendSmall = onClick(R.id.btn_send_wifi_small, v -> openWifi());
        onClick(R.id.btn_backup_saves, v -> saveExporter.launch("pvz-unnamed-saves.zip"));
        Button restore = onClick(R.id.btn_restore_saves, v ->
            saveZipImporter.launch(new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"}));
        Button restoreFolder = onClick(R.id.btn_restore_saves_folder, v -> saveDirImporter.launch(null));
        buttons = new Button[]{sendWifi, pickFile, pickFolder, wifiStop, wifiRetry, pickNoWifi, noWifiBack, launch, addMod,
            sendSmall, btnBackup, restore, restoreFolder};

        gameDir = getExternalFilesDir(null);
        if (gameDir != null && !gameDir.exists()) gameDir.mkdirs();
        if (gameDir == null) { // shared storage not available right now
            setMessage(getString(R.string.err_failed));
            for (Button b : buttons) b.setEnabled(false);
            return;
        }
        BundledPack.install(this, gameDir); // PVZU: numbers + English text
        cleanOldCache();
        applyColumnWidth();
        showBasePanel(null);
        if (unnamedOnly() && savedInstanceState == null) modPicker.launch(ANY_FILE); // PVZU: from the game's Options
    }

    private Button onClick(int id, View.OnClickListener l) {
        Button b = findViewById(id);
        b.setOnClickListener(l);
        return b;
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        if (wifiWanted && server == null && !busy && gameDir != null) startWifi();
        if (startPending) {
            startPending = false;
            startGameNow();
        }
    }

    @Override
    protected void onStop() {
        started = false;
        stopServer(); // the Wi-Fi drop lives only while this screen is on show
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        stopServer();
        worker.shutdown();
        if (unnamedOnly() && !reported) PvZPortableActivity.reportUnnamedImport(0, 0, null); // never leave the game waiting
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyColumnWidth();
    }

    /** One readable column: full width on phones, at most 600 dp on wide (landscape, tablet) screens. */
    private void applyColumnWidth() {
        int widthDp = getResources().getConfiguration().screenWidthDp;
        ViewGroup.LayoutParams lp = content.getLayoutParams();
        lp.width = widthDp > 640 ? Math.round(600 * getResources().getDisplayMetrics().density)
                                 : ViewGroup.LayoutParams.MATCH_PARENT;
        content.setLayoutParams(lp);
    }

    // ---- panels ----

    private void showBasePanel(CharSequence message) {
        showPanel(GameFilesScan.present(gameDir) ? Panel.READY : Panel.MISSING, message);
    }

    private void showPanel(Panel p, CharSequence message) {
        panel = p;
        groupMissing.setVisibility(p == Panel.MISSING ? View.VISIBLE : View.GONE);
        groupWifi.setVisibility(p == Panel.WIFI ? View.VISIBLE : View.GONE);
        groupNoWifi.setVisibility(p == Panel.NO_WIFI ? View.VISIBLE : View.GONE);
        groupReady.setVisibility(p == Panel.READY ? View.VISIBLE : View.GONE);
        modStatus.setVisibility(p == Panel.READY && UnnamedImport.present(gameDir) ? View.VISIBLE : View.GONE);
        if (message == null && p == Panel.READY) message = getString(R.string.status_ready);
        setMessage(message);
        if (p == Panel.WIFI) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateButtons();
    }

    private void setMessage(CharSequence message) {
        statusText.setText(message);
        statusText.setVisibility(message == null || message.length() == 0 ? View.GONE : View.VISIBLE);
    }

    private void setBusy(boolean b, CharSequence progress) {
        busy = b;
        progressBar.setVisibility(b ? View.VISIBLE : View.GONE);
        progressText.setText(progress);
        progressText.setVisibility(b && progress != null ? View.VISIBLE : View.GONE);
        updateButtons();
    }

    private void updateButtons() {
        if (buttons == null) return;
        for (Button b : buttons) b.setEnabled(!busy);
        btnBackup.setEnabled(!busy && SaveBackup.hasSaveData(gameDir));
    }

    // ---- Wi-Fi drop ----

    private void openWifi() {
        wifiWanted = true;
        staging = new File(getCacheDir(), "wifidrop");
        clearStaging();
        startWifi();
    }

    private void startWifi() {
        if (server != null) return;
        String address = LanAddress.find();
        if (address == null) {
            noWifiText.setText(R.string.wifi_no_address);
            showPanel(Panel.NO_WIFI, null);
            return;
        }
        if (staging == null) staging = new File(getCacheDir(), "wifidrop");
        WifiDropServer s;
        try {
            s = new WifiDropServer(staging, WifiDropServer.DEFAULT_MAX_BYTES, readAsset("wifidrop/index.html"), wifiListener);
            int port = s.start(PORT_FIRST, PORT_LAST);
            wifiAddress.setText(getString(R.string.wifi_address_format, address, port));
        } catch (IOException e) {
            Log.w(TAG, "Wi-Fi drop could not start", e);
            noWifiText.setText(R.string.wifi_cannot_start);
            showPanel(Panel.NO_WIFI, null);
            return;
        }
        server = s;
        wifiStatus.setText(R.string.wifi_waiting);
        showPanel(Panel.WIFI, null);
    }

    /** Empties the Wi-Fi drop folder (the server makes it again for the next upload). */
    private void clearStaging() {
        if (staging != null) CopyPlan.deleteRecursive(staging);
    }

    private void stopServer() {
        WifiDropServer s = server;
        server = null;
        if (s != null) s.close();
    }

    private void closeWifi() {
        wifiWanted = false;
        stopServer();
        showBasePanel(null);
    }

    private void wifiStatus(String state, String message) {
        WifiDropServer s = server;
        if (s != null) s.setStatus(state, message);
    }

    private final WifiDropServer.Listener wifiListener = new WifiDropServer.Listener() {
        @Override public void onReceived(long bytes, long total) {
            ui.post(() -> {
                if (panel != Panel.WIFI || busy) return;
                wifiStatus.setText(total > 0
                    ? getString(R.string.wifi_receiving, (int) Math.min(100, bytes * 100 / total))
                    : getString(R.string.wifi_receiving_plain));
            });
        }

        @Override public void onDone(File dir) {
            WifiDropServer s = server;
            if (s != null) s.setStatus(WifiDropServer.IMPORTING, getString(R.string.wifi_adding));
            ui.post(() -> importStaging(dir));
        }
    };

    private void importStaging(File dir) {
        if (busy) { // the phone is in the middle of something else
            wifiStatus(WifiDropServer.ERROR, getString(R.string.err_failed));
            return;
        }
        wifiStatus.setText(R.string.wifi_adding);
        setBusy(true, null);
        worker.execute(() -> {
            try {
                SmartImport s = SmartImport.scanStaging(dir);
                ui.post(() -> confirmThenInstall(s, From.WIFI, null));
            } catch (ImportException e) {
                ui.post(() -> failed(messageFor(e, From.WIFI), From.WIFI));
            }
        });
    }

    // ---- picked files and folders ----

    private void importUri(Uri uri, From from) {
        setMessage(null);
        setBusy(true, getString(R.string.working_reading));
        worker.execute(() -> {
            File copy;
            try {
                copy = copyToCache(uri); // random access (7z) needs a real file; deleted after the import
            } catch (IOException e) {
                Log.w(TAG, "cannot read the picked file", e);
                ImportException ie = ImportException.from(e);
                String msg = ie.reason == ImportException.Reason.NO_SPACE ? getString(R.string.err_no_space)
                                                                          : getString(R.string.err_cannot_open);
                ui.post(() -> failed(msg, from));
                return;
            }
            try {
                SmartImport s = SmartImport.scanFile(copy);
                ui.post(() -> confirmThenInstall(s, from, copy));
            } catch (ImportException e) {
                copy.delete();
                ui.post(() -> failed(messageFor(e, from), from));
            }
        });
    }

    private void importTree(Uri treeUri) {
        setMessage(null);
        setBusy(true, getString(R.string.working_reading));
        worker.execute(() -> {
            try {
                SmartImport s = SmartImport.scanSource(new SafTreeSource(this, treeUri));
                ui.post(() -> confirmThenInstall(s, From.PICKER, null));
            } catch (ImportException e) {
                ui.post(() -> failed(messageFor(e, From.PICKER), From.PICKER));
            } catch (IOException e) {
                Log.w(TAG, "cannot read the picked folder", e);
                ui.post(() -> failed(getString(R.string.err_cannot_open), From.PICKER));
            }
        });
    }

    private File copyToCache(Uri uri) throws IOException {
        File dir = new File(getCacheDir(), "import");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        File out = File.createTempFile("picked-", ".bin", dir);
        try (InputStream in = getContentResolver().openInputStream(uri);
             OutputStream os = new FileOutputStream(out)) {
            if (in == null) throw new IOException("no stream for " + uri);
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        } catch (IOException | RuntimeException e) {
            out.delete();
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        }
        return out;
    }

    private void cleanOldCache() {
        long now = System.currentTimeMillis();
        File[] old = new File(getCacheDir(), "import").listFiles();
        if (old != null) for (File f : old) if (now - f.lastModified() > CACHE_MAX_AGE_MS) f.delete();
        File drop = new File(getCacheDir(), "wifidrop");
        if (drop.exists() && now - drop.lastModified() > CACHE_MAX_AGE_MS) CopyPlan.deleteRecursive(drop);
    }

    // ---- the smart import, step 2: ask about the mod version, then install ----

    private void confirmThenInstall(SmartImport s, From from, File cleanup) {
        if (isDestroyed()) {
            s.close();
            if (cleanup != null) cleanup.delete();
            return;
        }
        if (from == From.OPTIONS && !s.hasMod()) {
            s.close();
            if (cleanup != null) cleanup.delete();
            failed(getString(R.string.err_not_mod), from);
            return;
        }
        String version = s.modVersionToConfirm();
        if (version == null) {
            install(s, from, cleanup);
            return;
        }
        if (from == From.WIFI) wifiStatus(WifiDropServer.ASK, getString(R.string.wifi_answer_on_phone));
        new AlertDialog.Builder(this)
            .setMessage(getString(R.string.mod_version_question, version))
            .setCancelable(false)
            .setPositiveButton(R.string.btn_use_it, (d, w) -> install(s, from, cleanup))
            .setNegativeButton(R.string.btn_cancel, (d, w) -> {
                if (s.hasGame()) { // keep the game files that came along, leave the mod out
                    s.dropMod();
                    install(s, from, cleanup);
                    return;
                }
                s.close();
                if (cleanup != null) cleanup.delete();
                cancelled(from);
            })
            .show();
    }

    private void cancelled(From from) {
        setBusy(false, null);
        switch (from) {
            case OPTIONS:
                returnToGame(0, 0, null);
                break;
            case WIFI:
                clearStaging();
                wifiStatus(WifiDropServer.WAITING, getString(R.string.wifi_cancelled));
                wifiStatus.setText(R.string.wifi_waiting);
                break;
            default:
                showBasePanel(null);
        }
    }

    private void install(SmartImport s, From from, File cleanup) {
        setBusy(true, getString(R.string.working_copying, 0));
        if (from == From.WIFI) wifiStatus(WifiDropServer.IMPORTING, getString(R.string.wifi_adding));
        worker.execute(() -> {
            try {
                SmartImport.Result r = s.install(gameDir, (done, total) -> {
                    int p = total > 0 ? (int) Math.min(100, done * 100 / total) : 0;
                    ui.post(() -> { if (busy) progressText.setText(getString(R.string.working_copying, p)); });
                });
                ui.post(() -> installed(r, from));
            } catch (ImportException e) {
                Log.w(TAG, "import failed", e);
                ui.post(() -> failed(messageFor(e, from), from));
            } finally {
                s.close();
                if (cleanup != null) cleanup.delete();
            }
        });
    }

    private void installed(SmartImport.Result r, From from) {
        filesChanged = true;
        if (from == From.OPTIONS) {
            setBusy(false, null);
            // PVZU: tell the game (same outcome codes as before), then start it fresh so the new art loads
            reported = true;
            PvZPortableActivity.reportUnnamedImport(1, r.modFiles, null);
            startGameNow();
            return;
        }
        if (from == From.WIFI) clearStaging(); // what arrived is in now
        if (!GameFilesScan.present(gameDir)) { // only the mod's art came: the game files are still needed
            setBusy(false, null);
            String msg = getString(R.string.got_mod_need_game);
            if (from == From.WIFI) {
                wifiStatus(WifiDropServer.WAITING, msg);
                wifiStatus.setText(msg);
            } else {
                showPanel(Panel.MISSING, msg);
            }
            return;
        }
        String msg = getString(r.game ? R.string.got_game_starting : R.string.got_mod_starting);
        if (from == From.WIFI) {
            wifiStatus(WifiDropServer.DONE, getString(R.string.wifi_done_page));
            wifiStatus.setText(msg);
            setBusy(true, null);
        } else {
            setBusy(true, msg);
        }
        ui.postDelayed(this::startGameNow, from == From.WIFI ? WIFI_START_DELAY_MS : PICK_START_DELAY_MS);
    }

    private void failed(String message, From from) {
        setBusy(false, null);
        switch (from) {
            case OPTIONS:
                returnToGame(2, 0, message); // the game shows the message
                break;
            case WIFI:
                clearStaging(); // each drop is a whole batch: a bad file must not spoil the next one
                wifiStatus(WifiDropServer.ERROR, message); // the computer's page shows it too
                wifiStatus.setText(message);
                break;
            default:
                setMessage(message);
        }
    }

    private String messageFor(ImportException e, From from) {
        switch (e.reason) {
            case NOTHING_FOUND:
                return getString(from == From.WIFI ? R.string.err_wifi_nothing
                               : from == From.OPTIONS ? R.string.err_not_mod : R.string.err_nothing);
            case UNKNOWN_FORMAT: return getString(R.string.err_format);
            case ENCRYPTED: return getString(R.string.err_encrypted);
            case UNSUPPORTED: return getString(R.string.err_unsupported);
            case DAMAGED: return getString(R.string.err_damaged);
            case NO_SPACE: return getString(R.string.err_no_space);
            default: return getString(R.string.err_failed);
        }
    }

    // ---- starting the game ----

    /** Starts the game; if it is already running and files changed here, the whole app restarts so it reloads them. */
    private void startGameNow() {
        if (isDestroyed() || isFinishing()) return;
        if (!started) { // in the background Android would block the start: do it when the screen is back
            startPending = true;
            return;
        }
        wifiWanted = false;
        stopServer();
        if (filesChanged && PvZPortableActivity.isRunning() && AppRestart.restart(this)) return;
        launchGame();
    }

    private void launchGame() {
        startActivity(new Intent(this, PvZPortableActivity.class)); // singleInstance: a running game comes to the front
        finish();
    }

    private boolean unnamedOnly() {
        return getIntent() != null && getIntent().getBooleanExtra(EXTRA_UNNAMED_ONLY, false);
    }

    // PVZU: outcome 0 cancelled, 1 imported, 2 failed; the game shows the message (no toast here, it would say it twice)
    private void returnToGame(int outcome, int copied, String error) {
        reported = true;
        PvZPortableActivity.reportUnnamedImport(outcome, copied, error);
        launchGame(); // singleInstance: brings the running game back to the front
    }

    // ---- saves ----

    private void backupSaves(Uri dest) {
        setBusy(true, null);
        worker.execute(() -> {
            boolean ok;
            try (OutputStream os = getContentResolver().openOutputStream(dest)) {
                if (os == null) throw new IOException("no stream for " + dest);
                SaveBackup.write(gameDir, os);
                ok = true;
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "save backup failed", e);
                ok = false;
            }
            boolean done = ok;
            ui.post(() -> savesResult(done ? R.string.saves_backed_up : R.string.saves_backup_failed, false));
        });
    }

    private void restoreSavesZip(Uri src) {
        setBusy(true, null);
        worker.execute(() -> {
            int msg;
            try (InputStream in = getContentResolver().openInputStream(src)) {
                if (in == null) throw new IOException("no stream for " + src);
                msg = SaveBackup.restoreZip(in, gameDir) > 0 ? R.string.saves_restored : R.string.saves_none_found;
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "save restore failed", e);
                msg = R.string.saves_restore_failed;
            }
            int m = msg;
            ui.post(() -> savesResult(m, m == R.string.saves_restored));
        });
    }

    private void restoreSavesFolder(Uri tree) {
        setBusy(true, null);
        worker.execute(() -> {
            int msg;
            try {
                SafTreeSource src = new SafTreeSource(this, tree);
                List<String[]> copies = SaveBackup.folderCopies(src.rootName(), src.names());
                CopyPlan plan = new CopyPlan();
                for (String[] c : copies) plan.add(c[0], c[1]);
                msg = plan.copyInto(src, gameDir, null, 0, 0) > 0 ? R.string.saves_restored : R.string.saves_none_found;
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "save folder restore failed", e);
                msg = R.string.saves_restore_failed;
            }
            int m = msg;
            ui.post(() -> savesResult(m, m == R.string.saves_restored));
        });
    }

    private void savesResult(int message, boolean changed) {
        if (changed) filesChanged = true; // a running game must start fresh to read them
        setBusy(false, null);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    // ---- small helpers ----

    private byte[] readAsset(String path) throws IOException {
        try (InputStream in = getAssets().open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
