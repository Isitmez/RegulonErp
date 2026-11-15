package com.regulon.inventory.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.inventory.domain.*;
import com.regulon.inventory.persistence.StockRepository;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import static com.regulon.inventory.domain.StockQuantities.*;
import static com.regulon.masterdata.domain.MasterDataValidation.id;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Trusted internal coordinator: callers authorize and own its surrounding transaction. */
public final class StockPosting {
    private final StockRepository repository;
    public StockPosting(StockRepository repository) { this.repository=Objects.requireNonNull(repository); }

    public long receipt(Connection c,long actor,String operationKey,long materialId,long warehouseId,
                        String lotCode,String rollCode,long quantity) throws SQLException {
        String key=key(c,operationKey);
        id(actor); id(materialId); id(warehouseId);
        lotCode=text(lotCode,"Lot code");
        rollCode=rollCode==null||rollCode.isBlank()?"":text(rollCode,"Roll code");
        forUnit(quantity,repository.materialUnit(c,materialId).orElseThrow(()->missing("Material")));
        if(!repository.warehouseExists(c,warehouseId)) throw missing("Warehouse");
        if(Math.addExact(repository.balance(c,materialId,warehouseId).physicalQuantity(),quantity)>MAXIMUM) {
            throw rule("Material warehouse stock exceeds supported maximum");
        }
        StockLot lot=repository.findLot(c,materialId,warehouseId,lotCode,rollCode).orElse(null);
        if(lot==null) lot=repository.createLot(c,materialId,warehouseId,lotCode,rollCode);
        long physical=Math.addExact(lot.physicalQuantity(),quantity);
        if(physical>MAXIMUM) throw rule("Stock lot quantity exceeds supported maximum");
        repository.setBalance(c,lot.id(),physical,lot.reservedQuantity());
        repository.movement(c,key,lot.id(),"RECEIPT",quantity,quantity,0,null,actor);
        return lot.id();
    }

    public StockLot consume(Connection c,long actor,String operationKey,long lotId,long quantity) throws SQLException {
        String key=key(c,operationKey);
        StockLot lot=lot(c,lotId,quantity);
        if(lot.availableQuantity()<quantity) throw rule("Insufficient available stock");
        repository.setBalance(c,lotId,lot.physicalQuantity()-quantity,lot.reservedQuantity());
        repository.movement(c,key,lotId,"CONSUMPTION",quantity,-quantity,0,null,actor);
        return repository.findLot(c,lotId).orElseThrow(()->missing("Stock lot"));
    }

    public StockReservation reserve(Connection c,long actor,String operationKey,String reference,long lotId,long quantity) throws SQLException {
        String key=key(c,operationKey);
        reference=text(reference,"Reservation reference");
        StockLot lot=lot(c,lotId,quantity);
        if(lot.availableQuantity()<quantity) throw rule("Insufficient available stock");
        long reservation=repository.insertReservation(c,reference,lotId,quantity,actor);
        repository.setBalance(c,lotId,lot.physicalQuantity(),lot.reservedQuantity()+quantity);
        repository.movement(c,key,lotId,"RESERVE",quantity,0,quantity,reservation,actor);
        return repository.reservation(c,reservation).orElseThrow(()->missing("Reservation"));
    }

    public StockReservation settle(Connection c,long actor,String operationKey,long reservationId,long quantity,boolean consume) throws SQLException {
        String key=key(c,operationKey);
        id(reservationId);
        StockReservation reservation=repository.reservation(c,reservationId).orElseThrow(()->missing("Reservation"));
        StockLot lot=lot(c,reservation.lotId(),quantity);
        if(!reservation.status().equals("ACTIVE")||reservation.remainingQuantity()<quantity) throw rule("Insufficient active reservation");
        if(lot.reservedQuantity()<quantity || (consume && lot.physicalQuantity()<quantity)) throw rule("Reservation balance is inconsistent");
        long remaining=reservation.remainingQuantity()-quantity;
        repository.setReservation(c,reservationId,remaining,remaining==0?(consume?"CONSUMED":"RELEASED"):"ACTIVE");
        repository.setBalance(c,lot.id(),lot.physicalQuantity()-(consume?quantity:0),lot.reservedQuantity()-quantity);
        repository.movement(c,key,lot.id(),consume?"RESERVATION_CONSUMPTION":"RELEASE",quantity,
                consume?-quantity:0,-quantity,reservationId,actor);
        return repository.reservation(c,reservationId).orElseThrow(()->missing("Reservation"));
    }

    private StockLot lot(Connection c,long lotId,long quantity) throws SQLException {
        id(lotId); positive(quantity);
        StockLot lot=repository.findLot(c,lotId).orElseThrow(()->missing("Stock lot"));
        forUnit(quantity,repository.materialUnit(c,lot.materialId()).orElseThrow(()->missing("Material")));
        return lot;
    }

    private String key(Connection c,String operationKey) throws SQLException {
        String key=text(operationKey,"Operation key");
        if(repository.operationExists(c,key)) throw new RegulonException(ErrorCode.DUPLICATE_OPERATION,"Stock operation was already posted");
        return key;
    }

    private static RegulonException rule(String message) { return new RegulonException(ErrorCode.BUSINESS_RULE,message); }
}
