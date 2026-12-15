package io.github.wszqkzqk.pvzportable;

// PVZU: the Wi-Fi drop. A small HTTP/1.1 server (no library) that runs only while the import screen shows its
// address. The computer's browser opens the page, and the page sends main.pak + properties/** (and maybe one mod
// archive) into a staging folder; POST /done hands the folder to the screen, which runs the smart import.
//
// Routes: GET / (the page), GET /status (JSON for the page), POST /begin?kind=game|mod&total=<bytes> (clears that
// kind's old files, sets the total for the percent), PUT /upload?path=<relative path> (body = the file),
// POST /done. Safety: only local-network clients (site-local, link-local, loopback); only whitelisted paths
// (main.pak, properties/**, mod/<name>.7z|.zip), never "..", absolute paths or exe/dll; a size cap; requests carrying
// another website's Origin are refused. Pure Java (no Android classes).

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

final class WifiDropServer implements Closeable {
    static final long DEFAULT_MAX_BYTES = 2L * 1024 * 1024 * 1024; // main.pak is ~100 MB; the mod .7z far less than 2 GB

    // states shown by GET /status; the screen sets importing/ask/done/error, the server waiting/receiving
    static final String WAITING = "waiting", RECEIVING = "receiving", IMPORTING = "importing", ASK = "ask",
        DONE = "done", ERROR = "error";

    interface Listener {
        /** Bytes received since the last POST /begin, out of its total (-1 when no total was given). Any thread. */
        void onReceived(long bytes, long total);
        /** POST /done: import the staging folder. Called on a server thread; return quickly (work elsewhere). */
        void onDone(File staging);
    }

    private static final int MAX_HEADER_BYTES = 16 * 1024;
    private static final int READ_TIMEOUT_MS = 30_000;

    private final File staging;
    private final long maxBytes;
    private final byte[] page;
    private final Listener listener;

    private ServerSocket server;
    private ExecutorService pool;
    private volatile boolean running;

    private final Object lock = new Object();
    private String state = WAITING;
    private String message = "";
    private long sessionTotal = -1;
    private long sessionReceived;
    private long reserved; // bytes promised to uploads in flight

    WifiDropServer(File staging, long maxBytes, byte[] page, Listener listener) {
        this.staging = staging;
        this.maxBytes = maxBytes;
        this.page = page;
        this.listener = listener;
    }

    /** Binds the first free port in [firstPort, lastPort] on every interface and starts serving. Returns the port. */
    int start(int firstPort, int lastPort) throws IOException {
        if (!staging.isDirectory() && !staging.mkdirs()) throw new IOException("cannot create " + staging);
        IOException last = null;
        for (int p = firstPort; p <= lastPort && server == null; p++) {
            ServerSocket s = new ServerSocket();
            try {
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(p), 16);
                server = s;
            } catch (IOException e) {
                s.close();
                last = e;
            }
        }
        if (server == null) throw last != null ? last : new IOException("no port to bind");
        running = true;
        pool = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "pvzu-wifidrop-conn");
            t.setDaemon(true);
            return t;
        });
        Thread accept = new Thread(this::acceptLoop, "pvzu-wifidrop");
        accept.setDaemon(true);
        accept.start();
        return server.getLocalPort();
    }

    int port() { return server == null ? -1 : server.getLocalPort(); }

    /** The screen's side of GET /status (importing, ask, done, error, or back to waiting). */
    void setStatus(String newState, String newMessage) {
        synchronized (lock) {
            state = newState;
            message = newMessage == null ? "" : newMessage;
        }
    }

    @Override public void close() {
        running = false;
        if (server != null) try { server.close(); } catch (IOException ignored) { }
        if (pool != null) pool.shutdownNow();
    }

    /** Local network only: site-local (10/8, 172.16/12, 192.168/16), link-local and loopback. */
    static boolean allowedClient(InetAddress a) {
        if (a == null) return false;
        return a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress();
    }

    /**
     * Where an upload may go in the staging folder, or null: "main.pak", "properties/..." (any case, stored
     * lowercase; no exe/dll), or "mod/<name>.7z|.zip". No "..", ".", empty parts, absolute paths or odd characters.
     */
    static String stagingPath(String requested) {
        if (requested == null || requested.isEmpty() || requested.length() > 1024) return null;
        String[] parts = requested.replace('\\', '/').split("/", -1);
        for (String p : parts) {
            if (p.isEmpty() || p.equals(".") || p.equals("..") || p.length() > 255) return null;
            for (int i = 0; i < p.length(); i++) {
                char c = p.charAt(i);
                if (c < 0x20 || c == 0x7F || ":*?\"<>|".indexOf(c) >= 0) return null;
            }
        }
        String first = parts[0];
        String last = parts[parts.length - 1];
        String ext = last.lastIndexOf('.') < 0 ? "" : last.substring(last.lastIndexOf('.')).toLowerCase(Locale.ROOT);
        if (parts.length == 1 && first.equalsIgnoreCase(GameFilesScan.MAIN_PAK)) return GameFilesScan.MAIN_PAK;
        if (parts.length >= 2 && first.equalsIgnoreCase(GameFilesScan.PROPERTIES)) {
            if (UnnamedImport.BANNED_EXTS.contains(ext)) return null;
            StringBuilder out = new StringBuilder(GameFilesScan.PROPERTIES);
            for (int i = 1; i < parts.length; i++) out.append('/').append(parts[i]);
            return out.toString();
        }
        if (parts.length == 2 && first.equalsIgnoreCase("mod") && (ext.equals(".7z") || ext.equals(".zip"))) {
            return "mod/" + last;
        }
        return null;
    }

    // ---- connections ----

    private void acceptLoop() {
        while (running) {
            Socket c;
            try {
                c = server.accept();
            } catch (IOException e) {
                if (!running) return;
                continue;
            }
            if (!allowedClient(c.getInetAddress())) {
                closeQuietly(c);
                continue;
            }
            try {
                pool.execute(() -> handle(c));
            } catch (RejectedExecutionException e) {
                closeQuietly(c);
            }
        }
    }

    private static final class Request {
        String method, path;
        final Map<String, String> query = new HashMap<>();
        final Map<String, String> headers = new HashMap<>();
        long contentLength = -1;
    }

    private static final class HttpError extends Exception {
        final int code;
        HttpError(int code, String msg) { super(msg); this.code = code; }
    }

    private void handle(Socket s) {
        try {
            s.setSoTimeout(READ_TIMEOUT_MS);
            InputStream in = new BufferedInputStream(s.getInputStream(), 64 * 1024);
            OutputStream out = new BufferedOutputStream(s.getOutputStream(), 16 * 1024);
            Request r;
            try {
                r = readRequest(in);
            } catch (HttpError e) {
                respondError(out, e.code, e.getMessage());
                linger(s, in, 0);
                return;
            }
            long unread = Math.max(0, r.contentLength);
            try {
                checkOrigin(r);
                unread = route(r, in, out, s);
            } catch (HttpError e) {
                respondError(out, e.code, e.getMessage());
            }
            linger(s, in, unread);
        } catch (IOException ignored) {
            // the browser went away; the page shows its own error
        } finally {
            closeQuietly(s);
        }
    }

    /** Returns the body bytes left unread. */
    private long route(Request r, InputStream in, OutputStream out, Socket s) throws IOException, HttpError {
        String p = r.path;
        if (p.equals("/") || p.equals("/index.html")) {
            requireMethod(r, "GET");
            respond(out, 200, "text/html; charset=utf-8", page);
            return Math.max(0, r.contentLength);
        }
        if (p.equals("/status")) {
            requireMethod(r, "GET");
            respondJson(out, 200, statusJson());
            return Math.max(0, r.contentLength);
        }
        if (p.equals("/upload")) {
            requireMethod(r, "PUT");
            upload(r, in, out);
            return 0;
        }
        if (p.equals("/begin")) {
            requireMethod(r, "POST");
            begin(r);
            respondJson(out, 200, statusJson());
            return Math.max(0, r.contentLength);
        }
        if (p.equals("/done")) {
            requireMethod(r, "POST");
            synchronized (lock) {
                if (isBusy()) throw new HttpError(409, "the phone is busy");
                state = IMPORTING;
                message = "";
            }
            if (listener != null) listener.onDone(staging);
            else setStatus(DONE, "");
            respondJson(out, 200, statusJson());
            return Math.max(0, r.contentLength);
        }
        throw new HttpError(404, "not found");
    }

    private static void requireMethod(Request r, String m) throws HttpError {
        if (!r.method.equals(m)) throw new HttpError(405, "use " + m);
    }

    /**
     * A request from a page of another website (its Origin is not this server) is refused, and so is any request
     * addressed to a name instead of an IP address: the phone is only ever opened by its address, and a name means
     * DNS rebinding (a website pointing its own name at the phone, which would pass the Origin check).
     */
    private static void checkOrigin(Request r) throws HttpError {
        String host = r.headers.get("host");
        if (!hostIsAddress(host)) throw new HttpError(403, "other website");
        String origin = r.headers.get("origin");
        if (origin == null) return;
        if (!origin.equalsIgnoreCase("http://" + host)) throw new HttpError(403, "other website");
    }

    /** "192.168.1.23:8080", "[fe80::1%wlan0]:8080", "localhost:8080" (port optional); never a domain name. */
    static boolean hostIsAddress(String host) {
        if (host == null || host.isEmpty() || host.length() > 100) return false;
        String h = host;
        if (h.startsWith("[")) {
            int end = h.indexOf(']');
            if (end < 0) return false;
            String rest = h.substring(end + 1);
            if (!rest.isEmpty() && !rest.matches(":[0-9]{1,5}")) return false;
            return h.substring(1, end).matches("[0-9A-Fa-f:.]+(%[0-9A-Za-z_.-]+)?");
        }
        int colon = h.indexOf(':');
        if (colon >= 0) {
            if (!h.substring(colon + 1).matches("[0-9]{1,5}")) return false;
            h = h.substring(0, colon);
        }
        if (h.equalsIgnoreCase("localhost")) return true;
        if (!h.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) return false;
        for (String part : h.split("\\.")) if (Integer.parseInt(part) > 255) return false;
        return true;
    }

    private boolean isBusy() { return IMPORTING.equals(state) || ASK.equals(state); }

    private void begin(Request r) throws HttpError {
        String kind = r.query.get("kind");
        long total;
        try {
            total = Long.parseLong(r.query.getOrDefault("total", "-1"));
        } catch (NumberFormatException e) {
            throw new HttpError(400, "bad total");
        }
        if (total > maxBytes) throw new HttpError(413, "too big");
        synchronized (lock) {
            if (isBusy()) throw new HttpError(409, "the phone is busy");
            if ("game".equals(kind)) {
                deleteAnyCase(staging, GameFilesScan.MAIN_PAK);
                deleteAnyCase(staging, GameFilesScan.PROPERTIES);
            } else if ("mod".equals(kind)) {
                CopyPlan.deleteRecursive(new File(staging, "mod"));
            } else {
                throw new HttpError(400, "kind must be game or mod");
            }
            state = RECEIVING;
            message = "";
            sessionTotal = total;
            sessionReceived = 0;
        }
        if (listener != null) listener.onReceived(0, total);
    }

    private void upload(Request r, InputStream in, OutputStream out) throws IOException, HttpError {
        String rel = stagingPath(r.query.get("path"));
        if (rel == null) throw new HttpError(400, "this file is not wanted");
        if (r.headers.containsKey("transfer-encoding") || r.contentLength < 0) throw new HttpError(411, "length required");
        File target = new File(staging, rel);
        if (!target.getCanonicalPath().startsWith(staging.getCanonicalPath() + File.separator)) {
            throw new HttpError(400, "this file is not wanted");
        }
        long len = r.contentLength;
        synchronized (lock) {
            if (isBusy()) throw new HttpError(409, "the phone is busy");
            if (stagedBytes(staging, target, rel.startsWith("mod/")) + reserved + len > maxBytes) {
                throw new HttpError(413, "too big");
            }
            reserved += len;
            if (!RECEIVING.equals(state)) {
                state = RECEIVING;
                message = "";
            }
        }
        File part = new File(target.getPath() + ".part");
        boolean ok = false;
        try {
            if ("100-continue".equalsIgnoreCase(r.headers.get("expect"))) {
                out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
            }
            File parent = part.getParentFile();
            if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("cannot create " + parent);
            byte[] buf = new byte[64 * 1024];
            long left = len;
            long sinceReport = 0;
            try (OutputStream os = new FileOutputStream(part)) {
                while (left > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n < 0) throw new IOException("upload cut off");
                    os.write(buf, 0, n);
                    left -= n;
                    sinceReport += n;
                    if (sinceReport >= 256 * 1024 || left == 0) {
                        report(sinceReport);
                        sinceReport = 0;
                    }
                }
            }
            if (len == 0) report(0);
            if (target.exists()) CopyPlan.deleteRecursive(target);
            if (!part.renameTo(target)) throw new IOException("cannot move " + part);
            if (rel.startsWith("mod/")) { // one mod archive: the newest one
                File[] others = target.getParentFile().listFiles();
                if (others != null) for (File o : others) if (!o.equals(target)) CopyPlan.deleteRecursive(o);
            }
            ok = true;
            respondJson(out, 200, "{\"ok\":true}");
        } finally {
            if (!ok) part.delete();
            synchronized (lock) { reserved -= len; }
        }
    }

    private void report(long newBytes) {
        long received, total;
        synchronized (lock) {
            sessionReceived += newBytes;
            received = sessionReceived;
            total = sessionTotal;
        }
        if (listener != null) listener.onReceived(received, total);
    }

    /** Bytes already in staging, leaving out the file being replaced, unfinished parts, and (for a mod) old mods. */
    private static long stagedBytes(File dir, File replaced, boolean skipMods) {
        long sum = 0;
        File[] kids = dir.listFiles();
        if (kids == null) return 0;
        for (File k : kids) {
            if (k.equals(replaced) || k.getName().endsWith(".part")) continue;
            if (skipMods && k.isDirectory() && k.getName().equals("mod")) continue;
            sum += k.isDirectory() ? stagedBytes(k, replaced, false) : k.length();
        }
        return sum;
    }

    private static void deleteAnyCase(File dir, String name) {
        String[] kids = dir.list();
        if (kids == null) return;
        for (String k : kids) if (k.equalsIgnoreCase(name)) CopyPlan.deleteRecursive(new File(dir, k));
    }

    String statusJson() {
        synchronized (lock) {
            long percent = sessionTotal > 0 ? Math.min(100, sessionReceived * 100 / sessionTotal) : -1;
            return "{\"state\":\"" + state + "\",\"message\":" + jsonString(message) + ",\"percent\":" + percent
                + ",\"maxBytes\":" + maxBytes + "}";
        }
    }

    static String jsonString(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20 || c == '<' || c == '>' || c == '&' || c == 0x2028 || c == 0x2029) {
                        b.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
            }
        }
        return b.append('"').toString();
    }

    // ---- HTTP plumbing ----

    private static Request readRequest(InputStream in) throws IOException, HttpError {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int matched = 0;
        while (matched < 4) {
            int c = in.read();
            if (c < 0) throw new IOException("closed");
            head.write(c);
            if (head.size() > MAX_HEADER_BYTES) throw new HttpError(431, "headers too large");
            matched = (c == (matched % 2 == 0 ? '\r' : '\n')) ? matched + 1 : (c == '\r' ? 1 : 0);
        }
        String[] lines = head.toString("ISO-8859-1").split("\r\n");
        String[] first = lines[0].split(" ");
        if (first.length != 3 || !first[2].startsWith("HTTP/1.")) throw new HttpError(400, "bad request line");
        Request r = new Request();
        r.method = first[0];
        String target = first[1];
        int q = target.indexOf('?');
        r.path = q < 0 ? target : target.substring(0, q);
        try {
            if (q >= 0) {
                for (String kv : target.substring(q + 1).split("&")) {
                    if (kv.isEmpty()) continue;
                    int eq = kv.indexOf('=');
                    String k = URLDecoder.decode(eq < 0 ? kv : kv.substring(0, eq), "UTF-8");
                    String v = eq < 0 ? "" : URLDecoder.decode(kv.substring(eq + 1), "UTF-8");
                    r.query.put(k, v);
                }
            }
        } catch (IllegalArgumentException e) {
            throw new HttpError(400, "bad query");
        }
        for (int i = 1; i < lines.length; i++) {
            int c = lines[i].indexOf(':');
            if (c <= 0) continue;
            r.headers.put(lines[i].substring(0, c).trim().toLowerCase(Locale.ROOT), lines[i].substring(c + 1).trim());
        }
        String cl = r.headers.get("content-length");
        if (cl != null) {
            try {
                r.contentLength = Long.parseLong(cl);
            } catch (NumberFormatException e) {
                throw new HttpError(400, "bad length");
            }
            if (r.contentLength < 0) throw new HttpError(400, "bad length");
        }
        return r;
    }

    private static void respondError(OutputStream out, int code, String msg) throws IOException {
        respondJson(out, code, "{\"ok\":false,\"error\":" + jsonString(msg == null ? "" : msg) + "}");
    }

    private static void respondJson(OutputStream out, int code, String json) throws IOException {
        respond(out, code, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
    }

    private static void respond(OutputStream out, int code, String type, byte[] body) throws IOException {
        String head = "HTTP/1.1 " + code + " " + reason(code) + "\r\n"
            + "Content-Type: " + type + "\r\n"
            + "Content-Length: " + body.length + "\r\n"
            + "Cache-Control: no-store\r\n"
            + "X-Content-Type-Options: nosniff\r\n"
            + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    private static String reason(int code) {
        switch (code) {
            case 200: return "OK";
            case 400: return "Bad Request";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 409: return "Conflict";
            case 411: return "Length Required";
            case 413: return "Payload Too Large";
            case 431: return "Request Header Fields Too Large";
            default: return "Error";
        }
    }

    /**
     * After an early answer the browser may still be sending the body. Closing with unread bytes makes TCP reset the
     * connection, and the browser could lose the answer; so finish sending, then read and drop a bounded amount.
     */
    private static void linger(Socket s, InputStream in, long unread) {
        try {
            s.shutdownOutput();
            if (unread <= 0) return;
            s.setSoTimeout(2000);
            long left = Math.min(unread, 4L * 1024 * 1024);
            byte[] buf = new byte[16 * 1024];
            while (left > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) break;
                left -= n;
            }
        } catch (IOException ignored) {
            // the browser closed first: fine
        }
    }

    private static void closeQuietly(Socket s) {
        try { s.close(); } catch (IOException ignored) { }
    }
}
