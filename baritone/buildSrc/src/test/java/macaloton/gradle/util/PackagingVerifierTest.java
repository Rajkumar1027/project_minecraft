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

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class PackagingVerifierTest {

    private static final String VERSION = "0.1.0+mc26.2";
    private static final String BUILD_ID = "0.1.0+mc26.2+abc1234";

    @Test
    public void passesOnValidJarAndFailsWhenRequiredClassMixinOrAttributeIsMissing() throws Exception {
        Path tmp = Files.createTempDirectory("macaloton-pkg-verify");
        try {
            Map<String, byte[]> baseEntries = buildValidJarEntries();

            Path validJar = tmp.resolve("valid.jar");
            writeJar(validJar, validManifest(VERSION, BUILD_ID), baseEntries);
            PackagingVerifier.verifyModJar("valid", validJar, VERSION, BUILD_ID);

            // 1. Missing required runtime class
            Map<String, byte[]> missingRouter = new LinkedHashMap<>(baseEntries);
            missingRouter.remove("macaloton/llm/LlmRouter.class");
            Path missingRouterJar = tmp.resolve("missing-router.jar");
            writeJar(missingRouterJar, validManifest(VERSION, BUILD_ID), missingRouter);
            IllegalStateException errMissing = assertThrows(IllegalStateException.class,
                    () -> PackagingVerifier.verifyModJar("standalone", missingRouterJar, VERSION, BUILD_ID));
            assertTrue(errMissing.getMessage().contains("macaloton/llm/LlmRouter.class"));

            // 2. MacalotonProvider missing public <init>()V
            Map<String, byte[]> privateCtor = new LinkedHashMap<>(baseEntries);
            privateCtor.put("macaloton/MacalotonProvider.class",
                    buildClassBytes("macaloton.MacalotonProvider", false, true, true));
            Path privateCtorJar = tmp.resolve("private-ctor.jar");
            writeJar(privateCtorJar, validManifest(VERSION, BUILD_ID), privateCtor);
            IllegalStateException errCtor = assertThrows(IllegalStateException.class,
                    () -> PackagingVerifier.verifyModJar("standalone", privateCtorJar, VERSION, BUILD_ID));
            assertTrue(errCtor.getMessage().contains("public <init>()V"));

            // 3. Unresolved mixin config entry
            Map<String, byte[]> unresolvedMixin = new LinkedHashMap<>(baseEntries);
            unresolvedMixin.remove("macaloton/launch/mixins/MixinChatListener.class");
            Path missingMixinJar = tmp.resolve("missing-mixin.jar");
            writeJar(missingMixinJar, validManifest(VERSION, BUILD_ID), unresolvedMixin);
            IllegalStateException errMixin = assertThrows(IllegalStateException.class,
                    () -> PackagingVerifier.verifyModJar("standalone", missingMixinJar, VERSION, BUILD_ID));
            assertTrue(errMixin.getMessage().contains("MixinChatListener.class"));

            // 4. Stripped SourceFile / LineNumberTable
            Map<String, byte[]> noDebug = new LinkedHashMap<>(baseEntries);
            noDebug.put("macaloton/llm/LlmRouter.class",
                    buildClassBytes("macaloton.llm.LlmRouter", true, false, false));
            Path noDebugJar = tmp.resolve("no-debug.jar");
            writeJar(noDebugJar, validManifest(VERSION, BUILD_ID), noDebug);
            IllegalStateException errDebug = assertThrows(IllegalStateException.class,
                    () -> PackagingVerifier.verifyModJar("standalone", noDebugJar, VERSION, BUILD_ID));
            assertTrue(errDebug.getMessage().contains("SourceFile"));
            assertTrue(errDebug.getMessage().contains("LineNumberTable"));

            // 5. Inconsistent manifest / fabric.mod.json version
            Path badManifestJar = tmp.resolve("bad-manifest.jar");
            writeJar(badManifestJar, validManifest("9.9.9", BUILD_ID), baseEntries);
            IllegalStateException errManifest = assertThrows(IllegalStateException.class,
                    () -> PackagingVerifier.verifyModJar("standalone", badManifestJar, VERSION, BUILD_ID));
            assertTrue(errManifest.getMessage().contains("Implementation-Version"));
        } finally {
            Files.walk(tmp).sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        }
    }

    private static Map<String, byte[]> buildValidJarEntries() {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        String fabricModJson = """
                {
                  "schemaVersion": 1,
                  "id": "macaloton",
                  "version": "%s",
                  "name": "Macaloton",
                  "license": "LGPL-3.0",
                  "mixins": ["mixins.macaloton.json"],
                  "depends": { "fabricloader": ">=0.19.3", "minecraft": ["26.2"] }
                }
                """.formatted(VERSION);
        entries.put("fabric.mod.json", fabricModJson.getBytes(StandardCharsets.UTF_8));

        String mixinsJson = """
                {
                  "required": true,
                  "package": "macaloton.launch.mixins",
                  "compatibilityLevel": "JAVA_17",
                  "client": ["MixinChatListener", "MixinMinecraft"],
                  "mixins": []
                }
                """;
        entries.put("mixins.macaloton.json", mixinsJson.getBytes(StandardCharsets.UTF_8));
        entries.put("macaloton/launch/mixins/MixinChatListener.class",
                buildClassBytes("macaloton.launch.mixins.MixinChatListener", true, true, true));
        entries.put("macaloton/launch/mixins/MixinMinecraft.class",
                buildClassBytes("macaloton.launch.mixins.MixinMinecraft", true, true, true));

        for (String cls : PackagingVerifier.REQUIRED_RUNTIME_CLASSES) {
            String binaryName = cls.substring(0, cls.length() - ".class".length()).replace('/', '.');
            entries.put(cls, buildClassBytes(binaryName, true, true, true));
        }
        return entries;
    }

    private static byte[] buildClassBytes(
            String className,
            boolean publicCtor,
            boolean withSourceFile,
            boolean withLineNumbers
    ) {
        int acc = publicCtor ? ClassFile.ACC_PUBLIC : ClassFile.ACC_PRIVATE;
        return ClassFile.of().build(ClassDesc.of(className), cb -> {
            if (withSourceFile) {
                cb.with(java.lang.classfile.attribute.SourceFileAttribute.of(className.replace('.', '/') + ".java"));
            }
            cb.withMethod(ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void), acc, mb ->
                    mb.withCode(code -> {
                        if (withLineNumbers) {
                            code.lineNumber(1);
                        }
                        code.aload(0)
                                .invokespecial(ConstantDescs.CD_Object, ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void))
                                .return_();
                    }));
        });
    }

    private static Manifest validManifest(String implVersion, String buildId) {
        Manifest m = new Manifest();
        Attributes attrs = m.getMainAttributes();
        attrs.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        attrs.putValue("Implementation-Title", "Macaloton");
        attrs.putValue("Implementation-Version", implVersion);
        attrs.putValue("Macaloton-Build-Id", buildId);
        attrs.putValue("MixinConfigs", "mixins.macaloton.json");
        attrs.putValue("MixinConnector", "macaloton.launch.MacalotonMixinConnector");
        attrs.putValue("Fabric-Minecraft-Version", "26.2");
        return m;
    }

    private static void writeJar(Path out, Manifest manifest, Map<String, byte[]> entries) throws IOException {
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(out))) {
            jos.putNextEntry(new JarEntry("META-INF/MANIFEST.MF"));
            ByteArrayOutputStream manifestBytes = new ByteArrayOutputStream();
            manifest.write(manifestBytes);
            jos.write(manifestBytes.toByteArray());
            jos.closeEntry();

            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                jos.putNextEntry(new JarEntry(entry.getKey()));
                jos.write(entry.getValue());
                jos.closeEntry();
            }
        }
    }
}
