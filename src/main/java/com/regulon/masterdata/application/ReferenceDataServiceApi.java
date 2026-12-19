package com.regulon.masterdata.application;

import com.regulon.masterdata.domain.Color;
import com.regulon.masterdata.domain.SizeSet;
import com.regulon.security.domain.Session;
import java.util.List;

public interface ReferenceDataServiceApi {
    Color createColor(Session session, String code, String name, String pantone, String hex);
    Color updateColor(Session session, long colorId, String code, String name, String pantone, String hex);
    List<Color> colors(Session session);
    SizeSet createSizeSet(Session session, String code, String name, List<String> sizes);
    SizeSet updateSizeSet(Session session, long sizeSetId, String code, String name, List<String> sizes);
    SizeSet sizeSet(Session session, long sizeSetId);
    List<SizeSet> sizeSets(Session session);
}
