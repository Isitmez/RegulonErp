package com.regulon.inventory.application;

import com.regulon.inventory.domain.*;
import com.regulon.security.domain.Session;
import java.util.List;

public interface StockServiceApi {
    StockLot receipt(Session session,String key,long material,long warehouse,String lot,String roll,long quantity);
    StockLot receipt(Session session,String key,long material,long warehouse,String lot,String roll,long quantity,String shade);
    StockLot consume(Session session,String key,long lot,long quantity);
    StockReservation reserve(Session session,String key,String reference,long lot,long quantity);
    StockReservation release(Session session,String key,long reservation,long quantity);
    StockReservation consumeReserved(Session session,String key,long reservation,long quantity);
    StockLot getLot(Session session,long lot);
    List<StockLot> lots(Session session, long warehouse, int limit, int offset);
    StockReservation getReservation(Session session,long reservation);
    StockBalance balance(Session session,long material,long warehouse);
    List<StockMovement> history(Session session,long lot);
    List<StockMovement> history(Session session,long lot,int limit,int offset);
    List<StockBalance> lowStock(Session session,long warehouse,long threshold);
    List<StockBalance> lowStock(Session session,long warehouse,long threshold,int limit,int offset);
}
