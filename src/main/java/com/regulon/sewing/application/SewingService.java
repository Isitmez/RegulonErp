package com.regulon.sewing.application;

import com.regulon.activity.persistence.ActivityRepository;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.numbering.DocumentType;
import com.regulon.numbering.Numbering;
import com.regulon.production.domain.ProductionOrder;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.production.persistence.ProductionRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import com.regulon.sewing.domain.*;
import com.regulon.sewing.persistence.SewingLineRepository;
import com.regulon.sewing.persistence.SewingRepository;
import com.regulon.subcontract.persistence.SubcontractRepository;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.*;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class SewingService implements SewingServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final SewingRepository sewing;
    private final ProductionRepository productions;
    private final SewingLineRepository lines;

    public SewingService(TransactionManager transactions,Authorization authorization,SewingRepository sewing,ProductionRepository productions,SewingLineRepository lines) {
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);
        this.sewing=Objects.requireNonNull(sewing);this.productions=Objects.requireNonNull(productions);this.lines=Objects.requireNonNull(lines);
    }

    public SewingRecord receive(Session session,String sewingNumber,long cuttingRecordId,long receivedQty) {
        String number=code(sewingNumber);id(cuttingRecordId);quantity(receivedQty,false);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            var record=receiveIn(c,actor,number,cuttingRecordId,receivedQty);
            var active=lines.lines(c).stream().filter(SewingLine::active).toList();
            if(active.size()==1) lines.assign(c,record.id(),active.getFirst().id()); // one line: no choice to make
            return record;
        });
    }

    private SewingRecord receiveIn(Connection c,long actor,String number,long cuttingRecordId,long receivedQty) throws SQLException {
        var cut=sewing.cutting(c,cuttingRecordId).orElseThrow(()->missing("Cutting record"));
        if(!cut.status().equals("COMPLETED"))rule("Only completed cutting quantities can transfer to sewing");
        var production=productions.find(c,cut.productionOrderId()).orElseThrow(()->missing("Production order"));
        active(production);
        long transferred=sewing.transferredFromCutting(c,cuttingRecordId);
        if(receivedQty>cut.completedQuantity()-transferred)rule("Sewing transfer exceeds untransferred cutting quantity");
        return sewing.insert(c,number,production.id(),cuttingRecordId,receivedQty,actor);
    }

    public SewingRecord recordProgress(Session session,String operationKey,long recordId,long completedQty,long rejectedQty,String rejectionReason) {
        id(recordId);String key=required(operationKey,"Operation key",128);quantity(completedQty,true);quantity(rejectedQty,true);
        if(completedQty+rejectedQty==0)invalid("Sewing progress must process at least one piece");
        String reason=optional(rejectionReason,"Rejection reason",500);
        if(rejectedQty>0 && reason==null)invalid("A rejection reason is required");
        if(rejectedQty==0 && reason!=null)invalid("A rejection reason requires rejected pieces");
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            manualEntry(c,recordId);
            long progress=progressIn(c,actor,key,recordId,completedQty,rejectedQty,reason);
            lines.outputDay(c,progress,lines.lineOf(c,recordId).orElse(null),LocalDate.now());
            return sewing.find(c,recordId).orElseThrow(()->missing("Sewing record"));
        });
    }

    /** Records finished and rejected pieces inside the caller's transaction; returns the progress entry id. */
    private long progressIn(Connection c,long actor,String key,long recordId,long completedQty,long rejectedQty,String reason) throws SQLException {
        if(sewing.operationExists(c,key))throw new RegulonException(ErrorCode.DUPLICATE_OPERATION,"Sewing progress was already recorded");
        var record=sewing.find(c,recordId).orElseThrow(()->missing("Sewing record"));
        var production=productions.find(c,record.productionOrderId()).orElseThrow(()->missing("Production order"));
        active(production);
        long reserved=new SubcontractRepository().reserved(c,recordId,0);
        if(record.status()!=SewingStatus.IN_PROGRESS || completedQty+rejectedQty>record.pendingQuantity()-reserved)
            rule(record.sewingNumber()+": progress exceeds internally available quantity; workshop assignments are reserved");
        long completed=record.completedQuantity()+completedQty;
        long rejected=record.rejectedQuantity()+rejectedQty;
        var status=completed+rejected==record.receivedQuantity()?SewingStatus.COMPLETED:SewingStatus.IN_PROGRESS;
        sewing.updateProgress(c,recordId,completed,rejected,status);
        long progress=sewing.progress(c,key,recordId,completedQty,rejectedQty,reason,actor);
        long processed=sewing.processedForProduction(c,production.id());
        long cut=sewing.completedCuttingForProduction(c,production.id());
        if(processed>production.quantity() || cut>production.quantity())rule("Production stage quantities are inconsistent");
        if(processed==production.quantity() && cut==production.quantity()) {
            productions.status(c,production.id(),ProductionStatus.QUALITY_CONTROL);
            productions.history(c,production.id(),production.status(),ProductionStatus.QUALITY_CONTROL,actor);
        }
        return progress;
    }

    /** Batches split into bundles get their output only from bundle scans (one source of truth). */
    private void manualEntry(Connection c,long recordId) throws SQLException {
        if(sewing.bundled(c,recordId))
            rule(sewing.find(c,recordId).map(SewingRecord::sewingNumber).orElse("Sewing record")+": this batch is tracked by bundle scans");
    }

    /** The sewing record and progress entry a finished bundle was posted to. */
    record BundleOutput(long recordId,String sewingNumber,long progressId) { }

    /**
     * Posts a finished bundle's good and rejected pieces as sewing progress inside the caller's transaction, through the
     * same checks as manual entry: on the earliest open sewing record of the cutting batch with enough pending pieces
     * (not reserved for a workshop), dated {@code day} on that record's line.
     */
    BundleOutput progressFromBundle(Connection c,long actor,String key,long cuttingId,long completedQty,long rejectedQty,String reason,LocalDate day) throws SQLException {
        var subcontract=new SubcontractRepository();
        var open=sewing.openForCutting(c,cuttingId);
        for(var record:open) {
            if(record.pendingQuantity()-subcontract.reserved(c,record.id(),0)<completedQty+rejectedQty) continue;
            long progress=progressIn(c,actor,key,record.id(),completedQty,rejectedQty,reason);
            lines.outputDay(c,progress,lines.lineOf(c,record.id()).orElse(null),day);
            return new BundleOutput(record.id(),record.sewingNumber(),progress);
        }
        throw new RegulonException(ErrorCode.BUSINESS_RULE,open.isEmpty()?"Receive this batch into sewing first"
                :"Receive this batch into sewing first: no open sewing record of it has "+(completedQty+rejectedQty)+" pieces pending");
    }

    // ------------------------------------------------------------------ lines, board and bulk entry

    public List<SewingLine> lines(Session session) {
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return lines.lines(c);});
    }

    /** Adds lines with id 0 and updates the others; lines not listed stay as they are. At least one line stays active. */
    public List<SewingLine> saveLines(Session session,List<SewingLine> input) {
        if(input==null || input.isEmpty() || input.size()>100 || input.stream().anyMatch(Objects::isNull))invalid("Save 1 to 100 lines");
        var codes=new HashSet<String>();
        for(var line:input) if(!codes.add(line.code().toUpperCase(Locale.ROOT)))invalid("Line code "+line.code()+" is repeated");
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            for(var line:input) {
                if(line.id()==0) lines.insert(c,line);
                else { lines.line(c,line.id()).orElseThrow(()->missing("Sewing line")); lines.update(c,line); }
            }
            var saved=lines.lines(c);
            if(saved.stream().noneMatch(SewingLine::active))rule("At least one sewing line must stay active");
            ActivityRepository.record(c,actor,"Sewing","LINES_SAVED",input.size()+" line(s)",String.join(", ",input.stream().map(SewingLine::code).toList()));
            return saved;
        });
    }

    /** The sewing floor on {@code day}: open work, waiting cut batches, line output and efficiency, last seven days. */
    public SewingBoard board(Session session,LocalDate day) {
        if(day==null)invalid("Day is required");
        return transactions.inTransaction(c->{
            authorization.require(c,session,Permission.READ_OPERATIONS);
            var subcontract=new SubcontractRepository();
            var work=new ArrayList<SewingBoard.Work>();
            for(var w:lines.work(c)) work.add(new SewingBoard.Work(w.recordId(),w.sewingNumber(),w.productionId(),w.productionNumber(),w.orderNumber(),w.customer(),
                    w.productCode(),w.productName(),w.size(),w.colour(),w.lineId(),w.lineCode(),w.received(),w.completed(),w.rejected(),
                    subcontract.reserved(c,w.recordId(),0),w.samMilli(),w.due()));
            var waiting=lines.waiting(c);
            var byLine=new HashMap<Long,long[]>();
            for(var row:lines.dayByLine(c,day)) byLine.put(row[0],row);
            int efficiency=productions.efficiencyBp(c);
            var lineDays=new ArrayList<SewingBoard.LineDay>();
            long earnedAll=0,availableAll=0,outputAll=0;
            for(var line:lines.lines(c)) {
                var row=byLine.getOrDefault(line.id(),new long[]{line.id(),0,0,0});
                var mine=work.stream().filter(w->Objects.equals(w.lineId(),line.id())).toList();
                long wip=mine.stream().mapToLong(SewingBoard.Work::available).sum();
                if(!line.active() && row[1]==0 && row[2]==0 && wip==0) continue;
                long weighted=0,pieces=0;
                for(var w:mine) if(w.samMilli()!=null && w.samMilli()>0) { weighted+=w.samMilli()*w.available(); pieces+=w.available(); }
                Long target=pieces==0?null:Math.round(line.availableMinutes()*1000.0*efficiency/10_000.0/(weighted/(double)pieces));
                Integer bp=line.availableMinutes()==0?null:(int)Math.round(row[3]*10.0/line.availableMinutes());
                lineDays.add(new SewingBoard.LineDay(line,row[1],row[2],row[3],line.availableMinutes(),row[3]==0&&row[1]>0?null:bp,target,wip));
                if(line.active()) { earnedAll+=row[3]; availableAll+=line.availableMinutes(); }
            }
            for(var row:byLine.values()) outputAll+=row[1];
            Integer efficiencyAll=availableAll==0||earnedAll==0?null:(int)Math.round(earnedAll*10.0/availableAll);
            var week=new ArrayList<SewingBoard.DayOutput>();
            var recorded=new HashMap<LocalDate,SewingBoard.DayOutput>();
            for(var d:lines.days(c,day.minusDays(6),day)) recorded.put(d.day(),d);
            for(int i=6;i>=0;i--) week.add(recorded.getOrDefault(day.minusDays(i),new SewingBoard.DayOutput(day.minusDays(i),0,0)));
            long inSewing=work.stream().mapToLong(SewingBoard.Work::pending).sum();
            long waitingPieces=waiting.stream().mapToLong(SewingBoard.Waiting::quantity).sum();
            return new SewingBoard(day,inSewing,waitingPieces,outputAll,efficiencyAll,work,waiting,lineDays,week);
        });
    }

    /**
     * Receives every listed completed cutting batch (all waiting ones when {@code cuttingIds} is empty) into sewing on
     * {@code lineId} in one transaction, each with all its pieces not received yet. Returns the new sewing records.
     */
    public List<SewingRecord> receiveAll(Session session,long lineId,List<Long> cuttingIds) {
        id(lineId);
        var wanted=cuttingIds==null?Set.<Long>of():new HashSet<>(cuttingIds);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            var line=lines.line(c,lineId).orElseThrow(()->missing("Sewing line"));
            if(!line.active())rule("Line "+line.code()+" is not active");
            var created=new ArrayList<SewingRecord>();
            for(var waiting:lines.waiting(c)) {
                if(!wanted.isEmpty() && !wanted.contains(waiting.cuttingId())) continue;
                var record=receiveIn(c,actor,Numbering.next(c,DocumentType.SEWING,0),waiting.cuttingId(),waiting.quantity());
                lines.assign(c,record.id(),lineId);
                created.add(record);
            }
            if(created.isEmpty())rule("No cut pieces are waiting for sewing");
            ActivityRepository.record(c,actor,"Sewing","RECEIVED_ALL",line.code(),created.size()+" batch(es); "+created.stream().mapToLong(SewingRecord::receivedQuantity).sum()+" pieces");
            return List.copyOf(created);
        });
    }

    /** Moves open sewing work to another active line. */
    public SewingRecord assign(Session session,long recordId,long lineId) {
        id(recordId);id(lineId);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            var record=sewing.find(c,recordId).orElseThrow(()->missing("Sewing record"));
            if(record.status()!=SewingStatus.IN_PROGRESS)rule("Only open sewing work can move to another line");
            var line=lines.line(c,lineId).orElseThrow(()->missing("Sewing line"));
            if(!line.active())rule("Line "+line.code()+" is not active");
            lines.assign(c,recordId,lineId);
            ActivityRepository.record(c,actor,"Sewing","LINE_ASSIGNED",record.sewingNumber(),line.code());
            return record;
        });
    }

    /**
     * Records a day's output for many sewing records in one transaction: each row is checked like single progress
     * entry and the whole entry is rejected if one row fails. {@code day} may be up to 60 days back, not in the future.
     */
    public List<SewingRecord> recordOutputs(Session session,String operationKey,LocalDate day,List<SewingOutputInput> outputs) {
        String key=required(operationKey,"Operation key",100);
        if(day==null || day.isAfter(LocalDate.now()) || day.isBefore(LocalDate.now().minusDays(60)))invalid("Output day must be within the last 60 days");
        if(outputs==null || outputs.isEmpty() || outputs.size()>500 || outputs.stream().anyMatch(Objects::isNull))invalid("Enter output for 1 to 500 sewing records");
        var ids=new HashSet<Long>();
        for(var output:outputs) if(!ids.add(output.recordId()))invalid("A sewing record appears twice in the entry");
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            var result=new ArrayList<SewingRecord>();
            long completed=0,rejected=0;
            for(var output:outputs) {
                manualEntry(c,output.recordId());
                long progress=progressIn(c,actor,key+":"+output.recordId(),output.recordId(),output.completed(),output.rejected(),output.reason());
                lines.outputDay(c,progress,lines.lineOf(c,output.recordId()).orElse(null),day);
                result.add(sewing.find(c,output.recordId()).orElseThrow(()->missing("Sewing record")));
                completed+=output.completed(); rejected+=output.rejected();
            }
            ActivityRepository.record(c,actor,"Sewing","OUTPUT_RECORDED",day.toString(),outputs.size()+" record(s); "+completed+" completed, "+rejected+" rejected");
            return List.copyOf(result);
        });
    }

    // ------------------------------------------------------------------ reading

    public SewingRecord get(Session session,long recordId) {
        id(recordId);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);
            return sewing.find(c,recordId).orElseThrow(()->missing("Sewing record"));});
    }

    public List<SewingRecord> list(Session session,long productionId) { return list(session,productionId,100,0); }
    public List<SewingRecord> list(Session session,long productionId,int limit,int offset) {
        id(productionId);page(limit,offset);
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);
            productions.find(c,productionId).orElseThrow(()->missing("Production order"));return sewing.list(c,productionId,limit,offset);});
    }

    public List<SewingProgress> history(Session session,long recordId) {
        id(recordId);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);
            sewing.find(c,recordId).orElseThrow(()->missing("Sewing record"));return sewing.history(c,recordId);});
    }

    private static void quantity(long quantity,boolean zeroAllowed) {
        if(quantity<(zeroAllowed?0:1)||quantity>1_000_000_000L)invalid("Sewing quantity must be a supported whole-piece amount");
    }
    private static void active(ProductionOrder order) {
        if(order.status()!=ProductionStatus.CUTTING && order.status()!=ProductionStatus.SEWING)rule("Production is not in an active cutting/sewing stage");
    }
    private static void rule(String message) { throw new RegulonException(ErrorCode.BUSINESS_RULE,message); }
}
