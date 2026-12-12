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

package baritone.macaloton.llm.dto;

import com.google.gson.annotations.SerializedName;

import java.util.List;

/**
 * OpenAI-compatible {@code /v1/chat/completions} JSON request payload.
 */
public class ChatCompletionRequest {

    @SerializedName("model")
    private final String model;

    @SerializedName("messages")
    private final List<Message> messages;

    @SerializedName("temperature")
    private final double temperature;

    @SerializedName("max_tokens")
    private final int maxTokens;

    public ChatCompletionRequest(String model, List<Message> messages, double temperature, int maxTokens) {
        this.model = model;
        this.messages = messages;
        this.temperature = temperature;
        this.maxTokens = maxTokens;
    }

    public static class Message {

        @SerializedName("role")
        private final String role;

        @SerializedName("content")
        private final String content;

        public Message(String role, String content) {
            this.role = role;
            this.content = content;
        }
    }
}
