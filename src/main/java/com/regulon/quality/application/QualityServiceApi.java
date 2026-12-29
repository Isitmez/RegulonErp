package com.regulon.quality.application;

import com.regulon.quality.domain.*;
import com.regulon.security.domain.Session;
import java.util.List;

public interface QualityServiceApi {
    List<DefectType> catalogue(Session session,boolean includeInactive);
    DefectType createDefect(Session session,String code,String name,DefectCategory category,Severity severity);
    DefectType updateDefect(Session session,long defectId,String name,DefectCategory category,Severity severity,boolean active);
    InspectionOutcome recordInspection(Session session,String operationKey,long inspectionId,long acceptedQty,long rejectedQty,
                                              java.util.Map<Long,Long> found,AqlLevel majorAql,AqlLevel minorAql);
    InspectionOutcome outcome(Session session,long inspectionId);
    QualityWork work(Session session);
    QualityStats stats(Session session,java.time.LocalDate from,java.time.LocalDate to);
    QualityInspection createInspection(Session session,String inspectionNumber,long sewingRecordId,long warehouseId,long inspectedQty);
    QualityInspection decide(Session session,String operationKey,long inspectionId,long acceptedQty,long rejectedQty,String rejectionReason);
    QualityInspection get(Session session,long inspectionId);
    List<QualityInspection> list(Session session,long productionId);
    List<QualityInspection> list(Session session,long productionId,int limit,int offset);
    List<QualityDecision> history(Session session,long inspectionId);
    QualitySummary summary(Session session,long productionId);
    List<FinishedStock> finishedStock(Session session,long productionId);
}
