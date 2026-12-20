package com.supportpulse.tickets;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.supportpulse.audit.AuditLog;
import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.Permission;
import com.supportpulse.shared.ApiException;

/**
 * Saved replies with placeholders such as {{customer.firstName}}. Shared ones are kept by team
 * leads and admins; each agent can also keep their own.
 */
@RestController
class SavedReplyController {

	record SavedReplyRequest(@NotBlank(message = "Enter a title.") @Size(max = 100, message = "Use 100 characters or fewer.") String title,
			@NotBlank(message = "Write the reply.") @Size(max = 10000, message = "Use 10,000 characters or fewer.") String body,
			Boolean shared) {
	}

	record SavedReply(UUID id, String title, String body, boolean shared, boolean canEdit, Instant updatedAt) {
	}

	record SavedReplies(List<SavedReply> items, boolean canShare) {
	}

	private final JdbcClient jdbc;
	private final AuditLog audit;

	SavedReplyController(JdbcClient jdbc, AuditLog audit) {
		this.jdbc = jdbc;
		this.audit = audit;
	}

	@GetMapping("/api/v1/saved-replies")
	SavedReplies list(CurrentMember member) {
		member.requireStaff();
		boolean share = member.can(Permission.MANAGE_SUPPORT_SETUP);
		return new SavedReplies(jdbc.sql("""
				SELECT id, title, body, owner_id IS NULL AS shared, updated_at FROM saved_reply
				WHERE organization_id = :org AND (owner_id IS NULL OR owner_id = :me)
				ORDER BY owner_id IS NOT NULL, lower(title)
				""")
			.param("org", member.organizationId())
			.param("me", member.userId())
			.query((rs, n) -> {
				boolean shared = rs.getBoolean("shared");
				return new SavedReply(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("body"), shared,
						shared ? share : member.can(Permission.WORK_TICKETS), rs.getTimestamp("updated_at").toInstant());
			})
			.list(), share);
	}

	@PostMapping("/api/v1/saved-replies")
	@ResponseStatus(HttpStatus.CREATED)
	@Transactional
	SavedReply create(CurrentMember member, @Valid @RequestBody SavedReplyRequest body) {
		boolean shared = Boolean.TRUE.equals(body.shared());
		member.require(shared ? Permission.MANAGE_SUPPORT_SETUP : Permission.WORK_TICKETS);
		UUID id = UUID.randomUUID();
		Timestamp now = Timestamp.from(Instant.now());
		jdbc.sql("""
				INSERT INTO saved_reply (id, organization_id, owner_id, title, body, created_at, updated_at)
				VALUES (:id, :org, :owner, :title, :body, :now, :now)
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.param("owner", shared ? null : member.userId())
			.param("title", body.title().strip())
			.param("body", body.body().strip())
			.param("now", now)
			.update();
		if (shared) {
			audit.record(member.organizationId(), member.userId(), "saved_reply.created", "saved_reply", id,
					Map.of("title", body.title().strip()));
		}
		return one(member, id);
	}

	@PutMapping("/api/v1/saved-replies/{id}")
	@Transactional
	SavedReply update(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody SavedReplyRequest body) {
		boolean shared = requireEdit(member, id);
		jdbc.sql("UPDATE saved_reply SET title = :title, body = :body, updated_at = now() WHERE id = :id")
			.param("title", body.title().strip())
			.param("body", body.body().strip())
			.param("id", id)
			.update();
		if (shared) {
			audit.record(member.organizationId(), member.userId(), "saved_reply.updated", "saved_reply", id,
					Map.of("title", body.title().strip()));
		}
		return one(member, id);
	}

	@DeleteMapping("/api/v1/saved-replies/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	void delete(CurrentMember member, @PathVariable UUID id) {
		SavedReply before = one(member, id);
		requireEdit(member, id);
		jdbc.sql("DELETE FROM saved_reply WHERE id = :id").param("id", id).update();
		if (before.shared()) {
			audit.record(member.organizationId(), member.userId(), "saved_reply.deleted", "saved_reply", id,
					Map.of("title", before.title()));
		}
	}

	/** Returns whether it is shared. Agents never see, let alone change, someone else's own replies. */
	private boolean requireEdit(CurrentMember member, UUID id) {
		SavedReply reply = one(member, id);
		if (!reply.canEdit()) {
			throw ApiException.forbidden();
		}
		return reply.shared();
	}

	private SavedReply one(CurrentMember member, UUID id) {
		return list(member).items()
			.stream()
			.filter(r -> r.id().equals(id))
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Saved reply"));
	}
}
