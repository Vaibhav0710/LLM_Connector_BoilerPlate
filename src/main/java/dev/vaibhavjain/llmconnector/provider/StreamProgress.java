package dev.vaibhavjain.llmconnector.provider;

/**
 * What a stream has delivered so far. Adapters feed it (the feed methods are public so an adapter for a new protocol
 * can live in any package); each piece of text is passed straight on to the listener. If the stream stops early, the
 * usage known so far is still here to be recorded.
 */
public final class StreamProgress {

    private final StreamListener listener;
    private final StringBuilder content = new StringBuilder();
    private boolean started;
    private Integer promptTokens;
    private Integer completionTokens;
    private String finishReason;

    public StreamProgress(StreamListener listener) {
        this.listener = listener;
    }

    /** True once the provider has sent any data, i.e. once it may have started to bill. */
    public boolean started() {
        return started;
    }

    /** Usage reported so far, or null if the provider has reported none yet. */
    public TokenCounts usage() {
        if (promptTokens == null && completionTokens == null) {
            return null;
        }
        return new TokenCounts(ProviderCalls.orZero(promptTokens), ProviderCalls.orZero(completionTokens));
    }

    public ChatResult toResult() {
        return new ChatResult(content.toString(), finishReason, usage());
    }

    /** Called for every event the provider sends; marks the stream as started and tells the listener. */
    public void activity() {
        started = true;
        listener.onActivity();
    }

    public void text(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        content.append(text);
        listener.onText(text);
    }

    public void promptTokens(Integer tokens) {
        if (tokens != null) {
            promptTokens = tokens;
        }
    }

    public void completionTokens(Integer tokens) {
        if (tokens != null) {
            completionTokens = tokens;
        }
    }

    public void usage(TokenCounts counts) {
        if (counts != null) {
            promptTokens = counts.promptTokens();
            completionTokens = counts.completionTokens();
        }
    }

    /** Takes the provider's raw reason; it is normalised like non-streamed replies. */
    public void finishReason(String raw) {
        if (raw != null) {
            finishReason = FinishReasons.normalize(raw);
        }
    }

    public void blocked() {
        finishReason = FinishReasons.BLOCKED;
    }
}
