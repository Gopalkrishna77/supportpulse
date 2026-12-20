package com.supportpulse.inbound;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.supportpulse.inbound.InboundService.Address;
import com.supportpulse.inbound.InboundService.Payload;

/** Sets up the demo's email settings and receives its sample emails through the real pipeline. */
@Component
public class DemoInbound {

	private final InboundService inbound;
	private final JdbcClient jdbc;

	DemoInbound(InboundService inbound, JdbcClient jdbc) {
		this.inbound = inbound;
		this.jdbc = jdbc;
	}

	public void setUp(UUID organizationId, UUID defaultTeamId) {
		inbound.secret(organizationId);
		jdbc.sql("UPDATE inbound_settings SET default_team_id = :team WHERE organization_id = :org")
			.param("team", defaultTeamId)
			.param("org", organizationId)
			.update();
	}

	/**
	 * One email received at {@code at}. "{number}" in the subject becomes the number of
	 * {@code aboutTicket}; a reply also answers our latest email about it, as a mail program would.
	 */
	public void email(UUID organizationId, String fromName, String fromEmail, String subject, String text,
			UUID aboutTicket, boolean automatic, Instant at) {
		String inReplyTo = null;
		if (aboutTicket != null) {
			String number = jdbc.sql("SELECT number FROM ticket WHERE id = :id").param("id", aboutTicket)
				.query(String.class).single();
			subject = subject.replace("{number}", number);
			inReplyTo = jdbc.sql("""
					SELECT coalesce(provider_message_id, message_id) FROM email_message
					WHERE ticket_id = :id AND message_id IS NOT NULL ORDER BY created_at DESC LIMIT 1
					""").param("id", aboutTicket).query(String.class).optional().orElse(null);
		}
		String domain = fromEmail.substring(fromEmail.indexOf('@') + 1);
		inbound.receive(organizationId,
				new Payload("<demo-" + UUID.randomUUID() + "@" + domain + ">", inReplyTo,
						inReplyTo == null ? List.of() : List.of(inReplyTo), new Address(fromEmail, fromName), subject, text,
						null, automatic ? "auto-replied" : null, List.of()),
				"SIMULATED", at);
	}
}
