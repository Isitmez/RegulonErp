package com.regulon.quality.domain;

/** Defect classification used for AQL: critical defects are never accepted, major and minor have their own AQL. */
public enum Severity { CRITICAL, MAJOR, MINOR }
