package org.example.smartlibrary.card.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.example.smartlibrary.common.persistence.BaseEntity;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Backend metadata about a physical Java Card. This row is NOT the card: the chip is the source of
 * truth for PIN/PUK, applet state, counter, balance and debt. The {@code last*}, {@code appletState}
 * and {@code *TriesLeft} columns are the values observed at {@code lastSyncedAt}.
 *
 * <p>No write methods yet: cards are created only through the ISSUE_CARD workflow, which requires
 * the CardGateway (milestone 4).
 */
@Getter
@Entity
@Table(name = "cards")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Card extends BaseEntity {

    @Column(name = "student_id", nullable = false)
    private Long studentId;

    /** 8-byte chip identifier as 16 upper-case hex characters. */
    @Column(name = "card_uid", nullable = false, columnDefinition = "char(16)")
    private String cardUid;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "issuance_status", nullable = false, length = 16)
    private CardIssuanceStatus issuanceStatus;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "management_status", nullable = false, length = 16)
    private CardManagementStatus managementStatus;

    @Column(name = "applet_state", columnDefinition = "tinyint unsigned")
    private Integer appletState;

    @Column(name = "pin_tries_left", columnDefinition = "tinyint unsigned")
    private Integer pinTriesLeft;

    @Column(name = "puk_tries_left", columnDefinition = "tinyint unsigned")
    private Integer pukTriesLeft;

    @Column(name = "expires_on")
    private LocalDate expiresOn;

    @Column(name = "issued_at")
    private Instant issuedAt;

    @Column(name = "last_counter")
    private Long lastCounter;

    @Column(name = "last_balance_vnd")
    private Long lastBalanceVnd;

    @Column(name = "last_debt_vnd")
    private Long lastDebtVnd;

    @Column(name = "last_synced_at")
    private Instant lastSyncedAt;

    /**
     * Generated column: equals student_id while the card is the student's current one, else NULL.
     * Its UNIQUE key is what enforces "one current card per student"; read-only here.
     */
    @Column(name = "current_student_id", insertable = false, updatable = false)
    private Long currentStudentId;

    public boolean isCurrent() {
        return currentStudentId != null;
    }
}
