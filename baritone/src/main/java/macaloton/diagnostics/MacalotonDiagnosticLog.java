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

import macaloton.config.MacalotonConfigManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Compact, structured diagnostic log at {@code config/macaloton/logs/macaloton.log}.
 * Strictly excludes secrets, API keys, chat content, and player names.
 */
public final class MacalotonDiagnosticLog {

    public static final long DEFAULT_MAX_BYTES = 1_048_576L;
    private static final int MAX_TOKEN_LENGTH = 96;
    private static final DateTimeFormatter TS_FORMAT = DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC);

    private static volatile MacalotonDiagnosticLog globalInstance;

    private final Path logFile;
    private final LongSupplier clockMs;
    private final long maxBytes;

    public MacalotonDiagnosticLog(Path logFile) {
        this(logFile, System::currentTimeMillis, DEFAULT_MAX_BYTES);
    }

    public MacalotonDiagnosticLog(Path logFile, LongSupplier clockMs, long maxBytes) {
        this.logFile = Objects.requireNonNull(logFile, "logFile");
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        this.maxBytes = Math.max(4096L, maxBytes);
    }

    public static Path defaultLogPath(Path gameDir) {
        return Objects.requireNonNull(gameDir, "gameDir")
                .resolve("config")
                .resolve("macaloton")
                .resolve("logs")
                .resolve("macaloton.log");
    }

    public static MacalotonDiagnosticLog initializeGlobal(Path gameDir) {
        MacalotonDiagnosticLog instance = new MacalotonDiagnosticLog(defaultLogPath(gameDir));
        globalInstance = instance;
        return instance;
    }

    public static MacalotonDiagnosticLog global() {
        return globalInstance;
    }

    public Path getLogFile() {
        return logFile;
    }

    public void logStartup(BuildMetadata.Info info) {
        String version = info != null ? sanitizeToken(info.version()) : BuildMetadata.FALLBACK_VERSION;
        String buildId = info != null ? sanitizeToken(info.buildId()) : BuildMetadata.FALLBACK_BUILD_ID;
        append("INFO", "STARTUP version=" + version + " buildId=" + buildId);
    }

    public void logConfigLoad(MacalotonConfigManager.LoadState state, boolean secretsFallback, int warningCount) {
        String level = (state == MacalotonConfigManager.LoadState.DEFAULTED_ON_ERROR || secretsFallback) ? "WARN" : "INFO";
        append(level, "CONFIG_LOAD state=" + (state != null ? state.name() : "UNKNOWN")
                + " secretsFallback=" + secretsFallback
                + " warnings=" + Math.max(0, warningCount));
    }

    public void logHookFailure(String component, String exceptionType, long count) {
        append("WARN", "HOOK_FAILURE component=" + sanitizeToken(component)
                + " exception=" + sanitizeToken(exceptionType)
                + " count=" + Math.max(0L, count));
    }

    public void logCircuitBreakerTripped(String component, int failuresInWindow, long windowMs) {
        append("ERROR", "CIRCUIT_BREAKER_TRIPPED component=" + sanitizeToken(component)
                + " failuresInWindow=" + Math.max(0, failuresInWindow)
                + " windowMs=" + Math.max(0L, windowMs));
    }

    private synchronized void append(String level, String eventBody) {
        try {
            Path parent = this.logFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            if (Files.isRegularFile(this.logFile) && Files.size(this.logFile) >= this.maxBytes) {
                Path rotated = this.logFile.resolveSibling(this.logFile.getFileName().toString() + ".1");
                Files.move(this.logFile, rotated, StandardCopyOption.REPLACE_EXISTING);
            }
            String timestamp = TS_FORMAT.format(Instant.ofEpochMilli(this.clockMs.getAsLong()));
            String line = timestamp + " [" + level + "] " + eventBody + System.lineSeparator();
            Files.writeString(
                    this.logFile,
                    line,
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND
            );
        } catch (Throwable ignored) {
            // Diagnostics must never crash or throw back into game code.
        }
    }

    static String sanitizeToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return "unknown";
        }
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), MAX_TOKEN_LENGTH));
        for (int i = 0; i < raw.length() && sb.length() < MAX_TOKEN_LENGTH; i++) {
            char c = raw.charAt(i);
            if (c >= 0x21 && c <= 0x7E) {
                sb.append(c);
            } else if (Character.isWhitespace(c)) {
                sb.append('_');
            }
        }
        return sb.length() == 0 ? "unknown" : sb.toString();
    }
}
