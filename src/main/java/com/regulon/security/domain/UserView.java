package com.regulon.security.domain;

import java.util.Set;

/** Safe service result: never contains password hashes or credentials. */
public record UserView(long id, String username, boolean active, Set<Role> roles) {
    public UserView {
        roles = Set.copyOf(roles);
    }
}
