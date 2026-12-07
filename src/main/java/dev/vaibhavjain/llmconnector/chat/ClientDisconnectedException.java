package dev.vaibhavjain.llmconnector.chat;

/** The caller of a stream went away; the provider read is stopped and the call is recorded as aborted. */
public class ClientDisconnectedException extends RuntimeException {

    public ClientDisconnectedException(Throwable cause) {
        super("The client closed the stream", cause);
    }
}
