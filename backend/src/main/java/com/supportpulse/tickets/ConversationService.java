package com.supportpulse.tickets;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.supportpulse.audit.AuditLog;
import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.Permission;
import com.supportpulse.mail.MailOutbox;
import com.supportpulse.notifications.NotificationService;
import com.supportpulse.notifications.NotificationService.Kind;
import com.supportpulse.shared.ApiException;
import com.supportpulse.sla.SlaService;
import com.supportpulse.shared.Text;
import com.supportpulse.tickets.TicketService.Locked;
import com.supportpulse.tickets.TicketService.Status;

/**
 * Replies, internal notes, customer messages, attachments and merging. Internal notes are kept out
 * of every email by construction: only the text of a public reply is ever handed to the email
 * builder, and customer-facing reads select public messages only.
 */
@Service
public class ConversationService {

	/** A file as uploaded: name and bytes. */
	public record Upload(String fileName, byte[] bytes) {
	}

	/** Statuses an agent may choose when replying. */
	static final List<String> AFTER_REPLY = List.of("OPEN", "PENDING", "RESOLVED");

	private final JdbcClient jdbc;
	private final TicketService tickets;
	private final MailOutbox mail;
	private final AuditLog audit;
	private final SlaService sla;
	private final NotificationService notifications;
	private final EmailThreading threading;

	ConversationService(JdbcClient jdbc, TicketService tickets, MailOutbox mail, AuditLog audit, SlaService sla,
			NotificationService notifications, EmailThreading threading) {
		this.threading = threading;
		this.jdbc = jdbc;
		this.tickets = tickets;
		this.mail = mail;
		this.audit = audit;
		this.sla = sla;
		this.notifications = notifications;
	}

	// ---- Agents ----

	/**
	 * Adds a public reply (emailed to the requester) or an internal note. A public reply on a new
	 * ticket opens it; {@code afterStatus} moves the ticket on, for example to Pending.
	 * Returns how many messages others added since {@code lastSeenSeq}, so the agent can be told.
	 */
	@Transactional
	long reply(CurrentMember member, UUID ticketId, String visibility, String body, String afterStatus,
			List<Upload> files, Long lastSeenSeq, Instant now) {
		member.require(Permission.WORK_TICKETS);
		Locked t = tickets.lockForMessage(member, ticketId);
		boolean internal = "INTERNAL".equals(visibility);
		if (!internal && !"PUBLIC".equals(visibility)) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_visibility", "visibility",
					"Choose a reply to the customer or an internal note.");
		}
		String text = Text.clean(body);
		if (text == null) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "body_required", "body",
					internal ? "Write the note." : "Write the reply.");
		}
		if (text.length() > 50_000) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "body_too_long", "body", "Use 50,000 characters or fewer.");
		}
		if (afterStatus != null && (internal || !AFTER_REPLY.contains(afterStatus))) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_status", "afterStatus",
					"After a reply, a ticket can stay open, wait for the customer or be resolved.");
		}
		List<Checked> checked = check(files);

		long othersSince = lastSeenSeq == null ? 0 : jdbc.sql("""
				SELECT count(*) FROM ticket_message WHERE ticket_id = :id AND seq > :seen
				  AND (author_user_id IS NULL OR author_user_id <> :me)
				""").param("id", ticketId).param("seen", lastSeenSeq).param("me", member.userId()).query(Long.class).single();

		UUID emailId = null;
		Map<String, Object> ticket = ticketFacts(ticketId);
		if (!internal) {
			emailId = mail.enqueue(member.organizationId(), "TICKET_REPLY", (String) ticket.get("requester_email"),
					"[" + ticket.get("number") + "] " + ticket.get("subject"),
					CustomerEmails.reply((String) ticket.get("requester_name"), member.fullName(),
							(String) ticket.get("organization_name"), (String) ticket.get("number"), text, checked.size()),
					threading.forTicket(ticketId, false));
		}
		UUID messageId = insertMessage(member.organizationId(), ticketId, internal ? "INTERNAL" : "PUBLIC", "AGENT",
				member.userId(), null, text, emailId, now);
		saveFiles(member.organizationId(), ticketId, messageId, checked, now);

		Map<String, Object> set = new LinkedHashMap<>();
		if (!internal && ticket.get("first_responded_at") == null) {
			set.put("first_responded_at", Timestamp.from(now));
			sla.firstResponse(ticketId, now);
		}
		Status next = afterStatus != null ? Status.valueOf(afterStatus)
				: !internal && t.status() == Status.NEW ? Status.OPEN : t.status();
		if (next != t.status()) {
			if (!TicketService.NEXT.get(t.status()).contains(next)) {
				throw ApiException.field(HttpStatus.CONFLICT, "bad_status", "afterStatus", "A ticket can't go from "
						+ TicketService.label(t.status()) + " to " + TicketService.label(next) + ".");
			}
			set.put("status", next.name());
			if (next == Status.RESOLVED) {
				set.put("resolved_at", Timestamp.from(now));
			}
			else if (t.status() == Status.RESOLVED) {
				set.put("resolved_at", null);
			}
			tickets.event(member, ticketId, member.userId(), "STATUS", t.status().name(), next.name(), now);
			sla.statusChanged(ticketId, t.status().name(), next.name(), now);
		}
		tickets.save(ticketId, set, now);
		return othersSince;
	}

	/**
	 * A message from the customer, through the portal or by email. It reopens a ticket that was
	 * waiting on them or resolved. Closed tickets are the caller's business: they start a new one.
	 */
	@Transactional
	public UUID addCustomerMessage(UUID organizationId, UUID ticketId, UUID contactId, String body, List<Upload> files,
			Instant now) {
		return addCustomerMessage(organizationId, ticketId, contactId, body, files, null, now);
	}

	/** As above, for a message that arrived by email: {@code inboundEmailId} records which one. */
	@Transactional
	public UUID addCustomerMessage(UUID organizationId, UUID ticketId, UUID contactId, String body, List<Upload> files,
			UUID inboundEmailId, Instant now) {
		Map<String, Object> t = jdbc.sql("""
				SELECT status FROM ticket WHERE id = :id AND organization_id = :org FOR UPDATE
				""").param("id", ticketId).param("org", organizationId).query().listOfRows().stream().findFirst()
			.orElseThrow(() -> ApiException.notFound("Ticket"));
		Status status = Status.valueOf((String) t.get("status"));
		if (status == Status.CLOSED) {
			throw ApiException.conflict("closed", "This ticket is closed.");
		}
		List<Checked> checked = check(files);
		UUID id = insertMessage(organizationId, ticketId, "PUBLIC", "CUSTOMER", null, contactId, body.strip(), null,
				inboundEmailId, now);
		saveFiles(organizationId, ticketId, id, checked, now);
		if (status == Status.PENDING || status == Status.RESOLVED) {
			jdbc.sql("""
					UPDATE ticket SET status = 'OPEN', resolved_at = NULL, updated_at = :now, version = version + 1 WHERE id = :id
					""").param("now", Timestamp.from(now)).param("id", ticketId).update();
			jdbc.sql("""
					INSERT INTO ticket_event (organization_id, ticket_id, actor_id, kind, from_value, to_value, created_at)
					VALUES (:org, :ticket, NULL, 'STATUS', :from, 'OPEN', :now)
					""").param("org", organizationId).param("ticket", ticketId).param("from", status.name())
				.param("now", Timestamp.from(now)).update();
			sla.statusChanged(ticketId, status.name(), "OPEN", now);
		}
		else {
			jdbc.sql("UPDATE ticket SET updated_at = :now, version = version + 1 WHERE id = :id")
				.param("now", Timestamp.from(now))
				.param("id", ticketId)
				.update();
		}
		Map<String, Object> facts = jdbc.sql("""
				SELECT t.number, t.subject, t.assignee_id, t.team_id, k.full_name FROM ticket t JOIN contact k ON k.id = t.requester_id
				WHERE t.id = :id
				""").param("id", ticketId).query().singleRow();
		UUID assignee = (UUID) facts.get("assignee_id");
		List<UUID> who = assignee != null ? List.of(assignee) : notifications.leadsOf((UUID) facts.get("team_id"));
		notifications.notify(organizationId, who, null, Kind.CUSTOMER_REPLIED, ticketId,
				facts.get("full_name") + " replied on " + facts.get("number"), (String) facts.get("subject"), now);
		return id;
	}

	// ---- Merging ----

	/**
	 * Merges a duplicate into another ticket. The duplicate is closed and points at the other; its
	 * messages stay where they are and show in the other ticket's conversation. The customer who
	 * raised the duplicate is told. It can't be undone.
	 */
	@Transactional
	void merge(CurrentMember member, UUID sourceId, UUID targetId, int version, Instant now) {
		member.require(Permission.WORK_TICKETS);
		if (sourceId.equals(targetId)) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "same_ticket", "targetId", "Choose a different ticket.");
		}
		// Lock both in a fixed order, so two merges at once can't wait on each other.
		boolean sourceFirst = sourceId.compareTo(targetId) < 0;
		Locked first = sourceFirst ? tickets.lock(member, sourceId, version) : lockTarget(member, targetId);
		Locked second = sourceFirst ? lockTarget(member, targetId) : tickets.lock(member, sourceId, version);
		Locked source = sourceFirst ? first : second;
		Locked target = sourceFirst ? second : first;

		Map<String, Object> facts = ticketFacts(sourceId);
		String note = "We've merged this request into " + target.number()
				+ " so everything about it is in one place. We'll reply there.";
		UUID emailId = mail.enqueue(member.organizationId(), "TICKET_MERGED", (String) facts.get("requester_email"),
				"[" + source.number() + "] " + facts.get("subject"),
				CustomerEmails.merged((String) facts.get("requester_name"), (String) facts.get("organization_name"),
						source.number(), target.number()),
				threading.forTicket(sourceId, false));
		insertMessage(member.organizationId(), sourceId, "PUBLIC", "SYSTEM", null, null, note, emailId, now);

		Map<String, Object> set = new LinkedHashMap<>();
		set.put("status", Status.CLOSED.name());
		set.put("merged_into_id", targetId);
		set.put("closed_at", Timestamp.from(now));
		if (source.status() != Status.RESOLVED) {
			set.put("resolved_at", Timestamp.from(now));
		}
		tickets.save(sourceId, set, now);
		tickets.event(member, sourceId, member.userId(), "STATUS", source.status().name(), Status.CLOSED.name(), now);
		sla.statusChanged(sourceId, source.status().name(), Status.CLOSED.name(), now);
		tickets.event(member, sourceId, member.userId(), "MERGED_INTO", null, target.number(), now);
		tickets.event(member, targetId, member.userId(), "MERGED_FROM", null, source.number(), now);
		tickets.save(targetId, new LinkedHashMap<>(), now);
		audit.record(member.organizationId(), member.userId(), "ticket.merged", "ticket", sourceId,
				Map.of("from", source.number(), "into", target.number()));
	}

	private Locked lockTarget(CurrentMember member, UUID targetId) {
		try {
			return tickets.lockForMessage(member, targetId);
		}
		catch (ApiException ex) {
			if ("closed".equals(ex.code())) {
				throw ApiException.field(HttpStatus.CONFLICT, "target_closed", "targetId",
						"That ticket is closed. Merge into an open one.");
			}
			if (ex.status() == HttpStatus.NOT_FOUND) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "unknown_ticket", "targetId", "Choose a ticket from the list.");
			}
			throw ex;
		}
	}

	// ---- Attachments ----

	public record Download(String fileName, String contentType, byte[] content) {
	}

	/**
	 * An attachment on this ticket or on one merged into it. Staff see every message's files;
	 * {@code publicOnly} limits it to files on public messages, for customers.
	 */
	@Transactional(readOnly = true)
	public Download attachment(UUID organizationId, UUID ticketId, UUID attachmentId, boolean publicOnly) {
		return attachment(organizationId, ticketId, attachmentId, publicOnly, null);
	}

	/**
	 * With {@code requesterId}, only tickets that person raised count, so a customer never reaches
	 * a file on someone else's ticket that staff merged into theirs.
	 */
	@Transactional(readOnly = true)
	public Download attachment(UUID organizationId, UUID ticketId, UUID attachmentId, boolean publicOnly,
			UUID requesterId) {
		return jdbc.sql("""
				WITH RECURSIVE family AS (
				    SELECT id FROM ticket WHERE id = :ticket AND organization_id = :org
				    UNION SELECT t.id FROM ticket t JOIN family f ON t.merged_into_id = f.id
				    WHERE CAST(:requester AS uuid) IS NULL OR t.requester_id = :requester
				)
				SELECT a.file_name, a.content_type, a.content FROM attachment a
				LEFT JOIN ticket_message m ON m.id = a.message_id
				WHERE a.id = :id AND a.organization_id = :org AND a.ticket_id IN (SELECT id FROM family)
				  AND (:publicOnly = false OR m.id IS NULL OR m.visibility = 'PUBLIC')
				""")
			.param("ticket", ticketId)
			.param("org", organizationId)
			.param("id", attachmentId)
			.param("publicOnly", publicOnly)
			.param("requester", requesterId)
			.query((rs, n) -> new Download(rs.getString(1), rs.getString(2), rs.getBytes(3)))
			.optional()
			.orElseThrow(() -> ApiException.notFound("Attachment"));
	}

	// ---- Shared ----

	private record Checked(String name, String type, byte[] bytes, byte[] sha256) {
	}

	private List<Checked> check(List<Upload> files) {
		List<Checked> out = new ArrayList<>();
		if (files == null) {
			return out;
		}
		if (files.size() > AttachmentTypes.MAX_FILES) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "too_many_files", "files",
					"Attach " + AttachmentTypes.MAX_FILES + " files or fewer.");
		}
		long total = 0;
		for (Upload f : files) {
			String name = AttachmentTypes.cleanName(f.fileName());
			if (f.bytes().length == 0) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "empty_file", "files", name + " is empty.");
			}
			if (f.bytes().length > AttachmentTypes.MAX_FILE_BYTES) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "file_too_large", "files", name + " is larger than 5 MB.");
			}
			total += f.bytes().length;
			String type = AttachmentTypes.detect(f.bytes(), name);
			if (type == null) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "file_type", "files", name
						+ " isn't a type we accept. Send PDFs, images (PNG, JPEG, GIF, WebP), text or CSV files, or Word and Excel documents.");
			}
			out.add(new Checked(name, type, f.bytes(), sha256(f.bytes())));
		}
		if (total > AttachmentTypes.MAX_MESSAGE_BYTES) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "files_too_large", "files",
					"Attachments on one message can add up to 20 MB.");
		}
		return out;
	}

	/**
	 * Records an internal note by SupportPulse, for example an automatic reply received by
	 * email. It changes nothing else: no status, no timer, no notification.
	 */
	@Transactional
	public UUID addSystemNote(UUID organizationId, UUID ticketId, String body, UUID inboundEmailId, Instant now) {
		UUID id = insertMessage(organizationId, ticketId, "INTERNAL", "SYSTEM", null, null, body, null, inboundEmailId,
				now);
		jdbc.sql("UPDATE ticket SET updated_at = :now WHERE id = :id").param("now", Timestamp.from(now)).param("id", ticketId)
			.update();
		return id;
	}

	/** Email attachments split into those we keep and why the others were left out. */
	public record SortedFiles(List<Upload> kept, List<String> leftOut) {
	}

	/**
	 * Email can't be sent back like a form, so files we don't accept are left out one by one,
	 * with the reason, instead of refusing the whole email.
	 */
	public SortedFiles sortFiles(List<Upload> files) {
		List<Upload> kept = new ArrayList<>();
		List<String> leftOut = new ArrayList<>();
		long total = 0;
		for (Upload f : files) {
			String name = AttachmentTypes.cleanName(f.fileName());
			if (kept.size() >= AttachmentTypes.MAX_FILES) {
				leftOut.add(name + ": only " + AttachmentTypes.MAX_FILES + " files are kept per email");
				continue;
			}
			if (total + f.bytes().length > AttachmentTypes.MAX_MESSAGE_BYTES) {
				leftOut.add(name + ": the email's files would add up to more than 20 MB");
				continue;
			}
			try {
				check(List.of(f));
				kept.add(f);
				total += f.bytes().length;
			}
			catch (ApiException ex) {
				leftOut.add(name + ": " + ex.getMessage());
			}
		}
		return new SortedFiles(kept, leftOut);
	}

	/** Files sent with a new request: they belong to its opening description. */
	public void saveOpeningFiles(UUID organizationId, UUID ticketId, List<Upload> files, Instant now) {
		saveFiles(organizationId, ticketId, null, check(files), now);
	}

	/** Checks files before anything is saved, so a refused file leaves no half-made ticket. */
	public void checkFiles(List<Upload> files) {
		check(files);
	}

	private void saveFiles(UUID organizationId, UUID ticketId, UUID messageId, List<Checked> files, Instant now) {
		for (Checked f : files) {
			jdbc.sql("""
					INSERT INTO attachment (id, organization_id, ticket_id, message_id, file_name, content_type, size_bytes,
					                        sha256, content, created_at)
					VALUES (:id, :org, :ticket, :message, :name, :type, :size, :sha, :content, :now)
					""")
				.param("id", UUID.randomUUID())
				.param("org", organizationId)
				.param("ticket", ticketId)
				.param("message", messageId)
				.param("name", f.name())
				.param("type", f.type())
				.param("size", f.bytes().length)
				.param("sha", f.sha256())
				.param("content", f.bytes())
				.param("now", Timestamp.from(now))
				.update();
		}
	}

	private UUID insertMessage(UUID organizationId, UUID ticketId, String visibility, String authorKind, UUID userId,
			UUID contactId, String body, UUID emailId, Instant now) {
		return insertMessage(organizationId, ticketId, visibility, authorKind, userId, contactId, body, emailId, null, now);
	}

	private UUID insertMessage(UUID organizationId, UUID ticketId, String visibility, String authorKind, UUID userId,
			UUID contactId, String body, UUID emailId, UUID inboundEmailId, Instant now) {
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO ticket_message (id, organization_id, ticket_id, visibility, author_kind, author_user_id,
				                            author_contact_id, body, email_message_id, inbound_email_id, created_at)
				VALUES (:id, :org, :ticket, :visibility, :kind, :user, :contact, :body, :email, :inbound, :now)
				""")
			.param("inbound", inboundEmailId)
			.param("id", id)
			.param("org", organizationId)
			.param("ticket", ticketId)
			.param("visibility", visibility)
			.param("kind", authorKind)
			.param("user", userId)
			.param("contact", contactId)
			.param("body", body)
			.param("email", emailId)
			.param("now", Timestamp.from(now))
			.update();
		return id;
	}

	private Map<String, Object> ticketFacts(UUID ticketId) {
		return jdbc.sql("""
				SELECT t.number, t.subject, t.first_responded_at, k.full_name AS requester_name, k.email AS requester_email,
				       o.name AS organization_name
				FROM ticket t JOIN contact k ON k.id = t.requester_id JOIN organization o ON o.id = t.organization_id
				WHERE t.id = :id
				""").param("id", ticketId).query().singleRow();
	}

	private static byte[] sha256(byte[] bytes) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(bytes);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** Reads an uploaded file into memory; the size limits are checked before anything is kept. */
	public static Upload upload(MultipartFile file) {
		try {
			return new Upload(file.getOriginalFilename(), file.getBytes());
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}
}
