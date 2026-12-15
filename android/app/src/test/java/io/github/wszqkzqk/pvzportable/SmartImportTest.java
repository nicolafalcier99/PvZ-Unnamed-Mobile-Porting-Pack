package io.github.wszqkzqk.pvzportable;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.apache.commons.compress.PasswordRequiredException;
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.compress.archivers.sevenz.SevenZMethod;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.zip.ZipException;

/** The one smart import (picker and Wi-Fi drop): real .zip, .7z and folders built in the test. */
public class SmartImportTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static Map<String, String> entries(String... nameContent) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < nameContent.length; i += 2) m.put(nameContent[i], nameContent[i + 1]);
        return m;
    }

    private static TreeSet<String> set(String... s) { return new TreeSet<>(Arrays.asList(s)); }

    private static ImportException.Reason reasonOf(File f) {
        try (SmartImport s = SmartImport.scanFile(f)) {
            fail("expected an ImportException, found game=" + s.hasGame() + " mod=" + s.hasMod());
            return null;
        } catch (ImportException e) {
            return e.reason;
        }
    }

    @Test public void zipWithGameFolder_installsOnlyGameFiles() throws Exception {
        File zip = TestFiles.zip(tmp.newFile("pvz.zip"), StandardCharsets.UTF_8, entries(
            "Plants vs. Zombies/main.pak", "PAK",
            "Plants vs. Zombies/Properties/resources.xml", "<res/>",
            "Plants vs. Zombies/PlantsVsZombies.exe", "MZ"));
        File game = tmp.newFolder("game");
        try (SmartImport s = SmartImport.scanFile(zip)) {
            assertTrue(s.hasGame());
            assertFalse(s.hasMod());
            SmartImport.Result r = s.install(game, null);
            assertTrue(r.game);
            assertFalse(r.mod);
        }
        assertEquals(set("main.pak", "properties/resources.xml"), TestFiles.tree(game));
        assertEquals(Arrays.asList("main.pak", "properties"), TestFiles.listNames(game));
        assertEquals("PAK", TestFiles.read(new File(game, "main.pak")));
    }

    @Test public void sevenZWithGameFiles_installsGame() throws Exception {
        File z = TestFiles.sevenZ(tmp.newFile("pvz.7z"), entries(
            "main.pak", "PAK7",
            "properties/resources.xml", "<res/>",
            "properties/empty.txt", "",
            "bass.dll", "MZ"));
        File game = tmp.newFolder("game");
        try (SmartImport s = SmartImport.scanFile(z)) {
            assertTrue(s.hasGame());
            s.install(game, null);
        }
        assertEquals(set("main.pak", "properties/empty.txt", "properties/resources.xml"), TestFiles.tree(game));
        assertEquals("PAK7", TestFiles.read(new File(game, "main.pak")));
        assertEquals("", TestFiles.read(new File(game, "properties/empty.txt")));
    }

    @Test public void sevenZMod_otherVersion_isAskedAndInstalled() throws Exception {
        File z = TestFiles.sevenZ(tmp.newFile("mod.7z"), entries(
            "[1.3beta5]/images/a.png", "A",
            "[1.3beta5]/sounds/s.ogg", "S",
            "[1.3beta5]/Game.exe", "MZ",
            "[1.3beta5]/lib/x.dll", "MZ"));
        File game = tmp.newFolder("game");
        try (SmartImport s = SmartImport.scanFile(z)) {
            assertTrue(s.hasMod());
            assertFalse(s.hasGame());
            assertEquals("1.3beta5", s.modVersionToConfirm());
            SmartImport.Result r = s.install(game, null);
            assertTrue(r.mod);
            assertEquals(2, r.modFiles);
        }
        assertEquals(set("mods/unnamed/assets/images/a.png", "mods/unnamed/assets/import-manifest.json",
                         "mods/unnamed/assets/sounds/s.ogg"), TestFiles.tree(game));
    }

    @Test public void zipMod_gbkNames_expectedVersion() throws Exception {
        File zip = TestFiles.zip(tmp.newFile("mod.zip"), Charset.forName("GBK"), entries(
            "[1.3beta2]/images/僵尸.png", "Z",
            "[1.3beta2]/植物大战僵尸.exe", "MZ"));
        File game = tmp.newFolder("game");
        try (SmartImport s = SmartImport.scanFile(zip)) {
            assertTrue(s.hasMod());
            assertNull(s.modVersionToConfirm());
            s.install(game, null);
        }
        assertEquals("Z", TestFiles.read(new File(UnnamedImport.assetsDir(game), "images/僵尸.png")));
    }

    @Test public void bracketedModFolder_withMainPak_isTheMod() throws Exception {
        File z = TestFiles.sevenZ(tmp.newFile("mod.7z"), entries(
            "[1.3beta2]/main.pak", "MODPAK",
            "[1.3beta2]/properties/x.xml", "<x/>",
            "[1.3beta2]/images/a.png", "A"));
        try (SmartImport s = SmartImport.scanFile(z)) {
            assertTrue(s.hasMod());
            assertFalse(s.hasGame());
        }
    }

    @Test public void neither_isNothingFound() throws Exception {
        File zip = TestFiles.zip(tmp.newFile("photos.zip"), StandardCharsets.UTF_8, entries(
            "holiday/beach.jpg", "J", "notes.txt", "N"));
        assertEquals(ImportException.Reason.NOTHING_FOUND, reasonOf(zip));
    }

    @Test public void otherFileType_isUnknownFormat() throws Exception {
        File f = tmp.newFile("song.mp3");
        Files.write(f.toPath(), TestFiles.bytes("ID3 not an archive"));
        assertEquals(ImportException.Reason.UNKNOWN_FORMAT, reasonOf(f));
    }

    @Test public void folderWithGameFiles_isImported() throws Exception {
        File picked = tmp.newFolder("steamapps-common");
        TestFiles.write(picked, "Plants Vs Zombies/main.pak", "PAK");
        TestFiles.write(picked, "Plants Vs Zombies/properties/default.xml", "<d/>");
        File game = tmp.newFolder("game");
        try (SmartImport s = SmartImport.scanFile(picked)) {
            assertTrue(s.hasGame());
            s.install(game, null);
        }
        assertEquals(set("main.pak", "properties/default.xml"), TestFiles.tree(game));
    }

    @Test public void skippedSevenZEntries_areNeverDecoded() throws Exception {
        String marker = "EXE-BLOCK-THAT-MUST-NEVER-BE-READ-0123456789";
        File z = TestFiles.sevenZ(tmp.newFile("mod.7z"), entries(
            "[1.3beta2]/images/a.png", "A",
            "[1.3beta2]/Game.exe", marker,
            "[1.3beta2]/reanim/z.reanim", "R"), SevenZMethod.COPY);
        // break the exe's bytes: any read of that entry now fails its CRC check
        byte[] all = Files.readAllBytes(z.toPath());
        int at = indexOf(all, TestFiles.bytes(marker));
        assertTrue("marker not found", at >= 0);
        all[at] ^= 0x55;
        Files.write(z.toPath(), all);
        assertTrue("the broken entry must fail when read", readFails(z, "[1.3beta2]/Game.exe"));

        File game = tmp.newFolder("game");
        try (SmartImport s = SmartImport.scanFile(z)) {
            assertEquals(2, s.install(game, null).modFiles);
        }
        assertEquals("A", TestFiles.read(new File(UnnamedImport.assetsDir(game), "images/a.png")));
        assertEquals("R", TestFiles.read(new File(UnnamedImport.assetsDir(game), "reanim/z.reanim")));
    }

    @Test public void staging_gameFilesAndModArchive_bothInstalled() throws Exception {
        File staging = tmp.newFolder("staging");
        TestFiles.write(staging, "main.pak", "PAK");
        TestFiles.write(staging, "properties/resources.xml", "<res/>");
        new File(staging, "mod").mkdirs();
        TestFiles.sevenZ(new File(staging, "mod/[1.3beta2].7z"), entries("[1.3beta2]/images/a.png", "A"));
        File game = tmp.newFolder("game");
        try (SmartImport s = SmartImport.scanStaging(staging)) {
            assertTrue(s.hasGame());
            assertTrue(s.hasMod());
            SmartImport.Result r = s.install(game, null);
            assertTrue(r.game && r.mod);
        }
        assertEquals(set("main.pak", "mods/unnamed/assets/images/a.png", "mods/unnamed/assets/import-manifest.json",
                         "properties/resources.xml"), TestFiles.tree(game));
    }

    @Test public void dropMod_afterNoToTheVersionQuestion_installsOnlyTheGame() throws Exception {
        File staging = tmp.newFolder("staging");
        TestFiles.write(staging, "main.pak", "PAK");
        TestFiles.write(staging, "properties/resources.xml", "<res/>");
        new File(staging, "mod").mkdirs();
        TestFiles.sevenZ(new File(staging, "mod/[1.3beta5].7z"), entries("[1.3beta5]/images/a.png", "A"));
        File game = tmp.newFolder("game");
        try (SmartImport s = SmartImport.scanStaging(staging)) {
            assertEquals("1.3beta5", s.modVersionToConfirm());
            s.dropMod();
            assertFalse(s.hasMod());
            assertNull(s.modVersionToConfirm());
            SmartImport.Result r = s.install(game, null);
            assertTrue(r.game);
            assertFalse(r.mod);
        }
        assertEquals(set("main.pak", "properties/resources.xml"), TestFiles.tree(game));
    }

    @Test public void staging_onlyMod() throws Exception {
        File staging = tmp.newFolder("staging");
        new File(staging, "mod").mkdirs();
        TestFiles.zip(new File(staging, "mod/mod.zip"), StandardCharsets.UTF_8, entries("[1.3beta2]/images/a.png", "A"));
        try (SmartImport s = SmartImport.scanStaging(staging)) {
            assertFalse(s.hasGame());
            assertTrue(s.hasMod());
        }
    }

    @Test public void staging_empty_isNothingFound() throws Exception {
        File staging = tmp.newFolder("staging");
        try (SmartImport s = SmartImport.scanStaging(staging)) {
            fail("nothing should be found");
        } catch (ImportException e) {
            assertEquals(ImportException.Reason.NOTHING_FOUND, e.reason);
        }
    }

    @Test public void progress_reachesTheTotal() throws Exception {
        File src = tmp.newFolder("src");
        TestFiles.write(src, "main.pak", "0123456789");
        TestFiles.write(src, "properties/a.xml", "abcde");
        long[] last = {-1, -1};
        try (SmartImport s = SmartImport.scanFile(src)) {
            s.install(tmp.newFolder("game"), (done, total) -> { last[0] = done; last[1] = total; });
        }
        assertArrayEquals(new long[]{15, 15}, last);
    }

    @Test public void errors_areMappedToPlainReasons() {
        assertEquals(ImportException.Reason.ENCRYPTED,
            ImportException.from(new PasswordRequiredException("mod.7z")).reason);
        assertEquals(ImportException.Reason.UNSUPPORTED,
            ImportException.from(new IOException("Unsupported compression method [3, 3, 1, 27] used in entry a.exe")).reason);
        assertEquals(ImportException.Reason.NO_SPACE,
            ImportException.from(new IOException("write failed: ENOSPC (No space left on device)")).reason);
        assertEquals(ImportException.Reason.DAMAGED, ImportException.from(new ZipException("invalid END header")).reason);
        assertEquals(ImportException.Reason.DAMAGED, ImportException.from(new EOFException()).reason);
        assertEquals(ImportException.Reason.UNSUPPORTED, ImportException.from(new OutOfMemoryError("dictionary")).reason);
        assertEquals(ImportException.Reason.FAILED, ImportException.from(new IOException("Permission denied")).reason);
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }

    private static boolean readFails(File z, String name) throws IOException {
        try (SevenZFile f = SevenZFile.builder().setFile(z).get()) {
            for (SevenZArchiveEntry e : f.getEntries()) {
                if (!name.equals(e.getName())) continue;
                try (InputStream in = f.getInputStream(e)) {
                    TestFiles.read(in);
                    return false;
                } catch (IOException expected) {
                    return true;
                }
            }
        }
        throw new AssertionError("entry not found: " + name);
    }
}
