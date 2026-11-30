package com.regulon.security.domain;

/**
 * Accounts and sign-in security at a glance: users, active users, active administrators, accounts locked now, successful
 * and failed sign-ins in the last 30 days, and the last backup (epoch milliseconds and who made it; null when never).
 */
public record SecuritySummary(int users, int activeUsers, int administrators, int lockedAccounts, long signIns30Days, long failedSignIns30Days,
                              Long lastBackupMillis, String lastBackupBy) { }
