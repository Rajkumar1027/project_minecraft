/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 */

package macaloton.diagnostics;

import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.Enumeration;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * Resolves Macaloton's packaged title, version, and build identifier from JAR manifest metadata.
 */
public final class BuildMetadata {

    public static final String EXPECTED_TITLE = "Macaloton";
    public static final String FALLBACK_VERSION = "0.1.0+mc26.2";
    public static final String FALLBACK_BUILD_ID = "dev-local";

    public record Info(String title, String version, String buildId) {
    }

    private BuildMetadata() {
    }

    public static Info resolve() {
        Info fromCodeSource = readFromCodeSource();
        if (fromCodeSource != null) {
            return fromCodeSource;
        }
        Info fromClasspath = readFromClasspathManifests();
        if (fromClasspath != null) {
            return fromClasspath;
        }
        Package pkg = BuildMetadata.class.getPackage();
        String pkgVersion = pkg != null && pkg.getImplementationVersion() != null && !pkg.getImplementationVersion().isBlank()
                ? pkg.getImplementationVersion().trim()
                : FALLBACK_VERSION;
        return new Info(EXPECTED_TITLE, pkgVersion, FALLBACK_BUILD_ID);
    }

    public static Info fromManifest(Manifest manifest) {
        if (manifest == null) {
            return null;
        }
        Attributes attrs = manifest.getMainAttributes();
        String title = trimToNull(attrs.getValue("Implementation-Title"));
        if (!EXPECTED_TITLE.equals(title)) {
            return null;
        }
        String version = trimToNull(attrs.getValue("Implementation-Version"));
        String buildId = trimToNull(attrs.getValue("Macaloton-Build-Id"));
        return new Info(
                EXPECTED_TITLE,
                version != null ? version : FALLBACK_VERSION,
                buildId != null ? buildId : FALLBACK_BUILD_ID
        );
    }

    private static Info readFromCodeSource() {
        try {
            CodeSource cs = BuildMetadata.class.getProtectionDomain().getCodeSource();
            if (cs == null || cs.getLocation() == null) {
                return null;
            }
            URI uri = cs.getLocation().toURI();
            if (!"file".equalsIgnoreCase(uri.getScheme())) {
                return null;
            }
            Path location = Path.of(uri);
            if (Files.isRegularFile(location)) {
                try (JarFile jar = new JarFile(location.toFile())) {
                    JarEntry entry = jar.getJarEntry("META-INF/MANIFEST.MF");
                    if (entry != null) {
                        try (InputStream in = jar.getInputStream(entry)) {
                            Manifest manifest = new Manifest(in);
                            return fromManifest(manifest);
                        }
                    }
                }
            } else if (Files.isDirectory(location)) {
                Path manifestPath = location.resolve("META-INF").resolve("MANIFEST.MF");
                if (Files.isRegularFile(manifestPath)) {
                    try (InputStream in = Files.newInputStream(manifestPath)) {
                        return fromManifest(new Manifest(in));
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Info readFromClasspathManifests() {
        try {
            ClassLoader cl = BuildMetadata.class.getClassLoader();
            if (cl == null) {
                return null;
            }
            Enumeration<URL> urls = cl.getResources("META-INF/MANIFEST.MF");
            while (urls.hasMoreElements()) {
                URL url = urls.nextElement();
                try (InputStream in = url.openStream()) {
                    Info parsed = fromManifest(new Manifest(in));
                    if (parsed != null) {
                        return parsed;
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
