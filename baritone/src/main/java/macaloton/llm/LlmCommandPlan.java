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

package macaloton.llm;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Validated strict JSON plan returned by an LLM provider:
 * {@code {"commands": ["..."], "reply": "..."}}.
 */
public final class LlmCommandPlan {

    private final List<String> commands;
    private final String reply;

    public LlmCommandPlan(List<String> commands, String reply) {
        this.commands = Collections.unmodifiableList(new ArrayList<>(commands));
        this.reply = reply == null ? "" : reply;
    }

    public List<String> getCommands() {
        return commands;
    }

    public String getReply() {
        return reply;
    }

    /**
     * Parses and validates strict JSON output matching {@code {"commands": ["..."], "reply": "..."}}.
     */
    public static LlmCommandPlan parseStrict(String rawContent) {
        if (rawContent == null || rawContent.isBlank()) {
            throw new IllegalArgumentException("Empty LLM response content");
        }
        String candidate = stripOuterCodeFence(rawContent.trim());
        JsonElement root;
        try {
            root = JsonParser.parseString(candidate);
        } catch (JsonParseException e) {
            throw new IllegalArgumentException("Malformed JSON: " + e.getMessage(), e);
        }
        if (!root.isJsonObject()) {
            throw new IllegalArgumentException("LLM output must be a JSON object");
        }
        JsonObject obj = root.getAsJsonObject();

        JsonElement commandsElem = obj.get("commands");
        if (commandsElem == null || !commandsElem.isJsonArray()) {
            throw new IllegalArgumentException("Missing or non-array 'commands' field");
        }
        JsonArray arr = commandsElem.getAsJsonArray();
        List<String> parsedCommands = new ArrayList<>(arr.size());
        for (JsonElement elem : arr) {
            if (!elem.isJsonPrimitive() || !((JsonPrimitive) elem).isString()) {
                throw new IllegalArgumentException("Every entry in 'commands' must be a string");
            }
            String cmd = normalizeCommand(elem.getAsString());
            if (!cmd.isEmpty()) {
                parsedCommands.add(cmd);
            }
        }

        JsonElement replyElem = obj.get("reply");
        if (replyElem == null || !replyElem.isJsonPrimitive() || !((JsonPrimitive) replyElem).isString()) {
            throw new IllegalArgumentException("Missing or non-string 'reply' field");
        }
        return new LlmCommandPlan(parsedCommands, replyElem.getAsString().trim());
    }

    /**
     * Extracts {@code choices[0].message.content} from an OpenAI-compatible chat completion JSON response.
     */
    public static String extractAssistantContent(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            throw new IllegalArgumentException("Empty HTTP response body");
        }
        JsonElement root;
        try {
            root = JsonParser.parseString(responseBody);
        } catch (JsonParseException e) {
            throw new IllegalArgumentException("Malformed HTTP JSON response", e);
        }
        if (!root.isJsonObject()) {
            throw new IllegalArgumentException("Response body is not a JSON object");
        }
        JsonObject obj = root.getAsJsonObject();
        JsonElement choicesElem = obj.get("choices");
        if (choicesElem == null || !choicesElem.isJsonArray()) {
            throw new IllegalArgumentException("Response missing 'choices' array");
        }
        JsonArray choices = choicesElem.getAsJsonArray();
        if (choices.isEmpty() || !choices.get(0).isJsonObject()) {
            throw new IllegalArgumentException("Response missing valid first choice");
        }
        JsonObject first = choices.get(0).getAsJsonObject();
        JsonElement messageElem = first.get("message");
        if (messageElem == null || !messageElem.isJsonObject()) {
            throw new IllegalArgumentException("Response choice missing 'message' object");
        }
        JsonObject message = messageElem.getAsJsonObject();
        JsonElement contentElem = message.get("content");
        if (contentElem == null || !contentElem.isJsonPrimitive() || !((JsonPrimitive) contentElem).isString()) {
            throw new IllegalArgumentException("Response choice missing string 'message.content'");
        }
        return contentElem.getAsString();
    }

    private static String stripOuterCodeFence(String text) {
        if (!text.startsWith("```") || !text.endsWith("```")) {
            return text;
        }
        int firstNewline = text.indexOf('\n');
        int lastFence = text.lastIndexOf("```");
        if (firstNewline < 0 || lastFence <= firstNewline) {
            return text;
        }
        return text.substring(firstNewline + 1, lastFence).trim();
    }

    private static String normalizeCommand(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("#") || trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1).trim();
        }
        return trimmed;
    }
}
