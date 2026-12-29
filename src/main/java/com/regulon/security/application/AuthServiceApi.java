package com.regulon.security.application;

import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Role;
import com.regulon.security.domain.Session;
import com.regulon.security.domain.UserView;
import java.util.List;
import java.util.Set;

public interface AuthServiceApi {
    Session authenticate(String username, char[] password);
    void logout(Session session);
    UserView createUser(Session session, String username, char[] password, Set<Role> roles);
    void setRoles(Session session, long userId, Set<Role> roles);
    void setActive(Session session, long userId, boolean active);
    List<UserView> listUsers(Session session);
    List<com.regulon.security.domain.UserAccount> accounts(Session session);
    com.regulon.security.domain.SecuritySummary securitySummary(Session session);
    List<com.regulon.security.domain.SecurityLogEntry> securityLog(Session session, int limit, int offset);
    void unlock(Session session, long userId);
    void resetPassword(Session session, long userId, char[] password);
    Set<Permission> permissions(Session session);
}
