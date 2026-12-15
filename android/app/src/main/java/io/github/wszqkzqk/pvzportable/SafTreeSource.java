package io.github.wszqkzqk.pvzportable;

// PVZU: a folder picked with the system folder picker (SAF tree) as an ArchiveSource, for "Pick a folder instead" and
// "Restore from a folder". One query per folder (DocumentFile would query once per file); depth and file count are
// capped so a huge folder (e.g. all of Download) cannot run for ever.

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import androidx.documentfile.provider.DocumentFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class SafTreeSource implements ArchiveSource {
    private static final int MAX_DEPTH = 8;
    private static final int MAX_FILES = 50_000;

    private final ContentResolver resolver;
    private final String rootName;
    private final Map<String, Uri> files = new LinkedHashMap<>();
    private final Map<String, Long> sizes = new LinkedHashMap<>();

    SafTreeSource(Context ctx, Uri treeUri) throws IOException {
        resolver = ctx.getContentResolver();
        DocumentFile root = DocumentFile.fromTreeUri(ctx, treeUri);
        if (root == null) throw new IOException("cannot open the folder");
        rootName = root.getName();
        try {
            walk(treeUri, DocumentsContract.getTreeDocumentId(treeUri), "", 0);
        } catch (RuntimeException e) {
            throw new IOException("cannot read the folder", e);
        }
    }

    private void walk(Uri tree, String docId, String prefix, int depth) {
        if (depth > MAX_DEPTH || files.size() >= MAX_FILES) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        List<String[]> dirs = new ArrayList<>();
        String[] cols = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE};
        try (Cursor c = resolver.query(children, cols, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext() && files.size() < MAX_FILES) {
                String id = c.getString(0);
                String name = c.getString(1);
                if (id == null || name == null || name.contains("/")) continue;
                if (Document.MIME_TYPE_DIR.equals(c.getString(2))) {
                    dirs.add(new String[]{id, name});
                } else {
                    String rel = prefix + name;
                    files.put(rel, DocumentsContract.buildDocumentUriUsingTree(tree, id));
                    sizes.put(rel, c.isNull(3) ? -1L : c.getLong(3));
                }
            }
        }
        for (String[] d : dirs) walk(tree, d[0], prefix + d[1] + "/", depth + 1);
    }

    @Override public List<String> names() { return new ArrayList<>(files.keySet()); }
    @Override public String rootName() { return rootName; }

    @Override public long size(String name) {
        Long s = sizes.get(name);
        return s == null ? -1 : s;
    }

    @Override public InputStream open(String name) throws IOException {
        Uri u = files.get(name);
        InputStream in = u == null ? null : resolver.openInputStream(u);
        if (in == null) throw new IOException("cannot read " + name);
        return in;
    }

    @Override public void close() {}
}
