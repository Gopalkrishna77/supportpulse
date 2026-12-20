-- Email in and out, agent availability and assignment rules. See docs/EMAIL.md.

-- ---- Outgoing email: threading headers ----

ALTER TABLE email_message
    ADD COLUMN message_id        text CHECK (length(message_id) <= 300),
    ADD COLUMN in_reply_to       text CHECK (length(in_reply_to) <= 300),
    ADD COLUMN references_header text CHECK (length(references_header) <= 4000),
    ADD COLUMN reply_to          text CHECK (length(reply_to) <= 254),
    -- Acknowledgements are marked as automatic, so other systems don't answer them.
    ADD COLUMN auto_submitted    boolean NOT NULL DEFAULT false,
    -- The ticket an email is about, so later emails can thread with it. No foreign key: the
    -- outbox outlives tickets in a demo clean-up.
    ADD COLUMN ticket_id         uuid;
CREATE INDEX email_message_ticket_idx ON email_message (ticket_id) WHERE ticket_id IS NOT NULL;
CREATE INDEX email_message_message_id_idx ON email_message (organization_id, message_id) WHERE message_id IS NOT NULL;
CREATE INDEX email_message_provider_id_idx ON email_message (organization_id, provider_message_id)
    WHERE provider_message_id IS NOT NULL;

-- ---- Incoming email ----

-- One per organisation. The secret signs webhook calls (HMAC-SHA256), so it has to be kept
-- readable; only admins see it.
CREATE TABLE inbound_settings (
    organization_id uuid PRIMARY KEY REFERENCES organization (id),
    secret          text NOT NULL CHECK (length(secret) BETWEEN 32 AND 100),
    -- New tickets from email go to this team.
    default_team_id uuid,
    updated_at      timestamptz NOT NULL,
    FOREIGN KEY (organization_id, default_team_id) REFERENCES team (organization_id, id)
);

-- Every email received, whatever became of it. The unique Message-ID is the duplicate guard.
CREATE TABLE inbound_email (
    id                uuid PRIMARY KEY,
    organization_id   uuid NOT NULL REFERENCES organization (id),
    message_id        text NOT NULL CHECK (length(message_id) BETWEEN 1 AND 300),
    from_address      text NOT NULL CHECK (length(from_address) <= 254),
    from_name         text CHECK (length(from_name) <= 100),
    subject           text NOT NULL CHECK (length(subject) <= 300),
    in_reply_to       text CHECK (length(in_reply_to) <= 300),
    references_header text CHECK (length(references_header) <= 4000),
    source            text NOT NULL CHECK (source IN ('WEBHOOK', 'SIMULATED')),
    result            text NOT NULL CHECK (result IN ('NEW_TICKET', 'ADDED', 'FOLLOW_UP', 'AUTO_REPLY', 'IGNORED',
                                                      'RATE_LIMITED')),
    detail            text CHECK (length(detail) <= 500),
    ticket_id         uuid,
    received_at       timestamptz NOT NULL,
    UNIQUE (organization_id, message_id),
    FOREIGN KEY (organization_id, ticket_id) REFERENCES ticket (organization_id, id)
);
CREATE INDEX inbound_email_org_idx ON inbound_email (organization_id, received_at DESC);
CREATE INDEX inbound_email_ticket_idx ON inbound_email (ticket_id) WHERE ticket_id IS NOT NULL;

ALTER TABLE ticket_message ADD COLUMN inbound_email_id uuid REFERENCES inbound_email (id);

-- SupportPulse itself may now leave internal notes (an automatic reply received, files left
-- out). What a customer writes is still always public.
ALTER TABLE ticket_message DROP CONSTRAINT ticket_message_check2;
ALTER TABLE ticket_message ADD CONSTRAINT ticket_message_customer_public_check
    CHECK (author_kind <> 'CUSTOMER' OR visibility = 'PUBLIC');

-- A reply to a closed ticket starts a new one that points back at it.
ALTER TABLE ticket
    ADD COLUMN follow_up_of_id uuid,
    ADD CONSTRAINT ticket_follow_up_fk FOREIGN KEY (organization_id, follow_up_of_id) REFERENCES ticket (organization_id, id);

-- ---- Availability and assignment ----

-- Set while a person is away: automatic assignment passes them by; their tickets stay theirs.
ALTER TABLE membership ADD COLUMN away_since timestamptz;

ALTER TABLE team
    ADD COLUMN assignment_mode text NOT NULL DEFAULT 'MANUAL'
        CHECK (assignment_mode IN ('MANUAL', 'ROUND_ROBIN', 'FEWEST_OPEN')),
    -- Where round robin carries on from.
    ADD COLUMN last_assigned_user_id uuid;
