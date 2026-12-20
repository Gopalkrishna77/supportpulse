package com.supportpulse.tickets;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.supportpulse.mail.MailOutbox.Threading;

/**
 * Keeps a ticket's emails in one conversation in the customer's mail program, and finds the
 * ticket an incoming email answers. Message-IDs come from both directions: the emails we sent
 * (our own Message-ID, or the one the provider gave it) and the emails we received.
 */
@Component
public class EmailThreading {

	/** References longer than this are trimmed to the most recent IDs. */
	static final int MAX_REFERENCES = 20;

	private final JdbcClient jdbc;

	EmailThreading(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Headers for a new email about the ticket: it answers the customer's latest email, or else
	 * our latest one, and lists the conversation so far. Replies go to the organisation's
	 * support address.
	 */
	public Threading forTicket(UUID ticketId, boolean automatic) {
		List<String[]> ids = jdbc.sql("""
				SELECT message_id, 'IN' AS direction, received_at AS at FROM inbound_email WHERE ticket_id = :id
				UNION ALL
				SELECT coalesce(provider_message_id, message_id), 'OUT', created_at FROM email_message
				WHERE ticket_id = :id AND coalesce(provider_message_id, message_id) IS NOT NULL
				ORDER BY at
				""").param("id", ticketId).query((rs, n) -> new String[] { rs.getString(1), rs.getString(2) }).list();
		String lastIn = null;
		String lastOut = null;
		for (String[] id : ids) {
			if (id[1].equals("IN")) {
				lastIn = id[0];
			}
			else {
				lastOut = id[0];
			}
		}
		String inReplyTo = lastIn != null ? lastIn : lastOut;
		List<String> refs = ids.stream().map(i -> i[0]).distinct().toList();
		if (refs.size() > MAX_REFERENCES) {
			refs = refs.subList(refs.size() - MAX_REFERENCES, refs.size());
		}
		String replyTo = jdbc.sql("""
				SELECT o.email FROM ticket t JOIN organization o ON o.id = t.organization_id WHERE t.id = :id
				""").param("id", ticketId).query(String.class).optional().orElse(null);
		return new Threading(ticketId, inReplyTo, refs.isEmpty() ? null : String.join(" ", refs), replyTo, automatic);
	}

	/**
	 * The ticket that any of these Message-IDs belongs to, in this organisation: one of our
	 * emails, or an email we received. The most recent match wins.
	 */
	public UUID ticketFor(UUID organizationId, Collection<String> messageIds) {
		List<String> ids = new ArrayList<>(messageIds.stream().filter(i -> i != null && !i.isBlank()).toList());
		if (ids.isEmpty()) {
			return null;
		}
		return jdbc.sql("""
				SELECT ticket_id FROM (
				  SELECT ticket_id, created_at AS at FROM email_message
				  WHERE organization_id = :org AND ticket_id IS NOT NULL
				    AND (message_id IN (:ids) OR provider_message_id IN (:ids))
				  UNION ALL
				  SELECT ticket_id, received_at FROM inbound_email
				  WHERE organization_id = :org AND ticket_id IS NOT NULL AND message_id IN (:ids)
				) found ORDER BY at DESC LIMIT 1
				""").param("org", organizationId).param("ids", ids).query(UUID.class).optional().orElse(null);
	}
}
