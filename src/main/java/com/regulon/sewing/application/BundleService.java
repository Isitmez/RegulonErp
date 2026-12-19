package com.regulon.sewing.application;

import com.regulon.activity.persistence.ActivityRepository;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.numbering.DocumentType;
import com.regulon.numbering.Numbering;
import com.regulon.routing.persistence.RoutingRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import com.regulon.sewing.domain.*;
import com.regulon.sewing.persistence.BundleRepository;
import com.regulon.sewing.persistence.SewingLineRepository;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.*;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/**
 * The shop floor: operators, bundles of cut pieces, the scanning station and piece-rate pay. Each routing operation is
 * scanned once per bundle by the operator who did it; pay is fixed at scan time. The scan that does a bundle's last
 * missing operation posts its good and rejected pieces to sewing through {@link SewingService}, in the same transaction.
 */
public final class BundleService implements BundleServiceApi {
    static final String MODULE = "Shop Floor";
    private static final Set<String> ACTIVE = Set.of("CUTTING", "SEWING");
    private static final int MAX_BUNDLES = 1_000;

    private final TransactionManager transactions;
    private final Authorization authorization;
    private final BundleRepository bundles;
    private final SewingLineRepository lines;
    private final RoutingRepository routing;
    private final SewingService sewing;

    public BundleService(TransactionManager transactions,Authorization authorization,BundleRepository bundles,SewingLineRepository lines,RoutingRepository routing,SewingService sewing) {
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);
        this.bundles=Objects.requireNonNull(bundles);this.lines=Objects.requireNonNull(lines);
        this.routing=Objects.requireNonNull(routing);this.sewing=Objects.requireNonNull(sewing);
    }

    // ------------------------------------------------------------------ operators and rate

    public List<Operator> operators(Session session) {
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return bundles.operators(c);});
    }

    /** Adds operators with id 0 and updates the others; badge codes stay unique (case-insensitive). */
    public List<Operator> saveOperators(Session session,List<Operator> input) {
        if(input==null || input.isEmpty() || input.size()>500 || input.stream().anyMatch(Objects::isNull))invalid("Save 1 to 500 operators");
        var codes=new HashSet<String>();
        for(var operator:input) if(!codes.add(operator.code()))invalid("Badge code "+operator.code()+" is repeated");
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            for(var operator:input) {
                if(operator.lineId()!=null) lines.line(c,operator.lineId()).orElseThrow(()->missing("Sewing line"));
                var same=bundles.operatorByCode(c,operator.code());
                if(same.isPresent() && same.get().id()!=operator.id())rule("Badge code "+operator.code()+" is already used by "+same.get().name());
                if(operator.id()==0) bundles.insertOperator(c,operator);
                else { bundles.operator(c,operator.id()).orElseThrow(()->missing("Operator")); bundles.updateOperator(c,operator); }
            }
            ActivityRepository.record(c,actor,MODULE,"OPERATORS_SAVED",input.size()+" operator(s)",String.join(", ",input.stream().map(Operator::code).toList()));
            return bundles.operators(c);
        });
    }

    public PieceRate pieceRate(Session session) {
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return new PieceRate(bundles.minuteRate(c));});
    }

    /** Sets the pay per earned standard minute; scans already recorded keep their pay. */
    public PieceRate savePieceRate(Session session,long minuteRateMinor) {
        var rate=new PieceRate(minuteRateMinor);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            bundles.saveMinuteRate(c,rate.minuteRateMinor());
            ActivityRepository.record(c,actor,MODULE,"RATE_SAVED","Piece rate",rate.minuteRateMinor()+" minor per standard minute");
            return rate;
        });
    }

    // ------------------------------------------------------------------ bundles

    /** Completed cutting batches of active work orders (and every bundled batch), newest first. */
    public List<BundleBatch> batches(Session session) {
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return bundles.batches(c);});
    }

    /**
     * Splits a completed cutting batch into bundles of {@code bundleSize} pieces (the last one smaller), once per batch.
     * Each bundle carries the shade of the batch's fabric when all its allocated fabric lots share one.
     */
    public List<CuttingBundle> createBundles(Session session,long cuttingId,int bundleSize) {
        id(cuttingId);
        if(bundleSize<2 || bundleSize>100)invalid("Bundle size must be 2 to 100 pieces");
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            var batch=bundles.batch(c,cuttingId).orElseThrow(()->missing("Cutting record"));
            if(!batch.status().equals("COMPLETED"))rule("Only completed cutting batches can be bundled");
            if(!ACTIVE.contains(batch.productionStatus()))rule("Production is not in an active cutting/sewing stage");
            if(bundles.bundled(c,cuttingId))rule(batch.cuttingNumber()+" is already bundled");
            if(bundles.sewingProgress(c,cuttingId))rule(batch.cuttingNumber()+": sewing output was already entered by hand, so it cannot move to bundle scans");
            if((batch.completedQuantity()+bundleSize-1)/bundleSize>MAX_BUNDLES)rule("A batch makes at most "+MAX_BUNDLES+" bundles; choose a larger bundle size");
            var shades=bundles.fabricShades(c,cuttingId);
            String shade=shades.size()==1?shades.getFirst():null;
            long left=batch.completedQuantity();int sequence=0;
            while(left>0) {
                long quantity=Math.min(bundleSize,left);
                bundles.insertBundle(c,Numbering.next(c,DocumentType.BUNDLE,0),cuttingId,++sequence,quantity,shade,actor);
                left-=quantity;
            }
            ActivityRepository.record(c,actor,MODULE,"BUNDLED",batch.cuttingNumber(),sequence+" bundle(s) of up to "+bundleSize+" pieces; "+batch.completedQuantity()+" pieces");
            return bundles.bundles(c,cuttingId);
        });
    }

    public List<CuttingBundle> bundles(Session session,long cuttingId) {
        id(cuttingId);
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);
            bundles.batch(c,cuttingId).orElseThrow(()->missing("Cutting record"));return bundles.bundles(c,cuttingId);});
    }

    /** A bundle by its (scanned) code with its operations done and still to do. */
    public BundleCard card(Session session,String bundleCode) {
        String code=required(bundleCode,"Bundle code",64);
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);
            return card(c,bundles.bundleByCode(c,code).orElseThrow(()->missing("Bundle")));});
    }

    // ------------------------------------------------------------------ scanning

    /**
     * Records that the operator with badge {@code operatorCode} did routing operation {@code position} on the whole bundle,
     * with {@code rejected} pieces found bad (a reason is then required). When this is the bundle's last missing operation
     * its good pieces (quantity minus all its rejects) and rejects are posted as sewing progress; the scan is refused when
     * the batch has not been received into sewing.
     */
    public ScanResult scan(Session session,String operationKey,String operatorCode,String bundleCode,int position,long rejected,String reason) {
        String key=required(operationKey,"Operation key",128);
        String badge=required(operatorCode,"Operator badge",32);
        String code=required(bundleCode,"Bundle code",64);
        if(position<1 || position>200)invalid("Operation position must be 1 to 200");
        if(rejected<0 || rejected>10_000)invalid("Rejected pieces must be 0 to 10000");
        String why=rejected==0?null:optional(reason,"Reject reason",500);
        if(rejected>0 && why==null)invalid("A reject reason is required");
        var today=LocalDate.now();
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            if(bundles.scanExists(c,key))throw new RegulonException(ErrorCode.DUPLICATE_OPERATION,"This scan was already recorded");
            var operator=bundles.operatorByCode(c,badge).orElseThrow(()->missing("Operator"));
            if(!operator.active())rule("Operator "+operator.code()+" is not active");
            var bundle=bundles.bundleByCode(c,code).orElseThrow(()->missing("Bundle"));
            if(bundle.completed())rule(bundle.bundleCode()+" is finished; its output is already in sewing");
            var steps=routing.routing(c,bundle.productId()).steps();
            if(steps.isEmpty())rule(bundle.productCode()+" has no sewing routing; add its operations first");
            if(position>steps.size())rule("Operation "+position+" is not in the routing of "+bundle.productCode());
            var step=steps.get(position-1);
            var done=bundles.scans(c,bundle.id());
            for(var scan:done) if(scan.position()==position)rule(position+". "+scan.operationName()+" was already scanned on "+bundle.bundleCode()+" by "+scan.operatorCode());
            long rejects=done.stream().mapToLong(BundleScan::rejected).sum()+rejected;
            if(rejects>bundle.quantity())rule("Rejects would exceed the "+bundle.quantity()+" pieces of "+bundle.bundleCode());
            long pay=new PieceRate(bundles.minuteRate(c)).pay(bundle.quantity(),step.samMilli());
            long scanId=bundles.insertScan(c,key,bundle.id(),operator.id(),position,step.name(),step.machine(),step.samMilli(),bundle.quantity(),
                    rejected,why,pay,operator.lineId(),today,actor);
            var positions=new HashSet<Integer>();
            for(var scan:done) positions.add(scan.position());
            positions.add(position);
            boolean finished=true;
            for(int p=1;p<=steps.size();p++) if(!positions.contains(p)) { finished=false; break; }
            if(finished) {
                long good=bundle.quantity()-rejects;
                var reasons=new LinkedHashSet<String>();
                for(var scan:bundles.scans(c,bundle.id())) if(scan.rejectReason()!=null) reasons.add(scan.rejectReason());
                String joined=reasons.isEmpty()?null:String.join("; ",reasons);
                if(joined!=null && joined.length()>500) joined=joined.substring(0,497)+"...";
                var posted=sewing.progressFromBundle(c,actor,"BUNDLE:"+bundle.bundleCode(),bundle.cuttingId(),good,rejects,joined,today);
                bundles.complete(c,bundle.id(),posted.recordId(),posted.progressId(),good,rejects);
                ActivityRepository.record(c,actor,MODULE,"BUNDLE_COMPLETED",bundle.bundleCode(),good+" good, "+rejects+" rejected; posted to "+posted.sewingNumber());
            }
            var scan=bundles.scan(c,scanId).orElseThrow(()->missing("Bundle scan"));
            var card=card(c,bundles.bundle(c,bundle.id()).orElseThrow(()->missing("Bundle")));
            return new ScanResult(scan,card,OperatorDay.of(operator,today,bundles.scansOn(c,today,operator.id())));
        });
    }

    /** A supervisor removes a scan made today by mistake, as long as its bundle has not been finished. */
    public BundleCard undo(Session session,long scanId) {
        id(scanId);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            var scan=bundles.scan(c,scanId).orElseThrow(()->missing("Bundle scan"));
            if(bundles.completed(c,scan.bundleId()))rule(scan.bundleCode()+" is finished and its output is in sewing; its scans cannot be undone");
            if(!scan.workDate().equals(LocalDate.now()))rule("Only today's scans can be undone");
            bundles.deleteScan(c,scanId);
            ActivityRepository.record(c,actor,MODULE,"SCAN_UNDONE",scan.bundleCode(),
                    scan.position()+". "+scan.operationName()+" by "+scan.operatorCode()+" ("+scan.quantity()+" pieces)");
            return card(c,bundles.bundle(c,scan.bundleId()).orElseThrow(()->missing("Bundle")));
        });
    }

    /** All scans of a day, newest first. */
    public List<BundleScan> scans(Session session,LocalDate day) {
        if(day==null)invalid("Day is required");
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return bundles.scansOn(c,day,null);});
    }

    /** An operator's tally on a day (the scanning station shows today's). */
    public OperatorDay operatorDay(Session session,String operatorCode,LocalDate day) {
        String badge=required(operatorCode,"Operator badge",32);
        if(day==null)invalid("Day is required");
        return transactions.inTransaction(c->{
            authorization.require(c,session,Permission.READ_OPERATIONS);
            var operator=bundles.operatorByCode(c,badge).orElseThrow(()->missing("Operator"));
            return OperatorDay.of(operator,day,bundles.scansOn(c,day,operator.id()));
        });
    }

    // ------------------------------------------------------------------ pay

    /** Piece-rate pay for scans dated {@code from} to {@code to} (at most 366 days). */
    public Payroll payroll(Session session,LocalDate from,LocalDate to) {
        if(from==null || to==null || to.isBefore(from))invalid("Choose a period whose end is not before its start");
        if(from.plusDays(366).isBefore(to))invalid("A pay period is at most one year");
        return transactions.inTransaction(c->{
            authorization.require(c,session,Permission.READ_OPERATIONS);
            return new Payroll(from,to,bundles.minuteRate(c),bundles.payByOperator(c,from,to),bundles.payByOperation(c,from,to));
        });
    }

    // ------------------------------------------------------------------ helpers

    /** The style's current routing with the scans done; scans of operations no longer in the routing stay visible. */
    private BundleCard card(Connection c,CuttingBundle bundle) throws SQLException {
        var steps=routing.routing(c,bundle.productId()).steps();
        var byPosition=new HashMap<Integer,BundleScan>();
        for(var scan:bundles.scans(c,bundle.id())) byPosition.put(scan.position(),scan);
        var result=new ArrayList<BundleCard.Step>();
        for(int i=0;i<steps.size();i++) {
            var step=steps.get(i);var scan=byPosition.remove(i+1);
            result.add(scan==null?new BundleCard.Step(i+1,step.name(),step.machine(),step.samMilli(),null)
                    :new BundleCard.Step(i+1,scan.operationName(),scan.machine(),scan.samMilli(),scan));
        }
        for(var scan:new TreeMap<>(byPosition).values()) result.add(new BundleCard.Step(scan.position(),scan.operationName(),scan.machine(),scan.samMilli(),scan));
        return new BundleCard(bundle,result);
    }

    private static void rule(String message) { throw new RegulonException(ErrorCode.BUSINESS_RULE,message); }
}
