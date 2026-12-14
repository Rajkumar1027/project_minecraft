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

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.reflect.AccessFlag;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Verifies packaged Macaloton JARs (standalone and unoptimized) for ProGuard keep completeness,
 * mixin resolution, bytecode debug attributes, metadata consistency, and dist checksums.
 */
public final class PackagingVerifier {

    private static final String EXPECTED_MOD_ID = "macaloton";
    private static final String EXPECTED_MOD_NAME = "Macaloton";
    private static final String EXPECTED_LICENSE = "LGPL-3.0";
    private static final String EXPECTED_MIXIN_CONFIG = "mixins.macaloton.json";
    private static final String EXPECTED_MIXIN_CONNECTOR = "macaloton.launch.MacalotonMixinConnector";
    private static final Pattern CHECKSUM_LINE =
            Pattern.compile("^([0-9a-f]{40})\\s\\s(\\S+)\\s\\s#\\s(\\d{4}-\\d{2}-\\d{2}T\\S+Z)$");

    public static final List<String> REQUIRED_RUNTIME_CLASSES = List.of(
            "macaloton/MacalotonProvider.class",
            "macaloton/api/IMacalotonProvider.class",
            "macaloton/launch/MacalotonMixinConnector.class",
            "macaloton/launch/MacalotonFabricClientInitializer.class",
            "macaloton/launch/MacalotonFabricClientHooks.class",
            "macaloton/MacalotonRuntime.class",
            "macaloton/config/MacalotonConfig.class",
            "macaloton/config/MacalotonConfig$RlMode.class",
            "macaloton/config/MacalotonConfig$ShopConfig.class",
            "macaloton/config/MacalotonConfig$OrdersConfig.class",
            "macaloton/config/MacalotonConfigManager.class",
            "macaloton/config/MacalotonConfigManager$LoadState.class",
            "macaloton/config/MacalotonConfigValidator.class",
            "macaloton/config/ProviderConfig.class",
            "macaloton/gui/MacalotonBotState.class",
            "macaloton/gui/MacalotonKeybinds.class",
            "macaloton/gui/MacalotonHudOverlay.class",
            "macaloton/gui/MacalotonScreen.class",
            "macaloton/gui/MacalotonItemPickerScreen.class",
            "macaloton/gui/MacalotonItemPickerScreen$PickerItemEntry.class",
            "macaloton/gui/MacalotonItemPickerScreen$PickerLayoutMetrics.class",
            "macaloton/process/BreathStateMachine.class",
            "macaloton/process/BreathRecoveryProcess.class",
            "macaloton/process/DropVerificationTracker.class",
            "macaloton/process/DropVerificationProcess.class",
            "macaloton/state/MacalotonStateSnapshot.class",
            "macaloton/state/StateEventHistory.class",
            "macaloton/state/MacalotonStateProvider.class",
            "macaloton/shop/ShopCatalogConfig.class",
            "macaloton/shop/ShopCatalogConfig$ClickStep.class",
            "macaloton/shop/ShopPurchaseStateMachine.class",
            "macaloton/shop/ShopNavigator.class",
            "macaloton/orders/OrdersDepositStateMachine.class",
            "macaloton/orders/OrdersNavigator.class",
            "macaloton/process/OrdersDepositProcess.class",
            "macaloton/process/MaintenancePlanner.class",
            "macaloton/process/MaintenanceProcess.class",
            "macaloton/pathing/movement/DiveMiningHelper.class",
            "macaloton/llm/dto/ChatCompletionRequest.class",
            "macaloton/llm/dto/ChatCompletionRequest$Message.class",
            "macaloton/llm/LlmRouter.class",
            "macaloton/llm/LlmCommandPlan.class",
            "macaloton/llm/ProviderHealth.class",
            "macaloton/safety/CommandGuardrail.class",
            "macaloton/safety/SurvivalFailsafe.class",
            "macaloton/safety/SafetyMonitor.class",
            "macaloton/safety/HookCircuitBreaker.class",
            "macaloton/diagnostics/BuildMetadata.class",
            "macaloton/diagnostics/BuildMetadata$Info.class",
            "macaloton/diagnostics/MacalotonDiagnosticLog.class",
            "macaloton/whisper/WhisperParser.class",
            "macaloton/api/utils/BlockOptionalMeta.class",
            "macaloton/utils/accessor/IChunkArray.class",
            "macaloton/utils/accessor/IClientChunkProvider.class",
            "macaloton/utils/accessor/IPalettedContainer.class",
            "macaloton/utils/accessor/IPalettedContainer$IData.class",
            "macaloton/utils/schematic/litematica/LitematicaHelper.class",
            "macaloton/utils/schematic/schematica/SchematicaHelper.class"
    );

    public static final List<String> PUBLIC_NOARG_CTOR_CLASSES = List.of(
            "macaloton/MacalotonProvider.class",
            "macaloton/launch/MacalotonMixinConnector.class",
            "macaloton/launch/MacalotonFabricClientInitializer.class"
    );

    public static final List<String> TRACE_ATTRIBUTE_CLASSES = List.of(
            "macaloton/MacalotonProvider.class",
            "macaloton/MacalotonRuntime.class",
            "macaloton/gui/MacalotonScreen.class",
            "macaloton/gui/MacalotonHudOverlay.class",
            "macaloton/llm/LlmRouter.class",
            "macaloton/safety/HookCircuitBreaker.class",
            "macaloton/safety/SurvivalFailsafe.class",
            "macaloton/diagnostics/BuildMetadata.class",
            "macaloton/diagnostics/MacalotonDiagnosticLog.class",
            "macaloton/config/MacalotonConfigManager.class"
    );

    private PackagingVerifier() {
    }

    public static void verifyDist(
            Path apiJar,
            Path standaloneJar,
            Path unoptimizedJar,
            Path checksumsFile,
            String expectedVersion,
            String expectedBuildId
    ) throws IOException {
        List<String> errors = new ArrayList<>();

        for (Path requiredFile : List.of(apiJar, standaloneJar, unoptimizedJar, checksumsFile)) {
            if (!Files.isRegularFile(requiredFile)) {
                errors.add("Missing required dist artifact: " + requiredFile);
            }
        }
        if (!errors.isEmpty()) {
            throw new IllegalStateException("Packaging verification failed:\n - " + String.join("\n - ", errors));
        }

        verifyJar("standalone", standaloneJar, expectedVersion, expectedBuildId, errors);
        verifyJar("unoptimized", unoptimizedJar, expectedVersion, expectedBuildId, errors);
        verifyChecksums(checksumsFile, List.of(apiJar, standaloneJar, unoptimizedJar), errors);

        if (!errors.isEmpty()) {
            throw new IllegalStateException("Packaging verification failed:\n - " + String.join("\n - ", errors));
        }
    }

    public static void verifyModJar(
            String label,
            Path jarPath,
            String expectedVersion,
            String expectedBuildId
    ) throws IOException {
        List<String> errors = new ArrayList<>();
        verifyJar(label, jarPath, expectedVersion, expectedBuildId, errors);
        if (!errors.isEmpty()) {
            throw new IllegalStateException("JAR verification failed:\n - " + String.join("\n - ", errors));
        }
    }

    private static void verifyJar(
            String label,
            Path jarPath,
            String expectedVersion,
            String expectedBuildId,
            List<String> errors
    ) throws IOException {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            Manifest manifest = jar.getManifest();
            if (manifest == null) {
                errors.add(label + ": missing META-INF/MANIFEST.MF");
                return;
            }
            java.util.jar.Attributes mainAttrs = manifest.getMainAttributes();
            String implTitle = mainAttrs.getValue("Implementation-Title");
            String implVersion = mainAttrs.getValue("Implementation-Version");
            String buildId = mainAttrs.getValue("Macaloton-Build-Id");
            String mixinConfigs = mainAttrs.getValue("MixinConfigs");
            String mixinConnector = mainAttrs.getValue("MixinConnector");
            String mcVersion = mainAttrs.getValue("Fabric-Minecraft-Version");

            if (!EXPECTED_MOD_NAME.equals(implTitle)) {
                errors.add(label + ": manifest Implementation-Title expected '" + EXPECTED_MOD_NAME + "', got '" + implTitle + "'");
            }
            if (!expectedVersion.equals(implVersion)) {
                errors.add(label + ": manifest Implementation-Version expected '" + expectedVersion + "', got '" + implVersion + "'");
            }
            if (!expectedBuildId.equals(buildId)) {
                errors.add(label + ": manifest Macaloton-Build-Id expected '" + expectedBuildId + "', got '" + buildId + "'");
            }
            if (mixinConfigs == null || !Arrays.asList(mixinConfigs.split(",")).stream()
                    .map(String::trim).toList().contains(EXPECTED_MIXIN_CONFIG)) {
                errors.add(label + ": manifest MixinConfigs missing '" + EXPECTED_MIXIN_CONFIG + "' (got '" + mixinConfigs + "')");
            }
            if (!EXPECTED_MIXIN_CONNECTOR.equals(mixinConnector)) {
                errors.add(label + ": manifest MixinConnector expected '" + EXPECTED_MIXIN_CONNECTOR + "', got '" + mixinConnector + "'");
            }

            JsonObject fabricMod = readJsonEntry(jar, "fabric.mod.json", label, errors);
            if (fabricMod != null) {
                verifyFabricModConsistency(label, fabricMod, expectedVersion, mcVersion, errors);
            }

            JsonObject mixinJson = readJsonEntry(jar, EXPECTED_MIXIN_CONFIG, label, errors);
            if (mixinJson != null) {
                verifyMixinConfig(jar, label, mixinJson, errors);
            }

            for (String classEntry : REQUIRED_RUNTIME_CLASSES) {
                if (jar.getJarEntry(classEntry) == null) {
                    errors.add(label + ": missing required class " + classEntry);
                }
            }

            for (String ctorClass : PUBLIC_NOARG_CTOR_CLASSES) {
                JarEntry entry = jar.getJarEntry(ctorClass);
                if (entry == null) {
                    continue;
                }
                ClassModel model = parseClass(jar, entry);
                boolean hasPublicNoArgCtor = false;
                for (MethodModel method : model.methods()) {
                    if (method.flags().has(AccessFlag.PUBLIC)
                            && method.methodName().equalsString("<init>")
                            && method.methodType().equalsString("()V")) {
                        hasPublicNoArgCtor = true;
                        break;
                    }
                }
                if (!hasPublicNoArgCtor) {
                    errors.add(label + ": " + ctorClass + " lacks required public <init>()V constructor");
                }
            }

            for (String traceClass : TRACE_ATTRIBUTE_CLASSES) {
                JarEntry entry = jar.getJarEntry(traceClass);
                if (entry == null) {
                    continue;
                }
                ClassModel model = parseClass(jar, entry);
                if (model.findAttribute(Attributes.sourceFile()).isEmpty()) {
                    errors.add(label + ": " + traceClass + " missing SourceFile attribute");
                }
                boolean hasLineNumbers = false;
                for (MethodModel method : model.methods()) {
                    if (method.code().flatMap(code -> code.findAttribute(Attributes.lineNumberTable())).isPresent()) {
                        hasLineNumbers = true;
                        break;
                    }
                }
                if (!hasLineNumbers) {
                    errors.add(label + ": " + traceClass + " missing LineNumberTable attribute");
                }
            }
        }
    }

    private static void verifyFabricModConsistency(
            String label,
            JsonObject fabricMod,
            String expectedVersion,
            String manifestMcVersion,
            List<String> errors
    ) {
        String modId = getAsString(fabricMod, "id");
        String modName = getAsString(fabricMod, "name");
        String modVersion = getAsString(fabricMod, "version");
        String license = getAsString(fabricMod, "license");

        if (!EXPECTED_MOD_ID.equals(modId)) {
            errors.add(label + ": fabric.mod.json id expected '" + EXPECTED_MOD_ID + "', got '" + modId + "'");
        }
        if (!EXPECTED_MOD_NAME.equals(modName)) {
            errors.add(label + ": fabric.mod.json name expected '" + EXPECTED_MOD_NAME + "', got '" + modName + "'");
        }
        if (!expectedVersion.equals(modVersion)) {
            errors.add(label + ": fabric.mod.json version expected '" + expectedVersion + "', got '" + modVersion + "'");
        }
        if (!EXPECTED_LICENSE.equals(license)) {
            errors.add(label + ": fabric.mod.json license expected '" + EXPECTED_LICENSE + "', got '" + license + "'");
        }

        boolean foundMixin = false;
        JsonArray mixins = fabricMod.getAsJsonArray("mixins");
        if (mixins != null) {
            for (JsonElement elem : mixins) {
                if (elem.isJsonPrimitive() && EXPECTED_MIXIN_CONFIG.equals(elem.getAsString())) {
                    foundMixin = true;
                    break;
                }
            }
        }
        if (!foundMixin) {
            errors.add(label + ": fabric.mod.json mixins missing '" + EXPECTED_MIXIN_CONFIG + "'");
        }

        if (manifestMcVersion != null && !manifestMcVersion.isBlank()) {
            JsonObject depends = fabricMod.getAsJsonObject("depends");
            JsonElement mcDep = depends != null ? depends.get("minecraft") : null;
            boolean matchesMc = false;
            if (mcDep != null && mcDep.isJsonPrimitive()) {
                matchesMc = manifestMcVersion.equals(mcDep.getAsString());
            } else if (mcDep != null && mcDep.isJsonArray()) {
                for (JsonElement el : mcDep.getAsJsonArray()) {
                    if (el.isJsonPrimitive() && manifestMcVersion.equals(el.getAsString())) {
                        matchesMc = true;
                        break;
                    }
                }
            }
            if (!matchesMc) {
                errors.add(label + ": fabric.mod.json depends.minecraft inconsistent with manifest Fabric-Minecraft-Version '" + manifestMcVersion + "'");
            }
        }
    }

    private static void verifyMixinConfig(
            JarFile jar,
            String label,
            JsonObject mixinJson,
            List<String> errors
    ) {
        if (!mixinJson.has("required") || !mixinJson.get("required").getAsBoolean()) {
            errors.add(label + ": " + EXPECTED_MIXIN_CONFIG + " must set required=true");
        }
        String pkg = getAsString(mixinJson, "package");
        if (pkg == null || pkg.isBlank()) {
            errors.add(label + ": " + EXPECTED_MIXIN_CONFIG + " missing 'package'");
            return;
        }
        String pkgPath = pkg.replace('.', '/');
        int resolvedCount = 0;
        for (String section : List.of("client", "mixins", "server")) {
            JsonElement elem = mixinJson.get(section);
            if (elem == null || !elem.isJsonArray()) {
                continue;
            }
            for (JsonElement item : elem.getAsJsonArray()) {
                if (!item.isJsonPrimitive()) {
                    errors.add(label + ": non-string entry in " + EXPECTED_MIXIN_CONFIG + " " + section);
                    continue;
                }
                String className = item.getAsString().trim();
                String entryPath = pkgPath + "/" + className.replace('.', '/') + ".class";
                if (jar.getJarEntry(entryPath) == null) {
                    errors.add(label + ": mixin class does not resolve in JAR: " + entryPath);
                } else {
                    resolvedCount++;
                }
            }
        }
        if (resolvedCount == 0) {
            errors.add(label + ": " + EXPECTED_MIXIN_CONFIG + " resolved 0 mixin classes");
        }
    }

    private static void verifyChecksums(Path checksumsFile, List<Path> expectedJars, List<String> errors) throws IOException {
        List<String> lines = Files.readAllLines(checksumsFile, StandardCharsets.UTF_8);
        Map<String, String> recordedHashes = new HashMap<>();
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            Matcher m = CHECKSUM_LINE.matcher(trimmed);
            if (!m.matches()) {
                errors.add("checksums.txt malformed or missing timestamp entry: " + trimmed);
                continue;
            }
            recordedHashes.put(m.group(2), m.group(1));
        }

        for (Path jarPath : expectedJars) {
            String name = jarPath.getFileName().toString();
            String recorded = recordedHashes.get(name);
            if (recorded == null) {
                errors.add("checksums.txt missing entry for " + name);
                continue;
            }
            String actual = sha1(jarPath);
            if (!actual.equals(recorded)) {
                errors.add("checksums.txt SHA-1 mismatch for " + name + ": expected " + actual + ", got " + recorded);
            }
        }
    }

    private static JsonObject readJsonEntry(JarFile jar, String entryName, String label, List<String> errors) throws IOException {
        JarEntry entry = jar.getJarEntry(entryName);
        if (entry == null) {
            errors.add(label + ": missing " + entryName);
            return null;
        }
        try (InputStream in = jar.getInputStream(entry)) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            JsonElement elem = JsonParser.parseString(text);
            if (!elem.isJsonObject()) {
                errors.add(label + ": " + entryName + " is not a JSON object");
                return null;
            }
            return elem.getAsJsonObject();
        } catch (RuntimeException e) {
            errors.add(label + ": failed to parse " + entryName + " (" + e.getClass().getSimpleName() + ")");
            return null;
        }
    }

    private static ClassModel parseClass(JarFile jar, JarEntry entry) throws IOException {
        try (InputStream in = jar.getInputStream(entry)) {
            return ClassFile.of().parse(in.readAllBytes());
        }
    }

    private static String getAsString(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        return el != null && el.isJsonPrimitive() ? el.getAsString() : null;
    }

    private static String sha1(Path path) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(Files.readAllBytes(path));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
