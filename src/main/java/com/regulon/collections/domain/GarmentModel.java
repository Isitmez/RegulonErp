package com.regulon.collections.domain;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
public record GarmentModel(long id, String code, String name, Long collectionId, Long productId, String technicalNotes) {
 public GarmentModel { entityId(id); code=com.regulon.masterdata.domain.MasterDataValidation.code(code); name=required(name,"Name",200); if(collectionId!=null) com.regulon.masterdata.domain.MasterDataValidation.id(collectionId); if(productId!=null) com.regulon.masterdata.domain.MasterDataValidation.id(productId); technicalNotes=optional(technicalNotes,"Technical notes",4000); if(technicalNotes==null) technicalNotes=""; }
}
