package com.regulon.cutting.domain;

/** A recorded approval to cut a lot of a different shade than the customer order already uses for that material. */
public record ShadeApproval(long allocationId, long lotId, String shade, String reason, String approvedBy, String approvedAt) { }
