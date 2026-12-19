package com.supportpulse.tickets;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.dao.DuplicateKeyException;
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

/** Ticket categories, each with the team its tickets go to, and the tags in use. */
@RestController
class CategoryController {

	record CategoryRequest(@NotBlank(message = "Enter a name.") @Size(max = 60, message = "Use 60 characters or fewer.") String name,
			UUID teamId) {
	}

	record CategoryView(UUID id, String name, UUID teamId, String teamName, boolean archived, long openTickets) {
	}

	record Categories(List<CategoryView> categories, boolean canEdit) {
	}

	record TagView(UUID id, String name, long tickets) {
	}

	private final JdbcClient jdbc;
	private final AuditLog audit;

	CategoryController(JdbcClient jdbc, AuditLog audit) {
		this.jdbc = jdbc;
		this.audit = audit;
	}

	@GetMapping("/api/v1/categories")
	Categories categories(CurrentMember member) {
		member.requireStaff();
		return new Categories(jdbc.sql("""
				SELECT c.id, c.name, c.team_id, t.name AS team, c.archived_at IS NOT NULL AS archived,
				       (SELECT count(*) FROM ticket k WHERE k.category_id = c.id
				          AND k.status IN ('NEW', 'OPEN', 'PENDING', 'ESCALATED')) AS open_tickets
				FROM ticket_category c LEFT JOIN team t ON t.id = c.team_id
				WHERE c.organization_id = :org ORDER BY c.archived_at IS NOT NULL, lower(c.name)
				""")
			.param("org", member.organizationId())
			.query((rs, n) -> new CategoryView(rs.getObject("id", UUID.class), rs.getString("name"),
					rs.getObject("team_id", UUID.class), rs.getString("team"), rs.getBoolean("archived"),
					rs.getLong("open_tickets")))
			.list(), member.can(Permission.MANAGE_SUPPORT_SETUP));
	}

	@PostMapping("/api/v1/categories")
	@ResponseStatus(HttpStatus.CREATED)
	@Transactional
	CategoryView create(CurrentMember member, @Valid @RequestBody CategoryRequest body) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		checkTeam(member, body.teamId());
		UUID id = UUID.randomUUID();
		try {
			jdbc.sql("""
					INSERT INTO ticket_category (id, organization_id, name, team_id, created_at)
					VALUES (:id, :org, :name, :team, :now)
					""")
				.param("id", id)
				.param("org", member.organizationId())
				.param("name", body.name().strip())
				.param("team", body.teamId())
				.param("now", Timestamp.from(Instant.now()))
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw nameTaken();
		}
		audit.record(member.organizationId(), member.userId(), "category.created", "category", id,
				Map.of("name", body.name().strip()));
		return one(member, id);
	}

	@PutMapping("/api/v1/categories/{id}")
	@Transactional
	CategoryView update(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody CategoryRequest body) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		CategoryView before = one(member, id);
		checkTeam(member, body.teamId());
		try {
			jdbc.sql("UPDATE ticket_category SET name = :name, team_id = :team WHERE id = :id")
				.param("name", body.name().strip())
				.param("team", body.teamId())
				.param("id", id)
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw nameTaken();
		}
		audit.record(member.organizationId(), member.userId(), "category.updated", "category", id,
				Map.of("name", body.name().strip(), "previousName", before.name()));
		return one(member, id);
	}

	@PostMapping("/api/v1/categories/{id}/archive")
	@Transactional
	CategoryView archive(CurrentMember member, @PathVariable UUID id) {
		return setArchived(member, id, true);
	}

	@PostMapping("/api/v1/categories/{id}/restore")
	@Transactional
	CategoryView restore(CurrentMember member, @PathVariable UUID id) {
		return setArchived(member, id, false);
	}

	@GetMapping("/api/v1/tags")
	List<TagView> tags(CurrentMember member) {
		member.requireStaff();
		return jdbc.sql("""
				SELECT g.id, g.name, (SELECT count(*) FROM ticket_tag tt WHERE tt.tag_id = g.id) AS tickets
				FROM tag g WHERE g.organization_id = :org ORDER BY g.name
				""")
			.param("org", member.organizationId())
			.query((rs, n) -> new TagView(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3)))
			.list();
	}

	/** Only tags no ticket uses can be deleted, so a ticket's history never changes behind it. */
	@DeleteMapping("/api/v1/tags/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	void deleteTag(CurrentMember member, @PathVariable UUID id) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		String name = jdbc.sql("SELECT name FROM tag WHERE id = :id AND organization_id = :org")
			.param("id", id)
			.param("org", member.organizationId())
			.query(String.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound("Tag"));
		long used = jdbc.sql("SELECT count(*) FROM ticket_tag WHERE tag_id = :id").param("id", id).query(Long.class).single();
		if (used > 0) {
			throw ApiException.conflict("tag_in_use", "This tag is on " + used + (used == 1 ? " ticket" : " tickets")
					+ ". Remove it from them first.");
		}
		jdbc.sql("DELETE FROM tag WHERE id = :id").param("id", id).update();
		audit.record(member.organizationId(), member.userId(), "tag.deleted", "tag", id, Map.of("name", name));
	}

	private CategoryView setArchived(CurrentMember member, UUID id, boolean archive) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		CategoryView before = one(member, id);
		if (before.archived() != archive) {
			jdbc.sql("UPDATE ticket_category SET archived_at = " + (archive ? "now()" : "NULL") + " WHERE id = :id")
				.param("id", id)
				.update();
			audit.record(member.organizationId(), member.userId(), archive ? "category.archived" : "category.restored",
					"category", id, Map.of("name", before.name()));
		}
		return one(member, id);
	}

	private CategoryView one(CurrentMember member, UUID id) {
		return categories(member).categories()
			.stream()
			.filter(c -> c.id().equals(id))
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Category"));
	}

	private void checkTeam(CurrentMember member, UUID teamId) {
		if (teamId == null) {
			return;
		}
		boolean ok = jdbc.sql("""
				SELECT count(*) > 0 FROM team WHERE id = :id AND organization_id = :org AND archived_at IS NULL
				""").param("id", teamId).param("org", member.organizationId()).query(Boolean.class).single();
		if (!ok) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "unknown_team", "teamId", "Choose a team from the list.");
		}
	}

	private static ApiException nameTaken() {
		return ApiException.field(HttpStatus.CONFLICT, "category_exists", "name",
				"There is already a category with this name.");
	}
}
