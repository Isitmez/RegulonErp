package com.regulon.sewing.application;

import com.regulon.security.domain.Session;
import com.regulon.sewing.domain.LineAndon;
import java.time.LocalDate;
import java.util.*;

public interface AndonServiceApi {
    LineAndon line(Session session,long lineId,LocalDate day);
    List<LineAndon> lines(Session session,LocalDate day);
}
