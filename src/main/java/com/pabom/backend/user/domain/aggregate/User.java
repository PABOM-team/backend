package com.pabom.backend.user.domain.aggregate;

import com.pabom.backend.auth.domain.model.OAuthProvider;
import com.pabom.backend.user.domain.type.AccountType;
import com.pabom.backend.user.domain.type.UserStatus;
import com.pabom.backend.user.domain.type.UserRole;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(
        name = "users",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_users_provider_provider_id",
                columnNames = {"provider", "provider_id"}
        )
)
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OAuthProvider provider;

    @Column(name = "provider_id", length = 191)
    private String providerId;

    @Column(length = 100)
    private String nickname;

    @Column(length = 254)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private UserStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UserRole role;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "account_type", nullable = false, length = 20, updatable = false)
    private AccountType accountType = AccountType.GENERAL;

    // 운영에서 별도로 관리하는 그룹 값을 일반 사용자 저장이 덮어쓰지 않게 한다.
    @Column(name = "test_cohort", length = 100, insertable = false, updatable = false)
    private String testCohort;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Column(name = "withdrawn_at")
    private Instant withdrawnAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected User() {
    }

    private User(
            OAuthProvider provider,
            String providerId,
            String nickname,
            Instant loginAt
    ) {
        this.provider = provider;
        this.providerId = providerId;
        this.nickname = nickname;
        this.status = UserStatus.PENDING_TERMS;
        this.role = UserRole.USER;
        this.lastLoginAt = loginAt;
        this.createdAt = loginAt;
        this.updatedAt = loginAt;
    }

    public static User pending(
            OAuthProvider provider,
            String providerId,
            String nickname,
            Instant loginAt
    ) {
        return new User(provider, providerId, nickname, loginAt);
    }

    public void recordLogin(String email, Instant loginAt) {
        this.email = email;
        this.lastLoginAt = loginAt;
        this.updatedAt = loginAt;
    }

    public void activate(Instant activatedAt) {
        this.status = UserStatus.ACTIVE;
        this.updatedAt = activatedAt;
    }

    public boolean isWithdrawn() {
        return status == UserStatus.WITHDRAWN;
    }

    public void withdraw(Instant withdrawnAt) {
        this.status = UserStatus.WITHDRAWN;
        this.providerId = null;
        this.nickname = null;
        this.email = null;
        this.lastLoginAt = null;
        this.withdrawnAt = withdrawnAt;
        this.updatedAt = withdrawnAt;
    }

    public Long getId() {
        return id;
    }

    public OAuthProvider getProvider() {
        return provider;
    }

    public String getProviderId() {
        return providerId;
    }

    public String getNickname() {
        return nickname;
    }

    public String getEmail() {
        return email;
    }

    public UserStatus getStatus() {
        return status;
    }

    public UserRole getRole() {
        return role;
    }

    public AccountType getAccountType() {
        return accountType;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getWithdrawnAt() {
        return withdrawnAt;
    }
}
