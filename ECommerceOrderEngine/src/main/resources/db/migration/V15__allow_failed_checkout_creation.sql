ALTER TABLE payment_attempts
    DROP CHECK chk_checkout_creation_status;

ALTER TABLE payment_attempts
    ADD CONSTRAINT chk_checkout_creation_status
    CHECK (
        checkout_creation_status IN (
            'NOT_STARTED',
            'IN_PROGRESS',
            'COMPLETED',
            'UNKNOWN',
            'FAILED'
        )
    );