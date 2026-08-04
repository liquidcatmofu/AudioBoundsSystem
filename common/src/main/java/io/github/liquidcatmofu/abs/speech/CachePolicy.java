package io.github.liquidcatmofu.abs.speech;

public enum CachePolicy {
    USE_OR_CREATE,
    CACHE_ONLY,
    BYPASS_READ,
    BYPASS_WRITE,
    NO_CACHE;

    public boolean readsCache() {
        return this == USE_OR_CREATE || this == CACHE_ONLY || this == BYPASS_WRITE;
    }

    public boolean writesCache() {
        return this == USE_OR_CREATE || this == BYPASS_READ;
    }
}
