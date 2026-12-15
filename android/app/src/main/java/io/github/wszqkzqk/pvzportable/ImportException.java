package io.github.wszqkzqk.pvzportable;

// PVZU: an import failure with a plain reason; the screen turns the reason into words (strings.xml), never a trace.
// Pure Java (no Android classes).

import org.apache.commons.compress.PasswordRequiredException;

import java.io.EOFException;
import java.io.IOException;
import java.util.Locale;
import java.util.zip.ZipException;

final class ImportException extends IOException {
    enum Reason {
        NOTHING_FOUND,   // no game files (main.pak) and no Unnamed mod
        UNKNOWN_FORMAT,  // not a folder, .zip or .7z
        ENCRYPTED,       // needs a password
        UNSUPPORTED,     // a compression method or a size this phone cannot unpack
        DAMAGED,         // broken or cut-off archive
        NO_SPACE,        // the phone is full
        FAILED           // anything else (reading or writing failed)
    }

    final Reason reason;

    ImportException(Reason reason, String detail) {
        super(reason + ": " + detail);
        this.reason = reason;
    }

    private ImportException(Reason reason, Throwable cause) {
        super(reason + ": " + cause, cause);
        this.reason = reason;
    }

    static ImportException from(Throwable t) {
        if (t instanceof ImportException) return (ImportException) t;
        return new ImportException(reasonOf(t), t);
    }

    private static Reason reasonOf(Throwable t) {
        String msg = String.valueOf(t.getMessage()).toLowerCase(Locale.ROOT);
        String type = t.getClass().getSimpleName().toLowerCase(Locale.ROOT);
        if (t instanceof PasswordRequiredException || msg.contains("password") || msg.contains("encrypt")) {
            return Reason.ENCRYPTED;
        }
        if (msg.contains("enospc") || msg.contains("no space left")) return Reason.NO_SPACE;
        if (t instanceof OutOfMemoryError || type.contains("memorylimit") || msg.contains("unsupported")) {
            return Reason.UNSUPPORTED;
        }
        if (t instanceof ZipException || t instanceof EOFException || t instanceof RuntimeException
            || type.contains("corrupt") || msg.contains("corrupt") || msg.contains("crc") || msg.contains("checksum")
            || msg.contains("signature") || msg.contains("truncated") || msg.contains("unexpected end")) {
            return Reason.DAMAGED;
        }
        return Reason.FAILED;
    }
}
