package com.ff9recomp;

import android.content.Context;
import com.github.luben.zstd.ZstdInputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipInputStream;

/** First-install game data from the APK. Existing game folders keep their contents. */
final class BundledGame {
    private static final String MANIFEST = "bundled/manifest.json";
    private static JSONObject metadata(Context ctx) throws Exception {
        try (InputStream in = ctx.getAssets().open(MANIFEST)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) != -1;) out.write(buffer, 0, n);
            JSONObject metadata = new JSONObject(out.toString("UTF-8"));
            if (metadata.getInt("schema") != 1 || !metadata.getString("codec").equals("zstd-zip"))
                throw new IOException("Unsupported game data bundle");
            return metadata;
        }
    }
    static boolean shouldInstall(GameInstall gi) {
        if (gi.hasGame()) return false;
        File[] existing = gi.game.listFiles();
        if (existing != null && existing.length != 0) return false;
        try { metadata(gi.ctx); return true; }
        catch (Exception e) { return false; }
    }
    private static final class Parts extends InputStream {
        final Context ctx;
        final JSONArray parts;
        int index;
        InputStream current;
        JSONObject part;
        MessageDigest digest;
        long count;
        Parts(Context ctx, JSONArray parts) { this.ctx = ctx; this.parts = parts; }
        private boolean next() throws IOException {
            if (current != null) {
                current.close(); current = null;
                try {
                    if (count != part.getLong("size") || !BundleFiles.hex(digest.digest()).equals(part.getString("sha256")))
                        throw new IOException("Compressed game data verification failed");
                } catch (org.json.JSONException e) { throw new IOException(e); }
            }
            if (index == parts.length()) return false;
            try {
                part = parts.getJSONObject(index++);
                String name = part.getString("name");
                if (!name.matches("part-[0-9]{3}\\.zst")) throw new IOException("Invalid bundled asset name");
                current = ctx.getAssets().open("bundled/" + name);
                digest = BundleFiles.digest(); count = 0;
                return true;
            } catch (org.json.JSONException e) { throw new IOException(e); }
        }
        @Override public int read(byte[] data, int offset, int length) throws IOException {
            if (length == 0) return 0;
            while (true) {
                if (current == null && !next()) return -1;
                int n = current.read(data, offset, length);
                if (n != -1) { digest.update(data, offset, n); count += n; return n; }
                if (!next()) return -1;
            }
        }
        @Override public int read() throws IOException {
            byte[] one = new byte[1]; int n = read(one, 0, 1); return n < 0 ? -1 : one[0] & 255;
        }
        @Override public void close() throws IOException { if (current != null) { current.close(); current = null; } }
    }
    static void install(GameInstall gi, GameInstall.Progress progress, AtomicBoolean pause) throws Exception {
        if (gi.hasGame()) return;
        File[] existing = gi.game.listFiles();
        if (existing != null && existing.length != 0)
            throw new IOException("This game folder already contains files. Your files were kept. Complete or move that import before installing bundled data.");
        JSONObject metadata = metadata(gi.ctx);
        String id = metadata.getString("id");
        if (!id.matches("[a-z0-9-]+")) throw new IOException("Invalid bundle version");
        File stage = new File(gi.files, ".bundle-stage-" + id);
        if (!stage.isDirectory() && !stage.mkdirs()) throw new IOException("Cannot create game data staging folder");
        Map<String, BundleFiles.Spec> files = new LinkedHashMap<>();
        JSONArray list = metadata.getJSONArray("files");
        long present = 0, largest = 0;
        for (int i = 0; i < list.length(); i++) {
            JSONObject file = list.getJSONObject(i);
            String path = file.getString("path");
            long size = file.getLong("size");
            String hash = file.getString("sha256");
            if (size < 0 || !hash.matches("[0-9a-f]{64}") || files.put(path, new BundleFiles.Spec(size, hash)) != null)
                throw new IOException("Invalid bundled file manifest");
            File interrupted = BundleFiles.within(stage, path + ".bundle-partial");
            if (interrupted.exists() && !interrupted.delete()) throw new IOException("Cannot clear an interrupted setup file");
            File onDisk = BundleFiles.within(stage, path);
            if (onDisk.isFile()) present += Math.min(size, onDisk.length());
            largest = Math.max(largest, size);
        }
        long required = Math.max(0, metadata.getLong("uncompressedBytes") - present) + largest + 64L * 1024 * 1024;
        if (stage.getUsableSpace() < required)
            throw new IOException(String.format(Locale.ROOT, "Game setup needs approximately %.1f GB of free space here. Free some storage and press Continue.", required / 1e9));
        progress.update("Preparing bundled FINAL FANTASY IX...");
        final int[] last = {-1};
        MessageDigest archiveHash = BundleFiles.digest();
        try (Parts parts = new Parts(gi.ctx, metadata.getJSONArray("parts"));
             ZstdInputStream decoded = new ZstdInputStream(parts).setLongMax(metadata.getInt("windowLog"));
             DigestInputStream checked = new DigestInputStream(decoded, archiveHash);
             ZipInputStream zip = new ZipInputStream(checked)) {
            BundleFiles.extract(zip, stage, files, pause, (copied, total) -> {
                int percent = (int)(copied * 100 / Math.max(1, total));
                if (percent != last[0]) {
                    last[0] = percent; JobService.percent = percent;
                    progress.update("Preparing bundled game data: " + percent + "%");
                }
            });
            byte[] tail = new byte[1 << 20];
            while (checked.read(tail) != -1) BundleFiles.checkPause(pause);
            if (!BundleFiles.hex(archiveHash.digest()).equals(metadata.getString("archiveSHA256")))
                throw new IOException("The complete game archive failed verification");
            if (parts.read() != -1) throw new IOException("Unexpected data after the bundled archive");
        }
        List<String> missing = GameInstall.missingFiles(stage);
        if (!missing.isEmpty()) throw new IOException("Bundled game data is incomplete: " + String.join(", ", missing));
        // Set the Android audio backend before the folder becomes visible to the launcher.
        File ini = new File(stage, "Memoria.ini");
        Settings.writeIni(ini, Settings.iniBytes(Settings.iniText(ini).replaceAll("(?m)^Backend\\s*=\\s*\\d+", "Backend = 2")));
        String code = new String(Files.readAllBytes(new File(stage, "x64/FF9_Data/Managed/Assembly-CSharp.dll").toPath()), StandardCharsets.ISO_8859_1);
        if (!code.contains("SdLibAPIWithSoloud")) throw new IOException("Bundled Memoria game code is incompatible");
        Files.write(new File(stage, ".bundled-origin").toPath(), id.getBytes(StandardCharsets.US_ASCII));
        BundleFiles.checkPause(pause);
        if (gi.game.exists() && !gi.game.delete()) throw new IOException("The game folder changed during setup. Your files were kept.");
        Files.move(stage.toPath(), gi.game.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        gi.configureMemoria();
        android.util.Log.i("FF9Bundled", "Verified and installed " + files.size() + " game files from " + id);
    }
}
