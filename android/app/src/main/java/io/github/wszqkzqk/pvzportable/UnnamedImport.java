package io.github.wszqkzqk.pvzportable;

// PVZU: Unnamed mod import (.zip or .7z, or the unpacked mod folder). Same rules as tools/pvzu_import_unnamed.py
// (keep in sync): only asset folders from the archive's single top folder, never exe/dll/js, no paths escaping the
// target, zip names decoded as GBK unless flagged UTF-8 (Archives). The top folder names the mod version, like
// [1.3beta2]; this app follows 1.3beta2, another version is imported only after the player says yes.
// Pure Java (no Android classes); the bundled data pack install is in BundledPack.

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class UnnamedImport {
    private UnnamedImport() {}

    static final String EXPECTED_VERSION = "1.3beta2";

    static final Set<String> ASSET_DIRS = new HashSet<>(Arrays.asList(
        "images", "reanim", "sounds", "compiled", "particles", "fonts", "font", "data", "properties"));
    static final Set<String> TOP_FILE_EXTS = new HashSet<>(Arrays.asList(".mp3", ".ogg"));
    static final Set<String> BANNED_EXTS = new HashSet<>(Arrays.asList(
        ".exe", ".dll", ".js", ".bat", ".cmd", ".vbs", ".ps1", ".lnk", ".scr", ".msi", ".com"));

    static File packDir(File gameDir) { return new File(new File(gameDir, "mods"), "unnamed"); }
    static File assetsDir(File gameDir) { return new File(packDir(gameDir), "assets"); }

    /** The mod's art is in (the game checks the same manifest, src/Mod/Engine/Startup.cpp). */
    static boolean present(File gameDir) { return new File(assetsDir(gameDir), "import-manifest.json").isFile(); }

    private static String ext(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot).toLowerCase(Locale.ROOT);
    }

    /** Relative destination for an archive entry inside the top folder, or null to skip it. */
    static String targetFor(String name, String top) {
        name = name.replace('\\', '/');
        if (top == null || !name.startsWith(top + "/")) return null;
        String rel = name.substring(top.length() + 1);
        StringBuilder out = new StringBuilder();
        String[] parts = rel.split("/");
        int kept = 0;
        String first = null, last = null;
        for (String p : parts) {
            if (p.isEmpty() || p.equals(".")) continue;
            if (p.equals("..")) return null;
            if (kept++ > 0) out.append('/');
            out.append(p);
            if (first == null) first = p;
            last = p;
        }
        if (kept == 0) return null;
        String e = ext(last);
        if (BANNED_EXTS.contains(e)) return null;
        if (kept == 1) return TOP_FILE_EXTS.contains(e) ? out.toString() : null;
        if (!ASSET_DIRS.contains(first.toLowerCase(Locale.ROOT))) return null;
        return out.toString();
    }

    private static String topFolderOf(String name) {
        name = name.replace('\\', '/');
        int slash = name.indexOf('/');
        return slash > 0 ? name.substring(0, slash) : null;
    }

    /** The single top folder of the names (loose top-level files are mirror-site extras), or null. */
    static String topFolder(List<String> names) {
        String top = null;
        for (String n : names) {
            String t = topFolderOf(n);
            if (t == null) continue;
            if (top == null) top = t;
            else if (!top.equals(t)) return null;
        }
        return top;
    }

    /** "[1.3beta2]" -> "1.3beta2"; a top folder without brackets names no version (null). */
    static String versionOf(String top) {
        if (top == null || top.length() < 3 || !top.startsWith("[") || !top.endsWith("]")) return null;
        return top.substring(1, top.length() - 1);
    }

    static final class ModPlan {
        final String top;       // the mod's top folder, e.g. [1.3beta2]
        final String version;   // from the top folder, or null
        final CopyPlan plan;
        ModPlan(String top, String version, CopyPlan plan) { this.top = top; this.version = version; this.plan = plan; }

        /** True when the top folder names another version than the one this app follows. */
        boolean needsVersionQuestion() { return version != null && !version.equalsIgnoreCase(EXPECTED_VERSION); }
    }

    /**
     * The mod in these names, or null. rootName: the picked folder's own name (folder sources); when it is bracketed
     * like [1.3beta2] and the names have no top folder of their own, the picked folder is the mod folder itself.
     */
    static ModPlan find(List<String> names, String rootName) {
        ModPlan m = planFor(names, topFolder(names), "");
        if (m == null && versionOf(rootName) != null) m = planFor(names, rootName, rootName + "/");
        return m;
    }

    private static ModPlan planFor(List<String> names, String top, String virtualPrefix) {
        if (top == null) return null;
        CopyPlan plan = new CopyPlan();
        for (String n : names) {
            String rel = targetFor(virtualPrefix + n, top);
            if (rel != null) plan.add(n, rel);
        }
        return plan.items.isEmpty() ? null : new ModPlan(top, versionOf(top), plan);
    }

    /**
     * Imports into <gameDir>/mods/unnamed/assets: copied to a side folder first, then swapped in, so a failed import
     * keeps the old art. Writes import-manifest.json. Returns the number of files copied.
     */
    static int install(ArchiveSource src, ModPlan mod, File gameDir, CopyPlan.Progress progress, long base, long total)
            throws IOException {
        File dest = assetsDir(gameDir);
        File incoming = new File(packDir(gameDir), "assets.incoming");
        CopyPlan.deleteRecursive(incoming);
        try {
            int copied = mod.plan.copyInto(src, incoming, progress, base, total);
            try (OutputStream os = new FileOutputStream(new File(incoming, "import-manifest.json"))) {
                os.write(("{\"top_folder\": \"" + mod.top.replace("\"", "") + "\", \"copied\": " + copied + "}\n")
                    .getBytes(StandardCharsets.UTF_8));
            }
            CopyPlan.deleteRecursive(dest);
            if (!incoming.renameTo(dest)) throw new IOException("cannot move " + incoming + " to " + dest);
            return copied;
        } finally {
            CopyPlan.deleteRecursive(incoming);
        }
    }
}
