package com.regulon.collections.persistence;
import com.regulon.collections.domain.*;
import java.sql.*;
import java.util.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;
/** Repositories use the caller's connection without owning its lifecycle. */
public final class CollectionRepository {
 public void checkReferences(Connection c, GarmentModel m) throws SQLException {
  if(m.collectionId()!=null && findCollection(c,m.collectionId()).isEmpty()) throw missing("Collection");
  if(m.productId()!=null) try(var q=c.prepareStatement("SELECT id FROM products WHERE id=?")){q.setLong(1,m.productId());try(var r=q.executeQuery()){if(!r.next())throw missing("Product");}}
 }
public ProductCollection saveCollection(Connection c, ProductCollection v) throws SQLException {
 String sql=v.id()==0?"INSERT INTO product_collections(code,name,season) VALUES (?,?,?)":"UPDATE product_collections SET code=?,name=?,season=? WHERE id=?";
 try(var q=c.prepareStatement(sql)){q.setString(1,v.code());
q.setString(2,v.name());
q.setString(3,v.season()); if(v.id()!=0) q.setLong(4,v.id());if(q.executeUpdate()!=1)throw missing("Collection");return findCollection(c,v.id()==0?lastId(c):v.id()).orElseThrow(()->missing("Collection"));}catch(SQLException e){throw translate(e);}
}
public Optional<ProductCollection> findCollection(Connection c,long id) throws SQLException {try(var q=c.prepareStatement("SELECT * FROM product_collections WHERE id=?")){q.setLong(1,id);try(var r=q.executeQuery()){return r.next()?Optional.of(mapCollection(r)):Optional.empty();}}}
public List<ProductCollection> listCollections(Connection c,int limit,int offset) throws SQLException {try(var q=c.prepareStatement("SELECT * FROM product_collections ORDER BY id LIMIT ? OFFSET ?")){q.setInt(1,limit);q.setInt(2,offset);try(var r=q.executeQuery()){var rows=new ArrayList<ProductCollection>();while(r.next())rows.add(mapCollection(r));return List.copyOf(rows);}}}
private ProductCollection mapCollection(ResultSet r) throws SQLException {return new ProductCollection(r.getLong("id"),r.getString("code"),r.getString("name"),r.getString("season"));}
public GarmentModel saveModel(Connection c, GarmentModel v) throws SQLException {
 String sql=v.id()==0?"INSERT INTO garment_models(code,name,collection_id,product_id,technical_notes) VALUES (?,?,?,?,?)":"UPDATE garment_models SET code=?,name=?,collection_id=?,product_id=?,technical_notes=? WHERE id=?";
 try(var q=c.prepareStatement(sql)){q.setString(1,v.code());
q.setString(2,v.name());
if(v.collectionId()==null) q.setNull(3,Types.INTEGER); else q.setLong(3,v.collectionId());
if(v.productId()==null) q.setNull(4,Types.INTEGER); else q.setLong(4,v.productId());
q.setString(5,v.technicalNotes()); if(v.id()!=0) q.setLong(6,v.id());if(q.executeUpdate()!=1)throw missing("Model");return findModel(c,v.id()==0?lastId(c):v.id()).orElseThrow(()->missing("Model"));}catch(SQLException e){throw translate(e);}
}
public Optional<GarmentModel> findModel(Connection c,long id) throws SQLException {try(var q=c.prepareStatement("SELECT * FROM garment_models WHERE id=?")){q.setLong(1,id);try(var r=q.executeQuery()){return r.next()?Optional.of(mapModel(r)):Optional.empty();}}}
public List<GarmentModel> listModels(Connection c,int limit,int offset) throws SQLException {try(var q=c.prepareStatement("SELECT * FROM garment_models ORDER BY id LIMIT ? OFFSET ?")){q.setInt(1,limit);q.setInt(2,offset);try(var r=q.executeQuery()){var rows=new ArrayList<GarmentModel>();while(r.next())rows.add(mapModel(r));return List.copyOf(rows);}}}
private GarmentModel mapModel(ResultSet r) throws SQLException {return new GarmentModel(r.getLong("id"),r.getString("code"),r.getString("name"),r.getObject("collection_id")==null?null:r.getLong("collection_id"),r.getObject("product_id")==null?null:r.getLong("product_id"),r.getString("technical_notes"));}
}
