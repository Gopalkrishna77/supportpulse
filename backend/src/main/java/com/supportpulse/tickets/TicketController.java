package com.supportpulse.tickets;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.Permission;
import com.supportpulse.shared.ApiException;
import com.supportpulse.shared.PageResponse;
import com.supportpulse.shared.Text;
import com.supportpulse.tickets.TicketService.Status;

@RestController
class TicketController {

	record CreateRequest(@NotBlank(message = "Enter a subject.") @Size(max = 200, message = "Use 200 characters or fewer.") String subject,
			@NotBlank(message = "Describe the problem.") @Size(max = 20000, message = "Use 20,000 characters or fewer.") String description,
			UUID requesterId, @Size(max = 100, message = "Use 100 characters or fewer.") String requesterName,
			@Size(max = 254) @jakarta.validation.constraints.Email(message = "Enter a valid email address.") String requesterEmail,
			UUID categoryId, @Pattern(regexp = "LOW|NORMAL|HIGH|URGENT", message = "Choose a priority from the list.") String priority,
			UUID teamId, UUID assigneeId, @Size(max = 10, message = "Use 10 tags or fewer.") List<String> tags,
			@NotBlank @Size(min = 8, max = 100) String idempotencyKey) {
	}

	record ChangeRequest(@NotNull Integer version, @Size(min = 1, max = 200, message = "Use 1 to 200 characters.") String subject,
			String status, @Pattern(regexp = "LOW|NORMAL|HIGH|URGENT", message = "Choose a priority from the list.") String priority,
			UUID categoryId, UUID teamId, @Size(max = 10, message = "Use 10 tags or fewer.") List<String> tags) {
	}

	record AssignRequest(@NotNull Integer version, UUID assigneeId) {
	}

	record Ref(UUID id, String name) {
	}

	record TicketRow(UUID id, String number, String subject, String status, String priority, Ref requester,
			Ref company, Ref team, Ref assignee, Ref category, List<String> tags, Instant createdAt, Instant updatedAt,
			String sla) {
	}

	record Event(long id, String kind, String from, String to, String actor, Instant at) {
	}

	record Requester(UUID id, String name, String email, UUID companyId, String companyName) {
	}

	record OtherTicket(UUID id, String number, String subject, String status, Instant updatedAt) {
	}

	record TicketView(UUID id, String number, String subject, String description, String status, String priority,
			String channel, Requester requester, Ref team, Ref assignee, Ref category, List<String> tags,
			Instant createdAt, Instant updatedAt, Instant resolvedAt, Instant closedAt, int version, List<Event> events,
			List<OtherTicket> otherTickets, List<String> nextStatuses, boolean canWork, boolean canAssign,
			boolean canTake, boolean canHandBack, Instant firstRespondedAt, Ref mergedInto, List<Ref> mergedFrom,
			List<ConversationQueries.Item> conversation, long lastSeq, Satisfaction satisfaction, Ref followUpOf,
			List<Ref> followUps, boolean assigneeAway) {
	}

	record Satisfaction(String score, String comment, Instant at) {
	}

	record Queues(long mine, long unassigned, long myTeams, long open, long atRisk, long away) {
	}

	private static final Map<String, String> SORTS = Map.of(
			"UPDATED", "t.updated_at DESC",
			"CREATED", "t.created_at DESC",
			"OLDEST", "t.created_at ASC",
			"PRIORITY", "CASE t.priority WHEN 'URGENT' THEN 0 WHEN 'HIGH' THEN 1 WHEN 'NORMAL' THEN 2 ELSE 3 END, t.created_at ASC");

	private final TicketService tickets;
	private final ConversationQueries conversations;
	private final JdbcClient jdbc;

	TicketController(TicketService tickets, ConversationQueries conversations, JdbcClient jdbc) {
		this.tickets = tickets;
		this.conversations = conversations;
		this.jdbc = jdbc;
	}

	// ---- Reading ----

	/**
	 * A queue, optionally narrowed. Queues: MINE (assigned to me, still open), UNASSIGNED (open,
	 * nobody assigned, in my teams or no team), MY_TEAMS (open, in my teams), OPEN, DONE (resolved
	 * or closed), AWAY (open, assigned to someone marked away), AT_RISK (open, with a running timer that has warned or breached) and ALL. Each
	 * row's {@code sla} is BREACHED or WARNING, as the background check last recorded, or empty.
	 */
	@GetMapping("/api/v1/tickets")
	@Transactional(readOnly = true)
	PageResponse<TicketRow> list(CurrentMember member, @RequestParam(defaultValue = "OPEN") String queue,
			@RequestParam(required = false) String status, @RequestParam(required = false) String priority,
			@RequestParam(required = false) UUID team, @RequestParam(required = false) UUID assignee,
			@RequestParam(required = false) UUID category, @RequestParam(required = false) String tag,
			@RequestParam(required = false) UUID requester, @RequestParam(required = false) UUID company,
			@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "UPDATED") String sort,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
		member.requireStaff();
		String order = SORTS.get(sort);
		if (order == null) {
			throw ApiException.badRequest("bad_sort", "Choose how to sort from the list.");
		}
		Map<String, Object> params = new LinkedHashMap<>();
		String where = where(member, queue, params) + """
				  AND (CAST(:status AS text) IS NULL OR t.status = :status)
				  AND (CAST(:priority AS text) IS NULL OR t.priority = :priority)
				  AND (CAST(:team AS uuid) IS NULL OR t.team_id = :team)
				  AND (CAST(:assignee AS uuid) IS NULL OR t.assignee_id = :assignee)
				  AND (CAST(:category AS uuid) IS NULL OR t.category_id = :category)
				  AND (CAST(:requester AS uuid) IS NULL OR t.requester_id = :requester)
				  AND (CAST(:company AS uuid) IS NULL OR t.company_id = :company)
				  AND (CAST(:tag AS text) IS NULL OR EXISTS (SELECT 1 FROM ticket_tag tt JOIN tag g ON g.id = tt.tag_id
				       WHERE tt.ticket_id = t.id AND g.name = :tag))
				  AND (:pattern = '%%' OR lower(t.number) LIKE :pattern ESCAPE '\\' OR lower(t.subject) LIKE :pattern ESCAPE '\\'
				       OR lower(k.full_name) LIKE :pattern ESCAPE '\\' OR k.email LIKE :pattern ESCAPE '\\'
				       OR lower(c.name) LIKE :pattern ESCAPE '\\')
				""";
		params.put("status", Text.clean(status));
		params.put("priority", Text.clean(priority));
		params.put("team", team);
		params.put("assignee", assignee);
		params.put("category", category);
		params.put("requester", requester);
		params.put("company", company);
		params.put("tag", Text.clean(tag));
		params.put("pattern", Text.likePattern(q));
		int limit = Math.clamp(size, 1, 100);
		String from = """
				FROM ticket t JOIN contact k ON k.id = t.requester_id LEFT JOIN customer_company c ON c.id = t.company_id
				""";
		var count = jdbc.sql("SELECT count(*) " + from + where);
		for (var e : params.entrySet()) {
			count = count.param(e.getKey(), e.getValue());
		}
		long total = count.query(Long.class).single();
		var select = jdbc.sql("""
				SELECT t.id, t.number, t.subject, t.status, t.priority, t.created_at, t.updated_at,
				       k.id AS requester_id, k.full_name AS requester, c.id AS company_id, c.name AS company,
				       tm.id AS team_id, tm.name AS team, u.id AS assignee_id, u.full_name AS assignee,
				       cat.id AS category_id, cat.name AS category,
				       ARRAY(SELECT g.name FROM ticket_tag tt JOIN tag g ON g.id = tt.tag_id WHERE tt.ticket_id = t.id ORDER BY g.name) AS tags,
				       (SELECT CASE WHEN bool_or(s.breached_at IS NOT NULL) THEN 'BREACHED'
				                    WHEN bool_or(s.warned_at IS NOT NULL) THEN 'WARNING' END
				        FROM sla_timer s WHERE s.ticket_id = t.id AND s.stopped_at IS NULL) AS sla
				""" + from + """
				LEFT JOIN team tm ON tm.id = t.team_id
				LEFT JOIN app_user u ON u.id = t.assignee_id
				LEFT JOIN ticket_category cat ON cat.id = t.category_id
				""" + where + " ORDER BY " + order + ", t.number DESC LIMIT :limit OFFSET :offset");
		for (var e : params.entrySet()) {
			select = select.param(e.getKey(), e.getValue());
		}
		List<TicketRow> items = select.param("limit", limit)
			.param("offset", Math.max(page, 0) * limit)
			.query((rs, n) -> new TicketRow(rs.getObject("id", UUID.class), rs.getString("number"), rs.getString("subject"),
					rs.getString("status"), rs.getString("priority"), ref(rs, "requester"), ref(rs, "company"),
					ref(rs, "team"), ref(rs, "assignee"), ref(rs, "category"),
					List.of((String[]) rs.getArray("tags").getArray()), rs.getTimestamp("created_at").toInstant(),
					rs.getTimestamp("updated_at").toInstant(), rs.getString("sla")))
			.list();
		return new PageResponse<>(items, Math.max(page, 0), limit, total, (int) ((total + limit - 1) / limit));
	}

	@GetMapping("/api/v1/tickets/queues")
	@Transactional(readOnly = true)
	Queues queues(CurrentMember member) {
		member.requireStaff();
		return new Queues(count(member, "MINE"), count(member, "UNASSIGNED"), count(member, "MY_TEAMS"),
				count(member, "OPEN"), count(member, "AT_RISK"), count(member, "AWAY"));
	}

	@GetMapping("/api/v1/tickets/{id}")
	@Transactional(readOnly = true)
	TicketView get(CurrentMember member, @PathVariable UUID id) {
		member.requireStaff();
		Map<String, Object> t = jdbc.sql("""
				SELECT t.*, k.full_name AS requester_name, k.email AS requester_email, c.name AS company_name,
				       tm.name AS team_name, u.full_name AS assignee_name, cat.name AS category_name,
				       mt.number AS merged_into_number, ft.number AS follow_up_of_number,
				       (SELECT m.away_since IS NOT NULL FROM membership m
				        WHERE m.organization_id = t.organization_id AND m.user_id = t.assignee_id) AS assignee_away
				FROM ticket t JOIN contact k ON k.id = t.requester_id
				LEFT JOIN ticket mt ON mt.id = t.merged_into_id
				LEFT JOIN ticket ft ON ft.id = t.follow_up_of_id
				LEFT JOIN customer_company c ON c.id = t.company_id
				LEFT JOIN team tm ON tm.id = t.team_id
				LEFT JOIN app_user u ON u.id = t.assignee_id
				LEFT JOIN ticket_category cat ON cat.id = t.category_id
				WHERE t.id = :id AND t.organization_id = :org
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Ticket"));
		List<Event> events = jdbc.sql("""
				SELECT e.id, e.kind, e.from_value, e.to_value, u.full_name, e.created_at
				FROM ticket_event e LEFT JOIN app_user u ON u.id = e.actor_id
				WHERE e.ticket_id = :id ORDER BY e.id
				""")
			.param("id", id)
			.query((rs, n) -> new Event(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
					rs.getTimestamp(6).toInstant()))
			.list();
		UUID requesterId = (UUID) t.get("requester_id");
		List<OtherTicket> others = jdbc.sql("""
				SELECT id, number, subject, status, updated_at FROM ticket
				WHERE requester_id = :requester AND id <> :id ORDER BY updated_at DESC LIMIT 5
				""")
			.param("requester", requesterId)
			.param("id", id)
			.query((rs, n) -> new OtherTicket(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
					rs.getString(4), rs.getTimestamp(5).toInstant()))
			.list();
		List<Ref> mergedFrom = jdbc.sql("SELECT id, number FROM ticket WHERE merged_into_id = :id ORDER BY number")
			.param("id", id)
			.query((rs, n) -> new Ref(rs.getObject(1, UUID.class), rs.getString(2)))
			.list();
		Status status = Status.valueOf((String) t.get("status"));
		UUID assigneeId = (UUID) t.get("assignee_id");
		boolean work = member.can(Permission.WORK_TICKETS) && status != Status.CLOSED;
		boolean assign = work && member.can(Permission.ASSIGN_TICKETS);
		List<String> next = new ArrayList<>();
		if (work) {
			TicketService.NEXT.get(status).forEach(s -> next.add(s.name()));
		}
		return new TicketView(id, (String) t.get("number"), (String) t.get("subject"), (String) t.get("description"),
				status.name(), (String) t.get("priority"), (String) t.get("channel"),
				new Requester(requesterId, (String) t.get("requester_name"), (String) t.get("requester_email"),
						(UUID) t.get("company_id"), (String) t.get("company_name")),
				ref(t, "team_id", "team_name"), ref(t, "assignee_id", "assignee_name"),
				ref(t, "category_id", "category_name"), tickets.tagNames(id), instant(t.get("created_at")),
				instant(t.get("updated_at")), instant(t.get("resolved_at")), instant(t.get("closed_at")),
				(Integer) t.get("version"), events, others, next, work, assign,
				work && assigneeId == null && member.role().staff() && canJoin(member, (UUID) t.get("team_id")),
				work && member.userId().equals(assigneeId), instant(t.get("first_responded_at")),
				ref(t, "merged_into_id", "merged_into_number"), mergedFrom, conversations.conversation(id, false),
				conversations.lastSeq(id), jdbc.sql("SELECT score, comment, created_at FROM satisfaction WHERE ticket_id = :id")
					.param("id", id)
					.query((rs, n) -> new Satisfaction(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant()))
					.optional()
					.orElse(null),
				ref(t, "follow_up_of_id", "follow_up_of_number"),
				jdbc.sql("SELECT id, number FROM ticket WHERE follow_up_of_id = :id ORDER BY created_at")
					.param("id", id)
					.query((rs, n) -> new Ref(rs.getObject(1, UUID.class), rs.getString(2)))
					.list(),
				Boolean.TRUE.equals(t.get("assignee_away")));
	}

	// ---- Changing ----

	@PostMapping("/api/v1/tickets")
	@ResponseStatus(HttpStatus.CREATED)
	TicketView create(CurrentMember member, @Valid @RequestBody CreateRequest body) {
		return get(member, tickets.create(member, body));
	}

	@PatchMapping("/api/v1/tickets/{id}")
	TicketView change(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody ChangeRequest body) {
		tickets.change(member, id, body);
		return get(member, id);
	}

	@PostMapping("/api/v1/tickets/{id}/assignments")
	TicketView assign(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody AssignRequest body) {
		tickets.assign(member, id, body.assigneeId(), body.version());
		return get(member, id);
	}

	// ---- Helpers ----

	/** The queue's conditions, with its parameters added to {@code params}. */
	private static String where(CurrentMember member, String queue, Map<String, Object> params) {
		params.put("org", member.organizationId());
		params.put("me", member.userId());
		String open = " AND t.status IN ('NEW', 'OPEN', 'PENDING', 'ESCALATED')";
		String myTeams = "SELECT team_id FROM team_member WHERE user_id = :me AND organization_id = :org";
		String base = " WHERE t.organization_id = :org";
		return base + switch (queue) {
			case "MINE" -> open + " AND t.assignee_id = :me\n";
			case "UNASSIGNED" -> open + " AND t.assignee_id IS NULL AND (t.team_id IS NULL OR t.team_id IN (" + myTeams
					+ ") OR NOT EXISTS (" + myTeams + "))\n";
			case "MY_TEAMS" -> open + " AND t.team_id IN (" + myTeams + ")\n";
			case "OPEN" -> open + "\n";
			case "AWAY" -> open + """
					 AND EXISTS (SELECT 1 FROM membership m WHERE m.organization_id = t.organization_id
					   AND m.user_id = t.assignee_id AND m.away_since IS NOT NULL)
					""";
			case "AT_RISK" -> open + """
					 AND EXISTS (SELECT 1 FROM sla_timer s WHERE s.ticket_id = t.id AND s.stopped_at IS NULL
					   AND s.warned_at IS NOT NULL)
					""";
			case "DONE" -> " AND t.status IN ('RESOLVED', 'CLOSED')\n";
			case "ALL" -> "\n";
			default -> throw ApiException.badRequest("bad_queue", "Choose a queue from the list.");
		};
	}

	private long count(CurrentMember member, String queue) {
		Map<String, Object> params = new LinkedHashMap<>();
		var spec = jdbc.sql("SELECT count(*) FROM ticket t" + where(member, queue, params));
		for (var e : params.entrySet()) {
			spec = spec.param(e.getKey(), e.getValue());
		}
		return spec.query(Long.class).single();
	}

	/** Agents can take a ticket in a team they are on, or one with no team. */
	private boolean canJoin(CurrentMember member, UUID teamId) {
		return teamId == null || jdbc.sql("SELECT count(*) > 0 FROM team_member WHERE team_id = :team AND user_id = :user")
			.param("team", teamId)
			.param("user", member.userId())
			.query(Boolean.class)
			.single();
	}

	private static Ref ref(java.sql.ResultSet rs, String name) throws java.sql.SQLException {
		UUID id = rs.getObject(name + "_id", UUID.class);
		return id == null ? null : new Ref(id, rs.getString(name));
	}

	private static Ref ref(Map<String, Object> row, String idKey, String nameKey) {
		UUID id = (UUID) row.get(idKey);
		return id == null ? null : new Ref(id, (String) row.get(nameKey));
	}

	private static Instant instant(Object value) {
		return value == null ? null : ((Timestamp) value).toInstant();
	}
}
