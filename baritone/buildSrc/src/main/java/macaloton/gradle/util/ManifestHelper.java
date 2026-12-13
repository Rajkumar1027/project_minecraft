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

package macaloton.gradle.util;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.Manifest;

/**
 * Updates {@code META-INF/MANIFEST.MF} inside a JAR in place while preserving existing entries.
 */
public final class ManifestHelper {

    private ManifestHelper() {
    }

    public static void patchManifest(Path jarPath, Map<String, String> attributes) throws IOException {
        URI jarUri = URI.create("jar:" + jarPath.toUri());
        try (FileSystem zipFs = FileSystems.newFileSystem(jarUri, Collections.emptyMap())) {
            Path manifestPath = zipFs.getPath("META-INF", "MANIFEST.MF");
            Manifest manifest = new Manifest();
            if (Files.exists(manifestPath)) {
                try (InputStream in = Files.newInputStream(manifestPath)) {
                    manifest.read(in);
                }
            }
            Attributes main = manifest.getMainAttributes();
            if (main.getValue(Attributes.Name.MANIFEST_VERSION) == null) {
                main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
            }
            for (Map.Entry<String, String> entry : attributes.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    main.putValue(entry.getKey(), entry.getValue());
                }
            }
            if (manifestPath.getParent() != null) {
                Files.createDirectories(manifestPath.getParent());
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            manifest.write(out);
            Files.write(manifestPath, out.toByteArray());
        }
    }
}
