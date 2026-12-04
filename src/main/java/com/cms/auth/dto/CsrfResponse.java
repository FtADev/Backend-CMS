package com.cms.auth.dto;

public record CsrfResponse(String token, String headerName) {
}
