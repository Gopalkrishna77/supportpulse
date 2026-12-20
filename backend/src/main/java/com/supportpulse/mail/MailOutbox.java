package com.supportpulse.mail;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;

/**
 * Saves outgoing email in the same transaction as the action that caused it, so an action and
 * its email are kept or lost together. {@link MailDispatcher} then delivers it. With no live
 * provider, messages are captured and shown in the local development mailbox instead.
 */
@Service
public class MailOutbox {

	public record Message(UUID id, String kind, String to, String subject, String body, String status,
			Instant createdAt, Instant sentAt, int attempts, String lastError, String messageId, String inReplyTo,
			String replyTo) {
	}

	/** Headers that keep a ticket's emails in one conversation. All may be empty. */
	public record Threading(UUID ticketId, String inReplyTo, String references, String replyTo, boolean autoSubmitted) {

		public static final Threading NONE = new Threading(null, null, null, null, false);
	}

	private final JdbcClient jdbc;
	private final EntityManager entityManager;
	private final EmailSender sender;

	private final String messageIdDomain;

	MailOutbox(JdbcClient jdbc, EntityManager entityManager, EmailSender sender,
			@Value("${app.mail.from-email:}") String fromEmail) {
		this.jdbc = jdbc;
		this.entityManager = entityManager;
		this.sender = sender;
		this.messageIdDomain = fromEmail.contains("@") ? fromEmail.substring(fromEmail.indexOf('@') + 1)
				: "supportpulse.invalid";
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public UUID capture(UUID organizationId, String kind, String to, String subject, String body) {
		return enqueue(organizationId, kind, to, subject, body);
	}

	/** Queues an email. Returns its ID. */
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID enqueue(UUID organizationId, String kind, String to, String subject, String body) {
		return enqueue(organizationId, kind, to, subject, body, Threading.NONE);
	}

	/** Queues an email with threading headers. Every email gets its own Message-ID. */
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID enqueue(UUID organizationId, String kind, String to, String subject, String body, Threading threading) {
		entityManager.flush();
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO email_message (id, organization_id, kind, to_address, subject, body_text,
				                           status, created_at, next_attempt_at, message_id, in_reply_to,
				                           references_header, reply_to, auto_submitted, ticket_id)
				VALUES (:id, :org, :kind, :to, :subject, :body, :status, now(), now(), :messageId, :inReplyTo,
				        :references, :replyTo, :auto, :ticket)
				""")
			.param("messageId", "<" + id + "@" + messageIdDomain + ">")
			.param("inReplyTo", threading.inReplyTo())
			.param("references", threading.references())
			.param("replyTo", threading.replyTo())
			.param("auto", threading.autoSubmitted())
			.param("ticket", threading.ticketId())
			.param("id", id)
			.param("org", organizationId)
			.param("kind", kind)
			.param("to", to)
			.param("subject", subject)
			.param("body", body)
			.param("status", sender.live() && !inDemo(organizationId) ? "PENDING" : "CAPTURED")
			.update();
		return id;
	}

	/** Demo sandboxes never send real email: visitors could otherwise use them to reach anyone. */
	private boolean inDemo(UUID organizationId) {
		return organizationId != null && jdbc.sql("SELECT is_demo FROM organization WHERE id = :org")
			.param("org", organizationId)
			.query(Boolean.class)
			.optional()
			.orElse(false);
	}

	/** One organisation's emails, newest first. */
	@Transactional(readOnly = true)
	public List<Message> forOrganization(UUID organizationId, int limit) {
		return query("WHERE organization_id = :org ORDER BY created_at DESC", organizationId, limit);
	}

	@Transactional(readOnly = true)
	public List<Message> latest(int limit) {
		return query("ORDER BY created_at DESC", null, limit);
	}

	private List<Message> query(String where, UUID organizationId, int limit) {
		return jdbc.sql("""
				SELECT id, kind, to_address, subject, body_text, status, created_at, sent_at, attempts, last_error,
				       message_id, in_reply_to, reply_to
				FROM email_message %s LIMIT :limit
				""".formatted(where))
			.param("org", organizationId)
			.param("limit", limit)
			.query((rs, n) -> new Message(rs.getObject("id", UUID.class), rs.getString("kind"),
					rs.getString("to_address"), rs.getString("subject"), rs.getString("body_text"),
					rs.getString("status"), rs.getTimestamp("created_at").toInstant(),
					rs.getTimestamp("sent_at") == null ? null : rs.getTimestamp("sent_at").toInstant(),
					rs.getInt("attempts"), rs.getString("last_error"), rs.getString("message_id"),
					rs.getString("in_reply_to"), rs.getString("reply_to")))
			.list();
	}
}
