package io.saasforge.expression.application;

import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.jar.JarEntry;

/** Bootstrap-time content hashing of complete artifacts, including nested executable jars. */
public final class ExpressionImplementationDigests {
    private ExpressionImplementationDigests() { }

    public static String artifact(Class<?> representative) {
        try {
            var location = representative.getProtectionDomain().getCodeSource().getLocation();
            MessageDigest digest = sha256();
            if ("file".equals(location.getProtocol())) {
                Path path = Path.of(location.toURI());
                if (Files.isDirectory(path)) {
                    List<Path> entries;
                    try (var stream = Files.walk(path)) {
                        entries = stream.filter(Files::isRegularFile).sorted(java.util.Comparator.comparing(file -> path.relativize(file).toString())).toList();
                    }
                    if (entries.isEmpty()) throw new IllegalStateException("implementation artifact is empty");
                    for (Path entry : entries) {
                        frame(digest, path.relativize(entry).toString().replace('\\', '/'));
                        digest.update(ByteBuffer.allocate(Long.BYTES).putLong(Files.size(entry)).array());
                        try (InputStream input = Files.newInputStream(entry)) { update(digest, input); }
                    }
                } else {
                    try (InputStream input = Files.newInputStream(path)) { update(digest, input); }
                }
            } else if (location.openConnection() instanceof JarURLConnection connection) {
                connection.setUseCaches(false);
                try (var jar = connection.getJarFile()) {
                    for (JarEntry entry : jar.stream().filter(item -> !item.isDirectory()).sorted(java.util.Comparator.comparing(JarEntry::getName)).toList()) {
                        frame(digest, entry.getName());
                        digest.update(ByteBuffer.allocate(Long.BYTES).putLong(entry.getSize()).array());
                        try (InputStream input = jar.getInputStream(entry)) { update(digest, input); }
                    }
                }
            } else {
                throw new IllegalStateException("unsupported implementation artifact protocol");
            }
            return hex(digest);
        } catch (Exception exception) {
            throw new IllegalStateException("implementation artifact cannot be verified", exception);
        }
    }

    public static String javaRuntime() {
        try (InputStream input = Files.newInputStream(Path.of(System.getProperty("java.home"), "lib", "modules"))) {
            MessageDigest digest = sha256();
            update(digest, input);
            return hex(digest);
        } catch (IOException exception) {
            throw new IllegalStateException("Java runtime implementation cannot be verified", exception);
        }
    }

    private static void frame(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
    }

    private static void update(MessageDigest digest, InputStream input) throws IOException {
        byte[] buffer = new byte[32768];
        int size;
        while ((size = input.read(buffer)) != -1) digest.update(buffer, 0, size);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String hex(MessageDigest digest) {
        return "sha256:" + HexFormat.of().formatHex(digest.digest());
    }
}
