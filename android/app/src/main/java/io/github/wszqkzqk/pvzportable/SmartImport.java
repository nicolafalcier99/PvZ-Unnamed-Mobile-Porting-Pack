package io.github.wszqkzqk.pvzportable;

// PVZU: the one smart import behind the file picker and the Wi-Fi drop. A source is the game files (main.pak +
// properties), the Unnamed mod (one top folder like [1.3beta2] with asset folders), or neither. A bracketed mod
// folder wins over a main.pak inside it (that main.pak is the mod's, not the player's own game).
// Usage: scan (may ask about the mod version: modVersionToConfirm), then install. Pure Java (no Android classes).

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class SmartImport implements Closeable {
    enum Kind { GAME, MOD, NONE }

    static final class Found {
        final Kind kind;
        final CopyPlan game;               // kind GAME
        final UnnamedImport.ModPlan mod;   // kind MOD
        Found(Kind kind, CopyPlan game, UnnamedImport.ModPlan mod) { this.kind = kind; this.game = game; this.mod = mod; }
    }

    static final class Result {
        boolean game, mod;
        int gameFiles, modFiles;
    }

    /** What the source holds. */
    static Found detect(ArchiveSource src) {
        List<String> names = src.names();
        UnnamedImport.ModPlan mod = UnnamedImport.find(names, src.rootName());
        if (mod != null && mod.version != null) return new Found(Kind.MOD, null, mod);
        CopyPlan game = GameFilesScan.find(names);
        if (game != null) return new Found(Kind.GAME, game, null);
        if (mod != null) return new Found(Kind.MOD, null, mod);
        return new Found(Kind.NONE, null, null);
    }

    private final List<ArchiveSource> sources = new ArrayList<>();
    private final List<Found> found = new ArrayList<>();

    private SmartImport() {}

    private void add(ArchiveSource src) {
        Found f = detect(src);
        if (f.kind == Kind.NONE) {
            closeQuietly(src);
            return;
        }
        sources.add(src);
        found.add(f);
    }

    /** A picked .zip / .7z (copied to a local file first) or folder. */
    static SmartImport scanFile(File f) throws ImportException {
        return scanSource(Archives.open(f));
    }

    /** Any opened source (e.g. a folder from the system picker); it is closed with the SmartImport. */
    static SmartImport scanSource(ArchiveSource src) throws ImportException {
        SmartImport s = new SmartImport();
        try {
            s.add(src);
        } catch (RuntimeException e) {
            closeQuietly(src);
            s.close();
            throw ImportException.from(e);
        }
        return s.orNothingFound();
    }

    /** The Wi-Fi drop's staging folder: main.pak + properties/ at its root, and maybe one mod archive in mod/. */
    static SmartImport scanStaging(File staging) throws ImportException {
        SmartImport s = new SmartImport();
        try {
            s.add(Archives.dir(staging, null, "mod/"));
            File[] mods = new File(staging, "mod").listFiles();
            if (mods != null) {
                Arrays.sort(mods);
                for (File m : mods) if (m.isFile()) s.add(Archives.open(m));
            }
        } catch (ImportException e) {
            s.close();
            throw e;
        } catch (RuntimeException e) {
            s.close();
            throw ImportException.from(e);
        }
        return s.orNothingFound();
    }

    private SmartImport orNothingFound() throws ImportException {
        if (found.isEmpty()) {
            close();
            throw new ImportException(ImportException.Reason.NOTHING_FOUND, "no main.pak and no Unnamed mod");
        }
        return this;
    }

    boolean hasGame() { return has(Kind.GAME); }
    boolean hasMod() { return has(Kind.MOD); }

    private boolean has(Kind k) {
        for (Found f : found) if (f.kind == k) return true;
        return false;
    }

    /** The mod's version when it is not the one this app follows (ask the player first), else null. */
    String modVersionToConfirm() {
        for (Found f : found) if (f.kind == Kind.MOD && f.mod.needsVersionQuestion()) return f.mod.version;
        return null;
    }

    /** The player said no to the mod (version question): forget it, keep the game files. */
    void dropMod() {
        for (int i = found.size() - 1; i >= 0; i--) {
            if (found.get(i).kind != Kind.MOD) continue;
            found.remove(i);
            closeQuietly(sources.remove(i));
        }
    }

    /** Installs the game files first, then the mod. */
    Result install(File gameDir, CopyPlan.Progress progress) throws ImportException {
        Result r = new Result();
        try {
            long total = 0;
            for (int i = 0; i < found.size(); i++) total += planOf(found.get(i)).totalBytes(sources.get(i));
            long base = 0;
            for (int pass = 0; pass < 2; pass++) {
                Kind want = pass == 0 ? Kind.GAME : Kind.MOD;
                for (int i = 0; i < found.size(); i++) {
                    Found f = found.get(i);
                    if (f.kind != want) continue;
                    ArchiveSource src = sources.get(i);
                    if (want == Kind.GAME) {
                        r.gameFiles = GameFilesScan.install(src, f.game, gameDir, progress, base, total);
                        r.game = true;
                    } else {
                        r.modFiles = UnnamedImport.install(src, f.mod, gameDir, progress, base, total);
                        r.mod = true;
                    }
                    base += planOf(f).totalBytes(src);
                }
            }
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            throw ImportException.from(e);
        }
        return r;
    }

    private static CopyPlan planOf(Found f) { return f.kind == Kind.GAME ? f.game : f.mod.plan; }

    @Override public void close() {
        for (ArchiveSource s : sources) closeQuietly(s);
        sources.clear();
    }

    private static void closeQuietly(ArchiveSource s) {
        try { s.close(); } catch (IOException ignored) { }
    }
}
