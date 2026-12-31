package org.mavai.punit.api.spec;

/** Attempts and, when the protocol supplied them, split usage for one model invocation. */
public record ModelExchange(int attempts, Usage usage) {
    /** Input and output tokens reported by the endpoint. */
    public record Usage(long inputTokens, long outputTokens) {}
}
