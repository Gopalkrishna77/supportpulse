package com.supportpulse.inbound;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.supportpulse.audit.AuditLog;
import com.supportpulse.customers.CustomerService;
import com.supportpulse.mail.MailOutbox;
import com.supportpulse.shared.ApiException;
import com.supportpulse.shared.RateLimiter;
import com.supportpulse.shared.SecureTokens;
import com.supportpulse.tickets.ConversationService;
import com.supportpulse.tickets.ConversationService.SortedFiles;
import com.supportpulse.tickets.ConversationService.Upload;
import com.supportpulse.tickets.EmailThreading;
import com.supportpulse.tickets.TicketService;

import tools.jackson.databind.json.JsonMapper;

/**
 * Incoming email. A provider (or the simulated inbox) posts each email as JSON, signed with the
 * organisation's secret. See docs/EMAIL.md for the payload, the signature and every outcome.
 */
@Service
public class InboundService {

	/** The normalised email a provider forwards. */
	public record Payload(String messageId, String inReplyTo, List<String> references, Address from, String subject,
			String text, String html, String autoSubmitted, List<Attachment> attachments) {
	}

	public record Address(String email, String name) {
	}

	public record Attachment(String fileName, String contentBase64) {
	}

	/** What became of an email. {@code duplicate} is true when it had been received before. */
	public record Result(String result, String detail, UUID ticketId, String ticketNumber, boolean duplicate,
			String messageId) {
	}

	static final Duration SIGNATURE_WINDOW = Duration.ofMinutes(5);
	static final int MAX_TEXT = 50_000;

	private static final Pattern ADDRESS = Pattern.compile("^[^@\\s<>]+@[^@\\s<>]+\\.[^@\\s<>]+$");

	private final RateLimiter perSender = new RateLimiter(20, Duration.ofHours(1));
	private final RateLimiter perOrganization = new RateLimiter(300, Duration.ofHours(1));

	private final JdbcClient jdbc;
	private final JsonMapper json;
	private final CustomerService customers;
	private final TicketService tickets;
	private final ConversationService conversation;
	private final EmailThreading threading;
	private final MailOutbox mail;
	private final AuditLog audit;

	InboundService(JdbcClient jdbc, JsonMapper json, CustomerService customers, TicketService tickets,
			ConversationService conversation, EmailThreading threading, MailOutbox mail, AuditLog audit) {
		this.jdbc = jdbc;
		this.json = json;
		this.customers = customers;
		this.tickets = tickets;
		this.conversation = conversation;
		this.threading = threading;
		this.mail = mail;
		this.audit = audit;
	}

	// ---- Settings ----

	/** The organisation's secret, made on first use. */
	@Transactional
	public String secret(UUID organizationId) {
		jdbc.sql("""
				INSERT INTO inbound_settings (organization_id, secret, updated_at) VALUES (:org, :secret, now())
				ON CONFLICT (organization_id) DO NOTHING
				""").param("org", organizationId).param("secret", SecureTokens.newToken()).update();
		return jdbc.sql("SELECT secret FROM inbound_settings WHERE organization_id = :org").param("org", organizationId)
			.query(String.class).single();
	}

	// ---- Receiving ----

	/** Checks the signature, then receives the email. Unknown organisations get the same answer as bad signatures. */
	@Transactional
	public Result webhook(UUID organizationId, String timestamp, String signature, byte[] body, String source,
			Instant now) {
		String secret = jdbc.sql("SELECT secret FROM inbound_settings WHERE organization_id = :org")
			.param("org", organizationId)
			.query(String.class)
			.optional()
			.orElse(null);
		if (secret == null || !validSignature(secret, timestamp, signature, body, now)) {
			throw badSignature();
		}
		Payload payload;
		try {
			payload = json.readValue(body, Payload.class);
		}
		catch (RuntimeException ex) {
			throw ApiException.badRequest("bad_payload", "The body isn't an email in the expected JSON shape.");
		}
		return receive(organizationId, payload, source, now);
	}

	/** What can be refused without the body: a stale or malformed signature, or an unknown organisation. */
	@Transactional(readOnly = true)
	public void checkBeforeReading(UUID organizationId, String timestamp, String signature, Instant now) {
		boolean plausible = fresh(timestamp, now) && signature != null && signature.strip().matches("sha256=[0-9a-f]{64}");
		if (!plausible || !jdbc.sql("SELECT count(*) > 0 FROM inbound_settings WHERE organization_id = :org")
			.param("org", organizationId)
			.query(Boolean.class)
			.single()) {
			throw badSignature();
		}
	}

	private static ApiException badSignature() {
		return ApiException.unauthorized("bad_signature", "The signature is missing, wrong or more than five minutes old.");
	}

	private static boolean fresh(String timestamp, Instant now) {
		try {
			return timestamp != null
					&& Math.abs(now.getEpochSecond() - Long.parseLong(timestamp.strip())) <= SIGNATURE_WINDOW.toSeconds();
		}
		catch (NumberFormatException ex) {
			return false;
		}
	}

	static boolean validSignature(String secret, String timestamp, String signature, byte[] body, Instant now) {
		if (signature == null || !fresh(timestamp, now)) {
			return false;
		}
		byte[] expected = ("sha256=" + sign(secret, timestamp.strip(), body)).getBytes(StandardCharsets.UTF_8);
		return MessageDigest.isEqual(expected, signature.strip().getBytes(StandardCharsets.UTF_8));
	}

	/** Lower-case hex HMAC-SHA256 of "timestamp.body". */
	static String sign(String secret, String timestamp, byte[] body) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(mac.doFinal(body));
		}
		catch (NoSuchAlgorithmException | InvalidKeyException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** Receives a verified email: once per Message-ID, whatever happens. */
	@Transactional
	public Result receive(UUID organizationId, Payload p, String source, Instant now) {
		String messageId = p.messageId() == null ? null : p.messageId().strip();
		if (messageId == null || messageId.isEmpty() || messageId.length() > 300) {
			throw ApiException.badRequest("bad_message_id", "Every email needs its Message-ID (up to 300 characters).");
		}
		String from = p.from() == null || p.from().email() == null ? "" : p.from().email().strip().toLowerCase(Locale.ROOT);
		if (from.length() > 254 || !ADDRESS.matcher(from).matches()) {
			throw ApiException.badRequest("bad_sender", "The sender's address is missing or not an email address.");
		}
		Result earlier = earlier(organizationId, messageId);
		if (earlier != null) {
			return earlier;
		}
		String subject = p.subject() == null ? "" : p.subject().strip();
		UUID inboundId = UUID.randomUUID();
		// The same email arriving twice at once: the second waits here for the first, then finds it kept.
		int kept = jdbc.sql("""
				INSERT INTO inbound_email (id, organization_id, message_id, from_address, from_name, subject, in_reply_to,
				                           references_header, source, result, received_at)
				VALUES (:id, :org, :messageId, :from, :name, :subject, :inReplyTo, :refs, :source, 'IGNORED', :now)
				ON CONFLICT (organization_id, message_id) DO NOTHING
				""")
			.param("id", inboundId)
			.param("org", organizationId)
			.param("messageId", messageId)
			.param("from", from)
			.param("name", cut(p.from().name(), 100))
			.param("subject", cut(subject, 300))
			.param("inReplyTo", cut(p.inReplyTo(), 300))
			.param("refs", p.references() == null ? null : cut(String.join(" ", p.references()), 4000))
			.param("source", source)
			.param("now", Timestamp.from(now))
			.update();
		if (kept == 0) {
			return earlier(organizationId, messageId);
		}
		Outcome outcome = route(organizationId, inboundId, p, from, subject, now);
		jdbc.sql("UPDATE inbound_email SET result = :result, detail = :detail, ticket_id = :ticket WHERE id = :id")
			.param("result", outcome.result())
			.param("detail", cut(outcome.detail(), 500))
			.param("ticket", outcome.ticketId())
			.param("id", inboundId)
			.update();
		return new Result(outcome.result(), outcome.detail(), outcome.ticketId(), number(outcome.ticketId()), false,
				messageId);
	}

	private record Outcome(String result, String detail, UUID ticketId) {
	}

	private Outcome route(UUID org, UUID inboundId, Payload p, String from, String subject, Instant now) {
		Map<String, Object> organization = jdbc.sql("SELECT name, email, ticket_prefix FROM organization WHERE id = :org")
			.param("org", org)
			.query()
			.singleRow();
		String ownAddress = (String) organization.get("email");
		if (ownAddress != null && ownAddress.equalsIgnoreCase(from)) {
			return new Outcome("IGNORED", "Sent from your own support address, so it was ignored to avoid a loop.", null);
		}
		if (perOrganization.isLimited(org.toString()) || perSender.isLimited(org + ":" + from)) {
			return new Outcome("RATE_LIMITED", "Too many emails from this sender in the last hour; kept out of the queue.",
					null);
		}
		perOrganization.record(org.toString());
		perSender.record(org + ":" + from);

		UUID found = threadedTicket(org, p, subject, (String) organization.get("ticket_prefix"));
		boolean automatic = EmailText.automatic(p.autoSubmitted(), from, subject);
		if (automatic) {
			if (found == null) {
				return new Outcome("AUTO_REPLY", "An automatic reply that doesn't belong to a ticket; nothing was created.",
						null);
			}
			UUID ticket = latest(found);
			conversation.addSystemNote(org, ticket, "Automatic reply received from " + from + ": “" + cut(subject, 200)
					+ "”\n\n" + cut(text(p), 2000), inboundId, now);
			return new Outcome("AUTO_REPLY", "An automatic reply, noted on the ticket. It didn't reopen it or stop a timer.",
					ticket);
		}

		UUID contact = customers.findOrCreateContactFromEmail(org, p.from().name(), from);
		String text = text(p);
		List<Upload> uploads = uploads(p.attachments());
		SortedFiles files = conversation.sortFiles(uploads);
		String mismatch = null;
		if (found != null) {
			UUID requester = jdbc.sql("SELECT requester_id FROM ticket WHERE id = :id").param("id", found)
				.query(UUID.class).single();
			if (!requester.equals(contact)) {
				// Only the requester's own address joins a ticket, so a spoofed or forwarded email can't.
				mismatch = "It mentions " + number(found) + ", but isn't from that ticket's requester, so a new ticket was started.";
				found = null;
			}
		}

		if (found != null) {
			UUID ticket = latest(found);
			String status = jdbc.sql("SELECT status FROM ticket WHERE id = :id").param("id", ticket).query(String.class)
				.single();
			if (!status.equals("CLOSED")) {
				conversation.addCustomerMessage(org, ticket, contact, text, files.kept(), inboundId, now);
				noteLeftOut(org, ticket, files, inboundId, now);
				return new Outcome("ADDED", "Added to " + number(ticket) + ".", ticket);
			}
			UUID followUp = newTicket(org, inboundId, contact, subject, text, files, ticket, now);
			acknowledge(org, followUp, contact, (String) organization.get("name"), ticket, now);
			return new Outcome("FOLLOW_UP", number(ticket) + " was closed, so this started " + number(followUp) + ".",
					followUp);
		}
		UUID ticket = newTicket(org, inboundId, contact, subject, text, files, null, now);
		acknowledge(org, ticket, contact, (String) organization.get("name"), null, now);
		return new Outcome("NEW_TICKET", mismatch != null ? mismatch : "Started " + number(ticket) + ".", ticket);
	}

	private UUID newTicket(UUID org, UUID inboundId, UUID contact, String subject, String text, SortedFiles files,
			UUID followUpOf, Instant now) {
		UUID team = jdbc.sql("""
				SELECT s.default_team_id FROM inbound_settings s JOIN team t ON t.id = s.default_team_id
				WHERE s.organization_id = :org AND t.archived_at IS NULL
				""").param("org", org).query(UUID.class).optional().orElse(null);
		String description = text.length() > 20_000 ? text.substring(0, 19_990) + "\n[…cut]" : text;
		UUID ticket = tickets.createFromEmail(org, contact, EmailText.ticketSubject(subject), description, team,
				followUpOf, "email:" + inboundId, now);
		// Linked now, so the acknowledgement can answer this email.
		jdbc.sql("UPDATE inbound_email SET ticket_id = :ticket WHERE id = :id")
			.param("ticket", ticket)
			.param("id", inboundId)
			.update();
		conversation.saveOpeningFiles(org, ticket, files.kept(), now);
		noteLeftOut(org, ticket, files, inboundId, now);
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("number", number(ticket));
		if (followUpOf != null) {
			details.put("followUpOf", number(followUpOf));
		}
		audit.record(org, null, "email.ticket_created", "ticket", ticket, details);
		return ticket;
	}

	private void noteLeftOut(UUID org, UUID ticket, SortedFiles files, UUID inboundId, Instant now) {
		if (!files.leftOut().isEmpty()) {
			conversation.addSystemNote(org, ticket,
					"Attachments left out of the email:\n" + String.join("\n", files.leftOut().stream().map(f -> "- " + f).toList()),
					inboundId, now);
		}
	}

	/** Tells the customer their email became a ticket. Marked automatic, so their own auto-replies don't answer it. */
	private void acknowledge(UUID org, UUID ticket, UUID contact, String organizationName, UUID followUpOf, Instant now) {
		Map<String, Object> k = jdbc.sql("SELECT full_name, email FROM contact WHERE id = :id").param("id", contact)
			.query().singleRow();
		Map<String, Object> t = jdbc.sql("SELECT number, subject FROM ticket WHERE id = :id").param("id", ticket)
			.query().singleRow();
		String number = (String) t.get("number");
		String first = ((String) k.get("full_name")).split(" ")[0];
		String intro = followUpOf == null ? "Thanks for your email. We've opened request " + number
				+ " and will reply as soon as we can."
				: "Thanks for your email. Your earlier request " + number(followUpOf)
						+ " was closed, so we've opened " + number + " for this one and will reply as soon as we can.";
		mail.enqueue(org, "TICKET_RECEIVED", (String) k.get("email"), "[" + number + "] " + t.get("subject"),
				"Hi " + first + ",\n\n" + intro + "\n\nTo add anything, reply to this email and keep the number in the subject.\n\n"
						+ organizationName + " support",
				threading.forTicket(ticket, true));
	}

	/**
	 * The ticket an email answers: a ticket number in the subject (with the organisation's
	 * prefix), then the In-Reply-To and References headers.
	 */
	private UUID threadedTicket(UUID org, Payload p, String subject, String prefix) {
		if (prefix != null && !prefix.isEmpty()) {
			Matcher m = Pattern.compile("(?i)" + Pattern.quote(prefix) + "(\\d{1,9})\\b").matcher(subject);
			while (m.find()) {
				UUID id = jdbc.sql("SELECT id FROM ticket WHERE organization_id = :org AND upper(number) = upper(:number)")
					.param("org", org)
					.param("number", prefix + m.group(1))
					.query(UUID.class)
					.optional()
					.orElse(null);
				if (id != null) {
					return id;
				}
			}
		}
		List<String> ids = new ArrayList<>();
		if (p.inReplyTo() != null) {
			ids.add(p.inReplyTo().strip());
		}
		if (p.references() != null) {
			p.references().stream().filter(r -> r != null).map(String::strip).forEach(ids::add);
		}
		return threading.ticketFor(org, ids);
	}

	/** A merged ticket's conversation continues in the one it was merged into. */
	private UUID latest(UUID ticket) {
		UUID current = ticket;
		for (int i = 0; i < 5; i++) {
			UUID next = jdbc.sql("SELECT merged_into_id FROM ticket WHERE id = :id").param("id", current)
				.query(UUID.class).optional().orElse(null);
			if (next == null) {
				break;
			}
			current = next;
		}
		return current;
	}

	private static String text(Payload p) {
		String raw = p.text() != null && !p.text().isBlank() ? p.text() : p.html() != null ? EmailText.htmlToText(p.html()) : "";
		String text = EmailText.withoutQuote(raw);
		if (text.isBlank()) {
			return "(The email had no text.)";
		}
		return text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT - 10) + "\n[…cut]" : text;
	}

	private static List<Upload> uploads(List<Attachment> attachments) {
		List<Upload> out = new ArrayList<>();
		if (attachments == null) {
			return out;
		}
		for (Attachment a : attachments) {
			if (a == null || a.contentBase64() == null) {
				continue;
			}
			byte[] bytes;
			try {
				bytes = Base64.getMimeDecoder().decode(a.contentBase64());
			}
			catch (IllegalArgumentException ex) {
				bytes = new byte[0];
			}
			out.add(new Upload(a.fileName() == null ? "attachment" : a.fileName(), bytes));
		}
		return out;
	}

	private Result earlier(UUID org, String messageId) {
		return jdbc.sql("""
				SELECT result, detail, ticket_id FROM inbound_email WHERE organization_id = :org AND message_id = :id
				""").param("org", org).param("id", messageId)
			.query((rs, n) -> {
				UUID ticket = rs.getObject(3, UUID.class);
				return new Result(rs.getString(1), "Already received; nothing was done again.", ticket, number(ticket), true,
						messageId);
			})
			.optional()
			.orElse(null);
	}

	private String number(UUID ticketId) {
		return ticketId == null ? null
				: jdbc.sql("SELECT number FROM ticket WHERE id = :id").param("id", ticketId).query(String.class).single();
	}

	private static String cut(String value, int max) {
		if (value == null) {
			return null;
		}
		return value.length() <= max ? value : value.substring(0, max);
	}

	static HttpStatus statusFor(Result r) {
		return r.duplicate() ? HttpStatus.OK : HttpStatus.ACCEPTED;
	}
}
