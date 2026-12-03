CREATE TABLE audit_events (
    id UUID PRIMARY KEY,
    account_id UUID,
    account_name VARCHAR(255),
    actor VARCHAR(255) NOT NULL,
    action VARCHAR(64) NOT NULL,
    result VARCHAR(32) NOT NULL,
    summary TEXT NOT NULL,
    resource_id VARCHAR(255),
    resource_name VARCHAR(255),
    region_code VARCHAR(64),
    recommendation_id UUID,
    resize_action_id UUID,
    occurred_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX ix_audit_events_account_time ON audit_events (account_id, occurred_at DESC);
CREATE INDEX ix_audit_events_time ON audit_events (occurred_at DESC);

INSERT INTO audit_events (
    id, account_id, account_name, actor, action, result, summary,
    resource_id, resource_name, region_code, recommendation_id, occurred_at
)
SELECT
    gen_random_uuid(),
    recommendation.aws_account_id,
    account.name,
    COALESCE(NULLIF(recommendation.generated_by, ''), 'CostPilot recommendation engine'),
    'RECOMMENDATION_GENERATED',
    'SUCCESS',
    COALESCE(NULLIF(recommendation.title, ''), 'Recommendation generated.'),
    resource.resource_id,
    COALESCE(NULLIF(resource.resource_name, ''), resource.resource_id),
    region.code,
    recommendation.id,
    recommendation.created_at AT TIME ZONE 'UTC'
FROM recommendations recommendation
JOIN aws_accounts account ON account.id = recommendation.aws_account_id
LEFT JOIN aws_resources resource ON resource.id = recommendation.resource_id
LEFT JOIN aws_regions region ON region.id = resource.region_id;

INSERT INTO audit_events (
    id, account_id, account_name, actor, action, result, summary,
    resource_id, resource_name, region_code, recommendation_id, resize_action_id, occurred_at
)
SELECT
    gen_random_uuid(),
    action.aws_account_id,
    account.name,
    action.decided_by,
    CASE WHEN action.status = 'REJECTED'
        THEN 'RECOMMENDATION_REJECTED' ELSE 'RECOMMENDATION_APPROVED' END,
    CASE WHEN action.status = 'REJECTED' THEN 'REJECTED' ELSE 'SUCCESS' END,
    CASE WHEN action.status = 'REJECTED'
        THEN COALESCE(NULLIF(action.message, ''), 'Recommendation rejected; no AWS changes were made.')
        ELSE 'Approved resize from ' || COALESCE(action.current_instance_type, 'unknown')
            || ' to ' || COALESCE(action.target_instance_type, 'unknown') || '.' END,
    action.instance_id,
    COALESCE(NULLIF(resource.resource_name, ''), action.instance_id),
    action.region_code,
    action.recommendation_id,
    action.id,
    action.decision_at AT TIME ZONE 'UTC'
FROM ec2_resize_actions action
JOIN aws_accounts account ON account.id = action.aws_account_id
LEFT JOIN aws_resources resource ON resource.id = action.resource_id;

INSERT INTO audit_events (
    id, account_id, account_name, actor, action, result, summary,
    resource_id, resource_name, region_code, recommendation_id, resize_action_id, occurred_at
)
SELECT
    gen_random_uuid(),
    action.aws_account_id,
    account.name,
    'CostPilot resize worker',
    'EC2_RESIZE_' || action.status,
    CASE WHEN action.status = 'SUCCEEDED' THEN 'SUCCESS' ELSE 'FAILURE' END,
    COALESCE(NULLIF(action.message, ''), 'Resize job finished with status ' || action.status || '.'),
    action.instance_id,
    COALESCE(NULLIF(resource.resource_name, ''), action.instance_id),
    action.region_code,
    action.recommendation_id,
    action.id,
    COALESCE(action.finished_at, action.updated_at, action.created_at) AT TIME ZONE 'UTC'
FROM ec2_resize_actions action
JOIN aws_accounts account ON account.id = action.aws_account_id
LEFT JOIN aws_resources resource ON resource.id = action.resource_id
WHERE action.status IN ('SUCCEEDED', 'FAILED');
