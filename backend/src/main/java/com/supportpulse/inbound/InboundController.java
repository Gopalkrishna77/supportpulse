package com.supportpulse.inbound;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.supportpulse.audit.AuditLog;
import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.Permission;
import com.supportpulse.inbound.InboundService.Address;
import com.supportpulse.inbound.InboundService.Payload;
import com.supportpulse.inbound.InboundService.Result;
import com.supportpulse.shared.ApiException;
import com.supportpulse.shared.RateLimiter;
import com.supportpulse.shared.SecureTokens;

import tools.jackson.databind.json.JsonMapper;

/**
 * The inbound email webhook (public, signed), its settings for admins, and the simulated inbox,
 * which signs its emails with the same secret and sends them through the same checks.
 */
@RestController
class InboundController {

	record EmailRow(UUID id, String messageId, String fromAddress, String fromName, String subject, String source,
			String result, String detail, UUID ticketId, String ticketNumber, Instant receivedAt) {
	}

	record Settings(String webhookUrl, String secret, UUID defaultTeamId, List<EmailRow> emails) {
	}

	record SettingsRequest(UUID defaultTeamId) {
	}

	record SimulateRequest(@Size(max = 100, message = "Use 100 characters or fewer.") String fromName,
			@NotBlank(message = "Enter the sender's address.") @Email(message = "Enter an email address.") @Size(max = 254) String fromEmail,
			@Size(max = 200, message = "Use 200 characters or fewer.") String subject,
			@NotBlank(message = "Write the email.") @Size(max = 20_000, message = "Use 20,000 characters or fewer.") String text,
			UUID replyToTicketId, Boolean keepNumberInSubject, Boolean automatic, String resendMessageId) {

		/** A mail program keeps the subject unless someone changes it; emails are written by people. */
		SimulateRequest {
			keepNumberInSubject = keepNumberInSubject == null || keepNumberInSubject;
			automatic = Boolean.TRUE.equals(automatic);
		}
	}

	private final RateLimiter simulated = new RateLimiter(60, Duration.ofHours(1));

	private final InboundService inbound;
	private final JdbcClient jdbc;
	private final JsonMapper json;
	private final AuditLog audit;

	private final Semaphore reading = new Semaphore(3);
	private final int maxBytes;

	InboundController(InboundService inbound, JdbcClient jdbc, JsonMapper json, AuditLog audit,
			@Value("${app.inbound.max-megabytes}") int maxMegabytes) {
		this.maxBytes = maxMegabytes * 1024 * 1024;
		this.inbound = inbound;
		this.jdbc = jdbc;
		this.json = json;
		this.audit = audit;
	}

	/**
	 * Called by the email provider. No session: the signature is the only key. Anyone can reach
	 * this, so what can be checked without the body is checked first, the body is read only up to
	 * the limit, and only a few are read at once; otherwise strangers could fill the server's memory.
	 */
	@PostMapping("/api/v1/inbound/email/{organizationId}")
	ResponseEntity<Result> webhook(@PathVariable UUID organizationId,
			@RequestHeader(name = "X-SupportPulse-Timestamp", required = false) String timestamp,
			@RequestHeader(name = "X-SupportPulse-Signature", required = false) String signature,
			HttpServletRequest request) throws IOException {
		inbound.checkBeforeReading(organizationId, timestamp, signature, Instant.now());
		if (request.getContentLengthLong() > maxBytes) {
			throw tooLarge();
		}
		if (!turn()) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "busy", "Busy with other emails. Please send it again shortly.");
		}
		try {
			byte[] body = request.getInputStream().readNBytes(maxBytes + 1);
			if (body.length > maxBytes) {
				throw tooLarge();
			}
			Result result = inbound.webhook(organizationId, timestamp, signature, body, "WEBHOOK", Instant.now());
			return ResponseEntity.status(InboundService.statusFor(result)).body(result);
		}
		finally {
			reading.release();
		}
	}

	/** Waits briefly for one of the places to read an email. */
	private boolean turn() {
		try {
			return reading.tryAcquire(10, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	private ApiException tooLarge() {
		return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "too_large",
				"Emails can be up to " + maxBytes / (1024 * 1024) + " MB including attachments.");
	}

	@GetMapping("/api/v1/inbound")
	@Transactional
	Settings settings(CurrentMember member) {
		member.require(Permission.MANAGE_SETTINGS);
		String secret = inbound.secret(member.organizationId());
		UUID team = jdbc.sql("SELECT default_team_id FROM inbound_settings WHERE organization_id = :org")
			.param("org", member.organizationId())
			.query(UUID.class)
			.optional()
			.orElse(null);
		String url = ServletUriComponentsBuilder.fromCurrentContextPath()
			.path("/api/v1/inbound/email/{org}")
			.buildAndExpand(member.organizationId())
			.toUriString();
		return new Settings(url, secret, team, emails(member.organizationId()));
	}

	@PutMapping("/api/v1/inbound")
	@Transactional
	Settings update(CurrentMember member, @RequestBody SettingsRequest body) {
		member.require(Permission.MANAGE_SETTINGS);
		inbound.secret(member.organizationId());
		String teamName = null;
		if (body.defaultTeamId() != null) {
			teamName = jdbc.sql("SELECT name FROM team WHERE id = :id AND organization_id = :org AND archived_at IS NULL")
				.param("id", body.defaultTeamId())
				.param("org", member.organizationId())
				.query(String.class)
				.optional()
				.orElseThrow(() -> ApiException.field(HttpStatus.BAD_REQUEST, "unknown_team", "defaultTeamId",
						"Choose a team from the list."));
		}
		jdbc.sql("UPDATE inbound_settings SET default_team_id = :team, updated_at = now() WHERE organization_id = :org")
			.param("team", body.defaultTeamId())
			.param("org", member.organizationId())
			.update();
		audit.record(member.organizationId(), member.userId(), "inbound.settings_updated", "organization",
				member.organizationId(), Map.of("team", teamName == null ? "No team" : teamName));
		return settings(member);
	}

	/** A new secret; the old one stops working at once. */
	@PostMapping("/api/v1/inbound/secret")
	@Transactional
	Settings rotate(CurrentMember member) {
		member.require(Permission.MANAGE_SETTINGS);
		inbound.secret(member.organizationId());
		jdbc.sql("UPDATE inbound_settings SET secret = :secret, updated_at = now() WHERE organization_id = :org")
			.param("secret", SecureTokens.newToken())
			.param("org", member.organizationId())
			.update();
		audit.record(member.organizationId(), member.userId(), "inbound.secret_changed", "organization",
				member.organizationId(), Map.of());
		return settings(member);
	}

	/**
	 * The simulated inbox: writes an email as a customer's mail program would, signs it like a
	 * provider and posts it through the same checks as the real webhook.
	 */
	@PostMapping("/api/v1/inbound/simulate")
	@Transactional
	ResponseEntity<Result> simulate(CurrentMember member, @Valid @RequestBody SimulateRequest body) {
		member.require(Permission.MANAGE_SETTINGS);
		if (!simulated.tryAcquire(member.organizationId().toString())) {
			throw ApiException.tooManyRequests();
		}
		UUID org = member.organizationId();
		String secret = inbound.secret(org);
		String from = body.fromEmail().strip().toLowerCase();
		String subject = body.subject() == null ? "" : body.subject().strip();
		String inReplyTo = null;
		List<String> references = List.of();
		if (body.replyToTicketId() != null) {
			Map<String, Object> t = jdbc.sql("SELECT number, subject FROM ticket WHERE id = :id AND organization_id = :org")
				.param("id", body.replyToTicketId())
				.param("org", org)
				.query()
				.listOfRows()
				.stream()
				.findFirst()
				.orElseThrow(() -> ApiException.field(HttpStatus.BAD_REQUEST, "unknown_ticket", "replyToTicketId",
						"Choose a ticket from the list."));
			// A mail program answers our latest email about the ticket.
			inReplyTo = jdbc.sql("""
					SELECT coalesce(provider_message_id, message_id) FROM email_message
					WHERE ticket_id = :id AND message_id IS NOT NULL ORDER BY created_at DESC LIMIT 1
					""").param("id", body.replyToTicketId()).query(String.class).optional().orElse(null);
			references = inReplyTo == null ? List.of() : List.of(inReplyTo);
			if (subject.isEmpty()) {
				subject = "Re: " + (body.keepNumberInSubject() ? "[" + t.get("number") + "] " : "") + t.get("subject");
			}
		}
		String messageId = body.resendMessageId() != null && !body.resendMessageId().isBlank() ? body.resendMessageId().strip()
				: "<simulated-" + UUID.randomUUID() + "@" + from.substring(from.indexOf('@') + 1) + ">";
		Payload payload = new Payload(messageId, inReplyTo, references,
				new Address(from, body.fromName() == null ? null : body.fromName().strip()), subject, body.text(), null,
				body.automatic() ? "auto-replied" : null, List.of());
		byte[] bytes = json.writeValueAsBytes(payload);
		Instant now = Instant.now();
		String timestamp = Long.toString(now.getEpochSecond());
		String signature = "sha256=" + InboundService.sign(secret, timestamp, bytes);
		Result result = inbound.webhook(org, timestamp, signature, bytes, "SIMULATED", now);
		return ResponseEntity.status(InboundService.statusFor(result)).body(result);
	}

	private List<EmailRow> emails(UUID org) {
		return jdbc.sql("""
				SELECT e.id, e.message_id, e.from_address, e.from_name, e.subject, e.source, e.result, e.detail, e.ticket_id,
				       t.number, e.received_at
				FROM inbound_email e LEFT JOIN ticket t ON t.id = e.ticket_id
				WHERE e.organization_id = :org ORDER BY e.received_at DESC LIMIT 50
				""").param("org", org)
			.query((rs, n) -> new EmailRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
					rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getObject(9, UUID.class),
					rs.getString(10), rs.getTimestamp(11).toInstant()))
			.list();
	}
}
