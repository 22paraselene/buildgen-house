package com.buildgen.preview;

import java.nio.file.Path;

/**
 * Single default output root for offline previews. The Gradle project directory
 * (normally mod/) owns build/preview, so callers running from another working
 * directory cannot scatter artifacts beside the caller's current directory.
 */
public final class PreviewPaths {
    private PreviewPaths() {
    }

    public static Path root() {
        String override = System.getenv("BUILDGEN_PREVIEW_ROOT");
        if (override != null && !override.isBlank()) {
            return Path.of(override).toAbsolutePath().normalize();
        }
        return Path.of(System.getProperty("user.dir"), "build", "preview")
                .toAbsolutePath().normalize();
    }

    public static Path resolve(String first, String... more) {
        return root().resolve(Path.of(first, more)).normalize();
    }
}