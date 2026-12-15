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
import java.util.Map;
import java.util.TreeMap;

public class GameFilesScanTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    /** dest -> source of every planned copy. */
    private static Map<String, String> plan(String... names) {
        CopyPlan p = GameFilesScan.find(Arrays.asList(names));
        if (p == null) return null;
        Map<String, String> out = new TreeMap<>();
        for (CopyPlan.Item i : p.items) out.put(i.dest, i.source);
        return out;
    }

    private static Map<String, String> map(String... destSource) {
        Map<String, String> m = new TreeMap<>();
        for (int i = 0; i < destSource.length; i += 2) m.put(destSource[i], destSource[i + 1]);
        return m;
    }

    @Test public void mainPakAtRoot_isFound() {
        assertEquals(map("main.pak", "main.pak",
                         "properties/resources.xml", "properties/resources.xml",
                         "properties/default.xml", "properties/default.xml"),
            plan("main.pak", "properties/resources.xml", "properties/default.xml", "PlantsVsZombies.exe", "readme.txt"));
    }

    @Test public void oneWrapperFolder_isFound() {
        assertEquals(map("main.pak", "PvZ/main.pak", "properties/resources.xml", "PvZ/properties/resources.xml"),
            plan("PvZ/main.pak", "PvZ/properties/resources.xml", "PvZ/PlantsVsZombies.exe"));
    }

    @Test public void capitalisedProperties_isPlannedLowercase() {
        assertEquals(map("main.pak", "Plants vs. Zombies/main.pak",
                         "properties/Resources.xml", "Plants vs. Zombies/Properties/Resources.xml"),
            plan("Plants vs. Zombies/main.pak", "Plants vs. Zombies/Properties/Resources.xml"));
    }

    @Test public void backslashNames_areFolders() {
        assertEquals(map("main.pak", "PvZ\\main.pak", "properties/x.xml", "PvZ\\properties\\x.xml"),
            plan("PvZ\\main.pak", "PvZ\\properties\\x.xml"));
    }

    @Test public void missingProperties_isNotGame() {
        assertNull(plan("main.pak", "readme.txt", "props/x.xml"));
    }

    @Test public void missingMainPak_isNotGame() {
        assertNull(plan("properties/resources.xml", "PvZ/properties/x.xml"));
    }

    @Test public void twoWrapperLevels_isNotGame() {
        assertNull(plan("Games/PvZ/main.pak", "Games/PvZ/properties/resources.xml"));
    }

    @Test public void propertiesBesideAnotherMainPak_doesNotCount() {
        // main.pak in one folder, properties in another: not one game folder
        assertNull(plan("A/main.pak", "B/properties/x.xml"));
    }

    @Test public void exeAndDll_areSkipped() {
        assertEquals(map("main.pak", "main.pak", "properties/x.xml", "properties/x.xml"),
            plan("main.pak", "properties/x.xml", "properties/evil.exe", "properties/lib.DLL", "properties/run.js"));
    }

    @Test public void dotDot_isRejected() {
        assertEquals(map("main.pak", "main.pak", "properties/x.xml", "properties/x.xml"),
            plan("main.pak", "properties/x.xml", "properties/../escape.txt", "properties/a/../../b.txt"));
    }

    @Test public void install_copiesOnlyWhitelist_withLowercaseProperties() throws Exception {
        File src = tmp.newFolder("picked");
        TestFiles.write(src, "Game/main.pak", "PAK");
        TestFiles.write(src, "Game/Properties/resources.xml", "<res/>");
        TestFiles.write(src, "Game/Properties/sub/more.xml", "<more/>");
        TestFiles.write(src, "Game/PlantsVsZombies.exe", "MZ");
        TestFiles.write(src, "Game/bass.dll", "MZ");
        File game = tmp.newFolder("game");

        try (ArchiveSource s = Archives.open(src)) {
            CopyPlan p = GameFilesScan.find(s.names());
            assertNotNull(p);
            int n = GameFilesScan.install(s, p, game, null, 0, p.totalBytes(s));
            assertEquals(3, n);
        }
        assertEquals(Arrays.asList("main.pak", "properties"), TestFiles.listNames(game));
        assertEquals("PAK", TestFiles.read(new File(game, "main.pak")));
        assertEquals("<res/>", TestFiles.read(new File(game, "properties/resources.xml")));
        assertEquals("<more/>", TestFiles.read(new File(game, "properties/sub/more.xml")));
        assertTrue(GameFilesScan.present(game));
    }

    @Test public void install_replacesOldPropertiesAndKeepsSaves() throws Exception {
        File game = tmp.newFolder("game");
        TestFiles.write(game, "main.pak", "OLD");
        TestFiles.write(game, "Properties/old.xml", "old");
        TestFiles.write(game, "userdata/users.dat", "save");
        File src = tmp.newFolder("src");
        TestFiles.write(src, "main.pak", "NEW");
        TestFiles.write(src, "properties/new.xml", "new");

        try (ArchiveSource s = Archives.open(src)) {
            CopyPlan p = GameFilesScan.find(s.names());
            GameFilesScan.install(s, p, game, null, 0, p.totalBytes(s));
        }
        assertEquals(Arrays.asList("main.pak", "properties", "userdata"), TestFiles.listNames(game));
        assertEquals("NEW", TestFiles.read(new File(game, "main.pak")));
        assertEquals(Arrays.asList("new.xml"), TestFiles.listNames(new File(game, "properties")));
        assertEquals("save", TestFiles.read(new File(game, "userdata/users.dat")));
    }

    @Test public void present_needsBoth() throws Exception {
        File game = tmp.newFolder("game");
        assertFalse(GameFilesScan.present(game));
        TestFiles.write(game, "main.pak", "PAK");
        assertFalse(GameFilesScan.present(game));
        new File(game, "properties").mkdirs();
        assertTrue(GameFilesScan.present(game));
    }
}
