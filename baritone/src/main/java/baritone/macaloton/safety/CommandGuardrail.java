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

package baritone.macaloton.safety;

import baritone.macaloton.config.MacalotonConfig;

import java.util.List;

/**
 * Evaluates LLM-generated commands against {@link MacalotonConfig#getBlockedCommands()}
 * and {@link MacalotonConfig#getAllowedCommandPrefixes()}.
 */
public final class CommandGuardrail {

    private CommandGuardrail() {
    }

    public record Decision(boolean allowed, String normalizedCommand, String reason) {
        public static Decision allow(String normalizedCommand) {
            return new Decision(true, normalizedCommand, null);
        }

        public static Decision block(String normalizedCommand, String reason) {
            return new Decision(false, normalizedCommand, reason);
        }
    }

    public static Decision evaluate(String rawCommand, MacalotonConfig config) {
        if (rawCommand == null || rawCommand.isBlank()) {
            return Decision.block("", "Empty command");
        }
        String stripped = rawCommand.trim();
        if (stripped.indexOf('\n') >= 0 || stripped.indexOf('\r') >= 0 || stripped.indexOf(';') >= 0) {
            return Decision.block(stripped, "Command chaining/newlines are disallowed");
        }
        String normalized = normalizeCommand(stripped);
        if (normalized.isEmpty()) {
            return Decision.block("", "Empty command");
        }
        if (config == null || !config.isSafetyEnabled()) {
            return Decision.allow(normalized);
        }

        for (String blocked : config.getBlockedCommands()) {
            if (matchesPrefix(normalized, blocked)) {
                return Decision.block(normalized, "Blocked command rule: '" + blocked.trim() + "'");
            }
        }

        List<String> allowed = config.getAllowedCommandPrefixes();
        if (!allowed.isEmpty()) {
            boolean matched = false;
            for (String prefix : allowed) {
                if (matchesPrefix(normalized, prefix)) {
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                return Decision.block(normalized, "Not in allowedCommandPrefixes");
            }
        }

        return Decision.allow(normalized);
    }

    static String normalizeCommand(String raw) {
        String s = raw.trim();
        while (s.startsWith("#") || s.startsWith("/")) {
            s = s.substring(1).trim();
        }
        return s.replaceAll("\\s+", " ");
    }

    static boolean matchesPrefix(String normalizedCommand, String rawPrefix) {
        if (rawPrefix == null || rawPrefix.isBlank()) {
            return false;
        }
        String prefix = normalizeCommand(rawPrefix);
        if (prefix.isEmpty()) {
            return false;
        }
        if (normalizedCommand.equalsIgnoreCase(prefix)) {
            return true;
        }
        return normalizedCommand.length() > prefix.length()
                && normalizedCommand.regionMatches(true, 0, prefix, 0, prefix.length())
                && normalizedCommand.charAt(prefix.length()) == ' ';
    }
}
