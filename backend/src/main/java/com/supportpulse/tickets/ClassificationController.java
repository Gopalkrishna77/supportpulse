package com.supportpulse.tickets;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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
import com.supportpulse.shared.Text;
import com.supportpulse.tickets.TicketController.ChangeRequest;

/**
 * Classification rules, and the suggestions they make on a ticket. Rules never change a ticket:
 * an agent accepts the parts they agree with, which then goes through the normal rules for
 * changing tickets. See docs/KNOWLEDGE.md.
 */
@RestController
class ClassificationController {

	private static final List<String> LEVELS = List.of("LOW", "NORMAL", "HIGH", "URGENT");

	record RuleRequest(@NotBlank(message = "Enter a name.") @Size(max = 80, message = "Use 80 characters or fewer.") String name,
			@NotNull List<String> words, UUID categoryId, String priority, List<String> tags, Boolean active) {
	}

	record Rule(UUID id, String name, List<String> words, UUID categoryId, String category, String priority,
			List<String> tags, boolean active) {
	}

	record Rules(List<Rule> rules, boolean canEdit) {
	}

	record Why(String rule, List<String> words) {
	}

	/** Empty parts suggest nothing. {@code why} names each matching rule and the words it found. */
	record Suggestions(TicketController.Ref category, TicketController.Ref team, String priority, List<String> tags,
			List<Why> why) {

		static final Suggestions NONE = new Suggestions(null, null, null, List.of(), List.of());

		List<String> parts() {
			List<String> out = new ArrayList<>();
			if (category != null) {
				out.add("category");
			}
			if (team != null) {
				out.add("team");
			}
			if (priority != null) {
				out.add("priority");
			}
			if (!tags.isEmpty()) {
				out.add("tags");
			}
			return out;
		}
	}

	/** The parts to accept; none dismisses the suggestions. */
	record DecisionRequest(@NotNull Integer version, @NotNull List<String> accept) {
	}

	private final JdbcClient jdbc;
	private final AuditLog audit;
	private final TicketService tickets;

	ClassificationController(JdbcClient jdbc, AuditLog audit, TicketService tickets) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.tickets = tickets;
	}

	// ---- Rules ----

	@GetMapping("/api/v1/classification-rules")
	Rules rules(CurrentMember member) {
		member.requireStaff();
		return new Rules(load(member.organizationId()), member.can(Permission.MANAGE_SUPPORT_SETUP));
	}

	@PostMapping("/api/v1/classification-rules")
	@ResponseStatus(HttpStatus.CREATED)
	@Transactional
	Rule create(CurrentMember member, @Valid @RequestBody RuleRequest body) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		UUID id = UUID.randomUUID();
		save(member, id, body, null, """
				INSERT INTO classification_rule (id, organization_id, name, words, category_id, priority, tags, active,
				                                 created_at, updated_at)
				VALUES (:id, :org, :name, string_to_array(:words, chr(10)), :category, :priority,
				        string_to_array(:tags, chr(10)), :active, :now, :now)
				""");
		audit.record(member.organizationId(), member.userId(), "classification.rule_created", "classification_rule", id,
				Map.of("name", body.name().strip()));
		return one(member, id);
	}

	@PutMapping("/api/v1/classification-rules/{id}")
	@Transactional
	Rule update(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody RuleRequest body) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		Rule before = one(member, id);
		save(member, id, body, before.categoryId(), """
				UPDATE classification_rule SET name = :name, words = string_to_array(:words, chr(10)), category_id = :category,
				       priority = :priority, tags = string_to_array(:tags, chr(10)), active = :active, updated_at = :now
				WHERE id = :id AND organization_id = :org
				""");
		audit.record(member.organizationId(), member.userId(), "classification.rule_updated", "classification_rule", id,
				Map.of("name", body.name().strip()));
		return one(member, id);
	}

	@DeleteMapping("/api/v1/classification-rules/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	void delete(CurrentMember member, @PathVariable UUID id) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		Rule before = one(member, id);
		jdbc.sql("DELETE FROM classification_rule WHERE id = :id").param("id", id).update();
		audit.record(member.organizationId(), member.userId(), "classification.rule_deleted", "classification_rule", id,
				Map.of("name", before.name()));
	}

	private void save(CurrentMember member, UUID id, RuleRequest body, UUID currentCategory, String sql) {
		Set<String> words = new LinkedHashSet<>();
		for (String raw : body.words()) {
			String word = Text.clean(raw);
			if (word == null) {
				continue;
			}
			word = word.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
			int star = word.indexOf('*');
			if (word.length() > 60 || word.replace("*", "").strip().length() < 2 || star >= 0 && star != word.length() - 1) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_word", "words", "\"" + raw.strip()
						+ "\" can't be used. Use 2 to 60 characters, with * only at the end.");
			}
			words.add(word);
		}
		if (words.isEmpty() || words.size() > 30) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_words", "words", "Enter 1 to 30 words or phrases.");
		}
		Set<String> tags = new LinkedHashSet<>();
		for (String raw : body.tags() == null ? List.<String>of() : body.tags()) {
			if (raw != null && !raw.isBlank()) {
				tags.add(TicketService.tagName(raw));
			}
		}
		if (tags.size() > 5) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "too_many_tags", "tags", "Use 5 tags or fewer.");
		}
		String priority = Text.clean(body.priority());
		if (priority != null && !LEVELS.contains(priority)) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_priority", "priority", "Choose a priority from the list.");
		}
		if (body.categoryId() == null && priority == null && tags.isEmpty()) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "nothing_to_suggest", "categoryId",
					"Choose at least a category, a priority or a tag to suggest.");
		}
		if (body.categoryId() != null && !body.categoryId().equals(currentCategory) && !jdbc.sql("""
				SELECT count(*) > 0 FROM ticket_category WHERE id = :id AND organization_id = :org AND archived_at IS NULL
				""").param("id", body.categoryId()).param("org", member.organizationId()).query(Boolean.class).single()) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "unknown_category", "categoryId",
					"Choose a category from the list.");
		}
		jdbc.sql(sql)
			.param("id", id)
			.param("org", member.organizationId())
			.param("name", body.name().strip())
			.param("words", String.join("\n", words))
			.param("category", body.categoryId())
			.param("priority", priority)
			.param("tags", String.join("\n", tags))
			.param("active", body.active() == null || body.active())
			.param("now", Timestamp.from(Instant.now()))
			.update();
	}

	private List<Rule> load(UUID organizationId) {
		return jdbc.sql("""
				SELECT r.id, r.name, r.words, r.category_id, c.name AS category, r.priority, r.tags, r.active
				FROM classification_rule r LEFT JOIN ticket_category c ON c.id = r.category_id
				WHERE r.organization_id = :org ORDER BY r.created_at, r.id
				""")
			.param("org", organizationId)
			.query((rs, n) -> new Rule(rs.getObject("id", UUID.class), rs.getString("name"),
					List.of((String[]) rs.getArray("words").getArray()), rs.getObject("category_id", UUID.class),
					rs.getString("category"), rs.getString("priority"), List.of((String[]) rs.getArray("tags").getArray()),
					rs.getBoolean("active")))
			.list();
	}

	private Rule one(CurrentMember member, UUID id) {
		return load(member.organizationId()).stream()
			.filter(r -> r.id().equals(id))
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Rule"));
	}

	// ---- Suggestions on a ticket ----

	/** What the rules suggest for this ticket now; nothing once someone has decided, or when it is finished. */
	@GetMapping("/api/v1/tickets/{id}/suggestions")
	@Transactional(readOnly = true)
	Suggestions suggestions(CurrentMember member, @PathVariable UUID id) {
		member.requireStaff();
		return suggest(member, id);
	}

	/** Accepts the chosen parts, or dismisses them all. Either way the ticket stops suggesting. */
	@PostMapping("/api/v1/tickets/{id}/suggestions")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	void decide(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody DecisionRequest body) {
		member.require(Permission.WORK_TICKETS);
		tickets.lock(member, id, body.version());
		Suggestions s = suggest(member, id);
		List<String> offered = s.parts();
		if (offered.isEmpty() && body.accept().isEmpty()) {
			return;
		}
		if (!offered.containsAll(body.accept())) {
			throw ApiException.conflict("suggestions_changed", "The suggestions have changed. Reload to see them.");
		}
		List<String> tags = null;
		if (body.accept().contains("tags")) {
			Set<String> all = new LinkedHashSet<>(tickets.tagNames(id));
			all.addAll(s.tags());
			tags = List.copyOf(all);
		}
		if (!body.accept().isEmpty()) {
			tickets.change(member, id, new ChangeRequest(body.version(), null, null,
					body.accept().contains("priority") ? s.priority() : null,
					body.accept().contains("category") ? s.category().id() : null,
					body.accept().contains("team") ? s.team().id() : null, tags));
		}
		jdbc.sql("""
				INSERT INTO classification_decision (ticket_id, organization_id, decided_by, accepted, offered, decided_at)
				VALUES (:id, :org, :me, string_to_array(:accepted, ','), string_to_array(:offered, ','), now())
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.param("me", member.userId())
			.param("accepted", String.join(",", new LinkedHashSet<>(body.accept())))
			.param("offered", String.join(",", offered))
			.update();
	}

	private Suggestions suggest(CurrentMember member, UUID id) {
		Map<String, Object> t = jdbc.sql("""
				SELECT t.subject, t.description, t.status, t.priority, t.category_id, t.team_id, t.assignee_id,
				       EXISTS (SELECT 1 FROM classification_decision d WHERE d.ticket_id = t.id) AS decided
				FROM ticket t WHERE t.id = :id AND t.organization_id = :org
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Ticket"));
		if ((Boolean) t.get("decided") || List.of("RESOLVED", "CLOSED").contains(t.get("status"))) {
			return Suggestions.NONE;
		}
		String text = t.get("subject") + "\n" + t.get("description");
		UUID categoryId = null;
		String priority = null;
		Set<String> tags = new LinkedHashSet<>();
		List<Why> why = new ArrayList<>();
		for (Rule r : load(member.organizationId())) {
			List<String> found = r.active() ? WordMatch.found(r.words(), text) : List.of();
			if (found.isEmpty()) {
				continue;
			}
			why.add(new Why(r.name(), found));
			// The first matching rule with a category decides it; the highest priority wins; tags add up.
			if (categoryId == null) {
				categoryId = r.categoryId();
			}
			if (r.priority() != null && (priority == null || LEVELS.indexOf(r.priority()) > LEVELS.indexOf(priority))) {
				priority = r.priority();
			}
			tags.addAll(r.tags());
		}
		// A priority someone already raised isn't suggested back down.
		String current = (String) t.get("priority");
		if (priority != null && (priority.equals(current)
				|| !current.equals("NORMAL") && LEVELS.indexOf(priority) < LEVELS.indexOf(current))) {
			priority = null;
		}
		List<String> currentTags = tickets.tagNames(id);
		tags.removeAll(currentTags);
		List<String> newTags = tags.stream().limit(Math.max(0, TicketService.MAX_TAGS - currentTags.size())).toList();

		TicketController.Ref category = null;
		TicketController.Ref team = null;
		if (categoryId != null && !categoryId.equals(t.get("category_id"))) {
			Map<String, Object> c = jdbc.sql("""
					SELECT c.name, c.archived_at, g.id AS team_id, g.name AS team FROM ticket_category c
					LEFT JOIN team g ON g.id = c.team_id AND g.archived_at IS NULL WHERE c.id = :id
					""").param("id", categoryId).query().singleRow();
			if (c.get("archived_at") == null) {
				category = new TicketController.Ref(categoryId, (String) c.get("name"));
				UUID teamId = (UUID) c.get("team_id");
				UUID assignee = (UUID) t.get("assignee_id");
				// Moving teams isn't offered when it would pull the ticket from someone outside that team.
				if (teamId != null && !teamId.equals(t.get("team_id")) && (assignee == null || inTeam(assignee, teamId))) {
					team = new TicketController.Ref(teamId, (String) c.get("team"));
				}
			}
		}
		Suggestions s = new Suggestions(category, team, priority, newTags, why);
		return s.parts().isEmpty() ? Suggestions.NONE : s;
	}

	private boolean inTeam(UUID userId, UUID teamId) {
		return jdbc.sql("SELECT count(*) > 0 FROM team_member WHERE team_id = :team AND user_id = :user")
			.param("team", teamId)
			.param("user", userId)
			.query(Boolean.class)
			.single();
	}
}
