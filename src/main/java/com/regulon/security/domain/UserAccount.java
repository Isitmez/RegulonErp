package com.regulon.security.domain;

import java.util.Set;

/**
 * A user for administration: status, roles, whether sign-in is locked after failed attempts, the failed attempts
 * counted, and when the user last signed in and was added (epoch milliseconds, null when not recorded). Never contains
 * password hashes.
 */
public record UserAccount(long id, String username, boolean active, Set<Role> roles, boolean locked, int failedAttempts,
                          Long lastSignInMillis, Long addedMillis) {
    public UserAccount { roles = Set.copyOf(roles); }
}
