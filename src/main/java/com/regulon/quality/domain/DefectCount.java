package com.regulon.quality.domain;

/** How many times a defect was found (on one inspection, or in a period). */
public record DefectCount(DefectType type, long quantity) { }
