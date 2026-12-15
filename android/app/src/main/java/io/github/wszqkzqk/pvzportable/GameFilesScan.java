package io.github.wszqkzqk.pvzportable;

// PVZU: finds the player's own game files in a source and copies only those: main.pak (at the root or under exactly
// one wrapper folder) and the properties folder beside it (any case; it lands as lowercase properties/).
// Nothing else is copied: no exe/dll, no paths escaping the game folder. Pure Java (no Android classes).

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class GameFilesScan {
    private GameFilesScan() {}

    static final String MAIN_PAK = "main.pak";
    static final String PROPERTIES = "properties";
    private static final String INCOMING = ".pvzu-incoming";

    /** The game's own check (PvZPortableActivity.hasGameResources): main.pak and a properties folder. */
    static boolean present(File gameDir) {
        return gameDir != null && new File(gameDir, MAIN_PAK).isFile() && new File(gameDir, PROPERTIES).isDirectory();
    }

    /** Folder parts of a name, or null when it has a ".." part (never copied). "." and empty parts are dropped. */
    static String[] parts(String name) {
        List<String> out = new ArrayList<>();
        for (String p : name.replace('\\', '/').split("/")) {
            if (p.isEmpty() || p.equals(".")) continue;
            if (p.equals("..")) return null;
            out.add(p);
        }
        return out.toArray(new String[0]);
    }

    /** The copies to make (main.pak + properties/**), or null when the names hold no game files. */
    static CopyPlan find(List<String> names) {
        // where main.pak sits: "" = root, else the one wrapper folder's name
        Map<String, String> pakByFolder = new LinkedHashMap<>();
        for (String n : names) {
            String[] p = parts(n);
            if (p == null) continue;
            if (p.length == 1 && p[0].equalsIgnoreCase(MAIN_PAK)) pakByFolder.putIfAbsent("", n);
            else if (p.length == 2 && p[1].equalsIgnoreCase(MAIN_PAK)) pakByFolder.putIfAbsent(p[0], n);
        }
        CopyPlan atRoot = null;
        List<CopyPlan> inWrapper = new ArrayList<>();
        for (Map.Entry<String, String> e : pakByFolder.entrySet()) {
            CopyPlan plan = planFor(names, e.getKey(), e.getValue());
            if (plan == null) continue;
            if (e.getKey().isEmpty()) atRoot = plan;
            else inWrapper.add(plan);
        }
        if (atRoot != null) return atRoot;
        return inWrapper.size() == 1 ? inWrapper.get(0) : null; // two game folders: we cannot tell which is meant
    }

    private static CopyPlan planFor(List<String> names, String folder, String pakName) {
        int depth = folder.isEmpty() ? 0 : 1;
        CopyPlan plan = new CopyPlan();
        plan.add(pakName, MAIN_PAK);
        boolean hasProperties = false;
        for (String n : names) {
            String[] p = parts(n);
            if (p == null || p.length < depth + 2) continue;
            if (depth == 1 && !p[0].equals(folder)) continue;
            if (!p[depth].equalsIgnoreCase(PROPERTIES)) continue;
            hasProperties = true;
            String last = p[p.length - 1];
            if (UnnamedImport.BANNED_EXTS.contains(ext(last))) continue;
            StringBuilder dest = new StringBuilder(PROPERTIES);
            for (int i = depth + 1; i < p.length; i++) dest.append('/').append(p[i]);
            plan.add(n, dest.toString());
        }
        return hasProperties ? plan : null;
    }

    private static String ext(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot).toLowerCase(Locale.ROOT);
    }

    /**
     * Copies the plan into gameDir: first into a side folder, then swaps main.pak and properties/ in, so a failed copy
     * never leaves a half game behind. Saves and everything else in gameDir stay. Returns files copied.
     */
    static int install(ArchiveSource src, CopyPlan plan, File gameDir, CopyPlan.Progress progress, long base, long total)
            throws IOException {
        File incoming = new File(gameDir, INCOMING);
        CopyPlan.deleteRecursive(incoming);
        try {
            int copied = plan.copyInto(src, incoming, progress, base, total);
            deleteAnyCase(gameDir, MAIN_PAK);
            deleteAnyCase(gameDir, PROPERTIES);
            moveIn(new File(incoming, MAIN_PAK), new File(gameDir, MAIN_PAK));
            File props = new File(incoming, PROPERTIES);
            if (props.isDirectory()) moveIn(props, new File(gameDir, PROPERTIES));
            else if (!new File(gameDir, PROPERTIES).mkdirs()) throw new IOException("cannot create properties");
            return copied;
        } finally {
            CopyPlan.deleteRecursive(incoming);
        }
    }

    private static void deleteAnyCase(File dir, String name) {
        String[] kids = dir.list();
        if (kids == null) return;
        for (String k : kids) if (k.equalsIgnoreCase(name)) CopyPlan.deleteRecursive(new File(dir, k));
    }

    private static void moveIn(File from, File to) throws IOException {
        if (!from.renameTo(to)) throw new IOException("cannot move " + from + " to " + to);
    }
}
