package com.prosperr.crm.identity.application;

import com.prosperr.crm.identity.api.UserDirectory;
import com.prosperr.crm.identity.api.UserView;
import com.prosperr.crm.identity.infrastructure.AppUser;
import com.prosperr.crm.identity.infrastructure.AppUserRepository;
import com.prosperr.crm.shared.domain.DomainException;
import com.prosperr.crm.shared.domain.Role;
import com.prosperr.crm.shared.web.NotFoundException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Admin-managed users: the admin creates each user and decides the role (no self sign-up).
 * Deactivating a user lists their accounts for bulk reassignment (PRD M5-5).
 */
@Service
public class UserService implements UserDirectory {
    private final AppUserRepository repo;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public UserService(AppUserRepository repo, NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.repo = repo; this.jdbc = jdbc; this.clock = clock;
    }

    /** {@code extraRoles}: other roles the person can sign in as, e.g. [AE] for a BDR who also works as an AE. */
    public record CreateUser(String email, String fullName, String phone, Role role, UUID managerId, List<Role> extraRoles) {}
    public record UpdateUser(String email, String fullName, String phone, Role role, UUID managerId, List<Role> extraRoles) {}

    private static final java.util.regex.Pattern EMAIL = java.util.regex.Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$");

    @Transactional
    public UserView create(CreateUser c) {
        String email = c.email() == null ? "" : c.email().trim().toLowerCase(Locale.ROOT);
        if (email.isBlank() || c.fullName() == null || c.fullName().isBlank() || c.role() == null) {
            throw new DomainException("USER_FIELDS", "Email, full name and role are required");
        }
        if (repo.existsByEmailIgnoreCase(email)) throw new DomainException("USER_EXISTS", "A user with this email exists");
        AppUser u = new AppUser();
        u.setEmail(email);
        u.setFullName(c.fullName().trim());
        u.setPhone(c.phone());
        u.setRole(c.role());
        u.setExtraRoles(c.extraRoles());
        u.setManagerId(c.managerId());
        return view(repo.saveAndFlush(u));
    }

    @Transactional
    public UserView update(UUID id, UpdateUser c) {
        AppUser u = entity(id);
        if (c.email() != null) {
            String email = c.email().trim().toLowerCase(Locale.ROOT);
            if (!email.equalsIgnoreCase(u.getEmail())) {
                if (!EMAIL.matcher(email).matches()) throw new DomainException("USER_EMAIL", "Enter a valid email address");
                if (repo.findByEmailIgnoreCase(email).filter(o -> !o.getId().equals(id)).isPresent()) {
                    throw new DomainException("USER_EXISTS", "Another user already has this email");
                }
                // New email = new Google account: forget the old Google link and disconnect a Gmail connected under the old
                // address, so the old account can no longer sign in. The new one links on its first Google sign-in.
                jdbc.update("UPDATE crm.user_mailbox SET status = 'REVOKED' WHERE user_id = :u AND lower(gmail_address) = lower(:old)",
                        Map.of("u", id, "old", u.getEmail()));
                u.setEmail(email);
                u.setGoogleSub(null);
            }
        }
        if (c.fullName() != null) u.setFullName(c.fullName().trim());
        if (c.phone() != null) u.setPhone(c.phone());
        if (c.role() != null && c.role() != u.getRole()) {
            if (u.getRole() == Role.ADMIN && u.isActive() && activeAdmins() <= 1)
                throw new DomainException("LAST_ADMIN", "Keep at least one active admin. Make someone else admin first.");
            u.setRole(c.role());
            u.setExtraRoles(u.getExtraRoles());                  // the new main role can't also be an extra role
        }
        if (c.extraRoles() != null) u.setExtraRoles(c.extraRoles());
        if (c.managerId() != null) u.setManagerId(c.managerId());
        return view(u);
    }

    public record OwnedAccount(UUID accountId, String name, String ownership, String accountStatus, String stage) {}

    /** Deactivate and return every account the user owns, active and inactive, for reassignment. */
    @Transactional
    public List<OwnedAccount> deactivate(UUID id, UUID byUserId) {
        AppUser u = entity(id);
        if (id.equals(byUserId)) throw new DomainException("CANNOT_DEACTIVATE_SELF", "You can't deactivate your own account");
        if (u.getRole() == Role.ADMIN && activeAdmins() <= 1)
            throw new DomainException("LAST_ADMIN", "Keep at least one active admin. Make someone else admin first.");
        u.setActive(false);
        u.setDeactivatedAt(Instant.now(clock));
        return ownedAccounts(id);
    }

    @Transactional
    public UserView activate(UUID id) {
        AppUser u = entity(id);
        u.setActive(true);
        u.setDeactivatedAt(null);
        return view(u);
    }

    long activeAdmins() {
        return repo.findAllByOrderByFullName().stream().filter(x -> x.getRole() == Role.ADMIN && x.isActive()).count();
    }

    public List<OwnedAccount> ownedAccounts(UUID userId) {
        return jdbc.query("""
                SELECT a.id, a.name, 'AE' AS ownership, a.account_status, a.lifecycle_stage
                  FROM crm.account a WHERE a.ae_owner_id = :u
                UNION ALL
                SELECT a.id, a.name, 'BDR', a.account_status, a.lifecycle_stage
                  FROM crm.account a JOIN crm.account_bdr ab ON ab.account_id = a.id WHERE ab.bdr_id = :u
                ORDER BY 2""", Map.of("u", userId),
                (rs, i) -> new OwnedAccount(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5)));
    }

    public List<UserView> all() { return repo.findAllByOrderByFullName().stream().map(UserService::view).toList(); }

    @Override public Optional<UserView> find(UUID id) { return repo.findById(id).map(UserService::view); }
    @Override public UserView get(UUID id) { return view(entity(id)); }
    /** Everyone active who holds the role — as their main role or an extra one. */
    @Override public List<UserView> activeByRole(Role role) {
        return repo.findAllByOrderByFullName().stream().filter(AppUser::isActive).map(UserService::view)
                .filter(v -> v.hasRole(role)).toList();
    }
    @Override public Optional<UserView> findByEmail(String email) {
        return repo.findByEmailIgnoreCase(email).map(UserService::view);
    }

    AppUser entity(UUID id) { return repo.findById(id).orElseThrow(() -> new NotFoundException("User", id)); }

    static UserView view(AppUser u) {
        List<Role> roles = new java.util.ArrayList<>();
        roles.add(u.getRole());
        u.getExtraRoles().stream().filter(r -> r != u.getRole()).forEach(roles::add);
        return new UserView(u.getId(), u.getEmail(), u.getFullName(), u.getPhone(), u.getRole(), u.getManagerId(),
                u.isActive(), u.getLastLoginAt(), roles);
    }
}