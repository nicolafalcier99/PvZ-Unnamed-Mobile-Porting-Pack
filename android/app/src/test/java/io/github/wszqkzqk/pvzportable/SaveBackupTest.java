package io.github.wszqkzqk.pvzportable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Back up / restore saves: vanilla userdata/, Unnamed userdata-unnamed/ and pvzu-settings.json. */
public class SaveBackupTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static TreeSet<String> set(String... s) { return new TreeSet<>(Arrays.asList(s)); }

    private static byte[] zipBytes(String... nameContent) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            for (int i = 0; i < nameContent.length; i += 2) {
                zos.putNextEntry(new ZipEntry(nameContent[i]));
                zos.write(nameContent[i + 1].getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return bos.toByteArray();
    }

    private static TreeSet<String> zipNames(byte[] zip) throws Exception {
        TreeSet<String> out = new TreeSet<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) out.add(e.getName());
        }
        return out;
    }

    @Test public void hasSaveData_eitherFolderWithFiles() throws Exception {
        File game = tmp.newFolder("game");
        assertFalse(SaveBackup.hasSaveData(game));
        new File(game, "userdata").mkdirs();
        assertFalse("an empty folder is no save", SaveBackup.hasSaveData(game));
        TestFiles.write(game, "pvzu-settings.json", "{}");
        assertFalse("settings alone are no save", SaveBackup.hasSaveData(game));
        TestFiles.write(game, "userdata-unnamed/users.dat", "U");
        assertTrue(SaveBackup.hasSaveData(game));
    }

    @Test public void backup_holdsBothSaveFoldersAndSettings_notGameFiles() throws Exception {
        File game = tmp.newFolder("game");
        TestFiles.write(game, "userdata/users.dat", "V");
        TestFiles.write(game, "userdata-unnamed/users.dat", "U");
        TestFiles.write(game, "userdata-unnamed/game1_13.v4", "LEVEL");
        TestFiles.write(game, "pvzu-settings.json", "{\"mode\":\"unnamed\"}");
        TestFiles.write(game, "main.pak", "PAK");
        TestFiles.write(game, "properties/resources.xml", "<r/>");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(4, SaveBackup.write(game, out));
        assertEquals(set("pvzu-settings.json", "userdata-unnamed/game1_13.v4", "userdata-unnamed/users.dat",
                         "userdata/users.dat"), zipNames(out.toByteArray()));
    }

    @Test public void restoreTarget_mapsEntries() {
        assertEquals("userdata/users.dat", SaveBackup.restoreTarget("userdata/users.dat"));
        assertEquals("userdata-unnamed/game1_0.v4", SaveBackup.restoreTarget("userdata-unnamed/game1_0.v4"));
        assertEquals("pvzu-settings.json", SaveBackup.restoreTarget("pvzu-settings.json"));
        assertEquals("userdata/users.dat", SaveBackup.restoreTarget("userdata\\users.dat"));
        // a zip of bare save files is a vanilla userdata/ backup, as before
        assertEquals("userdata/users.dat", SaveBackup.restoreTarget("users.dat"));
        assertNull(SaveBackup.restoreTarget("../escape.txt"));
        assertNull(SaveBackup.restoreTarget("userdata/../../escape.txt"));
        assertNull(SaveBackup.restoreTarget("/abs/escape.txt"));
        assertNull(SaveBackup.restoreTarget("userdata/"));
    }

    @Test public void restoreZip_oldBackupWithOnlyUserdata() throws Exception {
        File game = tmp.newFolder("game");
        int n = SaveBackup.restoreZip(new ByteArrayInputStream(zipBytes("userdata/users.dat", "OLD")), game);
        assertEquals(1, n);
        assertEquals("OLD", TestFiles.read(new File(game, "userdata/users.dat")));
    }

    @Test public void restoreZip_newBackup_roundTrip() throws Exception {
        File a = tmp.newFolder("a");
        TestFiles.write(a, "userdata/users.dat", "V");
        TestFiles.write(a, "userdata-unnamed/users.dat", "U");
        TestFiles.write(a, "pvzu-settings.json", "{}");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        SaveBackup.write(a, out);
        File b = tmp.newFolder("b");
        assertEquals(3, SaveBackup.restoreZip(new ByteArrayInputStream(out.toByteArray()), b));
        assertEquals(set("pvzu-settings.json", "userdata-unnamed/users.dat", "userdata/users.dat"), TestFiles.tree(b));
        assertEquals("U", TestFiles.read(new File(b, "userdata-unnamed/users.dat")));
    }

    @Test public void restoreZip_rejectsPathEscape() throws Exception {
        File root = tmp.newFolder("root");
        File game = new File(root, "game");
        game.mkdirs();
        byte[] zip = zipBytes("../escape.txt", "X", "userdata/../../escape2.txt", "X", "userdata-unnamed/users.dat", "U");
        assertEquals(1, SaveBackup.restoreZip(new ByteArrayInputStream(zip), game));
        assertEquals(set("game/userdata-unnamed/users.dat"), TestFiles.tree(root));
    }

    private static List<String> plan(String root, String... children) {
        List<String> out = new ArrayList<>();
        for (String[] p : SaveBackup.folderPlan(root, Arrays.asList(children))) out.add(p[0] + "->" + p[1]);
        return out;
    }

    @Test public void folderPlan_restoresWhicheverIsPresent() {
        assertEquals(Arrays.asList("->userdata"), plan("userdata", "users.dat"));
        assertEquals(Arrays.asList("->userdata-unnamed"), plan("userdata-unnamed", "users.dat"));
        assertEquals(Arrays.asList("userdata->userdata", "userdata-unnamed->userdata-unnamed",
                                   "pvzu-settings.json->pvzu-settings.json"),
            plan("Backup", "pvzu-settings.json", "userdata-unnamed", "userdata", "other.txt"));
        assertEquals(Arrays.asList("userdata-unnamed->userdata-unnamed"), plan("files", "userdata-unnamed", "main.pak"));
        // a bare folder of save files = userdata/, as before
        assertEquals(Arrays.asList("->userdata"), plan("MySaves", "users.dat", "game1_0.dat"));
    }

    private static List<String> copies(String root, String... names) {
        List<String> out = new ArrayList<>();
        for (String[] c : SaveBackup.folderCopies(root, Arrays.asList(names))) out.add(c[0] + "->" + c[1]);
        return out;
    }

    @Test public void folderCopies_mapEveryFileOfThePickedFolder() {
        assertEquals(Arrays.asList("users.dat->userdata/users.dat", "sub/a.dat->userdata/sub/a.dat"),
            copies("MySaves", "users.dat", "sub/a.dat"));
        assertEquals(Arrays.asList("users.dat->userdata-unnamed/users.dat"), copies("userdata-unnamed", "users.dat"));
        assertEquals(Arrays.asList("userdata/users.dat->userdata/users.dat",
                                   "userdata-unnamed/game1_0.v4->userdata-unnamed/game1_0.v4",
                                   "pvzu-settings.json->pvzu-settings.json"),
            copies("Backup", "other.txt", "pvzu-settings.json", "userdata/users.dat", "userdata-unnamed/game1_0.v4"));
        assertEquals(Arrays.asList("users.dat->userdata/users.dat"), copies("MySaves", "users.dat", "../x.dat", "a/../../y"));
    }
}
