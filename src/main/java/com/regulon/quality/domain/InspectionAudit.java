package com.regulon.quality.domain;

/** AQL audit of an inspection: sample, AQL levels, defects found by severity and the verdict. */
public record InspectionAudit(long inspectionId, int sampleSize, AqlLevel major, AqlLevel minor, long criticalFound, long majorFound,
                              long minorFound, Verdict verdict, String auditedAt) { }
