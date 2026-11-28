package com.costpilot.auth.dto;

public record CsrfTokenResponse(String headerName, String token) {
}
