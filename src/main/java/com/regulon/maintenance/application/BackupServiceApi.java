package com.regulon.maintenance.application;

import com.regulon.security.domain.Session;

public interface BackupServiceApi {
    String createManaged(Session session, char[] password);
}
