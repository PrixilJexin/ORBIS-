package com.orbis.security;

/** A request limiter keyed by caller (IP address, API key id, ...). */
public interface RateLimit {
    /** @return true if the call is allowed, false if the caller is over its limit. */
    boolean tryAcquire(String key);
}
