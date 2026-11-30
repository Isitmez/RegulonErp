package com.regulon.security.domain;

/** A security event with the names of who did it and whom it concerned (null when not recorded, e.g. unknown sign-in). */
public record SecurityLogEntry(long id, long occurredAtMillis, String event, String actor, String subject) { }
