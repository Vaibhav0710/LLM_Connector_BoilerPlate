package dev.vaibhavjain.llmconnector.provider;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Finds the adapter for a provider type. Fails at startup unless every type has exactly one adapter. */
@Component
public class ProviderRegistry {

    private final Map<ProviderType, ProviderAdapter> adapters = new EnumMap<>(ProviderType.class);

    public ProviderRegistry(List<ProviderAdapter> adapters) {
        for (ProviderAdapter adapter : adapters) {
            if (this.adapters.putIfAbsent(adapter.type(), adapter) != null) {
                throw new IllegalStateException("More than one adapter for provider type " + adapter.type());
            }
        }
        List<ProviderType> missing = Arrays.stream(ProviderType.values())
                .filter(type -> !this.adapters.containsKey(type))
                .toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("No adapter for provider type(s) " + missing);
        }
    }

    public ProviderAdapter adapterFor(ProviderType type) {
        return adapters.get(type);
    }
}
