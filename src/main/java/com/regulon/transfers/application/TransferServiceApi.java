package com.regulon.transfers.application;

import com.regulon.common.domain.*;
import com.regulon.security.domain.*;
import com.regulon.transfers.domain.*;
import java.util.List;

public interface TransferServiceApi {
    WarehouseTransfer create(Session session,String transferNumber,long sourceLotId,long destinationWarehouseId,long quantity);
    WarehouseTransfer create(Session session,String transferNumber,long sourceLotId,long destinationWarehouseId,long quantity,boolean dispatchNow);
    WarehouseTransfer dispatch(Session session,long transferId);
    WarehouseTransfer receive(Session session,long transferId);
    WarehouseTransfer cancel(Session session,long transferId,String reason);
    WarehouseTransfer get(Session session,long transferId);
    List<TransferView> views(Session session);
    List<MovableLot> movableLots(Session session);
    List<WarehouseTransfer> list(Session session,int limit,int offset);
}
