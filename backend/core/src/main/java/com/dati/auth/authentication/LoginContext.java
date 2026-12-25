package com.dati.auth.authentication;

/**
 * Caller details of one login request, recorded with its login log entry.
 */
public record LoginContext(String clientIp, String peerIp, String userAgent) {
}
