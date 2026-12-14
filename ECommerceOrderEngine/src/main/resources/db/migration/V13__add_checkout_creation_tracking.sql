
ALTER TABLE payment_attempts
    ADD COLUMN checkout_creation_status
        VARCHAR(20) NOT NULL DEFAULT 'NOT_STARTED',

    ADD COLUMN checkout_claimed_at
        DATETIME(6) NULL,

    ADD CONSTRAINT chk_checkout_creation_status
        CHECK (
            checkout_creation_status IN (
                'NOT_STARTED',
                'IN_PROGRESS',
                'COMPLETED',
                'UNKNOWN'
            )
        );
