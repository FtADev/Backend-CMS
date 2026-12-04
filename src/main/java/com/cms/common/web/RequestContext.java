package com.cms.common.web;

import org.slf4j.MDC;

/** Access to the current request's correlation id, populated by {@link RequestIdFilter}. */
public final class RequestContext {

    public static final String REQUEST_ID_HEADER = "X-Request-ID";
    public static final String REQUEST_ID_ATTRIBUTE = "cms.requestId";
    private static final String MDC_KEY = "requestId";

    private RequestContext() {
    }

    public static String currentRequestId() {
        return MDC.get(MDC_KEY);
    }

    static void setRequestId(String requestId) {
        MDC.put(MDC_KEY, requestId);
    }

    static void clear() {
        MDC.remove(MDC_KEY);
    }
}
