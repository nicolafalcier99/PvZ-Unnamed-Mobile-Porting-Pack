package io.github.wszqkzqk.pvzportable;

// PVZU: "Back up saves" / "Restore saves". The game keeps vanilla saves in userdata/, Unnamed Mode saves in
// userdata-unnamed/ (src/Mod/Mode.cpp UserDataDirName) and its settings in pvzu-settings.json, all in the app's
// external files folder (Sexy::GetAppDataPath = SDL_GetAndroidExternalStoragePath). A backup zip holds all three;
// a restore takes whichever are present. Old backups (only userdata/) and a zip or folder of bare save files
// (= userdata/) still restore as before. Pure Java (no Android classes).

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

final class SaveBackup {
    private SaveBackup() {}

    static final String USERDATA = "userdata";
    static final String USERDATA_UNNAMED = "userdata-unnamed";
    static final String SETTINGS = "pvzu-settings.json";
    private static final List<String> FOLDERS = Arrays.asList(USERDATA, USERDATA_UNNAMED);

    /** True when either save folder holds a file. */
    static boolean hasSaveData(File gameDir) {
        for (String f : FOLDERS) if (hasFile(new File(gameDir, f))) return true;
        return false;
    }

    private static boolean hasFile(File dir) {
        File[] kids = dir.listFiles();
        if (kids == null) return false;
        for (File k : kids) if (k.isFile() || hasFile(k)) return true;
        return false;
    }

    /** Writes the backup zip (userdata/, userdata-unnamed/, pvzu-settings.json). Returns the files written. */
    static int write(File gameDir, OutputStream out) throws IOException {
        int n = 0;
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(out))) {
            for (String f : FOLDERS) n += addDir(zos, new File(gameDir, f), f + "/");
            File settings = new File(gameDir, SETTINGS);
            if (settings.isFile()) {
                addFile(zos, settings, SETTINGS);
                n++;
            }
        }
        return n;
    }

    private static int addDir(ZipOutputStream zos, File dir, String prefix) throws IOException {
        File[] kids = dir.listFiles();
        if (kids == null) return 0;
        Arrays.sort(kids);
        int n = 0;
        for (File k : kids) {
            if (k.isDirectory()) n += addDir(zos, k, prefix + k.getName() + "/");
            else if (k.isFile()) {
                addFile(zos, k, prefix + k.getName());
                n++;
            }
        }
        return n;
    }

    private static void addFile(ZipOutputStream zos, File f, String name) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        try (InputStream in = new FileInputStream(f)) {
            copy(in, zos);
        }
        zos.closeEntry();
    }

    /** Where a backup zip entry goes under the game folder, or null to skip it (folders, path escapes). */
    static String restoreTarget(String name) {
        if (name == null) return null;
        name = name.replace('\\', '/');
        if (name.startsWith("/") || name.endsWith("/")) return null;
        String[] parts = name.split("/");
        for (String p : parts) if (p.isEmpty() || p.equals(".") || p.equals("..")) return null;
        if (parts.length == 1 && parts[0].equals(SETTINGS)) return SETTINGS;
        if (parts.length >= 2 && FOLDERS.contains(parts[0])) return name;
        return USERDATA + "/" + name; // bare save files: a vanilla userdata/ backup
    }

    /** Restores a backup zip into gameDir. Returns the files restored. */
    static int restoreZip(InputStream in, File gameDir) throws IOException {
        String rootCanon = gameDir.getCanonicalPath() + File.separator;
        int n = 0;
        try (ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String rel = restoreTarget(e.getName());
                if (rel == null) continue;
                File out = new File(gameDir, rel);
                if (!out.getCanonicalPath().startsWith(rootCanon)) continue;
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("cannot create " + parent);
                try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
                    copy(zis, os);
                }
                n++;
            }
        }
        return n;
    }

    /**
     * Restore from a picked folder: pairs {child of the picked folder ("" = the folder itself), destination under the
     * game folder}. A folder named userdata or userdata-unnamed restores into that folder; a folder holding them
     * (and/or pvzu-settings.json) restores whichever are there; any other folder is bare save files = userdata/.
     */
    static List<String[]> folderPlan(String rootName, List<String> childNames) {
        List<String[]> out = new ArrayList<>();
        if (FOLDERS.contains(rootName)) {
            out.add(new String[]{"", rootName});
            return out;
        }
        for (String f : FOLDERS) if (childNames.contains(f)) out.add(new String[]{f, f});
        if (childNames.contains(SETTINGS)) out.add(new String[]{SETTINGS, SETTINGS});
        if (out.isEmpty()) out.add(new String[]{"", USERDATA});
        return out;
    }

    /**
     * Every file to copy from a picked folder (names relative to it, as SafTreeSource lists them): pairs
     * {name, destination under the game folder}, following folderPlan. Names with "..", "." or empty parts are left out.
     */
    static List<String[]> folderCopies(String rootName, List<String> names) {
        List<String> tops = new ArrayList<>();
        for (String n : names) {
            String top = n.replace('\\', '/').split("/", 2)[0];
            if (!tops.contains(top)) tops.add(top);
        }
        List<String[]> out = new ArrayList<>();
        for (String[] p : folderPlan(rootName, tops)) {
            String child = p[0], dest = p[1];
            for (String n : names) {
                String norm = n.replace('\\', '/');
                if (!safeRelative(norm)) continue;
                if (child.isEmpty()) out.add(new String[]{n, dest + "/" + norm});
                else if (child.equals(SETTINGS)) { if (norm.equals(SETTINGS)) out.add(new String[]{n, dest}); }
                else if (norm.startsWith(child + "/")) out.add(new String[]{n, dest + norm.substring(child.length())});
            }
        }
        return out;
    }

    private static boolean safeRelative(String path) {
        if (path.isEmpty() || path.startsWith("/")) return false;
        for (String part : path.split("/", -1)) if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        return true;
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}
