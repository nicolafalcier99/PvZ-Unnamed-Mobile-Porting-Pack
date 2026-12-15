package io.github.wszqkzqk.pvzportable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;
import java.util.TreeSet;

public class UnnamedImportTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static TreeSet<String> dests(UnnamedImport.ModPlan m) {
        TreeSet<String> out = new TreeSet<>();
        for (CopyPlan.Item i : m.plan.items) out.add(i.dest);
        return out;
    }

    private static TreeSet<String> set(String... s) { return new TreeSet<>(Arrays.asList(s)); }

    // The copy rules shared with tools/pvzu_import_unnamed.py (unchanged by the 7z work).
    @Test public void targetFor_keepsOnlyAssetFoldersAndTopMusic() {
        String top = "[1.3beta2]";
        assertEquals("images/a.png", UnnamedImport.targetFor("[1.3beta2]/images/a.png", top));
        assertEquals("Reanim/b.reanim", UnnamedImport.targetFor("[1.3beta2]\\Reanim\\b.reanim", top));
        assertEquals("music.mp3", UnnamedImport.targetFor("[1.3beta2]/music.mp3", top));
        assertNull(UnnamedImport.targetFor("[1.3beta2]/PlantsVsZombies.exe", top));
        assertNull(UnnamedImport.targetFor("[1.3beta2]/bass.dll", top));
        assertNull(UnnamedImport.targetFor("[1.3beta2]/images/run.js", top));
        assertNull(UnnamedImport.targetFor("[1.3beta2]/readme.txt", top));
        assertNull(UnnamedImport.targetFor("[1.3beta2]/other/x.png", top));
        assertNull(UnnamedImport.targetFor("[1.3beta2]/images/../../x.png", top));
        assertNull(UnnamedImport.targetFor("elsewhere/images/x.png", top));
    }

    @Test public void versionOf_readsTheBracketedTopFolder() {
        assertEquals("1.3beta2", UnnamedImport.versionOf("[1.3beta2]"));
        assertEquals("1.3beta5", UnnamedImport.versionOf("[1.3beta5]"));
        assertNull(UnnamedImport.versionOf("Unnamed"));
        assertNull(UnnamedImport.versionOf("[]"));
    }

    @Test public void find_expectedVersion_asksNothing() {
        UnnamedImport.ModPlan m = UnnamedImport.find(Arrays.asList(
            "[1.3beta2]/images/a.png", "[1.3beta2]/PvZ.exe", "readme.txt"), null);
        assertNotNull(m);
        assertEquals("[1.3beta2]", m.top);
        assertEquals("1.3beta2", m.version);
        assertFalse(m.needsVersionQuestion());
        assertEquals(set("images/a.png"), dests(m));
    }

    @Test public void find_otherVersion_asks() {
        UnnamedImport.ModPlan m = UnnamedImport.find(Arrays.asList(
            "[1.3beta5]/images/a.png", "[1.3beta5]/sounds/s.ogg"), null);
        assertNotNull(m);
        assertEquals("1.3beta5", m.version);
        assertTrue(m.needsVersionQuestion());
        assertEquals(set("images/a.png", "sounds/s.ogg"), dests(m));
    }

    @Test public void find_unbracketedTop_isAModWithoutVersion() {
        UnnamedImport.ModPlan m = UnnamedImport.find(Arrays.asList("Unnamed/images/a.png"), null);
        assertNotNull(m);
        assertNull(m.version);
        assertFalse(m.needsVersionQuestion());
    }

    @Test public void find_twoTopFolders_isNotAMod() {
        assertNull(UnnamedImport.find(Arrays.asList("[1.3beta2]/images/a.png", "other/images/b.png"), null));
    }

    @Test public void find_noAssetFiles_isNotAMod() {
        assertNull(UnnamedImport.find(Arrays.asList("[1.3beta2]/PvZ.exe", "[1.3beta2]/readme.txt"), null));
    }

    @Test public void find_pickedModFolderItself_usesItsNameAsTop() {
        UnnamedImport.ModPlan m = UnnamedImport.find(Arrays.asList("images/a.png", "sounds/b.ogg", "PvZ.exe"), "[1.3beta2]");
        assertNotNull(m);
        assertEquals("[1.3beta2]", m.top);
        assertEquals(set("images/a.png", "sounds/b.ogg"), dests(m));
    }

    @Test public void find_unbracketedPickedFolder_isNotUsedAsTop() {
        // a random picked folder (Download) that happens to hold images/ is not the mod
        assertNull(UnnamedImport.find(Arrays.asList("images/a.png", "notes.txt"), "Download"));
    }

    @Test public void install_replacesOldAssetsAndWritesManifest() throws Exception {
        File game = tmp.newFolder("game");
        TestFiles.write(game, "mods/unnamed/assets/images/old.png", "old");
        TestFiles.write(game, "mods/unnamed/mod.json", "{}"); // the bundled pack stays
        File src = tmp.newFolder("src");
        TestFiles.write(src, "[1.3beta2]/images/a.png", "A");
        TestFiles.write(src, "[1.3beta2]/PvZ.exe", "MZ");
        TestFiles.write(src, "[1.3beta2]/main.ogg", "OGG");

        try (ArchiveSource s = Archives.open(src)) {
            UnnamedImport.ModPlan m = UnnamedImport.find(s.names(), s.rootName());
            int n = UnnamedImport.install(s, m, game, null, 0, m.plan.totalBytes(s));
            assertEquals(2, n);
        }
        assertEquals(set("images/a.png", "import-manifest.json", "main.ogg"),
            TestFiles.tree(UnnamedImport.assetsDir(game)));
        assertEquals("{}", TestFiles.read(new File(game, "mods/unnamed/mod.json")));
        String manifest = TestFiles.read(new File(UnnamedImport.assetsDir(game), "import-manifest.json"));
        assertTrue(manifest, manifest.contains("\"top_folder\": \"[1.3beta2]\""));
        assertTrue(manifest, manifest.contains("\"copied\": 2"));
    }
}
