package com.regulon.sewing.domain;

/** A recorded scan, the bundle after it (completed when it was the last operation) and the operator's tally today. */
public record ScanResult(BundleScan scan, BundleCard card, OperatorDay tally) { }
