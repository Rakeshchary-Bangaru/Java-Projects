
CREATE TABLE payment_refunds (

    id BIGINT NOT NULL AUTO_INCREMENT,

    refund_id VARCHAR(36) NOT NULL,

    payment_attempt_id BIGINT NOT NULL,

    idempotency_key VARCHAR(255) NOT NULL,

    amount_minor BIGINT NOT NULL,

    currency VARCHAR(3) NOT NULL,

    provider_refund_id VARCHAR(255) NULL,

    status VARCHAR(30) NOT NULL,

    created_at DATETIME(6) NOT NULL,

    updated_at DATETIME(6) NOT NULL,

    PRIMARY KEY (id),

    CONSTRAINT uk_payment_refunds_refund_id
        UNIQUE (refund_id),

    CONSTRAINT uk_payment_refunds_idempotency
        UNIQUE (idempotency_key),

    CONSTRAINT uk_payment_refunds_provider_refund
        UNIQUE (provider_refund_id),

    CONSTRAINT fk_payment_refunds_attempt
        FOREIGN KEY (payment_attempt_id)
        REFERENCES payment_attempts(id),

    CONSTRAINT chk_payment_refund_amount
        CHECK (amount_minor > 0),

    CONSTRAINT chk_payment_refund_status
        CHECK (
            status IN (
                'RESERVED',
                'SUBMITTING',
                'PENDING',
                'UNKNOWN',
                'SUCCEEDED',
                'FAILED'
            )
        ),

    INDEX idx_payment_refunds_attempt_status
        (payment_attempt_id, status)

) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
