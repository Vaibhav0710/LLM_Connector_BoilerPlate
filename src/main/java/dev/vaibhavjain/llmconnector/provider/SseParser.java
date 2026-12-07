package dev.vaibhavjain.llmconnector.provider;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.function.Consumer;

/**
 * Reads Server-Sent Events and hands over the {@code data} of each one. Event names, ids and comments carry nothing
 * we need, but every line read is reported, because a comment such as {@code : OPENROUTER PROCESSING} still proves
 * the provider is alive.
 */
final class SseParser {

    private static final String DATA_FIELD = "data:";

    private SseParser() {
    }

    static void forEachData(BufferedReader reader, Runnable onLine, Consumer<String> onData) throws IOException {
        StringBuilder data = null;
        String line;
        while ((line = reader.readLine()) != null) {
            onLine.run();
            if (line.isEmpty()) {
                if (data != null) {
                    onData.accept(data.toString());
                    data = null;
                }
            } else if (line.startsWith(DATA_FIELD)) {
                String value = line.substring(DATA_FIELD.length());
                value = value.startsWith(" ") ? value.substring(1) : value;
                data = data == null ? new StringBuilder(value) : data.append('\n').append(value);
            }
        }
        if (data != null) {
            onData.accept(data.toString());
        }
    }
}
