ALTER TABLE ec2_resize_actions
    ALTER COLUMN recommendation_id DROP NOT NULL;

ALTER TABLE ec2_resize_actions
    ADD COLUMN action_type VARCHAR(32) NOT NULL DEFAULT 'RECOMMENDATION';

CREATE UNIQUE INDEX uk_ec2_resize_action_active_resource
    ON ec2_resize_actions (resource_id)
    WHERE resource_id IS NOT NULL
      AND status IN ('QUEUED', 'PREFLIGHT', 'STOPPING', 'MODIFYING', 'STARTING');
