package dev.projectneutron.neutron.sim;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Loads the platform-specific Rust `neutron_ffi` native library (D-002).
 *
 * Resolution order:
 * 1. Explicit dev/test directory via `-Dneutron.native.dir=<path>`.
 * 2. Bundled JAR resource at `/META-INF/natives/<os>-<arch>/<libName>` extracted to a content-hashed cache.
 */
public final class NativeSimLoader {
    private static volatile boolean loaded = false;

    private NativeSimLoader() {}

    public static synchronized void ensureLoaded() {
        if (loaded) {
            return;
        }
        String platform = detectPlatform();
        String libName = libraryFileName(platform);

        String overrideDir = System.getProperty("neutron.native.dir");
        if (overrideDir != null && !overrideDir.isBlank()) {
            Path candidate = Path.of(overrideDir, libName);
            if (Files.isRegularFile(candidate)) {
                System.load(candidate.toAbsolutePath().toString());
                loaded = true;
                return;
            }
        }

        String resourcePath = "/META-INF/natives/" + platform + "/" + libName;
        try (InputStream in = NativeSimLoader.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new UnsatisfiedLinkError(
                    "Stormkeel native library not found at " + resourcePath
                        + " (and no -Dneutron.native.dir override matched " + libName + ")"
                );
            }
            byte[] bytes = in.readAllBytes();
            String hash = sha256Short(bytes);
            Path cacheDir = Path.of(System.getProperty("java.io.tmpdir"), "project-neutron-natives", platform + "-" + hash);
            Files.createDirectories(cacheDir);
            Path extracted = cacheDir.resolve(libName);
            if (!Files.isRegularFile(extracted)) {
                Path tmp = Files.createTempFile(cacheDir, "neutron-", ".tmp");
                Files.write(tmp, bytes);
                Files.move(tmp, extracted, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            }
            System.load(extracted.toAbsolutePath().toString());
            loaded = true;
        } catch (IOException e) {
            throw new UnsatisfiedLinkError("Failed to extract Stormkeel native library: " + e.getMessage());
        }
    }

    public static String detectPlatform() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);

        String normOs;
        if (os.contains("win")) {
            normOs = "windows";
        } else if (os.contains("mac") || os.contains("darwin")) {
            normOs = "macos";
        } else {
            normOs = "linux";
        }

        String normArch = switch (arch) {
            case "amd64", "x86_64" -> "x86_64";
            case "aarch64", "arm64" -> "aarch64";
            default -> throw new UnsupportedOperationException("Unsupported CPU architecture: " + arch);
        };
        return normOs + "-" + normArch;
    }

    public static String libraryFileName(String platform) {
        if (platform.startsWith("windows-")) {
            return "neutron_ffi.dll";
        }
        if (platform.startsWith("macos-")) {
            return "libneutron_ffi.dylib";
        }
        return "libneutron_ffi.so";
    }

    private static String sha256Short(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
