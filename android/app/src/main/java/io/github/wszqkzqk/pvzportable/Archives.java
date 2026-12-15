package io.github.wszqkzqk.pvzportable;

// PVZU: opens a file or folder as an ArchiveSource: folders, .zip (names GBK unless flagged UTF-8, as the Unnamed
// rules say) and .7z (Apache Commons Compress). The format comes from the first bytes, not the file name.
// Pure Java (no Android classes).

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

final class Archives {
    private Archives() {}

    private static final byte[] SEVEN_Z_MAGIC = {'7', 'z', (byte) 0xBC, (byte) 0xAF, 0x27, 0x1C};

    /** A folder, a .zip or a .7z. Anything else: ImportException UNKNOWN_FORMAT. */
    static ArchiveSource open(File f) throws ImportException {
        if (f.isDirectory()) return new DirSource(f, f.getName(), null);
        byte[] head = new byte[6];
        int n;
        try (InputStream in = new FileInputStream(f)) {
            n = readFully(in, head);
        } catch (IOException e) {
            throw ImportException.from(e);
        }
        try {
            if (n >= 4 && head[0] == 'P' && head[1] == 'K' && (head[2] == 3 || head[2] == 5 || head[2] == 7)) {
                return new ZipSource(f);
            }
            if (n == 6 && Arrays.equals(head, SEVEN_Z_MAGIC)) return new SevenZSource(f);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            throw ImportException.from(e);
        }
        throw new ImportException(ImportException.Reason.UNKNOWN_FORMAT, f.getName());
    }

    /** A folder; names under skipPrefix (e.g. "mod/") are left out. */
    static ArchiveSource dir(File root, String rootName, String skipPrefix) {
        return new DirSource(root, rootName, skipPrefix);
    }

    private static int readFully(InputStream in, byte[] buf) throws IOException {
        int n = 0;
        while (n < buf.length) {
            int r = in.read(buf, n, buf.length - n);
            if (r < 0) break;
            n += r;
        }
        return n;
    }

    // ---- folder ----

    private static final class DirSource implements ArchiveSource {
        private final File root;
        private final String rootName;
        private final Map<String, File> files = new LinkedHashMap<>();

        DirSource(File root, String rootName, String skipPrefix) {
            this.root = root;
            this.rootName = rootName;
            walk(root, "", skipPrefix);
        }

        private void walk(File dir, String prefix, String skipPrefix) {
            File[] kids = dir.listFiles();
            if (kids == null) return;
            Arrays.sort(kids);
            for (File k : kids) {
                String name = prefix + k.getName();
                if (skipPrefix != null && (name + "/").startsWith(skipPrefix)) continue;
                if (k.isDirectory()) walk(k, name + "/", skipPrefix);
                else if (k.isFile()) files.put(name, k);
            }
        }

        @Override public List<String> names() { return new ArrayList<>(files.keySet()); }
        @Override public String rootName() { return rootName; }
        @Override public long size(String name) { File f = files.get(name); return f == null ? -1 : f.length(); }

        @Override public InputStream open(String name) throws IOException {
            File f = files.get(name);
            if (f == null) throw new IOException("not in " + root + ": " + name);
            return new FileInputStream(f);
        }

        @Override public void close() {}
    }

    // ---- zip ----

    private static final class ZipSource implements ArchiveSource {
        private final ZipFile zip;
        private final Map<String, ZipEntry> entries = new LinkedHashMap<>();

        ZipSource(File f) throws IOException {
            // GBK first (the Unnamed zips); names flagged UTF-8 decode as UTF-8 whatever the charset.
            // A name GBK cannot decode: try UTF-8, then ISO-8859-1 (decodes any bytes).
            IOException last = null;
            ZipFile opened = null;
            for (Charset cs : new Charset[]{Charset.forName("GBK"), StandardCharsets.UTF_8, StandardCharsets.ISO_8859_1}) {
                ZipFile z = null;
                try {
                    z = new ZipFile(f, cs);
                    Map<String, ZipEntry> found = new LinkedHashMap<>();
                    Enumeration<? extends ZipEntry> en = z.entries();
                    while (en.hasMoreElements()) {
                        ZipEntry e = en.nextElement();
                        if (!e.isDirectory()) found.put(e.getName(), e);
                    }
                    entries.putAll(found);
                    opened = z;
                    break;
                } catch (ZipException | IllegalArgumentException e) {
                    if (z != null) try { z.close(); } catch (IOException ignored) { }
                    last = e instanceof ZipException ? (ZipException) e : new ZipException(e.getMessage());
                }
            }
            if (opened == null) throw last;
            zip = opened;
        }

        @Override public List<String> names() { return new ArrayList<>(entries.keySet()); }
        @Override public String rootName() { return null; }
        @Override public long size(String name) { ZipEntry e = entries.get(name); return e == null ? -1 : e.getSize(); }

        @Override public InputStream open(String name) throws IOException {
            ZipEntry e = entries.get(name);
            if (e == null) throw new IOException("not in the zip: " + name);
            InputStream in = zip.getInputStream(e);
            if (in == null) throw new ZipException("cannot read " + name);
            return in;
        }

        @Override public void close() throws IOException { zip.close(); }
    }

    // ---- 7z ----

    private static final class SevenZSource implements ArchiveSource {
        private final SevenZFile sevenZ;
        private final Map<String, SevenZArchiveEntry> entries = new LinkedHashMap<>();

        SevenZSource(File f) throws IOException {
            // Random access: only the entries asked for are decoded, so blocks we skip (exe/dll, maybe with filters
            // like BCJ2 that Commons Compress cannot decode) are never touched. The memory limit turns a dictionary
            // too big for this phone into an error instead of a crash.
            FileChannel channel = new RandomAccessFile(f, "r").getChannel();
            try {
                long limitKiB = Math.max(64 * 1024, Runtime.getRuntime().maxMemory() / 1024 * 3 / 4);
                sevenZ = SevenZFile.builder()
                    .setSeekableByteChannel(channel)
                    .setDefaultName(f.getName())
                    .setMaxMemoryLimitKiB((int) Math.min(Integer.MAX_VALUE, limitKiB))
                    .get();
            } catch (IOException | RuntimeException e) {
                channel.close();
                throw e;
            }
            for (SevenZArchiveEntry e : sevenZ.getEntries()) {
                if (e.isDirectory() || e.isAntiItem() || e.getName() == null) continue;
                entries.put(e.getName(), e);
            }
        }

        @Override public List<String> names() { return new ArrayList<>(entries.keySet()); }
        @Override public String rootName() { return null; }
        @Override public long size(String name) { SevenZArchiveEntry e = entries.get(name); return e == null ? -1 : e.getSize(); }

        @Override public InputStream open(String name) throws IOException {
            SevenZArchiveEntry e = entries.get(name);
            if (e == null) throw new IOException("not in the 7z: " + name);
            // An empty entry has no stream; asking SevenZFile for it would reset the open solid block, and the next
            // entry would decode that block again from its start.
            if (e.getSize() == 0) return new ByteArrayInputStream(new byte[0]);
            return sevenZ.getInputStream(e);
        }

        @Override public void close() throws IOException { sevenZ.close(); }
    }
}
