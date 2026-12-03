package com.prosperr.crm.identity.api;

import com.prosperr.crm.shared.domain.Role;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A user. {@code role} is their main role — or, in a signed-in session, the role they chose to work as.
 * {@code roles} is every role they hold (main role first), e.g. [BDR, AE] for a BDR who also works as an AE.
 */
public record UserView(UUID id, String email, String fullName, String phone, Role role, UUID managerId,
                       boolean active, Instant lastLoginAt, List<Role> roles) {
    public UserView {
        roles = roles == null || roles.isEmpty() ? (role == null ? List.of() : List.of(role)) : List.copyOf(roles);
    }

    public String firstName() {
        int i = fullName.indexOf(' ');
        return i < 0 ? fullName : fullName.substring(0, i);
    }

    /** Does this person hold the role (as main or extra role)? */
    public boolean hasRole(Role r) { return roles.contains(r); }

    /** The same person, working as one of their roles (used for the signed-in session). */
    public UserView as(Role active) {
        return new UserView(id, email, fullName, phone, active, managerId, this.active, lastLoginAt, roles);
    }
}