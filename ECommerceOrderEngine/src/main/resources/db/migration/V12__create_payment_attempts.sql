
CREATE TABLE payment_attempts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    attempt_id VARCHAR(36) NOT NULL,
    order_id BIGINT NOT NULL,
    provider VARCHAR(20) NOT NULL,
    idempotency_key VARCHAR(255) NOT NULL,
    provider_order_id VARCHAR(255) NULL,
    provider_payment_id VARCHAR(255) NULL,
    amount_minor BIGINT NOT NULL,
    currency VARCHAR(3) NOT NULL,
    status VARCHAR(30) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,

    PRIMARY KEY (id),

    CONSTRAINT uk_payment_attempt_id
        UNIQUE (attempt_id),

    CONSTRAINT uk_payment_provider_idempotency
        UNIQUE (provider, idempotency_key),

    CONSTRAINT uk_payment_provider_order
        UNIQUE (provider, provider_order_id),

    CONSTRAINT uk_payment_provider_transaction
        UNIQUE (provider, provider_payment_id),

    CONSTRAINT fk_payment_attempt_order
        FOREIGN KEY (order_id) REFERENCES orders(id),

    CONSTRAINT chk_payment_attempt_amount
        CHECK (amount_minor > 0),

    CONSTRAINT chk_payment_attempt_provider
        CHECK (provider IN ('STRIPE', 'RAZORPAY')),

    CONSTRAINT chk_payment_attempt_status
        CHECK (status IN (
            'CREATED',
            'PENDING',
            'AUTHORIZED',
            'CAPTURED',
            'FAILED',
            'CANCELLED',
            'PARTIALLY_REFUNDED',
            'REFUNDED'
        )),

    INDEX idx_payment_attempt_order_status
        (order_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
