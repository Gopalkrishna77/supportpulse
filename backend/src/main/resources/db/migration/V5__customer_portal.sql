-- The customer portal: contacts' sign-in accounts, files sent with a new request, and ratings.
-- See docs/PRD.md, sections 3 and 4.

-- A contact's portal account. Set when they first use the portal (matched by email address on
-- their invitation) or by the demo; after that the link no longer depends on the address.
ALTER TABLE contact
    ADD COLUMN user_id uuid,
    ADD CONSTRAINT contact_user_fk FOREIGN KEY (organization_id, user_id) REFERENCES membership (organization_id, user_id),
    ADD CONSTRAINT contact_user_unique UNIQUE (organization_id, user_id);

-- Files belong to a ticket. Most also belong to a message; files sent with a new request belong
-- to its opening description instead, which customers always see.
ALTER TABLE attachment ADD COLUMN ticket_id uuid;
-- Filling in the new column is the only change ever allowed to existing files.
ALTER TABLE attachment DISABLE TRIGGER attachment_permanent;
UPDATE attachment a SET ticket_id = m.ticket_id FROM ticket_message m WHERE m.id = a.message_id;
ALTER TABLE attachment ENABLE TRIGGER attachment_permanent;
ALTER TABLE attachment
    ALTER COLUMN ticket_id SET NOT NULL,
    ALTER COLUMN message_id DROP NOT NULL,
    ADD CONSTRAINT attachment_ticket_fk FOREIGN KEY (organization_id, ticket_id) REFERENCES ticket (organization_id, id);
CREATE INDEX attachment_ticket_idx ON attachment (ticket_id);

-- How the customer rated the answer: one rating per ticket, from its requester.
CREATE TABLE satisfaction (
    ticket_id       uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organization (id),
    contact_id      uuid NOT NULL,
    score           text NOT NULL CHECK (score IN ('GOOD', 'OKAY', 'POOR')),
    comment         text CHECK (length(comment) <= 2000),
    created_at      timestamptz NOT NULL,
    FOREIGN KEY (organization_id, ticket_id) REFERENCES ticket (organization_id, id),
    FOREIGN KEY (organization_id, contact_id) REFERENCES contact (organization_id, id)
);
CREATE INDEX satisfaction_org_idx ON satisfaction (organization_id, created_at);

CREATE TRIGGER satisfaction_permanent BEFORE UPDATE OR DELETE ON satisfaction
    FOR EACH ROW EXECUTE FUNCTION refuse_change();
