package com.regulon.sewing.application;

import com.regulon.security.domain.Session;
import com.regulon.sewing.domain.*;
import java.time.LocalDate;
import java.util.*;

public interface BundleServiceApi {
    List<Operator> operators(Session session);
    List<Operator> saveOperators(Session session,List<Operator> input);
    PieceRate pieceRate(Session session);
    PieceRate savePieceRate(Session session,long minuteRateMinor);
    List<BundleBatch> batches(Session session);
    List<CuttingBundle> createBundles(Session session,long cuttingId,int bundleSize);
    List<CuttingBundle> bundles(Session session,long cuttingId);
    BundleCard card(Session session,String bundleCode);
    ScanResult scan(Session session,String operationKey,String operatorCode,String bundleCode,int position,long rejected,String reason);
    BundleCard undo(Session session,long scanId);
    List<BundleScan> scans(Session session,LocalDate day);
    OperatorDay operatorDay(Session session,String operatorCode,LocalDate day);
    Payroll payroll(Session session,LocalDate from,LocalDate to);
}
