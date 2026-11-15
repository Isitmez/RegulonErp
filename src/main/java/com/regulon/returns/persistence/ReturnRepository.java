package com.regulon.returns.persistence;
import com.regulon.returns.domain.*;
import com.regulon.common.domain.*;
import java.sql.*;
import java.util.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;
public final class ReturnRepository {
 public void validateAvailable(Connection c,long item,long quantity) throws SQLException {
  try(var q=c.prepareStatement("SELECT i.quantity,s.status,COALESCE((SELECT SUM(r.quantity) FROM customer_returns r WHERE r.shipment_item_id=i.id),0) AS returned FROM shipment_items i JOIN shipments s ON s.id=i.shipment_id WHERE i.id=?")){
   q.setLong(1,item);try(var r=q.executeQuery()){if(!r.next())throw missing("Shipment item");if(!r.getString("status").equals("POSTED")||quantity>r.getLong("quantity")-r.getLong("returned"))throw new RegulonException(ErrorCode.BUSINESS_RULE,"Return exceeds posted shipment quantity or shipment is not posted");}
  }
 }
 public ReturnRecord insert(Connection c,String number,long item,long quantity,String reason) throws SQLException {
  try(var q=c.prepareStatement("INSERT INTO customer_returns(return_number,shipment_item_id,quantity,reason,status,resolution_notes) VALUES (?,?,?,?,'RECEIVED','')")){q.setString(1,number);q.setLong(2,item);q.setLong(3,quantity);q.setString(4,reason);q.executeUpdate();return find(c,lastId(c)).orElseThrow(()->missing("Return"));}catch(SQLException e){throw translate(e);}
 }
 public Optional<ReturnRecord> find(Connection c,long id) throws SQLException {try(var q=c.prepareStatement("SELECT * FROM customer_returns WHERE id=?")){q.setLong(1,id);try(var r=q.executeQuery()){return r.next()?Optional.of(map(r)):Optional.empty();}}}
 public List<ReturnRecord> list(Connection c,int limit,int offset) throws SQLException {try(var q=c.prepareStatement("SELECT * FROM customer_returns ORDER BY id LIMIT ? OFFSET ?")){q.setInt(1,limit);q.setInt(2,offset);try(var r=q.executeQuery()){var result=new ArrayList<ReturnRecord>();while(r.next())result.add(map(r));return List.copyOf(result);}}}
 public ReturnRecord transition(Connection c,ReturnRecord row,ReturnStatus status,String notes) throws SQLException {
  try(var q=c.prepareStatement("UPDATE customer_returns SET status=?,resolution_notes=? WHERE id=? AND status=?")){q.setString(1,status.name());q.setString(2,notes);q.setLong(3,row.id());q.setString(4,row.status().name());if(q.executeUpdate()!=1)throw new RegulonException(ErrorCode.BUSINESS_RULE,"Return state changed");return find(c,row.id()).orElseThrow(()->missing("Return"));}
 }
 public void event(Connection c,long returnId,String event,String notes,long actor)throws SQLException {
  try(var q=c.prepareStatement("INSERT INTO return_events(return_id,event,notes,actor_id) VALUES (?,?,?,?)")){q.setLong(1,returnId);q.setString(2,event);q.setString(3,notes);q.setLong(4,actor);q.executeUpdate();}
 }
 public ReturnRelease release(Connection c,long returnId,long warehouse,long accepted,long rejected,String notes,long actor)throws SQLException {
  try(var q=c.prepareStatement("INSERT INTO return_releases(return_id,warehouse_id,accepted_quantity,rejected_quantity,notes,actor_id) VALUES (?,?,?,?,?,?)")){q.setLong(1,returnId);q.setLong(2,warehouse);q.setLong(3,accepted);q.setLong(4,rejected);q.setString(5,notes);q.setLong(6,actor);q.executeUpdate();return releaseById(c,lastId(c)).orElseThrow(()->missing("Return release"));}catch(SQLException e){throw translate(e);}
 }
 public boolean warehouseExists(Connection c,long id)throws SQLException {try(var q=c.prepareStatement("SELECT 1 FROM warehouses WHERE id=?")){q.setLong(1,id);try(var r=q.executeQuery()){return r.next();}}}
 public Optional<ReturnRelease> releaseById(Connection c,long id)throws SQLException {return releaseQuery(c,"q.id",id);}
 public Optional<ReturnRelease> releaseForReturn(Connection c,long id)throws SQLException {return releaseQuery(c,"q.return_id",id);}
 private Optional<ReturnRelease> releaseQuery(Connection c,String identifier,long id)throws SQLException {
  // Identifier is selected only by the two hard-coded callers above.
  try(var q=c.prepareStatement(RELEASE_SELECT+" WHERE "+identifier+"=?")){q.setLong(1,id);try(var r=q.executeQuery()){return r.next()?Optional.of(mapRelease(r)):Optional.empty();}}
 }
 private static final String RELEASE_SELECT="SELECT q.*,f.variant_id,f.production_order_id,COALESCE((SELECT SUM(d.quantity) FROM replacement_dispatches d WHERE d.release_id=q.id),0) dispatched_quantity FROM return_releases q JOIN customer_returns r ON r.id=q.return_id JOIN shipment_items i ON i.id=r.shipment_item_id JOIN finished_stock f ON f.id=i.finished_stock_id";
 public List<ReturnRelease> releases(Connection c,int limit,int offset)throws SQLException {
  try(var q=c.prepareStatement(RELEASE_SELECT+" ORDER BY q.id DESC LIMIT ? OFFSET ?")){q.setInt(1,limit);q.setInt(2,offset);try(var r=q.executeQuery()){var out=new ArrayList<ReturnRelease>();while(r.next())out.add(mapRelease(r));return List.copyOf(out);}}
 }
 private ReturnRelease mapRelease(ResultSet r)throws SQLException{return new ReturnRelease(r.getLong("id"),r.getLong("return_id"),r.getLong("warehouse_id"),r.getLong("variant_id"),r.getLong("production_order_id"),r.getLong("accepted_quantity"),r.getLong("rejected_quantity"),r.getLong("dispatched_quantity"),r.getString("notes"),r.getLong("actor_id"),r.getString("occurred_at"));}
 public ReplacementDispatch dispatch(Connection c,String number,long release,long quantity,String receiver,String address,long actor)throws SQLException {
  try(var q=c.prepareStatement("INSERT INTO replacement_dispatches(dispatch_number,release_id,quantity,receiver,address,dispatched_by) VALUES (?,?,?,?,?,?)")){q.setString(1,number);q.setLong(2,release);q.setLong(3,quantity);q.setString(4,receiver);q.setString(5,address);q.setLong(6,actor);q.executeUpdate();return replacement(c,lastId(c)).orElseThrow(()->missing("Replacement dispatch"));}catch(SQLException e){throw translate(e);}
 }
 public Optional<ReplacementDispatch> replacement(Connection c,long id)throws SQLException {try(var q=c.prepareStatement("SELECT * FROM replacement_dispatches WHERE id=?")){q.setLong(1,id);try(var r=q.executeQuery()){return r.next()?Optional.of(mapReplacement(r)):Optional.empty();}}}
 public List<ReplacementDispatch> replacements(Connection c,int limit,int offset)throws SQLException {
  try(var q=c.prepareStatement("SELECT * FROM replacement_dispatches ORDER BY id DESC LIMIT ? OFFSET ?")){q.setInt(1,limit);q.setInt(2,offset);try(var r=q.executeQuery()){var out=new ArrayList<ReplacementDispatch>();while(r.next())out.add(mapReplacement(r));return List.copyOf(out);}}
 }
 public ReplacementDispatch deliver(Connection c,long id,long actor)throws SQLException {
  try(var q=c.prepareStatement("UPDATE replacement_dispatches SET delivered_by=?,delivered_at=strftime('%Y-%m-%dT%H:%M:%fZ','now') WHERE id=? AND delivered_at IS NULL")){q.setLong(1,actor);q.setLong(2,id);if(q.executeUpdate()!=1)throw new RegulonException(ErrorCode.DUPLICATE_OPERATION,"Replacement is already delivered");return replacement(c,id).orElseThrow(()->missing("Replacement dispatch"));}
 }
 private ReplacementDispatch mapReplacement(ResultSet r)throws SQLException {long actor=r.getLong("delivered_by");Long delivered=r.wasNull()?null:actor;return new ReplacementDispatch(r.getLong("id"),r.getString("dispatch_number"),r.getLong("release_id"),r.getLong("quantity"),r.getString("receiver"),r.getString("address"),r.getLong("dispatched_by"),r.getString("dispatched_at"),delivered,r.getString("delivered_at"));}
 private ReturnRecord map(ResultSet r)throws SQLException{return new ReturnRecord(r.getLong("id"),r.getString("return_number"),r.getLong("shipment_item_id"),r.getLong("quantity"),r.getString("reason"),ReturnStatus.valueOf(r.getString("status")),r.getString("resolution_notes"));}
}
