package com.regulon.fulfillment.persistence;
import com.regulon.fulfillment.domain.Fulfillment.*;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
public final class FulfillmentRepository {
    public String orderStatus(Connection c,long id) throws SQLException {
        try(var s=c.prepareStatement("SELECT status FROM customer_orders WHERE id=?")){s.setLong(1,id);try(var r=s.executeQuery()){return r.next()?r.getString(1):null;}}
    }
    public record ShipmentState(long orderId,String status) { }
    public ShipmentState shipment(Connection c,long id) throws SQLException {
        try(var s=c.prepareStatement("SELECT order_id,status FROM shipments WHERE id=?")){s.setLong(1,id);try(var r=s.executeQuery()){return r.next()?new ShipmentState(r.getLong(1),r.getString(2)):null;}}
    }
    public Optional<Schedule> schedule(Connection c,long id) throws SQLException {
        try(var s=c.prepareStatement("SELECT due_date FROM order_schedule WHERE order_id=?")){s.setLong(1,id);try(var r=s.executeQuery()){return r.next()?Optional.of(new Schedule(id,LocalDate.parse(r.getString(1)))):Optional.empty();}}
    }
    public void schedule(Connection c,long id,LocalDate date) throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO order_schedule(order_id,due_date) VALUES (?,?) ON CONFLICT(order_id) DO UPDATE SET due_date=excluded.due_date")){s.setLong(1,id);s.setString(2,date.toString());s.executeUpdate();}
    }
    public Optional<Delivery> delivery(Connection c,long id) throws SQLException {
        try(var s=c.prepareStatement("SELECT * FROM shipment_delivery WHERE shipment_id=?")){s.setLong(1,id);try(var r=s.executeQuery()){return r.next()?Optional.of(new Delivery(id,r.getString("receiver"),r.getString("address"),LocalDate.parse(r.getString("planned_dispatch")),r.getString("delivered_at"))):Optional.empty();}}
    }
    public void delivery(Connection c,long id,String receiver,String address,LocalDate date) throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO shipment_delivery(shipment_id,receiver,address,planned_dispatch) VALUES (?,?,?,?) ON CONFLICT(shipment_id) DO UPDATE SET receiver=excluded.receiver,address=excluded.address,planned_dispatch=excluded.planned_dispatch")){s.setLong(1,id);s.setString(2,receiver);s.setString(3,address);s.setString(4,date.toString());s.executeUpdate();}
    }
    public void delivered(Connection c,long id) throws SQLException {
        try(var s=c.prepareStatement("UPDATE shipment_delivery SET delivered_at=strftime('%Y-%m-%dT%H:%M:%fZ','now') WHERE shipment_id=?")){s.setLong(1,id);s.executeUpdate();}
    }
    public void audit(Connection c,long order,Long shipment,String event,String detail,long actor) throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO operational_audit(order_id,shipment_id,event,detail,actor_id) VALUES (?,?,?,?,?)")){s.setLong(1,order);if(shipment==null)s.setNull(2,Types.BIGINT);else s.setLong(2,shipment);s.setString(3,event);s.setString(4,detail);s.setLong(5,actor);s.executeUpdate();}
    }
    public List<Schedule> overdue(Connection c,LocalDate asOf,int limit,int offset) throws SQLException {
        try(var s=c.prepareStatement("SELECT x.order_id,x.due_date FROM order_schedule x JOIN customer_orders o ON o.id=x.order_id WHERE x.due_date<? AND o.status NOT IN ('FULFILLED','CANCELLED') ORDER BY x.due_date,x.order_id LIMIT ? OFFSET ?")){s.setString(1,asOf.toString());s.setInt(2,limit);s.setInt(3,offset);var out=new ArrayList<Schedule>();try(var r=s.executeQuery()){while(r.next())out.add(new Schedule(r.getLong(1),LocalDate.parse(r.getString(2))));}return List.copyOf(out);}
    }
    public List<Event> timeline(Connection c,long id,int limit,int offset) throws SQLException {
        String sql="""
            SELECT t.occurred_at,t.source,t.event,t.detail,t.actor,coalesce(u.username,'') FROM (
              SELECT occurred_at,'ORDER' source,to_status event,coalesce(from_status,'NEW') detail,actor_user_id actor,'O' || id tie FROM order_history WHERE order_id=?
              UNION ALL SELECT h.occurred_at,'PRODUCTION',h.to_status,p.production_number || ': ' || coalesce(h.from_status,'NEW'),h.actor_user_id,'P' || h.id FROM production_history h JOIN production_orders p ON p.id=h.production_order_id JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=?
              UNION ALL SELECT occurred_at,'FULFILLMENT',event,detail,actor_id,'F' || id FROM operational_audit WHERE order_id=?
              UNION ALL SELECT sh.posted_at,'SHIPMENT','POSTED',sh.shipment_number,coalesce((SELECT m.actor_user_id FROM finished_goods_movements m JOIN shipment_items i ON i.shipment_id=sh.id AND i.finished_stock_id=m.finished_stock_id WHERE m.operation_key='SHIPMENT:' || sh.id || ':' || i.finished_stock_id LIMIT 1),0),'S' || sh.id FROM shipments sh WHERE sh.order_id=? AND sh.posted_at IS NOT NULL
              UNION ALL SELECT r.created_at,'CUTTING','CREATED',r.cutting_number,r.created_by,'C' || r.id FROM cutting_records r JOIN production_orders p ON p.id=r.production_order_id JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=?
              UNION ALL SELECT h.occurred_at,'SEWING','PROGRESS',r.sewing_number || ': completed ' || h.completed_qty || ', rejected ' || h.rejected_qty,h.actor_user_id,'W' || h.id FROM sewing_progress h JOIN sewing_records r ON r.id=h.sewing_record_id JOIN production_orders p ON p.id=r.production_order_id JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=?
              UNION ALL SELECT h.occurred_at,'QUALITY','DECISION',r.inspection_number || ': accepted ' || h.accepted_qty || ', rejected ' || h.rejected_qty,h.actor_user_id,'Q' || h.id FROM quality_decisions h JOIN quality_inspections r ON r.id=h.inspection_id JOIN production_orders p ON p.id=r.production_order_id JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=?
              UNION ALL SELECT h.occurred_at,'COSTING','OPERATION_COST',h.description || ': TRY minor ' || h.amount_minor,h.actor_user_id,'K' || h.id FROM operation_costs h JOIN production_orders p ON p.id=h.production_order_id JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=?
              UNION ALL SELECT h.occurred_at,'RETURNS',h.event,r.return_number || ': ' || h.notes,h.actor_id,'R' || h.id FROM return_events h JOIN customer_returns r ON r.id=h.return_id JOIN shipment_items i ON i.id=r.shipment_item_id JOIN shipments sh ON sh.id=i.shipment_id WHERE sh.order_id=?
              UNION ALL SELECT r.sent_at,'SUBCONTRACT','SENT',r.job_number,r.sent_by,'J' || r.id FROM subcontract_jobs r JOIN production_orders p ON p.id=r.production_order_id JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=? AND r.sent_at IS NOT NULL
              UNION ALL SELECT h.occurred_at,'SUBCONTRACT','RECEIVED',r.job_number || ': accepted ' || h.accepted_quantity || ', rejected ' || h.rejected_quantity,h.actor_id,'JR' || h.id FROM subcontract_receipts h JOIN subcontract_jobs r ON r.id=h.job_id JOIN production_orders p ON p.id=r.production_order_id JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=?
            ) t LEFT JOIN users u ON u.id=t.actor ORDER BY t.occurred_at,t.tie LIMIT ? OFFSET ?
            """;
        try(var s=c.prepareStatement(sql)){for(int i=1;i<=11;i++)s.setLong(i,id);s.setInt(12,limit);s.setInt(13,offset);var out=new ArrayList<Event>();try(var r=s.executeQuery()){while(r.next())out.add(new Event(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getLong(5),r.getString(6)));}return List.copyOf(out);}
    }
}
