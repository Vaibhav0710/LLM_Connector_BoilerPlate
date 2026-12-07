package dev.vaibhavjain.llmconnector.provider;

/** Receives a stream as it arrives. Throwing from either method stops the stream. */
@FunctionalInterface
public interface StreamListener {

    /** A new piece of the answer. */
    void onText(String text);

    /**
     * The provider sent something, with or without answer text (e.g. hidden thinking). Lets the caller's side prove
     * it is still connected during long silences in the answer itself.
     */
    default void onActivity() {
    }
}
