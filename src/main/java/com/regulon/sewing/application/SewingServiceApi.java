package com.regulon.sewing.application;

import com.regulon.security.domain.Session;
import com.regulon.sewing.domain.*;
import java.time.LocalDate;
import java.util.*;

public interface SewingServiceApi {
    SewingRecord receive(Session session,String sewingNumber,long cuttingRecordId,long receivedQty);
    SewingRecord recordProgress(Session session,String operationKey,long recordId,long completedQty,long rejectedQty,String rejectionReason);
    List<SewingLine> lines(Session session);
    List<SewingLine> saveLines(Session session,List<SewingLine> input);
    SewingBoard board(Session session,LocalDate day);
    List<SewingRecord> receiveAll(Session session,long lineId,List<Long> cuttingIds);
    SewingRecord assign(Session session,long recordId,long lineId);
    List<SewingRecord> recordOutputs(Session session,String operationKey,LocalDate day,List<SewingOutputInput> outputs);
    SewingRecord get(Session session,long recordId);
    List<SewingRecord> list(Session session,long productionId);
    List<SewingRecord> list(Session session,long productionId,int limit,int offset);
    List<SewingProgress> history(Session session,long recordId);
}
