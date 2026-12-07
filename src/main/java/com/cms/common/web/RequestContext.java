package com.cms.common.web;

import org.slf4j.MDC;

/** Access to the current request's correlation id, populated by {@link RequestIdFilter}. */
public final class RequestContext {

    public static final String REQUEST_ID_HEADER = "X-Request-ID";
    public static final String REQUEST_ID_ATTRIBUTE = "cms.requestId";
    public static final String IP_HASH_ATTRIBUTE = "cms.ipHash";
    private static final String MDC_KEY = "requestId";
    private static final String MDC_IP_HASH = "ipHash";

    private RequestContext() {
    }

    public static String currentRequestId() {
        return MDC.get(MDC_KEY);
    }

    /**
     * Salted SHA-256 of the client address, populated per request. Audit rows store this
     * value, never a raw IP address.
     */
    public static String currentIpHash() {
        return MDC.get(MDC_IP_HASH);
    }

    static void setRequestId(String requestId) {
        MDC.put(MDC_KEY, requestId);
    }

    static void setIpHash(String ipHash) {
        MDC.put(MDC_IP_HASH, ipHash);
    }

    static void clear() {
        MDC.remove(MDC_KEY);
        MDC.remove(MDC_IP_HASH);
    }
}
