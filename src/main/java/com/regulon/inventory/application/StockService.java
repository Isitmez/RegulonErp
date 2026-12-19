package com.regulon.inventory.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.inventory.domain.*;
import com.regulon.inventory.persistence.StockRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class StockService implements StockServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final StockPosting posting;
    private final StockRepository repository;

    public StockService(TransactionManager transactions,Authorization authorization,StockPosting posting,StockRepository repository) {
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);
        this.posting=Objects.requireNonNull(posting);this.repository=Objects.requireNonNull(repository);
    }

    public StockLot receipt(Session session,String key,long material,long warehouse,String lot,String roll,long quantity) {
        return receipt(session,key,material,warehouse,lot,roll,quantity,null);
    }

    /** Manual receipt with an optional shade (see {@link StockPosting#receipt(java.sql.Connection,long,String,long,long,String,String,long,String)}). */
    public StockLot receipt(Session session,String key,long material,long warehouse,String lot,String roll,long quantity,String shade) {
        return transactions.inTransaction(c->{long actor=authorization.require(c,session,Permission.MANAGE_INVENTORY);
            long lotId=posting.receipt(c,actor,key,material,warehouse,lot,roll,quantity,shade);
            return repository.findLot(c,lotId).orElseThrow(()->missing("Stock lot"));});
    }

    public StockLot consume(Session session,String key,long lot,long quantity) {
        return transactions.inTransaction(c->posting.consume(c,authorization.require(c,session,Permission.MANAGE_INVENTORY),key,lot,quantity));
    }

    public StockReservation reserve(Session session,String key,String reference,long lot,long quantity) {
        return transactions.inTransaction(c->posting.reserve(c,authorization.require(c,session,Permission.RESERVE_MATERIALS),key,reference,lot,quantity));
    }

    public StockReservation release(Session session,String key,long reservation,long quantity) {
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.RESERVE_MATERIALS);
            if(repository.allocatedToCutting(c,reservation)) {
                throw new RegulonException(ErrorCode.BUSINESS_RULE,"Cutting allocations must be settled through the cutting service");
            }
            return posting.settle(c,actor,key,reservation,quantity,false);
        });
    }

    public StockReservation consumeReserved(Session session,String key,long reservation,long quantity) {
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_INVENTORY);
            if(repository.allocatedToCutting(c,reservation)) {
                throw new RegulonException(ErrorCode.BUSINESS_RULE,"Cutting allocations must be settled through the cutting service");
            }
            return posting.settle(c,actor,key,reservation,quantity,true);
        });
    }

    public StockLot getLot(Session session,long lot) {
        id(lot);
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);
            return repository.findLot(c,lot).orElseThrow(()->missing("Stock lot"));});
    }

    public List<StockLot> lots(Session session, long warehouse, int limit, int offset) {
        id(warehouse); page(limit, offset);
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_OPERATIONS);
            if (!repository.warehouseExists(connection, warehouse)) throw missing("Warehouse");
            return repository.lots(connection, warehouse, limit, offset);
        });
    }

    public StockReservation getReservation(Session session,long reservation) {
        id(reservation);
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);
            return repository.reservation(c,reservation).orElseThrow(()->missing("Reservation"));});
    }

    public StockBalance balance(Session session,long material,long warehouse) {
        id(material);id(warehouse);
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);
            repository.materialUnit(c,material).orElseThrow(()->missing("Material"));
            if(!repository.warehouseExists(c,warehouse)) throw missing("Warehouse");
            return repository.balance(c,material,warehouse);});
    }

    public List<StockMovement> history(Session session,long lot) {return history(session,lot,100,0);}
    public List<StockMovement> history(Session session,long lot,int limit,int offset) {
        id(lot);page(limit,offset);
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);
            repository.findLot(c,lot).orElseThrow(()->missing("Stock lot")); return repository.history(c,lot,limit,offset);});
    }

    public List<StockBalance> lowStock(Session session,long warehouse,long threshold) {return lowStock(session,warehouse,threshold,100,0);}
    public List<StockBalance> lowStock(Session session,long warehouse,long threshold,int limit,int offset) {
        id(warehouse);page(limit,offset);
        if(threshold<0||threshold>StockQuantities.MAXIMUM) throw new RegulonException(ErrorCode.INVALID_INPUT,"Invalid low-stock threshold");
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);
            if(!repository.warehouseExists(c,warehouse)) throw missing("Warehouse");return repository.lowStock(c,warehouse,threshold,limit,offset);});
    }
}
