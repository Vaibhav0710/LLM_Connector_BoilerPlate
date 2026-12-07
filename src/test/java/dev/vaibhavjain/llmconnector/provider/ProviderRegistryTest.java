package dev.vaibhavjain.llmconnector.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class ProviderRegistryTest {

    private record FakeAdapter(ProviderType type) implements ProviderAdapter {
        @Override
        public ChatResult chat(ChatCommand command) {
            return new ChatResult("", "stop", null);
        }

        @Override
        public void stream(ChatCommand command, StreamProgress progress) {
        }
    }

    private static final FakeAdapter OPENAI = new FakeAdapter(ProviderType.OPENAI_COMPATIBLE);
    private static final FakeAdapter ANTHROPIC = new FakeAdapter(ProviderType.ANTHROPIC);
    private static final FakeAdapter GEMINI = new FakeAdapter(ProviderType.GEMINI);

    @Test
    void picksTheAdapterForEachProviderType() {
        ProviderRegistry registry = new ProviderRegistry(List.of(OPENAI, ANTHROPIC, GEMINI));

        assertThat(registry.adapterFor(ProviderType.OPENAI_COMPATIBLE)).isSameAs(OPENAI);
        assertThat(registry.adapterFor(ProviderType.ANTHROPIC)).isSameAs(ANTHROPIC);
        assertThat(registry.adapterFor(ProviderType.GEMINI)).isSameAs(GEMINI);
    }

    @Test
    void failsAtStartupWhenAProviderTypeHasNoAdapter() {
        assertThatThrownBy(() -> new ProviderRegistry(List.of(OPENAI, ANTHROPIC)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GEMINI");
    }

    @Test
    void failsAtStartupWhenTwoAdaptersClaimTheSameType() {
        assertThatThrownBy(() -> new ProviderRegistry(List.of(OPENAI, ANTHROPIC, GEMINI, new FakeAdapter(ProviderType.GEMINI))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GEMINI");
    }
}
