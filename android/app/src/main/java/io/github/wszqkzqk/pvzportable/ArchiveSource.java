package io.github.wszqkzqk.pvzportable;

// PVZU: one view over a .zip, a .7z or a folder, so the smart import reads them all the same way.
// Pure Java (no Android classes): the JVM unit tests run it.

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

interface ArchiveSource extends Closeable {
    /** Every file (no folders), as the source names it ('/' or '\' between folders), in the source's own order. */
    List<String> names();

    /** The picked folder's own name for folder sources, else null (archives have no such name). */
    String rootName();

    /** The bytes of one file from {@link #names()}. Read files in names() order: solid 7z blocks stream fastest so. */
    InputStream open(String name) throws IOException;

    /** Size in bytes, or -1 when the source does not say. */
    long size(String name);
}
