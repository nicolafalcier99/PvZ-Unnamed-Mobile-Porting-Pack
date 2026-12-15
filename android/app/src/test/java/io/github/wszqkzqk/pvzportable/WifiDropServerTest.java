package io.github.wszqkzqk.pvzportable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** The Wi-Fi drop: a tiny HTTP server the computer's browser sends the game folder to. */
public class WifiDropServerTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private WifiDropServer server;
    private File staging;
    private int port;
    private final List<File> doneCalls = Collections.synchronizedList(new ArrayList<>());
    private final List<long[]> received = Collections.synchronizedList(new ArrayList<>());
    private volatile File importInto; // when set, /done runs the real smart import into this game folder

    private static final String PAGE = "<!DOCTYPE html><title>drop</title>";

    private void startServer(long maxBytes) throws IOException {
        staging = tmp.newFolder("staging");
        server = new WifiDropServer(staging, maxBytes, TestFiles.bytes(PAGE), new WifiDropServer.Listener() {
            @Override public void onReceived(long bytes, long total) { received.add(new long[]{bytes, total}); }
            @Override public void onDone(File dir) {
                doneCalls.add(dir);
                if (importInto == null) return;
                try (SmartImport s = SmartImport.scanStaging(dir)) {
                    s.install(importInto, null);
                    server.setStatus("done", "Done! Look at your phone.");
                } catch (IOException e) {
                    server.setStatus("error", "import failed");
                }
            }
        });
        int free = freePort();
        port = server.start(free, free + 19);
    }

    @After public void stop() {
        if (server != null) server.close();
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) { return s.getLocalPort(); }
    }

    // ---- a raw HTTP/1.1 client (HttpURLConnection drops headers like Origin) ----

    static final class Resp {
        int code;
        String body;
        Map<String, String> headers = new LinkedHashMap<>();
    }

    private Resp http(String method, String target, byte[] body, String... headers) throws IOException {
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
            s.setSoTimeout(10000);
            boolean ownHost = false;
            for (String x : headers) ownHost |= x.regionMatches(true, 0, "Host:", 0, 5);
            StringBuilder h = new StringBuilder(method + " " + target + " HTTP/1.1\r\n");
            if (!ownHost) h.append("Host: 127.0.0.1:").append(port).append("\r\n");
            for (String x : headers) h.append(x).append("\r\n");
            if (body != null) h.append("Content-Length: ").append(body.length).append("\r\n");
            h.append("Connection: close\r\n\r\n");
            OutputStream out = s.getOutputStream();
            out.write(h.toString().getBytes(StandardCharsets.ISO_8859_1));
            if (body != null) out.write(body);
            out.flush();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            InputStream in = s.getInputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) all.write(buf, 0, n);
            String text = new String(all.toByteArray(), StandardCharsets.UTF_8);
            int split = text.indexOf("\r\n\r\n");
            Resp r = new Resp();
            String[] lines = text.substring(0, split).split("\r\n");
            r.code = Integer.parseInt(lines[0].split(" ")[1]);
            for (int i = 1; i < lines.length; i++) {
                int c = lines[i].indexOf(':');
                r.headers.put(lines[i].substring(0, c).trim().toLowerCase(), lines[i].substring(c + 1).trim());
            }
            r.body = text.substring(split + 4);
            return r;
        }
    }

    private Resp put(String path, String content) throws IOException {
        return http("PUT", "/upload?path=" + URLEncoder.encode(path, "UTF-8"), TestFiles.bytes(content));
    }

    // ---- tests ----

    @Test public void start_takesTheNextFreePort() throws Exception {
        staging = tmp.newFolder("s2");
        try (ServerSocket busy = new ServerSocket(0)) {
            int taken = busy.getLocalPort();
            server = new WifiDropServer(staging, 1000, TestFiles.bytes(PAGE), null);
            int got = server.start(taken, taken + 19);
            assertTrue("port " + got + " after busy " + taken, got > taken && got <= taken + 19);
            assertEquals(got, server.port());
        }
    }

    @Test public void root_servesThePage() throws Exception {
        startServer(1 << 20);
        Resp r = http("GET", "/", null);
        assertEquals(200, r.code);
        assertTrue(r.headers.get("content-type"), r.headers.get("content-type").startsWith("text/html"));
        assertEquals(PAGE, r.body);
        assertEquals(404, http("GET", "/nothing-here", null).code);
    }

    @Test public void status_isJsonAndStartsWaiting() throws Exception {
        startServer(1 << 20);
        Resp r = http("GET", "/status", null);
        assertEquals(200, r.code);
        assertTrue(r.headers.get("content-type").startsWith("application/json"));
        assertTrue(r.body, r.body.contains("\"state\":\"waiting\""));
        server.setStatus("error", "Say \"hi\"\nnow");
        String body = http("GET", "/status", null).body;
        assertTrue(body, body.contains("\"state\":\"error\""));
        assertTrue(body, body.contains("\"message\":\"Say \\\"hi\\\"\\nnow\""));
    }

    @Test public void gameFiles_areStagedWithLowercaseProperties() throws Exception {
        startServer(1 << 20);
        assertEquals(200, put("main.pak", "PAK").code);
        assertEquals(200, put("properties/resources.xml", "<r/>").code);
        assertEquals(200, put("Properties/Default.xml", "<d/>").code);
        assertEquals(200, put("properties/sub dir/x+y.txt", "plus").code);
        assertEquals(new TreeSet<>(Arrays.asList("main.pak", "properties/Default.xml", "properties/resources.xml",
                                                 "properties/sub dir/x+y.txt")), TestFiles.tree(staging));
        assertEquals(Arrays.asList("main.pak", "properties"), TestFiles.listNames(staging));
        assertEquals("PAK", TestFiles.read(new File(staging, "main.pak")));
    }

    @Test public void badPaths_areRejected() throws Exception {
        startServer(1 << 20);
        for (String bad : new String[]{"../evil.txt", "properties/../../evil.txt", "/etc/evil", "evil.txt",
                "properties/x.exe", "properties/lib.dll", "mod/x.exe", "mod/a/b.7z", "C:/evil.txt", "properties/",
                "main.pak/x", "properties//x.xml", "mod/../main.pak", ""}) {
            assertEquals("path " + bad, 400, put(bad, "X").code);
        }
        assertEquals(400, http("PUT", "/upload", TestFiles.bytes("X")).code);
        assertEquals(new TreeSet<String>(), TestFiles.tree(staging));
        assertEquals(Arrays.asList("staging"), TestFiles.listNames(staging.getParentFile()));
    }

    @Test public void stagingPath_rules() {
        assertEquals("main.pak", WifiDropServer.stagingPath("main.pak"));
        assertEquals("main.pak", WifiDropServer.stagingPath("Main.PAK"));
        assertEquals("properties/a/b.xml", WifiDropServer.stagingPath("Properties/a/b.xml"));
        assertEquals("properties/a/b.xml", WifiDropServer.stagingPath("properties\\a\\b.xml"));
        assertEquals("mod/[1.3beta2].7z", WifiDropServer.stagingPath("mod/[1.3beta2].7z"));
        assertEquals("mod/Unnamed.ZIP", WifiDropServer.stagingPath("mod/Unnamed.ZIP"));
        assertNull(WifiDropServer.stagingPath("mod/x.rar"));
        assertNull(WifiDropServer.stagingPath("properties/a\u0000b.xml"));
        assertNull(WifiDropServer.stagingPath("properties/a?.xml"));
        assertNull(WifiDropServer.stagingPath(null));
    }

    @Test public void modArchive_onlyTheLastOneIsKept() throws Exception {
        startServer(1 << 20);
        assertEquals(200, put("mod/[1.3beta2].7z", "7z one").code);
        assertEquals(200, put("mod/other.zip", "zip two").code);
        assertEquals(new TreeSet<>(Arrays.asList("mod/other.zip")), TestFiles.tree(staging));
    }

    @Test public void sizeCap_rejectsWhatDoesNotFit() throws Exception {
        startServer(1000);
        assertEquals(200, put("main.pak", new String(new char[600]).replace('\0', 'p')).code);
        assertEquals(413, put("properties/a.xml", new String(new char[600]).replace('\0', 'a')).code);
        assertEquals(new TreeSet<>(Arrays.asList("main.pak")), TestFiles.tree(staging));
        // sending the same path again replaces it, so it fits
        assertEquals(200, put("main.pak", new String(new char[900]).replace('\0', 'q')).code);
        assertEquals(413, http("POST", "/begin?kind=game&total=2000", new byte[0]).code);
    }

    @Test public void begin_clearsTheOldFilesOfThatKind_andProgressIsReported() throws Exception {
        startServer(1 << 20);
        put("main.pak", "OLD");
        put("properties/old.xml", "old");
        put("mod/m.7z", "7z");
        assertEquals(200, http("POST", "/begin?kind=game&total=10", new byte[0]).code);
        assertEquals(new TreeSet<>(Arrays.asList("mod/m.7z")), TestFiles.tree(staging));
        assertEquals(200, put("main.pak", "0123456789").code);
        long[] last = received.get(received.size() - 1);
        assertEquals(10, last[0]);
        assertEquals(10, last[1]);
        String status = http("GET", "/status", null).body;
        assertTrue(status, status.contains("\"state\":\"receiving\""));
        assertTrue(status, status.contains("\"percent\":100"));
    }

    @Test public void done_runsTheImport() throws Exception {
        startServer(1 << 20);
        File game = tmp.newFolder("game");
        importInto = game;
        put("main.pak", "PAK");
        put("Properties/resources.xml", "<r/>");
        put("PlantsVsZombies.exe", "MZ"); // rejected, never staged
        Resp r = http("POST", "/done", new byte[0]);
        assertEquals(200, r.code);
        assertEquals(1, doneCalls.size());
        assertEquals(new TreeSet<>(Arrays.asList("main.pak", "properties/resources.xml")), TestFiles.tree(game));
        assertTrue(GameFilesScan.present(game));
        String status = http("GET", "/status", null).body;
        assertTrue(status, status.contains("\"state\":\"done\""));
    }

    @Test public void uploadsWhileImporting_areRefused() throws Exception {
        startServer(1 << 20);
        server.setStatus("importing", "Adding the files on the phone");
        assertEquals(409, put("main.pak", "PAK").code);
        assertFalse(new File(staging, "main.pak").exists());
    }

    @Test public void otherWebsites_cannotSend() throws Exception {
        startServer(1 << 20);
        Resp r = http("PUT", "/upload?path=main.pak", TestFiles.bytes("PAK"), "Origin: http://evil.example");
        assertEquals(403, r.code);
        assertFalse(new File(staging, "main.pak").exists());
        Resp ok = http("PUT", "/upload?path=main.pak", TestFiles.bytes("PAK"), "Origin: http://127.0.0.1:" + port);
        assertEquals(200, ok.code);
    }

    // DNS rebinding: a website whose name now points at the phone sends Host and Origin with its own name, so the
    // Origin check alone passes. The phone is only ever reached by its IP address, so any name is refused.
    @Test public void onlyIpAddressesAsHost() throws Exception {
        startServer(1 << 20);
        Resp r = http("PUT", "/upload?path=main.pak", TestFiles.bytes("PAK"),
            "Host: evil.example:" + port, "Origin: http://evil.example:" + port);
        assertEquals(403, r.code);
        assertFalse(new File(staging, "main.pak").exists());
        assertEquals(403, http("GET", "/status", null, "Host: evil.example:" + port).code);
        assertEquals(403, http("GET", "/", null, "Host: 192.168.1.5.evil.example").code);
        assertEquals(200, http("GET", "/status", null, "Host: 192.168.1.23:" + port).code);
        assertEquals(200, http("GET", "/status", null, "Host: localhost:" + port).code);
        assertEquals(200, http("GET", "/status", null, "Host: [::1]:" + port).code);
        assertEquals(200, http("GET", "/status", null, "Host: [fe80::1%wlan0]:" + port).code);
    }

    @Test public void onlyLocalNetworkClients() throws Exception {
        for (String ok : new String[]{"127.0.0.1", "192.168.1.5", "10.0.0.2", "172.16.4.4", "169.254.3.3", "::1", "fe80::1"}) {
            assertTrue(ok, WifiDropServer.allowedClient(InetAddress.getByName(ok)));
        }
        for (String no : new String[]{"8.8.8.8", "100.64.0.1", "172.32.0.1", "2001:db8::1"}) {
            assertFalse(no, WifiDropServer.allowedClient(InetAddress.getByName(no)));
        }
    }
}
