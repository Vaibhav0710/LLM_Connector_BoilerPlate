package dev.vaibhavjain.llmconnector.usage;

/** How trustworthy a recorded usage row is. */
public enum UsageStatus {
    /** The provider reported the token counts. */
    COMPLETED,
    /** The caller disconnected mid-stream; counts are whatever was known, often zero. */
    ABORTED,
    /** The call finished but the provider reported no usage. */
    USAGE_UNKNOWN
}
