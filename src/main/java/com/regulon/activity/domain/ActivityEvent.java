package com.regulon.activity.domain;
/** A factual event from an existing ledger or a newly recorded service mutation. */
public record ActivityEvent(String time,String actorName,String module,String action,String record,String detail) { }
