package com.regulon.collections.domain;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
public record ProductCollection(long id, String code, String name, String season) {
 public ProductCollection { entityId(id); code=com.regulon.masterdata.domain.MasterDataValidation.code(code); name=required(name,"Name",200); season=required(season,"Season",100); }
}
