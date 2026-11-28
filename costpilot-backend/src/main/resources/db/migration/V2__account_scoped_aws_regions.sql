CREATE TABLE aws_account_regions (
    id UUID PRIMARY KEY,
    aws_account_id UUID NOT NULL,
    aws_region_id INTEGER NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT fk_aws_account_regions_account
        FOREIGN KEY (aws_account_id) REFERENCES aws_accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_aws_account_regions_region
        FOREIGN KEY (aws_region_id) REFERENCES aws_regions (id),
    CONSTRAINT uk_aws_account_regions_account_region
        UNIQUE (aws_account_id, aws_region_id)
);

CREATE INDEX ix_aws_account_regions_account
    ON aws_account_regions (aws_account_id);
