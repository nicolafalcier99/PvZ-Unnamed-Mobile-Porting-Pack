package io.github.wszqkzqk.pvzportable;

// PVZU: copies the Unnamed data pack bundled in the APK (assets/pvzu-pack: numbers + English text) to
// <gameDir>/mods/unnamed, keeping the player's imported assets/ (UnnamedImport).

import android.content.Context;
import android.content.res.AssetManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

final class BundledPack {
    private BundledPack() {}

    static boolean install(Context ctx, File gameDir) {
        AssetManager am = ctx.getAssets();
        try {
            String[] top = am.list("pvzu-pack");
            if (top == null || top.length == 0) return false;
            copyAssetTree(am, "pvzu-pack", UnnamedImport.packDir(gameDir));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static void copyAssetTree(AssetManager am, String path, File dest) throws IOException {
        String[] children = am.list(path);
        if (children != null && children.length > 0) {
            if (!dest.isDirectory()) dest.mkdirs();
            for (String c : children) copyAssetTree(am, path + "/" + c, new File(dest, c));
            return;
        }
        File parent = dest.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        try (InputStream in = am.open(path); OutputStream os = new FileOutputStream(dest)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
    }
}
