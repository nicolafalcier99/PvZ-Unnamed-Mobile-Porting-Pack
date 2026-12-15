package io.github.wszqkzqk.pvzportable;

// PVZU: which files of a source go where, and the one copier both imports use (zip-slip guard, progress).
// Pure Java (no Android classes).

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

final class CopyPlan {
    interface Progress { void update(long done, long total); }

    static final class Item {
        final String source; // name in the ArchiveSource
        final String dest;   // '/' path under the destination folder
        Item(String source, String dest) { this.source = source; this.dest = dest; }
    }

    /** In the source's own order (fastest for solid 7z blocks). */
    final List<Item> items = new ArrayList<>();

    void add(String source, String dest) { items.add(new Item(source, dest)); }

    long totalBytes(ArchiveSource src) {
        long t = 0;
        for (Item i : items) t += Math.max(0, src.size(i.source));
        return t;
    }

    /** Copies every item into destRoot. Progress gets base + bytes copied so far, out of total. Returns files copied. */
    int copyInto(ArchiveSource src, File destRoot, Progress progress, long base, long total) throws IOException {
        if (!destRoot.isDirectory() && !destRoot.mkdirs()) throw new IOException("cannot create " + destRoot);
        String rootCanon = destRoot.getCanonicalPath() + File.separator;
        byte[] buf = new byte[256 * 1024];
        long done = base;
        long lastReport = -1;
        int copied = 0;
        for (Item item : items) {
            File out = new File(destRoot, item.dest);
            if (!out.getCanonicalPath().startsWith(rootCanon)) continue; // zip-slip guard
            File parent = out.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("cannot create " + parent);
            try (InputStream in = src.open(item.source);
                 OutputStream os = new BufferedOutputStream(new FileOutputStream(out), buf.length)) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    done += n;
                    if (progress != null && done - lastReport >= (1 << 20)) {
                        progress.update(done, total);
                        lastReport = done;
                    }
                }
            }
            copied++;
        }
        if (progress != null) progress.update(done, total);
        return copied;
    }

    static void deleteRecursive(File f) {
        File[] kids = java.nio.file.Files.isSymbolicLink(f.toPath()) ? null : f.listFiles(); // never follow links
        if (kids != null) for (File k : kids) deleteRecursive(k);
        f.delete();
    }
}
