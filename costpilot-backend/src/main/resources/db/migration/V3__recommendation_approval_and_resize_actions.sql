CREATE TABLE ec2_resize_actions (
    id UUID PRIMARY KEY,
    recommendation_id UUID NOT NULL,
    aws_account_id UUID NOT NULL,
    resource_id UUID,
    instance_id VARCHAR(64),
    region_code VARCHAR(64),
    current_instance_type VARCHAR(64),
    target_instance_type VARCHAR(64),
    status VARCHAR(32) NOT NULL,
    message TEXT,
    decided_by VARCHAR(255) NOT NULL,
    decision_note TEXT,
    impact_confirmed BOOLEAN NOT NULL DEFAULT FALSE,
    decision_at TIMESTAMP NOT NULL,
    started_at TIMESTAMP,
    finished_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT uk_ec2_resize_action_recommendation UNIQUE (recommendation_id),
    CONSTRAINT fk_ec2_resize_action_recommendation
        FOREIGN KEY (recommendation_id) REFERENCES recommendations (id) ON DELETE CASCADE,
    CONSTRAINT fk_ec2_resize_action_account
        FOREIGN KEY (aws_account_id) REFERENCES aws_accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_ec2_resize_action_resource
        FOREIGN KEY (resource_id) REFERENCES aws_resources (id) ON DELETE SET NULL
);

CREATE INDEX ix_ec2_resize_action_status_created
    ON ec2_resize_actions (status, created_at);
