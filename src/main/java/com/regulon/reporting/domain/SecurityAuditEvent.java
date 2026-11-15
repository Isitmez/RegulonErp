package com.regulon.reporting.domain;

public record SecurityAuditEvent(long id,Long actorUserId,String eventType,Long subjectUserId,long occurredAtMillis) { }
