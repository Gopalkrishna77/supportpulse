-- A demo prepared before anyone asked for it. Cleared when a visitor gets it.
ALTER TABLE organization ADD COLUMN demo_waiting boolean NOT NULL DEFAULT false;
CREATE INDEX organization_demo_waiting_idx ON organization (demo_expires_at) WHERE demo_waiting;
