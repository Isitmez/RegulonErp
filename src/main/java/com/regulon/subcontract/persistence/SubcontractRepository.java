package com.regulon.subcontract.persistence;

import com.regulon.subcontract.domain.*;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

public final class SubcontractRepository {
    public long insert(Connection c,String number,long production,long supplier,long quantity,LocalDate due,long cost,long actor)throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO subcontract_jobs(job_number,production_order_id,supplier_id,quantity,due_date,agreed_cost_minor,created_by) VALUES(?,?,?,?,?,?,?)")) {
            s.setString(1,number);s.setLong(2,production);s.setLong(3,supplier);s.setLong(4,quantity);s.setString(5,due.toString());s.setLong(6,cost);s.setLong(7,actor);s.executeUpdate();return lastId(c);
        }catch(SQLException e){throw translate(e);}
    }
    public long assigned(Connection c,long production)throws SQLException {
        try(var s=c.prepareStatement("SELECT COALESCE(sum(quantity),0) FROM subcontract_jobs WHERE production_order_id=?")){
            s.setLong(1,production);try(var r=s.executeQuery()){r.next();return r.getLong(1);}
        }
    }
    public Optional<SubcontractJob> find(Connection c,long id)throws SQLException {
        try(var s=c.prepareStatement("SELECT * FROM subcontract_jobs WHERE id=?")){s.setLong(1,id);try(var r=s.executeQuery()){return r.next()?Optional.of(map(r)):Optional.empty();}}
    }
    public List<SubcontractJob> list(Connection c,int limit,int offset)throws SQLException {
        try(var s=c.prepareStatement("SELECT * FROM subcontract_jobs ORDER BY id DESC LIMIT ? OFFSET ?")){
            s.setInt(1,limit);s.setInt(2,offset);var list=new ArrayList<SubcontractJob>();try(var r=s.executeQuery()){while(r.next())list.add(map(r));}return List.copyOf(list);
        }
    }
    public void send(Connection c,long id,long actor)throws SQLException {
        try(var s=c.prepareStatement("UPDATE subcontract_jobs SET status='SENT',sent_by=?,sent_at=strftime('%Y-%m-%dT%H:%M:%fZ','now') WHERE id=? AND status='DRAFT'")){
            s.setLong(1,actor);s.setLong(2,id);if(s.executeUpdate()!=1)throw new SQLException("Subcontract send state changed");
        }
    }
    public boolean receiptExists(Connection c,String key)throws SQLException {
        try(var s=c.prepareStatement("SELECT 1 FROM subcontract_receipts WHERE operation_key=?")){s.setString(1,key);try(var r=s.executeQuery()){return r.next();}}
    }
    public void receipt(Connection c,String key,SubcontractJob job,long accepted,long rejected,long actor)throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO subcontract_receipts(operation_key,job_id,accepted_quantity,rejected_quantity,actor_id) VALUES(?,?,?,?,?)")){
            s.setString(1,key);s.setLong(2,job.id());s.setLong(3,accepted);s.setLong(4,rejected);s.setLong(5,actor);s.executeUpdate();
        }catch(SQLException e){throw translate(e);}
        long totalAccepted=job.acceptedQuantity()+accepted,totalRejected=job.rejectedQuantity()+rejected;
        try(var s=c.prepareStatement("UPDATE subcontract_jobs SET accepted_quantity=?,rejected_quantity=?,status=? WHERE id=? AND status='SENT'")){
            s.setLong(1,totalAccepted);s.setLong(2,totalRejected);s.setString(3,totalAccepted+totalRejected==job.quantity()?"RECEIVED":"SENT");s.setLong(4,job.id());
            if(s.executeUpdate()!=1)throw new SQLException("Subcontract receipt state changed");
        }
    }
    public OptionalLong sewingLink(Connection c,long jobId)throws SQLException {
        try(var q=c.prepareStatement("SELECT sewing_record_id FROM subcontract_sewing_links WHERE job_id=?")){q.setLong(1,jobId);try(var r=q.executeQuery()){return r.next()?OptionalLong.of(r.getLong(1)):OptionalLong.empty();}}
    }
    public void attach(Connection c,SubcontractJob job,long sewing,long actor)throws SQLException {
        try(var q=c.prepareStatement("INSERT INTO subcontract_sewing_links(job_id,sewing_record_id,baseline_accepted,baseline_rejected,actor_id) VALUES(?,?,?,?,?)")){q.setLong(1,job.id());q.setLong(2,sewing);q.setLong(3,job.acceptedQuantity());q.setLong(4,job.rejectedQuantity());q.setLong(5,actor);q.executeUpdate();}catch(SQLException e){throw translate(e);}
    }
    public long reserved(Connection c,long sewingRecordId,long exceptJob)throws SQLException {
        try(var q=c.prepareStatement("SELECT coalesce(sum(j.quantity-j.accepted_quantity-j.rejected_quantity),0) FROM subcontract_jobs j JOIN subcontract_sewing_links x ON x.job_id=j.id WHERE x.sewing_record_id=? AND j.id<>? AND j.status IN ('DRAFT','SENT')")){q.setLong(1,sewingRecordId);q.setLong(2,exceptJob);try(var r=q.executeQuery()){r.next();return r.getLong(1);}}
    }
    public boolean costPosted(Connection c,long job)throws SQLException {
        try(var q=c.prepareStatement("SELECT 1 FROM subcontract_cost_postings WHERE job_id=?")){q.setLong(1,job);try(var r=q.executeQuery()){return r.next();}}
    }
    public void linkCost(Connection c,long job,long cost)throws SQLException {
        try(var q=c.prepareStatement("INSERT INTO subcontract_cost_postings(job_id,operation_cost_id) VALUES(?,?)")){q.setLong(1,job);q.setLong(2,cost);q.executeUpdate();}catch(SQLException e){throw translate(e);}
    }
    private static SubcontractJob map(ResultSet r)throws SQLException {
        long sent=r.getLong("sent_by");Long actor=r.wasNull()?null:sent;
        return new SubcontractJob(r.getLong("id"),r.getString("job_number"),r.getLong("production_order_id"),r.getLong("supplier_id"),r.getLong("quantity"),
                LocalDate.parse(r.getString("due_date")),r.getLong("agreed_cost_minor"),r.getLong("accepted_quantity"),r.getLong("rejected_quantity"),SubcontractStatus.valueOf(r.getString("status")),r.getLong("created_by"),actor,r.getString("sent_at"));
    }
}
