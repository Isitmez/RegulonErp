package com.regulon.sewing.domain;

import com.regulon.routing.domain.Machine;
import java.util.List;

/** A bundle at the scanning station: its routing operations in order, each with the scan that did it (null = still to do). */
public record BundleCard(CuttingBundle bundle, List<Step> steps) {
    public BundleCard { steps = List.copyOf(steps); }

    public record Step(int position, String name, Machine machine, long samMilli, BundleScan scan) {
        public boolean done() { return scan != null; }
    }

    public List<Step> remaining() { return steps.stream().filter(s -> !s.done()).toList(); }

    public boolean completed() { return bundle.completed(); }
}
