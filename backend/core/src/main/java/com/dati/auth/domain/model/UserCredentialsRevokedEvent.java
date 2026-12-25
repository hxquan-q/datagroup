package com.dati.auth.domain.model;

/**
 * Published inside the password reset transaction after a user's credentials are replaced. Listeners
 * run in the same transaction, so a rolled-back reset also restores any credentials they remove.
 */
public record UserCredentialsRevokedEvent(String userId) {
}
