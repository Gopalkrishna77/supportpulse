package com.supportpulse.portal;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.supportpulse.identity.CurrentMember;
import com.supportpulse.shared.ApiException;
import com.supportpulse.shared.PageResponse;
import com.supportpulse.tickets.ConversationQueries;
import com.supportpulse.tickets.ConversationService;

/** The customer portal's API. The only way customers read tickets. */
@RestController
class PortalController {

	record Profile(String name, String email, String companyName, String organizationName) {
	}

	record Topic(UUID id, String name) {
	}

	record TicketRow(UUID id, String number, String subject, String status, Instant createdAt, Instant updatedAt) {
	}

	record Rating(String score, String comment, Instant at) {
	}

	record MergedInto(String number, UUID id) {
	}

	record PortalTicket(UUID id, String number, String subject, String status, Instant createdAt, Instant updatedAt,
			List<ConversationQueries.Item> conversation, MergedInto mergedInto, Rating rating, boolean canReply,
			boolean canRate) {
	}

	record RatingRequest(String score, @Size(max = 2000, message = "Use 2,000 characters or fewer.") String comment) {
	}

	record Created(UUID id) {
	}

	private final PortalService portal;
	private final ConversationQueries conversations;
	private final JdbcClient jdbc;

	PortalController(PortalService portal, ConversationQueries conversations, JdbcClient jdbc) {
		this.portal = portal;
		this.conversations = conversations;
		this.jdbc = jdbc;
	}

	@GetMapping("/api/v1/portal/profile")
	Profile profile(CurrentMember member) {
		PortalService.Me me = portal.me(member);
		return new Profile(me.name(), me.email(), me.companyName(), member.organizationName());
	}

	/** Topics customers can choose from: the active ticket categories. */
	@GetMapping("/api/v1/portal/topics")
	List<Topic> topics(CurrentMember member) {
		portal.me(member);
		return jdbc.sql("""
				SELECT id, name FROM ticket_category WHERE organization_id = :org AND archived_at IS NULL ORDER BY lower(name)
				""")
			.param("org", member.organizationId())
			.query((rs, n) -> new Topic(rs.getObject(1, UUID.class), rs.getString(2)))
			.list();
	}

	/** OPEN: still being worked on. DONE: resolved or closed. */
	@GetMapping("/api/v1/portal/tickets")
	@Transactional
	PageResponse<TicketRow> tickets(CurrentMember member, @RequestParam(defaultValue = "OPEN") String status,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
		PortalService.Me me = portal.me(member);
		String filter = switch (status) {
			case "OPEN" -> " AND status IN ('NEW', 'OPEN', 'PENDING', 'ESCALATED')";
			case "DONE" -> " AND status IN ('RESOLVED', 'CLOSED')";
			case "ALL" -> "";
			default -> throw ApiException.badRequest("bad_status", "Choose open or finished requests.");
		};
		String where = " FROM ticket WHERE organization_id = :org AND requester_id = :me" + filter;
		int limit = Math.clamp(size, 1, 50);
		long total = jdbc.sql("SELECT count(*)" + where)
			.param("org", member.organizationId())
			.param("me", me.contactId())
			.query(Long.class)
			.single();
		List<TicketRow> items = jdbc.sql("SELECT id, number, subject, status, created_at, updated_at" + where
				+ " ORDER BY updated_at DESC LIMIT :limit OFFSET :offset")
			.param("org", member.organizationId())
			.param("me", me.contactId())
			.param("limit", limit)
			.param("offset", Math.max(page, 0) * limit)
			.query((rs, n) -> new TicketRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
					rs.getString(4), rs.getTimestamp(5).toInstant(), rs.getTimestamp(6).toInstant()))
			.list();
		return new PageResponse<>(items, Math.max(page, 0), limit, total, (int) ((total + limit - 1) / limit));
	}

	@PostMapping(path = "/api/v1/portal/tickets", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	Created create(CurrentMember member, @RequestParam(required = false) String subject,
			@RequestParam(required = false) String description, @RequestParam(required = false) UUID categoryId,
			@RequestParam(required = false) String idempotencyKey,
			@RequestParam(name = "files", required = false) List<MultipartFile> files) {
		return new Created(portal.create(member, subject, description, categoryId, uploads(files), idempotencyKey));
	}

	@GetMapping("/api/v1/portal/tickets/{id}")
	@Transactional
	PortalTicket ticket(CurrentMember member, @PathVariable UUID id) {
		PortalService.Me me = portal.me(member);
		portal.own(member, me, id, false);
		Map<String, Object> t = jdbc.sql("""
				SELECT t.number, t.subject, t.status, t.created_at, t.updated_at, m.id AS merged_id, m.number AS merged_number,
				       m.requester_id = t.requester_id AS merged_is_mine, s.score, s.comment, s.created_at AS rated_at
				FROM ticket t LEFT JOIN ticket m ON m.id = t.merged_into_id LEFT JOIN satisfaction s ON s.ticket_id = t.id
				WHERE t.id = :id
				""").param("id", id).query().singleRow();
		String status = (String) t.get("status");
		boolean merged = t.get("merged_id") != null;
		boolean done = "RESOLVED".equals(status) || "CLOSED".equals(status);
		Rating rating = t.get("score") == null ? null
				: new Rating((String) t.get("score"), (String) t.get("comment"),
						((java.sql.Timestamp) t.get("rated_at")).toInstant());
		return new PortalTicket(id, (String) t.get("number"), (String) t.get("subject"), status,
				((java.sql.Timestamp) t.get("created_at")).toInstant(), ((java.sql.Timestamp) t.get("updated_at")).toInstant(),
				conversations.conversation(id, true, me.contactId()),
				merged ? new MergedInto((String) t.get("merged_number"),
						Boolean.TRUE.equals(t.get("merged_is_mine")) ? (UUID) t.get("merged_id") : null) : null,
				rating, !"CLOSED".equals(status), done && !merged && rating == null);
	}

	@PostMapping(path = "/api/v1/portal/tickets/{id}/messages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	PortalTicket reply(CurrentMember member, @PathVariable UUID id, @RequestParam(required = false) String body,
			@RequestParam(name = "files", required = false) List<MultipartFile> files) {
		portal.reply(member, id, body, uploads(files));
		return ticket(member, id);
	}

	@PostMapping("/api/v1/portal/tickets/{id}/rating")
	PortalTicket rate(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody RatingRequest body) {
		portal.rate(member, id, body.score(), body.comment());
		return ticket(member, id);
	}

	@GetMapping("/api/v1/portal/tickets/{id}/attachments/{attachmentId}")
	ResponseEntity<byte[]> attachment(CurrentMember member, @PathVariable UUID id, @PathVariable UUID attachmentId) {
		ConversationService.Download file = portal.attachment(member, id, attachmentId);
		return ResponseEntity.ok()
			.header(HttpHeaders.CONTENT_DISPOSITION,
					ContentDisposition.attachment().filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
			.header("X-Content-Type-Options", "nosniff")
			.header(HttpHeaders.CACHE_CONTROL, "private, no-store")
			.contentType(MediaType.parseMediaType(file.contentType()))
			.body(file.content());
	}

	private static List<ConversationService.Upload> uploads(List<MultipartFile> files) {
		return files == null ? List.of()
				: files.stream()
					.filter(f -> !f.isEmpty() || f.getOriginalFilename() != null && !f.getOriginalFilename().isEmpty())
					.map(ConversationService::upload)
					.toList();
	}
}
