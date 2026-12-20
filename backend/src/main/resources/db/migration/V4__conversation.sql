-- The conversation on a ticket: public replies, internal notes and attachments; saved replies;
-- merging duplicates. See docs/PRD.md, section 4.

-- ---- Tickets: first response and merging ----

ALTER TABLE ticket
    -- The first public reply from an agent. The SLA's first-response timer stops here.
    ADD COLUMN first_responded_at timestamptz,
    -- A duplicate merged into another ticket points at it and is closed.
    ADD COLUMN merged_into_id uuid,
    ADD CONSTRAINT ticket_merged_into_fk FOREIGN KEY (organization_id, merged_into_id) REFERENCES ticket (organization_id, id),
    ADD CONSTRAINT ticket_not_merged_into_itself CHECK (merged_into_id IS NULL OR merged_into_id <> id),
    ADD CONSTRAINT ticket_merged_is_closed CHECK (merged_into_id IS NULL OR status = 'CLOSED');
CREATE INDEX ticket_merged_into_idx ON ticket (merged_into_id) WHERE merged_into_id IS NOT NULL;

ALTER TABLE ticket_event DROP CONSTRAINT ticket_event_kind_check;
ALTER TABLE ticket_event ADD CONSTRAINT ticket_event_kind_check CHECK (kind IN ('CREATED', 'STATUS', 'PRIORITY', 'CATEGORY',
    'TEAM', 'ASSIGNEE', 'TAGS', 'SUBJECT', 'MERGED_INTO', 'MERGED_FROM'));

-- ---- Messages ----

CREATE TABLE ticket_message (
    id                uuid PRIMARY KEY,
    -- Orders messages written in the same instant.
    seq               bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
    organization_id   uuid NOT NULL REFERENCES organization (id),
    ticket_id         uuid NOT NULL,
    -- PUBLIC goes to the customer; INTERNAL never does, in any API, page, export or email.
    visibility        text NOT NULL CHECK (visibility IN ('PUBLIC', 'INTERNAL')),
    author_kind       text NOT NULL CHECK (author_kind IN ('AGENT', 'CUSTOMER', 'SYSTEM')),
    author_user_id    uuid REFERENCES app_user (id),
    author_contact_id uuid,
    body              text NOT NULL CHECK (length(body) BETWEEN 1 AND 50000),
    -- The email that carried a public reply to the customer, for its delivery status.
    email_message_id  uuid REFERENCES email_message (id),
    created_at        timestamptz NOT NULL,
    UNIQUE (organization_id, id),
    CHECK ((author_kind = 'AGENT') = (author_user_id IS NOT NULL)),
    CHECK ((author_kind = 'CUSTOMER') = (author_contact_id IS NOT NULL)),
    CHECK (author_kind = 'AGENT' OR visibility = 'PUBLIC'),
    FOREIGN KEY (organization_id, ticket_id) REFERENCES ticket (organization_id, id),
    FOREIGN KEY (organization_id, author_contact_id) REFERENCES contact (organization_id, id)
);
CREATE INDEX ticket_message_ticket_idx ON ticket_message (ticket_id, created_at, seq);

CREATE TRIGGER ticket_message_permanent BEFORE UPDATE OR DELETE ON ticket_message
    FOR EACH ROW EXECUTE FUNCTION refuse_change();

-- Files sent with a message. They are as visible as the message they belong to.
CREATE TABLE attachment (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    message_id      uuid NOT NULL,
    file_name       text NOT NULL CHECK (length(file_name) BETWEEN 1 AND 200),
    -- Worked out from the file's content, not its name.
    content_type    text NOT NULL CHECK (content_type IN ('application/pdf', 'image/png', 'image/jpeg', 'image/gif',
                        'image/webp', 'text/plain', 'text/csv',
                        'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
                        'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet')),
    size_bytes      int NOT NULL CHECK (size_bytes BETWEEN 1 AND 5242880),
    sha256          bytea NOT NULL CHECK (length(sha256) = 32),
    content         bytea NOT NULL,
    created_at      timestamptz NOT NULL,
    FOREIGN KEY (organization_id, message_id) REFERENCES ticket_message (organization_id, id)
);
CREATE INDEX attachment_message_idx ON attachment (message_id);

CREATE TRIGGER attachment_permanent BEFORE UPDATE OR DELETE ON attachment
    FOR EACH ROW EXECUTE FUNCTION refuse_change();

-- ---- Saved replies ----

CREATE TABLE saved_reply (
    id              uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    -- Empty for replies shared with everyone; otherwise one agent's own.
    owner_id        uuid,
    title           text NOT NULL CHECK (length(title) BETWEEN 1 AND 100),
    body            text NOT NULL CHECK (length(body) BETWEEN 1 AND 10000),
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    FOREIGN KEY (organization_id, owner_id) REFERENCES membership (organization_id, user_id)
);
CREATE INDEX saved_reply_org_idx ON saved_reply (organization_id, owner_id);
