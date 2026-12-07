package dev.vaibhavjain.llmconnector.provider;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Who wrote a message in a conversation. */
public enum ChatRole {
    @JsonProperty("system") SYSTEM,
    @JsonProperty("user") USER,
    @JsonProperty("assistant") ASSISTANT
}
