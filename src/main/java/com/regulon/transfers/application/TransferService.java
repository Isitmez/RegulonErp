package com.regulon.transfers.application;

import com.regulon.activity.persistence.ActivityRepository;
import com.regulon.common.domain.*;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.inventory.application.StockPosting;
import com.regulon.inventory.persistence.StockRepository;
import com.regulon.inventory.domain.StockQuantities;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.*;
import com.regulon.transfers.domain.*;
import com.regulon.transfers.persistence.TransferRepository;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Dispatch removes source stock; only receipt makes it available in the destination. */
public final class TransferService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final TransferRepository transfers;
    private final StockRepository stock;
    private final StockPosting posting;
    public TransferService(TransactionManager transactions,Authorization authorization,TransferRepository transfers,StockRepository stock) {
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);
        this.transfers=Objects.requireNonNull(transfers);this.stock=Objects.requireNonNull(stock);this.posting=new StockPosting(stock);
    }
    public WarehouseTransfer create(Session session,String transferNumber,long sourceLotId,long destinationWarehouseId,long quantity) {
        String number=code(transferNumber);id(sourceLotId);id(destinationWarehouseId);StockQuantities.positive(quantity);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_INVENTORY);
            var source=stock.findLot(c,sourceLotId).orElseThrow(()->missing("Source stock lot"));
            if(source.warehouseId()==destinationWarehouseId)throw rule("Source and destination warehouses must differ");
            if(!stock.warehouseExists(c,destinationWarehouseId))throw missing("Destination warehouse");
            if(!java.util.Objects.equals(stock.warehouseOwner(c,source.warehouseId()).orElse(null),stock.warehouseOwner(c,destinationWarehouseId).orElse(null)))
                throw rule("Customer-owned stock can move only between that customer's warehouses");
            StockQuantities.forUnit(quantity,stock.materialUnit(c,source.materialId()).orElseThrow(()->missing("Material")));
            if(source.availableQuantity()<quantity)throw rule("Insufficient available source stock");
            var result=transfer(c,transfers.insert(c,number,sourceLotId,destinationWarehouseId,quantity,actor));
            ActivityRepository.record(c,actor,"Warehouse Transfers","CREATED",number,stock.materialCode(c,source.materialId()).orElse("Material")+" · "
                    +StockQuantities.describe(quantity,stock.materialUnit(c,source.materialId()).orElseThrow(()->missing("Material")))+" · "
                    +stock.warehouseCode(c,source.warehouseId()).orElse("?")+" → "+stock.warehouseCode(c,destinationWarehouseId).orElse("?"));
            return result;
        });
    }
    public WarehouseTransfer dispatch(Session session,long transferId) {
        id(transferId);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_INVENTORY);var transfer=transfer(c,transferId);
            if(transfer.status()!=TransferStatus.DRAFT)throw duplicate();
            posting.consume(c,actor,"transfer-dispatch-"+transferId,transfer.sourceLotId(),transfer.quantity());
            transfers.dispatch(c,transferId,actor);return transfer(c,transferId);
        });
    }
    public WarehouseTransfer receive(Session session,long transferId) {
        id(transferId);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_INVENTORY);var transfer=transfer(c,transferId);
            if(transfer.status()==TransferStatus.RECEIVED)throw duplicate();
            if(transfer.status()!=TransferStatus.IN_TRANSIT)throw rule("Transfer must be dispatched before receipt");
            var source=stock.findLot(c,transfer.sourceLotId()).orElseThrow(()->missing("Source stock lot"));
            long target=posting.receipt(c,actor,"transfer-receipt-"+transferId,source.materialId(),transfer.destinationWarehouseId(),source.lotCode(),source.rollCode(),transfer.quantity());
            transfers.receive(c,transferId,actor,target);return transfer(c,transferId);
        });
    }
    public WarehouseTransfer get(Session session,long transferId) {
        id(transferId);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return transfer(c,transferId);});
    }
    public List<WarehouseTransfer> list(Session session,int limit,int offset) {
        page(limit,offset);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return transfers.list(c,limit,offset);});
    }
    private WarehouseTransfer transfer(Connection c,long id)throws SQLException {return transfers.find(c,id).orElseThrow(()->missing("Warehouse transfer"));}
    private static RegulonException rule(String message){return new RegulonException(ErrorCode.BUSINESS_RULE,message);}
    private static RegulonException duplicate(){return new RegulonException(ErrorCode.DUPLICATE_OPERATION,"Transfer stage has already been posted");}
}
