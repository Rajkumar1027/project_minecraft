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

package macaloton.whisper;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts sender and message body from system-chat whisper lines when servers
 * format {@code /w} or {@code /msg} via plugin system messages instead of {@code MSG_COMMAND_INCOMING}.
 */
public final class WhisperParser {

    public static final int MAX_INPUT_LENGTH = 4096;

    private static final Pattern VANILLA_WHISPER = Pattern.compile("^([A-Za-z0-9_]{1,16}) whispers to you: (.+)$");
    private static final Pattern BRACKET_ARROW = Pattern.compile("^\\[([A-Za-z0-9_]{1,16}) -> ([^\\]]+)] (.+)$");
    private static final Pattern FROM_PREFIX = Pattern.compile("^From ([A-Za-z0-9_]{1,16}): (.+)$");
    private static final Pattern FROM_PAREN = Pattern.compile("^\\(From\\s+(?:\\[[^\\]]+\\]\\s+)?([A-Za-z0-9_]{1,16})(?:\\s*->\\s*[^)]+)?\\)(?::)?\\s+(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern FORMATTING_CODES = Pattern.compile("\u00A7.");

    private WhisperParser() {
    }

    public record IncomingWhisper(String sender, String message) {
    }

    public static String stripFormattingCodes(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        return FORMATTING_CODES.matcher(raw).replaceAll("");
    }

    public static IncomingWhisper parseSystemWhisper(String rawText, String localPlayerName) {
        if (rawText == null || rawText.isBlank() || rawText.length() > MAX_INPUT_LENGTH) {
            return null;
        }
        try {
            String clean = stripFormattingCodes(rawText).trim();
            if (clean.isEmpty()) {
                return null;
            }

            Matcher vanilla = VANILLA_WHISPER.matcher(clean);
            if (vanilla.matches()) {
                return createWhisper(vanilla.group(1), vanilla.group(2));
            }

            Matcher bracket = BRACKET_ARROW.matcher(clean);
            if (bracket.matches()) {
                String target = bracket.group(2).trim();
                if ("me".equalsIgnoreCase(target)
                        || "you".equalsIgnoreCase(target)
                        || (localPlayerName != null && !localPlayerName.isBlank() && localPlayerName.equalsIgnoreCase(target))) {
                    return createWhisper(bracket.group(1), bracket.group(3));
                }
            }

            Matcher from = FROM_PREFIX.matcher(clean);
            if (from.matches()) {
                return createWhisper(from.group(1), from.group(2));
            }

            Matcher fromParen = FROM_PAREN.matcher(clean);
            if (fromParen.matches()) {
                return createWhisper(fromParen.group(1), fromParen.group(2));
            }
        } catch (Throwable ignored) {
            return null;
        }

        return null;
    }

    private static IncomingWhisper createWhisper(String sender, String body) {
        if (sender == null || sender.isBlank() || body == null) {
            return null;
        }
        String cleanBody = body.trim();
        if (cleanBody.isEmpty()) {
            return null;
        }
        return new IncomingWhisper(sender, cleanBody);
    }
}
