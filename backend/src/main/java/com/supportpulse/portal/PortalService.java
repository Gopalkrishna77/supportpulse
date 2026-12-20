package com.supportpulse.portal;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.supportpulse.audit.AuditLog;
import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.Permission;
import com.supportpulse.mail.MailOutbox;
import com.supportpulse.shared.ApiException;
import com.supportpulse.shared.RateLimiter;
import com.supportpulse.shared.Text;
import com.supportpulse.tickets.ConversationService;
import com.supportpulse.tickets.EmailThreading;
import com.supportpulse.tickets.ConversationService.Upload;
import com.supportpulse.tickets.TicketService;

/**
 * Everything a customer can do. Every call starts from the signed-in customer's own contact, and
 * every ticket is looked up together with that contact, so another customer's ticket is simply not
 * found. Conversations come only from the public-only reader.
 */
@Service
class PortalService {

	record Me(UUID contactId, String name, String email, String companyName) {
	}

	/** At most this many new requests an hour per customer, and this many replies. */
	private final RateLimiter newTickets = new RateLimiter(20, Duration.ofHours(1));
	private final RateLimiter replies = new RateLimiter(60, Duration.ofHours(1));

	private final JdbcClient jdbc;
	private final TicketService tickets;
	private final ConversationService conversation;
	private final MailOutbox mail;
	private final AuditLog audit;
	private final EmailThreading threading;

	PortalService(JdbcClient jdbc, TicketService tickets, ConversationService conversation, MailOutbox mail,
			AuditLog audit, EmailThreading threading) {
		this.threading = threading;
		this.jdbc = jdbc;
		this.tickets = tickets;
		this.conversation = conversation;
		this.mail = mail;
		this.audit = audit;
	}

	/**
	 * The signed-in customer's contact. The first time, the account is linked to the contact with
	 * its email address; after that by the link alone.
	 */
	@Transactional
	Me me(CurrentMember member) {
		member.require(Permission.USE_PORTAL);
		Map<String, Object> row = contact(member, "k.user_id = :user");
		if (row == null) {
			int linked = jdbc.sql("""
					UPDATE contact SET user_id = :user, updated_at = now()
					WHERE organization_id = :org AND user_id IS NULL AND email = :email AND archived_at IS NULL
					""")
				.param("user", member.userId())
				.param("org", member.organizationId())
				.param("email", member.email())
				.update();
			row = linked == 1 ? contact(member, "k.user_id = :user") : null;
		}
		if (row == null) {
			throw new ApiException(HttpStatus.FORBIDDEN, "no_contact",
					"Your account isn't connected to a customer record here any more. Please ask support to invite you again.");
		}
		return new Me((UUID) row.get("id"), (String) row.get("full_name"), (String) row.get("email"),
				(String) row.get("company"));
	}

	private Map<String, Object> contact(CurrentMember member, String condition) {
		return jdbc.sql("""
				SELECT k.id, k.full_name, k.email, c.name AS company FROM contact k
				LEFT JOIN customer_company c ON c.id = k.company_id
				WHERE k.organization_id = :org AND k.archived_at IS NULL AND
				""" + " " + condition)
			.param("org", member.organizationId())
			.param("user", member.userId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElse(null);
	}

	/** One of this customer's own tickets, locked for a change, or not found. */
	Map<String, Object> own(CurrentMember member, Me me, UUID ticketId, boolean lock) {
		return jdbc.sql("SELECT id, number, subject, status, merged_into_id FROM ticket"
				+ " WHERE id = :id AND organization_id = :org AND requester_id = :me" + (lock ? " FOR UPDATE" : ""))
			.param("id", ticketId)
			.param("org", member.organizationId())
			.param("me", me.contactId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Request"));
	}

	@Transactional
	UUID create(CurrentMember member, String subject, String description, UUID categoryId, List<Upload> files,
			String key) {
		Me me = me(member);
		String cleanSubject = Text.clean(subject);
		String cleanDescription = Text.clean(description);
		if (cleanSubject == null || cleanSubject.length() > 200) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "subject", "subject", "Enter a subject of up to 200 characters.");
		}
		if (cleanDescription == null || cleanDescription.length() > 20000) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "description", "description",
					"Describe what you need, in up to 20,000 characters.");
		}
		if (key == null || key.length() < 8 || key.length() > 100) {
			throw ApiException.badRequest("idempotency_key_required", "Reload the page and try again.");
		}
		conversation.checkFiles(files);
		if (!newTickets.tryAcquire(member.userId().toString())) {
			throw ApiException.tooManyRequests();
		}
		Instant now = Instant.now();
		UUID existing = jdbc.sql("SELECT id FROM ticket WHERE organization_id = :org AND idempotency_key = :key")
			.param("org", member.organizationId()).param("key", key).query(UUID.class).optional().orElse(null);
		if (existing != null) {
			return existing;
		}
		UUID id = tickets.createForCustomer(member.organizationId(), me.contactId(), member.userId(), cleanSubject,
				cleanDescription, categoryId, key, now);
		conversation.saveOpeningFiles(member.organizationId(), id, files, now);
		String number = jdbc.sql("SELECT number FROM ticket WHERE id = :id").param("id", id).query(String.class).single();
		mail.enqueue(member.organizationId(), "TICKET_RECEIVED", me.email(), "[" + number + "] " + cleanSubject,
				"Hi " + me.name().split(" ")[0] + ",\n\nWe've received your request and will reply as soon as we can. "
						+ "Its number is " + number + ".\n\nYou can follow it, and add to it, in the support portal.\n\n"
						+ member.organizationName() + " support",
				threading.forTicket(id, true));
		audit.record(member.organizationId(), member.userId(), "portal.ticket_created", "ticket", id,
				Map.of("number", number));
		return id;
	}

	@Transactional
	void reply(CurrentMember member, UUID ticketId, String body, List<Upload> files) {
		Me me = me(member);
		Map<String, Object> t = own(member, me, ticketId, true);
		if ("CLOSED".equals(t.get("status"))) {
			throw ApiException.conflict("closed", t.get("merged_into_id") != null
					? "This request was merged into another one. Please reply there."
					: "This request is closed. Please start a new one; you can mention " + t.get("number") + ".");
		}
		String text = Text.clean(body);
		if (text == null || text.length() > 50_000) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "body", "body", "Write your message, in up to 50,000 characters.");
		}
		if (!replies.tryAcquire(member.userId().toString())) {
			throw ApiException.tooManyRequests();
		}
		conversation.addCustomerMessage(member.organizationId(), ticketId, me.contactId(), text, files, Instant.now());
	}

	/** One rating per ticket, from its requester, once it is resolved or closed. It can't be changed. */
	@Transactional
	void rate(CurrentMember member, UUID ticketId, String score, String comment) {
		Me me = me(member);
		Map<String, Object> t = own(member, me, ticketId, true);
		String status = (String) t.get("status");
		if (!"RESOLVED".equals(status) && !"CLOSED".equals(status) || t.get("merged_into_id") != null) {
			throw ApiException.conflict("not_resolved", "You can rate a request once it is resolved.");
		}
		if (!List.of("GOOD", "OKAY", "POOR").contains(score)) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "score", "score", "Choose how it went.");
		}
		String clean = Text.clean(comment);
		if (clean != null && clean.length() > 2000) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "comment", "comment", "Use 2,000 characters or fewer.");
		}
		int saved = jdbc.sql("""
				INSERT INTO satisfaction (ticket_id, organization_id, contact_id, score, comment, created_at)
				VALUES (:ticket, :org, :contact, :score, :comment, now()) ON CONFLICT (ticket_id) DO NOTHING
				""")
			.param("ticket", ticketId)
			.param("org", member.organizationId())
			.param("contact", me.contactId())
			.param("score", score)
			.param("comment", clean)
			.update();
		if (saved == 0) {
			throw ApiException.conflict("already_rated", "You've already rated this request. Thank you!");
		}
		jdbc.sql("UPDATE ticket SET updated_at = now(), version = version + 1 WHERE id = :id").param("id", ticketId).update();
	}

	@Transactional(readOnly = true)
	ConversationService.Download attachment(CurrentMember member, UUID ticketId, UUID attachmentId) {
		Me me = me(member);
		own(member, me, ticketId, false);
		return conversation.attachment(member.organizationId(), ticketId, attachmentId, true, me.contactId());
	}

	static Timestamp ts(Instant instant) {
		return Timestamp.from(instant);
	}
}
