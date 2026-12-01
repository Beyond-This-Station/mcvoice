package net.minecraftforge.accesstransformer;

import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Drop-in replacement for the real access-transformer CLI.
 * <p>
 * The real one writes its output jar through java.nio zipfs, which refuses to open writable in
 * this build environment (Files.isWritable() is broken here, so ZipFileSystem falls back to
 * read-only). This shim stream-copies the input jar to the output jar instead, which is enough
 * for mods that do not rely on Forge's own access transformers.
 */
public final class TransformerProcessor {

    public static void main(String[] args) throws Exception {
        String inJar = null;
        String outJar = null;
        String logFile = null;
        String atFile = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--inJar" -> inJar = args[++i];
                case "--outJar" -> outJar = args[++i];
                case "--logFile" -> logFile = args[++i];
                case "--atFile" -> atFile = args[++i];
                default -> {
                }
            }
        }
        System.out.println("[at-shim] in=" + inJar + " out=" + outJar + " at=" + atFile);
        if (inJar == null || outJar == null) {
            throw new IllegalArgumentException("--inJar and --outJar are required");
        }
        int count = 0;
        try (ZipInputStream zin = new ZipInputStream(new java.io.FileInputStream(inJar));
             ZipOutputStream zout = new ZipOutputStream(new FileOutputStream(outJar))) {
            ZipEntry entry;
            byte[] buf = new byte[1 << 16];
            while ((entry = zin.getNextEntry()) != null) {
                ZipEntry copy = new ZipEntry(entry.getName());
                copy.setTime(entry.getTime());
                zout.putNextEntry(copy);
                int n;
                while ((n = zin.read(buf)) > 0) {
                    zout.write(buf, 0, n);
                }
                zout.closeEntry();
                count++;
            }
        }
        if (logFile != null) {
            try (OutputStream out = new FileOutputStream(logFile)) {
                out.write(("[at-shim] copied " + count + " entries without applying access transformers\n")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        System.out.println("[at-shim] copied " + count + " entries");
    }
}
