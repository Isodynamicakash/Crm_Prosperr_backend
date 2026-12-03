package com.prosperr.crm.identity.infrastructure;

import com.prosperr.crm.shared.domain.Role;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "app_user")
public class AppUser {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private String email;
    private String fullName;
    private String phone;
    @Enumerated(EnumType.STRING)
    private Role role;
    private UUID managerId;
    /** Other roles this person can sign in as (e.g. a BDR who also works as an AE). Never contains the main role. */
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.ARRAY)
    @Column(name = "extra_roles", columnDefinition = "text[]")
    private String[] extraRoles = new String[0];
    @Column(name = "is_active")
    private boolean active = true;
    private Instant deactivatedAt;
    private String googleSub;
    private Instant lastLoginAt;
    @Column(insertable = false, updatable = false)
    private Instant createdAt;
    @Version
    private int version;

    // accessors
    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public Role getRole() { return role; }
    public void setRole(Role role) { this.role = role; }
    public java.util.List<Role> getExtraRoles() {
        return extraRoles == null ? java.util.List.of() : java.util.Arrays.stream(extraRoles).map(Role::valueOf).toList();
    }
    public void setExtraRoles(java.util.Collection<Role> roles) {
        extraRoles = roles == null ? new String[0]
                : roles.stream().filter(r -> r != null && r != role).distinct().sorted().map(Role::name).toArray(String[]::new);
    }
    public UUID getManagerId() { return managerId; }
    public void setManagerId(UUID managerId) { this.managerId = managerId; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public Instant getDeactivatedAt() { return deactivatedAt; }
    public void setDeactivatedAt(Instant deactivatedAt) { this.deactivatedAt = deactivatedAt; }
    public String getGoogleSub() { return googleSub; }
    public void setGoogleSub(String googleSub) { this.googleSub = googleSub; }
    public Instant getLastLoginAt() { return lastLoginAt; }
    public void setLastLoginAt(Instant lastLoginAt) { this.lastLoginAt = lastLoginAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }
}