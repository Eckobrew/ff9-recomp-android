package com.ff9recomp;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Streaming file verification shared by the bundled installer and host regression tests. */
final class BundleFiles {
    static final class Spec {
        final long size;
        final String sha256;
        Spec(long size, String sha256) { this.size = size; this.sha256 = sha256; }
    }
    interface Progress { void update(long copied, long total); }
    static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }
    static File within(File root, String relative) throws IOException {
        if (relative.isEmpty() || relative.startsWith("/") || relative.contains("\\") || relative.contains(":"))
            throw new IOException("Invalid bundled file path");
        for (String part : relative.split("/", -1))
            if (part.isEmpty() || part.equals(".") || part.equals("..")) throw new IOException("Invalid bundled file path");
        File file = new File(root, relative);
        if (!file.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator))
            throw new IOException("Bundled file escapes its game folder");
        return file;
    }
    static String hash(File file) throws IOException {
        MessageDigest digest = digest();
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[1 << 20];
            for (int n; (n = in.read(buffer)) != -1;) digest.update(buffer, 0, n);
        }
        return hex(digest.digest());
    }
    static void checkPause(AtomicBoolean pause) throws InterruptedIOException {
        if (pause.get()) throw new InterruptedIOException("Game data setup paused");
    }
    static void extract(ZipInputStream zip, File root, Map<String, Spec> expected,
                        AtomicBoolean pause, Progress progress) throws IOException {
        long total = 0, copied = 0;
        for (Spec spec : expected.values()) total = Math.addExact(total, spec.size);
        Set<String> seen = new HashSet<>();
        byte[] buffer = new byte[1 << 20];
        for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
            checkPause(pause);
            String name = entry.getName();
            if (!name.startsWith("FF9/")) throw new IOException("Unexpected game folder in the bundle");
            String relative = name.substring(4);
            if (entry.isDirectory()) {
                if (!relative.isEmpty()) within(root, relative.replaceAll("/$", ""));
                continue;
            }
            File target = within(root, relative);
            Spec spec = expected.get(relative);
            if (spec == null || !seen.add(relative)) throw new IOException("Unexpected or duplicate bundled file: " + relative);
            File parent = target.getParentFile();
            if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("Cannot create game data folder");
            boolean reuse = target.isFile() && target.length() == spec.size && hash(target).equals(spec.sha256);
            File part = within(root, relative + ".bundle-partial");
            MessageDigest digest = digest();
            long size = 0;
            FileOutputStream out = reuse ? null : new FileOutputStream(part);
            try {
                for (int n; (n = zip.read(buffer)) != -1;) {
                    checkPause(pause);
                    size += n;
                    if (size > spec.size) throw new IOException("Bundled file is larger than expected: " + relative);
                    digest.update(buffer, 0, n);
                    if (out != null) out.write(buffer, 0, n);
                    copied += n;
                    progress.update(copied, total);
                }
                if (size != spec.size || !hex(digest.digest()).equals(spec.sha256))
                    throw new IOException("Game file verification failed: " + relative);
                if (out != null) { out.getFD().sync(); out.close(); out = null; }
                if (!reuse) Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                if (out != null) out.close();
                if (part.exists()) part.delete();
            }
        }
        if (seen.size() != expected.size()) throw new IOException("The bundle is missing game files");
    }
}
