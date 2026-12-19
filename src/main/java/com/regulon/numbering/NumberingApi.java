package com.regulon.numbering;

import com.regulon.security.domain.Session;

public interface NumberingApi {
    String next(Session session, DocumentType type);
}
