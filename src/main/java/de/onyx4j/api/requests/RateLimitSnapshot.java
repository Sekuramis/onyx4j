package de.onyx4j.api.requests;

import java.time.Instant;

public record RateLimitSnapshot(String scope, long limit, long remaining, Instant resetAt) {}
