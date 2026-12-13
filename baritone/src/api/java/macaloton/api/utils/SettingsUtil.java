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

package macaloton.api.utils;

import macaloton.api.MacalotonAPI;
import macaloton.api.Settings;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;

import java.awt.*;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SettingsUtil {

    private static final Logger LOGGER = LoggerFactory.getLogger("Macaloton");

    public static final String SETTINGS_DEFAULT_NAME = "macaloton-settings.txt";
    public static final String LEGACY_SETTINGS_DEFAULT_NAME = "settings.txt";
    private static final Pattern SETTING_PATTERN = Pattern.compile("^(?<setting>[^ ]+) +(?<value>.+)"); // key and value split by the first space
    private static final DateTimeFormatter BACKUP_TS_FMT =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);
    private static final Map<String, String> LEGACY_SETTING_ALIASES = Map.of(
            "allowjumpat256", "allowjumpatbuildlimit",
            "shortbaritoneprefix", "shortmacalotonprefix"
    );


    private static boolean isComment(String line) {
        return line.startsWith("#") || line.startsWith("//");
    }

    private static void forEachLine(Path file, Consumer<String> consumer) throws IOException {
        try (BufferedReader scan = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            while ((line = scan.readLine()) != null) {
                if (line.isEmpty() || isComment(line)) {
                    continue;
                }
                consumer.accept(line);
            }
        }
    }

    public static void readAndApply(Settings settings, String settingsName) {
        Minecraft mc = Minecraft.getInstance();
        Path gameDir = mc != null ? mc.gameDirectory.toPath() : Path.of(".");
        readAndApply(settings, gameDir, settingsName, msg -> {
            LOGGER.warn(msg);
            if (Minecraft.getInstance() != null) {
                Helper.HELPER.logDirect(msg);
            }
        });
    }

    public static void readAndApply(Settings settings, Path gameDir, String settingsName, Consumer<String> messageSink) {
        Path primary = settingsPath(gameDir, settingsName);
        Path target = primary;
        boolean usingLegacy = false;
        if (!Files.exists(primary)) {
            Path legacy = legacySettingsPath(gameDir, settingsName);
            if (Files.exists(legacy)) {
                target = legacy;
                usingLegacy = true;
            }
        }

        if (usingLegacy) {
            emit(messageSink, "Reading legacy Baritone settings from " + target.getFileName() + ".");
        }

        try {
            forEachLine(target, line -> {
                Matcher matcher = SETTING_PATTERN.matcher(line);
                if (!matcher.matches()) {
                    emit(messageSink, "Invalid syntax in setting file: " + line);
                    return;
                }

                String settingName = mapSettingAlias(matcher.group("setting").toLowerCase(Locale.ROOT));
                String settingValue = matcher.group("value");
                try {
                    parseAndApply(settings, settingName, settingValue);
                } catch (Exception ex) {
                    emit(messageSink, "Unable to parse setting line '" + line + "': " + ex.getClass().getSimpleName());
                }
            });
        } catch (NoSuchFileException ignored) {
            emit(messageSink, "Macaloton settings file not found, resetting.");
        } catch (IOException | UncheckedIOException ex) {
            Path backup = backupUnreadableSettingsFile(target);
            if (backup != null) {
                emit(messageSink, "Settings file unreadable (" + ex.getClass().getSimpleName()
                        + "); backed up to " + backup.getFileName() + ", using default values.");
            } else {
                emit(messageSink, "Exception while reading Macaloton settings (" + ex.getClass().getSimpleName() + "); using default values.");
            }
        } catch (Exception ex) {
            emit(messageSink, "Exception while reading Macaloton settings (" + ex.getClass().getSimpleName() + "), some settings may stay default!");
        }
    }

    static String mapSettingAlias(String lowerSettingName) {
        if (lowerSettingName == null) {
            return null;
        }
        return LEGACY_SETTING_ALIASES.getOrDefault(lowerSettingName, lowerSettingName);
    }

    static Path settingsPath(Path gameDir, String name) {
        return gameDir.resolve("config").resolve("macaloton").resolve(name);
    }

    static Path legacySettingsPath(Path gameDir, String name) {
        String legacyName = SETTINGS_DEFAULT_NAME.equals(name) ? LEGACY_SETTINGS_DEFAULT_NAME : name;
        return gameDir.resolve("baritone").resolve(legacyName);
    }

    private static void emit(Consumer<String> sink, String message) {
        if (sink != null) {
            sink.accept(message);
        }
    }

    private static Path backupUnreadableSettingsFile(Path sourceFile) {
        try {
            if (sourceFile == null || !Files.isRegularFile(sourceFile)) {
                return null;
            }
            String stamp = BACKUP_TS_FMT.format(Instant.now());
            String baseName = sourceFile.getFileName().toString() + ".bad-" + stamp;
            Path target = sourceFile.resolveSibling(baseName);
            int counter = 1;
            while (Files.exists(target)) {
                target = sourceFile.resolveSibling(baseName + "-" + counter++);
            }
            Files.move(sourceFile, target, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } catch (IOException ignored) {
            return null;
        }
    }

    public static synchronized void save(Settings settings) {
        try {
            Path settingsFile = settingsByName(SETTINGS_DEFAULT_NAME);
            if (settingsFile.getParent() != null) {
                Files.createDirectories(settingsFile.getParent());
            }
            try (BufferedWriter out = Files.newBufferedWriter(settingsFile, StandardCharsets.UTF_8)) {
                for (Settings.Setting setting : modifiedSettings(settings)) {
                    out.write(settingToString(setting) + "\n");
                }
            }
        } catch (Exception ex) {
            if (Minecraft.getInstance() != null) {
                Helper.HELPER.logDirect("Exception thrown while saving Macaloton settings!");
            }
            LOGGER.warn("Failed to save Macaloton settings", ex);
        }
    }

    private static Path settingsByName(String name) {
        return settingsPath(Minecraft.getInstance().gameDirectory.toPath(), name);
    }

    public static List<Settings.Setting> modifiedSettings(Settings settings) {
        List<Settings.Setting> modified = new ArrayList<>();
        for (Settings.Setting setting : settings.allSettings) {
            if (setting.value == null) {
                System.out.println("NULL SETTING?" + setting.getName());
                continue;
            }
            if (setting.isJavaOnly()) {
                continue; // NO
            }
            if (setting.value == setting.defaultValue) {
                continue;
            }
            modified.add(setting);
        }
        return modified;
    }

    /**
     * Gets the type of a setting and returns it as a string, with package names stripped.
     * <p>
     * For example, if the setting type is {@code java.util.List<java.lang.String>}, this function returns
     * {@code List<String>}.
     *
     * @param setting The setting
     * @return The type
     */
    public static String settingTypeToString(Settings.Setting setting) {
        return setting.getType().getTypeName()
                .replaceAll("(?:\\w+\\.)+(\\w+)", "$1");
    }

    public static <T> String settingValueToString(Settings.Setting<T> setting, T value) throws IllegalArgumentException {
        Parser io = Parser.getParser(setting.getType());

        if (io == null) {
            throw new IllegalStateException("Missing " + setting.getValueClass() + " " + setting.getName());
        }

        return io.toString(setting.getType(), value);
    }

    public static String settingValueToString(Settings.Setting setting) throws IllegalArgumentException {
        //noinspection unchecked
        return settingValueToString(setting, setting.value);
    }

    public static String settingDefaultToString(Settings.Setting setting) throws IllegalArgumentException {
        //noinspection unchecked
        return settingValueToString(setting, setting.defaultValue);
    }

    public static String maybeCensor(int coord) {
        if (MacalotonAPI.getSettings().censorCoordinates.value) {
            return "<censored>";
        }

        return Integer.toString(coord);
    }

    public static String settingToString(Settings.Setting setting) throws IllegalStateException {
        if (setting.isJavaOnly()) {
            return setting.getName();
        }

        return setting.getName() + " " + settingValueToString(setting);
    }

    /**
     * Deprecated. Use {@link Settings.Setting#isJavaOnly()} instead.
     *
     * @param setting The Setting
     * @return true if the setting can not be set or read by the user
     */
    @Deprecated
    public static boolean javaOnlySetting(Settings.Setting setting) {
        return setting.isJavaOnly();
    }

    public static void parseAndApply(Settings settings, String settingName, String settingValue) throws IllegalStateException, NumberFormatException {
        Settings.Setting setting = settings.byLowerName.get(settingName);
        if (setting == null) {
            throw new IllegalStateException("No setting by that name");
        }
        Class intendedType = setting.getValueClass();
        ISettingParser ioMethod = Parser.getParser(setting.getType());
        Object parsed = ioMethod.parse(setting.getType(), settingValue);
        if (!intendedType.isInstance(parsed)) {
            throw new IllegalStateException(ioMethod + " parser returned incorrect type, expected " + intendedType + " got " + parsed + " which is " + parsed.getClass());
        }
        setting.value = parsed;
    }

    private interface ISettingParser<T> {

        T parse(Type type, String raw);

        String toString(Type type, T value);

        boolean accepts(Type type);
    }

    private enum Parser implements ISettingParser {

        DOUBLE(Double.class, Double::parseDouble),
        BOOLEAN(Boolean.class, Boolean::parseBoolean),
        INTEGER(Integer.class, Integer::parseInt),
        FLOAT(Float.class, Float::parseFloat),
        LONG(Long.class, Long::parseLong),
        STRING(String.class, String::new),
        MIRROR(Mirror.class, Mirror::valueOf, Mirror::name),
        ROTATION(Rotation.class, Rotation::valueOf, Rotation::name),
        COLOR(
                Color.class,
                str -> new Color(Integer.parseInt(str.split(",")[0]), Integer.parseInt(str.split(",")[1]), Integer.parseInt(str.split(",")[2])),
                color -> color.getRed() + "," + color.getGreen() + "," + color.getBlue()
        ),
        VEC3I(
                Vec3i.class,
                str -> new Vec3i(Integer.parseInt(str.split(",")[0]), Integer.parseInt(str.split(",")[1]), Integer.parseInt(str.split(",")[2])),
                vec -> vec.getX() + "," + vec.getY() + "," + vec.getZ()
        ),
        BLOCK(
                Block.class,
                str -> BlockUtils.stringToBlockRequired(str.trim()),
                BlockUtils::blockToString
        ),
        ITEM(
            Item.class,
                str -> BuiltInRegistries.ITEM.get(Identifier.parse(str.trim())).map(Holder.Reference::value).orElse(null),
                item -> BuiltInRegistries.ITEM.getKey(item).toString()
        ),
        LIST() {
            @Override
            public Object parse(Type type, String raw) {
                Type elementType = ((ParameterizedType) type).getActualTypeArguments()[0];
                Parser parser = Parser.getParser(elementType);
                return Stream.of(raw.split(","))
                        .map(s -> parser.parse(elementType, s))
                        .collect(Collectors.toList());
            }

            @Override
            public String toString(Type type, Object value) {
                Type elementType = ((ParameterizedType) type).getActualTypeArguments()[0];
                Parser parser = Parser.getParser(elementType);

                return ((List<?>) value).stream()
                        .map(o -> parser.toString(elementType, o))
                        .collect(Collectors.joining(","));
            }

            @Override
            public boolean accepts(Type type) {
                return List.class.isAssignableFrom(TypeUtils.resolveBaseClass(type));
            }
        },
        MAPPING() {
            @Override
            public Object parse(Type type, String raw) {
                Type keyType = ((ParameterizedType) type).getActualTypeArguments()[0];
                Type valueType = ((ParameterizedType) type).getActualTypeArguments()[1];
                Parser keyParser = Parser.getParser(keyType);
                Parser valueParser = Parser.getParser(valueType);

                return Stream.of(raw.split(",(?=[^,]*->)"))
                        .map(s -> s.split("->"))
                        .collect(Collectors.toMap(s -> keyParser.parse(keyType, s[0]), s -> valueParser.parse(valueType, s[1])));
            }

            @Override
            public String toString(Type type, Object value) {
                Type keyType = ((ParameterizedType) type).getActualTypeArguments()[0];
                Type valueType = ((ParameterizedType) type).getActualTypeArguments()[1];
                Parser keyParser = Parser.getParser(keyType);
                Parser valueParser = Parser.getParser(valueType);

                return ((Map<?, ?>) value).entrySet().stream()
                        .map(o -> keyParser.toString(keyType, o.getKey()) + "->" + valueParser.toString(valueType, o.getValue()))
                        .collect(Collectors.joining(","));
            }

            @Override
            public boolean accepts(Type type) {
                return Map.class.isAssignableFrom(TypeUtils.resolveBaseClass(type));
            }
        };

        private final Class<?> cla$$;
        private final Function<String, Object> parser;
        private final Function<Object, String> toString;

        Parser() {
            this.cla$$ = null;
            this.parser = null;
            this.toString = null;
        }

        <T> Parser(Class<T> cla$$, Function<String, T> parser) {
            this(cla$$, parser, Object::toString);
        }

        <T> Parser(Class<T> cla$$, Function<String, T> parser, Function<T, String> toString) {
            this.cla$$ = cla$$;
            this.parser = parser::apply;
            this.toString = x -> toString.apply((T) x);
        }

        @Override
        public Object parse(Type type, String raw) {
            Object parsed = this.parser.apply(raw);
            Objects.requireNonNull(parsed);
            return parsed;
        }

        @Override
        public String toString(Type type, Object value) {
            return this.toString.apply(value);
        }

        @Override
        public boolean accepts(Type type) {
            return type instanceof Class && this.cla$$.isAssignableFrom((Class) type);
        }

        public static Parser getParser(Type type) {
            return Stream.of(values())
                    .filter(parser -> parser.accepts(type))
                    .findFirst().orElse(null);
        }
    }
}
