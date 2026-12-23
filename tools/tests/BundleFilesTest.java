package com.ff9recomp;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.*;

public final class BundleFilesTest {
    static void check(boolean condition) { if (!condition) throw new AssertionError(); }
    static byte[] archive(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                zip.putNextEntry(new ZipEntry("FF9/" + file.getKey()));
                zip.write(file.getValue()); zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
    static Map<String, BundleFiles.Spec> specs(Map<String, byte[]> files) {
        Map<String, BundleFiles.Spec> out = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> file : files.entrySet())
            out.put(file.getKey(), new BundleFiles.Spec(file.getValue().length, BundleFiles.hex(BundleFiles.digest().digest(file.getValue()))));
        return out;
    }
    static void extract(byte[] bytes, File root, Map<String, BundleFiles.Spec> files,
                        AtomicBoolean pause, BundleFiles.Progress progress) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            BundleFiles.extract(zip, root, files, pause, progress);
        }
    }
    interface Checked { void run() throws IOException; }
    static void fails(Checked run) {
        try { run.run(); throw new AssertionError("Expected verification failure"); }
        catch (IOException expected) { }
    }
    public static void main(String[] args) throws Exception {
        Path base = Paths.get(args[0]); Files.createDirectories(base);
        Map<String, byte[]> input = new LinkedHashMap<>();
        input.put("Memoria.ini", "Backend = 2\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        byte[] large = new byte[3 * 1024 * 1024]; new Random(9).nextBytes(large);
        input.put("x64/FF9_Data/mainData", large);
        byte[] zip = archive(input);
        Map<String, BundleFiles.Spec> expected = specs(input);
        File valid = Files.createTempDirectory(base, "valid-").toFile();
        extract(zip, valid, expected, new AtomicBoolean(), (a,b) -> {});
        check(Arrays.equals(Files.readAllBytes(new File(valid, "x64/FF9_Data/mainData").toPath()), large));
        File ini = new File(valid, "Memoria.ini"); check(ini.setLastModified(1234567890000L));
        extract(zip, valid, expected, new AtomicBoolean(), (a,b) -> {});
        check(ini.lastModified() == 1234567890000L);
        Map<String, BundleFiles.Spec> bad = new LinkedHashMap<>(expected);
        bad.put("Memoria.ini", new BundleFiles.Spec(input.get("Memoria.ini").length, "0".repeat(64)));
        fails(() -> extract(zip, valid, bad, new AtomicBoolean(), (a,b) -> {}));
        check(Arrays.equals(Files.readAllBytes(ini.toPath()), input.get("Memoria.ini")));
        check(!new File(valid, "Memoria.ini.bundle-partial").exists());
        Map<String, byte[]> malicious = Map.of("../../outside", new byte[] {1});
        fails(() -> extract(archive(malicious), valid, specs(malicious), new AtomicBoolean(), (a,b) -> {}));
        File escape = Files.createTempDirectory(base, "outside-").toFile();
        File linked = Files.createTempDirectory(base, "linked-").toFile();
        Files.createSymbolicLink(new File(linked,"x64").toPath(), escape.toPath().toAbsolutePath());
        fails(() -> extract(zip, linked, expected, new AtomicBoolean(), (a,b) -> {}));
        check(Objects.requireNonNull(escape.list()).length == 0);
        Map<String, BundleFiles.Spec> missing = new LinkedHashMap<>(expected);
        missing.put("missing.bin", new BundleFiles.Spec(0, BundleFiles.hex(BundleFiles.digest().digest(new byte[0]))));
        fails(() -> extract(zip, valid, missing, new AtomicBoolean(), (a,b) -> {}));
        File interrupted = Files.createTempDirectory(base, "interrupted-").toFile();
        AtomicBoolean pause = new AtomicBoolean();
        fails(() -> extract(zip, interrupted, expected, pause, (a,b) -> { if (a > 1024*1024) pause.set(true); }));
        check(new File(interrupted, "Memoria.ini").isFile());
        check(!new File(interrupted, "x64/FF9_Data/mainData").exists());
        pause.set(false);
        extract(zip, interrupted, expected, pause, (a,b) -> {});
        check(Arrays.equals(Files.readAllBytes(new File(interrupted,"x64/FF9_Data/mainData").toPath()), large));
        Map<String, byte[]> extra = new LinkedHashMap<>(input); extra.put("unexpected",new byte[] {1});
        fails(() -> extract(archive(extra), valid, expected, new AtomicBoolean(), (a,b) -> {}));
        System.out.println("Bundled extraction passed integrity, resume, interruption, missing-file, unexpected-file and path safety checks.");
    }
}
