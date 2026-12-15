package io.github.wszqkzqk.pvzportable;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZMethod;
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Small helpers for the JVM tests: files, zips and 7z archives built inside the test. */
final class TestFiles {
    private TestFiles() {}

    static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    static File write(File root, String rel, String content) throws IOException {
        File f = new File(root, rel);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), bytes(content));
        return f;
    }

    static String read(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** The real names stored on disk in dir (case as written, also on case-insensitive file systems). */
    static List<String> listNames(File dir) {
        String[] names = dir.list();
        if (names == null) return Collections.emptyList();
        List<String> out = new ArrayList<>(Arrays.asList(names));
        Collections.sort(out);
        return out;
    }

    /** Every file under root as a relative '/' path. */
    static TreeSet<String> tree(File root) {
        TreeSet<String> out = new TreeSet<>();
        walk(root, "", out);
        return out;
    }

    private static void walk(File dir, String prefix, TreeSet<String> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) walk(k, prefix + k.getName() + "/", out);
            else out.add(prefix + k.getName());
        }
    }

    /** A zip with the given entries (name -> text), names written in the given charset. */
    static File zip(File out, Charset names, Map<String, String> entries) throws IOException {
        try (OutputStream os = new FileOutputStream(out);
             ZipOutputStream zos = new ZipOutputStream(os, names)) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(bytes(e.getValue()));
                zos.closeEntry();
            }
        }
        return out;
    }

    /** A 7z with the given entries (name -> text); method COPY keeps the bytes readable in the file. */
    static File sevenZ(File out, Map<String, String> entries, SevenZMethod method) throws IOException {
        try (SevenZOutputFile z = new SevenZOutputFile(out)) {
            z.setContentCompression(method);
            for (Map.Entry<String, String> e : entries.entrySet()) {
                SevenZArchiveEntry entry = new SevenZArchiveEntry();
                entry.setName(e.getKey());
                entry.setDirectory(false);
                z.putArchiveEntry(entry);
                z.write(bytes(e.getValue()));
                z.closeArchiveEntry();
            }
        }
        return out;
    }

    static File sevenZ(File out, Map<String, String> entries) throws IOException {
        return sevenZ(out, entries, SevenZMethod.LZMA2);
    }
}
