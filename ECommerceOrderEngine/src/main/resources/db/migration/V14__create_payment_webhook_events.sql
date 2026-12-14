
CREATE TABLE payment_webhook_events (
    id BIGINT NOT NULL AUTO_INCREMENT,

    provider VARCHAR(20) NOT NULL,

    provider_event_id VARCHAR(255) NOT NULL,

    event_type VARCHAR(150) NOT NULL,

    processing_status VARCHAR(20) NOT NULL DEFAULT 'RECEIVED',

    received_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),

    processed_at DATETIME(6) NULL,

    PRIMARY KEY (id),

    CONSTRAINT uk_payment_webhook_provider_event
        UNIQUE (provider, provider_event_id),

    CONSTRAINT chk_payment_webhook_provider
        CHECK (provider IN ('STRIPE', 'RAZORPAY')),

    CONSTRAINT chk_payment_webhook_processing_status
        CHECK (processing_status IN ('RECEIVED', 'PROCESSED'))
);

CREATE INDEX idx_payment_webhook_status
    ON payment_webhook_events (processing_status, received_at);
