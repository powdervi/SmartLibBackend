-- SMART LIBRARY - MYSQL SCHEMA v1.1
-- Target: MySQL 8.0.16+ (recommended 8.0.30+), InnoDB, utf8mb4.
-- Dates/timestamps stored in UTC by the Spring Boot application.
-- Use this script ONLY on a NEW / EMPTY database (no DROP statements).
-- Execute this OR the three Flyway migrations; do not use both on same schema.
-- SQL file does not create user passwords or store Smart Card PIN/PUK.

-- =============================================================
-- V1: AUTH + STUDENTS + CARDS + CARD OPERATIONS (4 TABLES)
-- =============================================================

CREATE TABLE users (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    username VARCHAR(80) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(16) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    last_login_at DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uq_users_username (username),
    CONSTRAINT chk_users_role CHECK (role IN ('ADMIN', 'STUDENT')),
    CONSTRAINT chk_users_status CHECK (status IN ('ACTIVE', 'LOCKED', 'DISABLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE students (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id BIGINT UNSIGNED NULL,
    student_code VARCHAR(12) NOT NULL,
    full_name VARCHAR(150) NOT NULL,
    date_of_birth DATE NULL,
    class_department VARCHAR(120) NULL,
    avatar_url VARCHAR(512) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uq_students_user_id (user_id),
    UNIQUE KEY uq_students_student_code (student_code),
    CONSTRAINT fk_students_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE cards (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    student_id BIGINT UNSIGNED NOT NULL,
    card_uid CHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    issuance_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    management_status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    applet_state TINYINT UNSIGNED NULL,
    pin_tries_left TINYINT UNSIGNED NULL,
    puk_tries_left TINYINT UNSIGNED NULL,
    expires_on DATE NULL,
    issued_at DATETIME(3) NULL,
    last_counter BIGINT UNSIGNED NULL,
    last_balance_vnd BIGINT UNSIGNED NULL,
    last_debt_vnd BIGINT UNSIGNED NULL,
    last_synced_at DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    -- Generated NULL for old revoked/replaced cards: allows historical cards.
    -- One current active-or-pending card per student via UNIQUE and MySQL NULL behavior.
    current_student_id BIGINT UNSIGNED GENERATED ALWAYS AS (
        CASE WHEN management_status = 'ACTIVE'
              AND issuance_status IN ('PENDING','ISSUED','UNKNOWN')
             THEN student_id ELSE NULL END
    ) STORED,
    PRIMARY KEY (id),
    UNIQUE KEY uq_cards_card_uid (card_uid),
    UNIQUE KEY uq_cards_current_student (current_student_id),
    UNIQUE KEY uq_cards_id_student (id, student_id),
    KEY ix_cards_student (student_id),
    CONSTRAINT fk_cards_student FOREIGN KEY (student_id) REFERENCES students(id),
    CONSTRAINT chk_cards_issuance CHECK (issuance_status IN ('PENDING','ISSUED','FAILED','UNKNOWN')),
    CONSTRAINT chk_cards_management CHECK (management_status IN ('ACTIVE','REVOKED','REPLACED')),
    CONSTRAINT chk_cards_applet CHECK (applet_state IS NULL OR applet_state BETWEEN 0 AND 3),
    CONSTRAINT chk_cards_pin_tries CHECK (pin_tries_left IS NULL OR pin_tries_left <= 3),
    CONSTRAINT chk_cards_puk_tries CHECK (puk_tries_left IS NULL OR puk_tries_left <= 5),
    CONSTRAINT chk_cards_uid_hex CHECK (card_uid REGEXP '^[0-9A-F]{16}$'),
    CONSTRAINT chk_cards_counter CHECK (last_counter IS NULL OR last_counter <= 4294967295)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE card_operations (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    idempotency_key VARCHAR(80) NOT NULL,
    card_id BIGINT UNSIGNED NOT NULL,
    actor_user_id BIGINT UNSIGNED NOT NULL,
    operation_type VARCHAR(24) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PREPARED',
    sw_hex CHAR(4) CHARACTER SET ascii COLLATE ascii_bin NULL,
    book_copy_code CHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL,
    amount_vnd BIGINT UNSIGNED NULL,
    failure_reason VARCHAR(255) NULL,
    started_at DATETIME(3) NULL,
    completed_at DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uq_operations_idempotency (idempotency_key),
    KEY ix_operations_card_status (card_id, status, created_at),
    KEY ix_operations_actor (actor_user_id),
    CONSTRAINT fk_operations_card FOREIGN KEY (card_id) REFERENCES cards(id),
    CONSTRAINT fk_operations_actor FOREIGN KEY (actor_user_id) REFERENCES users(id),
    CONSTRAINT chk_operations_type CHECK (operation_type IN (
      'ISSUE_CARD','CHANGE_PIN','UNBLOCK','SET_INFO','SET_PHOTO',
      'RENEW_CARD','BORROW','RETURN','TOPUP','PAY_FINE')),
    CONSTRAINT chk_operations_status CHECK (status IN (
      'PREPARED','IN_FLIGHT','SUCCEEDED','FAILED','UNKNOWN','RECONCILED')),
    CONSTRAINT chk_operations_sw CHECK (sw_hex IS NULL OR sw_hex REGEXP '^[0-9A-F]{4}$'),
    CONSTRAINT chk_operations_copy CHECK (book_copy_code IS NULL OR book_copy_code REGEXP '^[0-9A-F]{16}$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- =============================================================
-- V2: BOOKS + COPIES + LOANS (3 TABLES)
-- =============================================================

CREATE TABLE books (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    isbn VARCHAR(20) NULL,
    title VARCHAR(255) NOT NULL,
    author VARCHAR(255) NULL,
    category VARCHAR(120) NULL,
    publisher VARCHAR(200) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY ix_books_title (title),
    KEY ix_books_isbn (isbn)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE book_copies (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    book_id BIGINT UNSIGNED NOT NULL,
    copy_code CHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'AVAILABLE',
    reserved_by_operation_id BIGINT UNSIGNED NULL,
    reserved_until DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uq_copies_code (copy_code),
    KEY ix_copies_book_status (book_id, status),
    KEY ix_copies_reserved_until (status, reserved_until),
    CONSTRAINT fk_copies_book FOREIGN KEY (book_id) REFERENCES books(id),
    CONSTRAINT fk_copies_reservation FOREIGN KEY (reserved_by_operation_id) REFERENCES card_operations(id),
    CONSTRAINT chk_copies_status CHECK (status IN ('AVAILABLE','RESERVED','BORROWED','LOST','DAMAGED')),
    CONSTRAINT chk_copies_code CHECK (copy_code REGEXP '^[0-9A-F]{16}$'),
    CONSTRAINT chk_copies_reservation CHECK (
        (status = 'RESERVED' AND reserved_by_operation_id IS NOT NULL AND reserved_until IS NOT NULL)
        OR (status <> 'RESERVED' AND reserved_by_operation_id IS NULL AND reserved_until IS NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE loans (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    student_id BIGINT UNSIGNED NOT NULL,
    card_id BIGINT UNSIGNED NOT NULL,
    book_copy_id BIGINT UNSIGNED NOT NULL,
    borrow_operation_id BIGINT UNSIGNED NULL,
    return_operation_id BIGINT UNSIGNED NULL,
    borrowed_at DATETIME(3) NOT NULL,
    due_at DATETIME(3) NOT NULL,
    returned_at DATETIME(3) NULL,
    fine_vnd BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    active_copy_id BIGINT UNSIGNED GENERATED ALWAYS AS (
        CASE WHEN returned_at IS NULL THEN book_copy_id ELSE NULL END
    ) STORED,
    PRIMARY KEY (id),
    UNIQUE KEY uq_loans_one_active_copy (active_copy_id),
    UNIQUE KEY uq_loans_borrow_operation (borrow_operation_id),
    UNIQUE KEY uq_loans_return_operation (return_operation_id),
    KEY ix_loans_student_date (student_id, borrowed_at),
    KEY ix_loans_card_student (card_id, student_id),
    KEY ix_loans_copy (book_copy_id),
    CONSTRAINT fk_loans_student FOREIGN KEY (student_id) REFERENCES students(id),
    CONSTRAINT fk_loans_card_student FOREIGN KEY (card_id, student_id) REFERENCES cards(id, student_id),
    CONSTRAINT fk_loans_copy FOREIGN KEY (book_copy_id) REFERENCES book_copies(id),
    CONSTRAINT fk_loans_borrow_op FOREIGN KEY (borrow_operation_id) REFERENCES card_operations(id),
    CONSTRAINT fk_loans_return_op FOREIGN KEY (return_operation_id) REFERENCES card_operations(id),
    CONSTRAINT chk_loans_dates CHECK (due_at >= borrowed_at AND (returned_at IS NULL OR returned_at >= borrowed_at))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- =============================================================
-- V3: RECEIPTS + REVOCATION + RECONCILIATION (3 TABLES)
-- =============================================================

CREATE TABLE card_transactions (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    card_id BIGINT UNSIGNED NOT NULL,
    operation_id BIGINT UNSIGNED NULL,
    book_copy_id BIGINT UNSIGNED NULL,
    actor_user_id BIGINT UNSIGNED NULL,
    counter_value BIGINT UNSIGNED NOT NULL,
    transaction_type VARCHAR(16) NOT NULL,
    transacted_at DATETIME(3) NOT NULL,
    amount_vnd BIGINT UNSIGNED NOT NULL,
    balance_after_vnd BIGINT UNSIGNED NOT NULL,
    debt_after_vnd BIGINT UNSIGNED NOT NULL,
    receipt_raw BINARY(37) NOT NULL,
    reconciliation_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uq_transactions_card_counter (card_id, counter_value),
    UNIQUE KEY uq_transactions_operation (operation_id),
    KEY ix_transactions_card_date (card_id, transacted_at),
    KEY ix_transactions_copy (book_copy_id),
    CONSTRAINT fk_transactions_card FOREIGN KEY (card_id) REFERENCES cards(id),
    CONSTRAINT fk_transactions_operation FOREIGN KEY (operation_id) REFERENCES card_operations(id),
    CONSTRAINT fk_transactions_copy FOREIGN KEY (book_copy_id) REFERENCES book_copies(id),
    CONSTRAINT fk_transactions_actor FOREIGN KEY (actor_user_id) REFERENCES users(id),
    CONSTRAINT chk_transactions_type CHECK (transaction_type IN ('BORROW','RETURN','TOPUP','PAY_FINE','RENEW_CARD')),
    CONSTRAINT chk_transactions_status CHECK (reconciliation_status IN ('PENDING','MATCHED','MISMATCHED','GAP')),
    CONSTRAINT chk_transactions_counter CHECK (counter_value <= 4294967295)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE card_revocations (
    card_id BIGINT UNSIGNED NOT NULL,
    revoked_by_user_id BIGINT UNSIGNED NOT NULL,
    reason VARCHAR(500) NOT NULL,
    revoked_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (card_id),
    CONSTRAINT fk_revocations_card FOREIGN KEY (card_id) REFERENCES cards(id),
    CONSTRAINT fk_revocations_user FOREIGN KEY (revoked_by_user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE reconciliation_issues (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    card_id BIGINT UNSIGNED NOT NULL,
    operation_id BIGINT UNSIGNED NULL,
    issue_type VARCHAR(32) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    expected_counter BIGINT UNSIGNED NULL,
    observed_counter BIGINT UNSIGNED NULL,
    details VARCHAR(1000) NULL,
    resolved_by_user_id BIGINT UNSIGNED NULL,
    resolved_at DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY ix_issues_card_status (card_id, status, created_at),
    CONSTRAINT fk_issues_card FOREIGN KEY (card_id) REFERENCES cards(id),
    CONSTRAINT fk_issues_operation FOREIGN KEY (operation_id) REFERENCES card_operations(id),
    CONSTRAINT fk_issues_resolver FOREIGN KEY (resolved_by_user_id) REFERENCES users(id),
    CONSTRAINT chk_issues_type CHECK (issue_type IN (
        'COUNTER_GAP','COUNTER_REPLAY','BALANCE_MISMATCH',
        'DEBT_MISMATCH','UNKNOWN_OPERATION','CARD_STATUS_MISMATCH')),
    CONSTRAINT chk_issues_status CHECK (status IN ('OPEN','INVESTIGATING','RESOLVED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Verify that all expected tables exist:
SHOW TABLES;
