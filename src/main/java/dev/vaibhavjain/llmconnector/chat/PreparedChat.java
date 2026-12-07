package dev.vaibhavjain.llmconnector.chat;

import dev.vaibhavjain.llmconnector.model.ModelDefinition;
import dev.vaibhavjain.llmconnector.provider.ChatCommand;
import java.util.UUID;

/** A chat that passed every check (model, key, budget) and is ready to send. */
public record PreparedChat(UUID requestId, ModelDefinition model, ChatCommand command) {}
