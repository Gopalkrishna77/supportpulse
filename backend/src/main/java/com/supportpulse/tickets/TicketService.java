package com.supportpulse.tickets;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.supportpulse.audit.AuditLog;
import com.supportpulse.customers.CustomerService;
import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.Permission;
import com.supportpulse.notifications.NotificationService;
import com.supportpulse.notifications.NotificationService.Kind;
import com.supportpulse.shared.ApiException;
import com.supportpulse.sla.SlaService;
import com.supportpulse.teams.SupportTeamService;
import com.supportpulse.tickets.TicketController.ChangeRequest;
import com.supportpulse.tickets.TicketController.CreateRequest;

/**
 * Tickets from creation to closing. Every change checks the ticket's version, so two people
 * editing at once can't overwrite each other, and is written to the ticket's permanent history.
 * Assignment and escalation also go to the audit log.
 */
@Service
public class TicketService {

	public enum Status {
		NEW, OPEN, PENDING, ESCALATED, RESOLVED, CLOSED;

		boolean open() {
			return this != RESOLVED && this != CLOSED;
		}
	}

	/** Where a ticket may go next. Closed tickets go nowhere; customers' replies reopen resolved ones. */
	static final Map<Status, Set<Status>> NEXT = Map.of(
			Status.NEW, EnumSet.of(Status.OPEN, Status.PENDING, Status.ESCALATED, Status.RESOLVED),
			Status.OPEN, EnumSet.of(Status.PENDING, Status.ESCALATED, Status.RESOLVED),
			Status.PENDING, EnumSet.of(Status.OPEN, Status.ESCALATED, Status.RESOLVED),
			Status.ESCALATED, EnumSet.of(Status.OPEN, Status.PENDING, Status.RESOLVED),
			Status.RESOLVED, EnumSet.of(Status.OPEN, Status.CLOSED),
			Status.CLOSED, EnumSet.noneOf(Status.class));

	static final Set<String> PRIORITIES = Set.of("LOW", "NORMAL", "HIGH", "URGENT");

	/** Resolved tickets close themselves after this long without a reply. */
	static final Duration AUTO_CLOSE_AFTER = Duration.ofDays(5);

	static final int MAX_TAGS = 10;

	record Locked(UUID id, String number, Status status, String priority, UUID categoryId, UUID teamId,
			UUID assigneeId, int version) {
	}

	private final JdbcClient jdbc;
	private final AuditLog audit;
	private final CustomerService customers;
	private final SlaService sla;
	private final NotificationService notifications;
	private final AutoAssignment autoAssignment;

	TicketService(JdbcClient jdbc, AuditLog audit, CustomerService customers, SlaService sla,
			NotificationService notifications, AutoAssignment autoAssignment) {
		this.autoAssignment = autoAssignment;
		this.jdbc = jdbc;
		this.audit = audit;
		this.customers = customers;
		this.sla = sla;
		this.notifications = notifications;
	}

	// ---- Creating ----

	@Transactional
	UUID create(CurrentMember member, CreateRequest body) {
		return create(member, body, Instant.now());
	}

	/** {@code now} is the current time, except when the demo builds past tickets. */
	@Transactional
	UUID create(CurrentMember member, CreateRequest body, Instant now) {
		member.require(Permission.WORK_TICKETS);
		UUID existing = jdbc.sql("SELECT id FROM ticket WHERE organization_id = :org AND idempotency_key = :key")
			.param("org", member.organizationId())
			.param("key", body.idempotencyKey())
			.query(UUID.class)
			.optional()
			.orElse(null);
		if (existing != null) {
			return existing;
		}
		UUID requester = requester(member, body);
		UUID company = jdbc.sql("SELECT company_id FROM contact WHERE id = :id")
			.param("id", requester)
			.query(UUID.class)
			.optional()
			.orElse(null);
		String priority = body.priority() == null ? "NORMAL" : priority(body.priority());
		UUID category = body.categoryId() == null ? null : category(member, body.categoryId());
		UUID team = body.teamId() != null ? team(member, body.teamId(), "teamId")
				: category == null ? null : jdbc.sql("""
						SELECT c.team_id FROM ticket_category c JOIN team t ON t.id = c.team_id
						WHERE c.id = :id AND t.archived_at IS NULL
						""").param("id", category).query(UUID.class).optional().orElse(null);
		if (body.assigneeId() != null) {
			if (!member.can(Permission.ASSIGN_TICKETS) && !body.assigneeId().equals(member.userId())) {
				throw ApiException.field(HttpStatus.FORBIDDEN, "cannot_assign", "assigneeId",
						"Agents can take a ticket themselves; a team lead assigns it to someone else.");
			}
			checkAssignee(member, body.assigneeId(), team);
		}
		Status status = body.assigneeId() == null ? Status.NEW : Status.OPEN;

		String prefix = jdbc.sql("SELECT ticket_prefix FROM organization WHERE id = :org")
			.param("org", member.organizationId())
			.query(String.class)
			.single();
		int sequence = jdbc.sql("""
				INSERT INTO ticket_sequence (organization_id, next_value) VALUES (:org, 1002)
				ON CONFLICT (organization_id) DO UPDATE SET next_value = ticket_sequence.next_value + 1
				RETURNING next_value - 1
				""").param("org", member.organizationId()).query(Integer.class).single();
		String number = prefix + sequence;
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO ticket (id, organization_id, number, subject, description, status, priority, channel,
				                    requester_id, company_id, category_id, team_id, assignee_id, idempotency_key,
				                    created_by, created_at, updated_at)
				VALUES (:id, :org, :number, :subject, :description, :status, :priority, 'AGENT', :requester, :company,
				        :category, :team, :assignee, :key, :user, :now, :now)
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.param("number", number)
			.param("subject", body.subject().strip())
			.param("description", body.description().strip())
			.param("status", status.name())
			.param("priority", priority)
			.param("requester", requester)
			.param("company", company)
			.param("category", category)
			.param("team", team)
			.param("assignee", body.assigneeId())
			.param("key", body.idempotencyKey())
			.param("user", member.userId())
			.param("now", Timestamp.from(now))
			.update();
		event(member, id, member.userId(), "CREATED", null, "AGENT", now);
		sla.start(member.organizationId(), id, priority, now);
		List<String> tags = body.tags() == null ? List.of() : setTags(member, id, body.tags());
		if (!tags.isEmpty()) {
			event(member, id, member.userId(), "TAGS", null, String.join(", ", tags), now);
		}
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("number", number);
		details.put("subject", body.subject().strip());
		audit.record(member.organizationId(), member.userId(), "ticket.created", "ticket", id, details);
		if (body.assigneeId() != null) {
			String name = name(body.assigneeId());
			event(member, id, member.userId(), "ASSIGNEE", null, name, now);
			audit.record(member.organizationId(), member.userId(), "ticket.assigned", "ticket", id,
					Map.of("number", number, "to", name));
			notifications.notify(member.organizationId(), List.of(body.assigneeId()), member.userId(), Kind.ASSIGNED, id,
					"Assigned to you: " + number, body.subject().strip(), now);
		}
		else {
			autoAssignment.assign(id, now);
		}
		return id;
	}

	/**
	 * A request a customer raised in the portal. Their own contact is the requester; the category,
	 * if they chose one, sends it to its team. Returns the ticket, or the one already made with
	 * this key.
	 */
	@Transactional
	public UUID createForCustomer(UUID organizationId, UUID contactId, UUID userId, String subject, String description,
			UUID categoryId, String key, Instant now) {
		UUID existing = byKey(organizationId, key);
		if (existing != null) {
			return existing;
		}
		UUID team = null;
		if (categoryId != null) {
			Map<String, Object> category = jdbc.sql("""
					SELECT c.id, t.id AS team FROM ticket_category c LEFT JOIN team t ON t.id = c.team_id AND t.archived_at IS NULL
					WHERE c.id = :id AND c.organization_id = :org AND c.archived_at IS NULL
					""").param("id", categoryId).param("org", organizationId).query().listOfRows().stream().findFirst()
				.orElseThrow(() -> ApiException.field(HttpStatus.BAD_REQUEST, "unknown_category", "categoryId",
						"Choose a topic from the list."));
			team = (UUID) category.get("team");
		}
		return insertFromCustomer(organizationId, contactId, userId, subject, description, categoryId, team, "PORTAL",
				null, key, now);
	}

	/**
	 * A ticket from an email: from the contact who sent it, to the organisation's team for new
	 * email ({@code teamId}, may be empty). {@code followUpOf} is the closed ticket it answers, if any.
	 */
	@Transactional
	public UUID createFromEmail(UUID organizationId, UUID contactId, String subject, String description, UUID teamId,
			UUID followUpOf, String key, Instant now) {
		UUID existing = byKey(organizationId, key);
		if (existing != null) {
			return existing;
		}
		return insertFromCustomer(organizationId, contactId, null, subject, description, null, teamId, "EMAIL",
				followUpOf, key, now);
	}

	private UUID byKey(UUID organizationId, String key) {
		return jdbc.sql("SELECT id FROM ticket WHERE organization_id = :org AND idempotency_key = :key")
			.param("org", organizationId)
			.param("key", key)
			.query(UUID.class)
			.optional()
			.orElse(null);
	}

	private UUID insertFromCustomer(UUID organizationId, UUID contactId, UUID userId, String subject, String description,
			UUID categoryId, UUID team, String channel, UUID followUpOf, String key, Instant now) {
		UUID company = jdbc.sql("SELECT company_id FROM contact WHERE id = :id").param("id", contactId)
			.query(UUID.class).optional().orElse(null);
		String prefix = jdbc.sql("SELECT ticket_prefix FROM organization WHERE id = :org")
			.param("org", organizationId)
			.query(String.class)
			.single();
		int sequence = jdbc.sql("""
				INSERT INTO ticket_sequence (organization_id, next_value) VALUES (:org, 1002)
				ON CONFLICT (organization_id) DO UPDATE SET next_value = ticket_sequence.next_value + 1
				RETURNING next_value - 1
				""").param("org", organizationId).query(Integer.class).single();
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO ticket (id, organization_id, number, subject, description, status, priority, channel,
				                    requester_id, company_id, category_id, team_id, idempotency_key, created_by, created_at,
				                    updated_at, follow_up_of_id)
				VALUES (:id, :org, :number, :subject, :description, 'NEW', 'NORMAL', :channel, :requester, :company,
				        :category, :team, :key, :user, :now, :now, :followUp)
				""")
			.param("id", id)
			.param("org", organizationId)
			.param("number", prefix + sequence)
			.param("subject", subject.strip())
			.param("description", description.strip())
			.param("channel", channel)
			.param("requester", contactId)
			.param("company", company)
			.param("category", categoryId)
			.param("team", team)
			.param("key", key)
			.param("user", userId)
			.param("now", Timestamp.from(now))
			.param("followUp", followUpOf)
			.update();
		jdbc.sql("""
				INSERT INTO ticket_event (organization_id, ticket_id, actor_id, kind, from_value, to_value, created_at)
				VALUES (:org, :ticket, :actor, 'CREATED', NULL, :channel, :now)
				""").param("org", organizationId).param("ticket", id).param("actor", userId).param("channel", channel)
			.param("now", Timestamp.from(now)).update();
		sla.start(organizationId, id, "NORMAL", now);
		autoAssignment.assign(id, now);
		return id;
	}

	// ---- Changing ----

	/** Changes any of status, priority, category, team, tags and subject. Unset fields stay as they are. */
	@Transactional
	void change(CurrentMember member, UUID id, ChangeRequest body) {
		change(member, id, body, Instant.now());
	}

	@Transactional
	void change(CurrentMember member, UUID id, ChangeRequest body, Instant now) {
		member.require(Permission.WORK_TICKETS);
		Locked t = lock(member, id, body.version());
		Map<String, Object> set = new LinkedHashMap<>();

		if (body.subject() != null) {
			String subject = body.subject().strip();
			String before = jdbc.sql("SELECT subject FROM ticket WHERE id = :id").param("id", id).query(String.class).single();
			if (!subject.equals(before)) {
				set.put("subject", subject);
				event(member, id, member.userId(), "SUBJECT", cut(before), cut(subject), now);
			}
		}
		if (body.priority() != null && !priority(body.priority()).equals(t.priority())) {
			set.put("priority", body.priority());
			event(member, id, member.userId(), "PRIORITY", t.priority(), body.priority(), now);
			sla.priorityChanged(member.organizationId(), id, body.priority());
		}
		if (body.categoryId() != null && !body.categoryId().equals(t.categoryId())) {
			category(member, body.categoryId());
			set.put("category_id", body.categoryId());
			event(member, id, member.userId(), "CATEGORY", categoryName(t.categoryId()), categoryName(body.categoryId()), now);
		}
		if (body.teamId() != null && !body.teamId().equals(t.teamId())) {
			team(member, body.teamId(), "teamId");
			if (t.assigneeId() != null && !inTeam(t.assigneeId(), body.teamId())) {
				throw ApiException.field(HttpStatus.CONFLICT, "assignee_not_in_team", "teamId", name(t.assigneeId())
						+ " isn't in that team. Hand the ticket back or reassign it before moving it.");
			}
			set.put("team_id", body.teamId());
			event(member, id, member.userId(), "TEAM", teamName(t.teamId()), teamName(body.teamId()), now);
		}
		if (body.status() != null) {
			Status next = status(body.status());
			if (next != t.status()) {
				if (!NEXT.get(t.status()).contains(next)) {
					throw ApiException.field(HttpStatus.CONFLICT, "bad_status", "status",
							"A ticket can't go from " + label(t.status()) + " to " + label(next) + ".");
				}
				set.put("status", next.name());
				if (next == Status.RESOLVED) {
					set.put("resolved_at", Timestamp.from(now));
				}
				else if (next == Status.CLOSED) {
					set.put("closed_at", Timestamp.from(now));
				}
				else if (t.status() == Status.RESOLVED) {
					set.put("resolved_at", null);
				}
				event(member, id, member.userId(), "STATUS", t.status().name(), next.name(), now);
				sla.statusChanged(id, t.status().name(), next.name(), now);
				if (next == Status.ESCALATED) {
					audit.record(member.organizationId(), member.userId(), "ticket.escalated", "ticket", id,
							Map.of("number", t.number()));
				}
			}
		}
		if (body.tags() != null) {
			List<String> before = tagNames(id);
			jdbc.sql("DELETE FROM ticket_tag WHERE ticket_id = :id").param("id", id).update();
			List<String> after = setTags(member, id, body.tags());
			if (!before.equals(after)) {
				event(member, id, member.userId(), "TAGS", cut(String.join(", ", before)), cut(String.join(", ", after)), now);
				set.put("updated_at", Timestamp.from(now));
			}
		}
		if (!set.isEmpty()) {
			save(id, set, now);
		}
		if (set.containsKey("team_id") && t.assigneeId() == null) {
			autoAssignment.assign(id, now);
		}
	}

	/**
	 * Assigns the ticket, or clears the assignee with {@code null}. Team leads and admins assign
	 * anyone in the ticket's team; agents may only take an unassigned ticket or hand back their own.
	 */
	@Transactional
	void assign(CurrentMember member, UUID id, UUID assigneeId, int version) {
		assign(member, id, assigneeId, version, Instant.now());
	}

	@Transactional
	void assign(CurrentMember member, UUID id, UUID assigneeId, int version, Instant now) {
		member.require(Permission.WORK_TICKETS);
		Locked t = lock(member, id, version);
		if (Objects.equals(t.assigneeId(), assigneeId)) {
			return;
		}
		if (!member.can(Permission.ASSIGN_TICKETS)) {
			boolean take = t.assigneeId() == null && member.userId().equals(assigneeId);
			boolean handBack = assigneeId == null && member.userId().equals(t.assigneeId());
			if (!take && !handBack) {
				throw ApiException.field(HttpStatus.FORBIDDEN, "cannot_assign", "assigneeId",
						"Agents can take an unassigned ticket or hand back their own; a team lead assigns it to someone else.");
			}
		}
		if (assigneeId != null) {
			checkAssignee(member, assigneeId, t.teamId());
		}
		Map<String, Object> set = new LinkedHashMap<>();
		set.put("assignee_id", assigneeId);
		String from = t.assigneeId() == null ? null : name(t.assigneeId());
		String to = assigneeId == null ? null : name(assigneeId);
		event(member, id, member.userId(), "ASSIGNEE", from, to, now);
		if (assigneeId != null && t.status() == Status.NEW) {
			set.put("status", Status.OPEN.name());
			event(member, id, member.userId(), "STATUS", Status.NEW.name(), Status.OPEN.name(), now);
		}
		save(id, set, now);
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("number", t.number());
		if (from != null) {
			details.put("from", from);
		}
		if (to != null) {
			details.put("to", to);
		}
		audit.record(member.organizationId(), member.userId(), to == null ? "ticket.unassigned" : "ticket.assigned",
				"ticket", id, details);
		if (assigneeId != null) {
			String subject = jdbc.sql("SELECT subject FROM ticket WHERE id = :id").param("id", id).query(String.class).single();
			notifications.notify(member.organizationId(), List.of(assigneeId), member.userId(), Kind.ASSIGNED, id,
					"Assigned to you: " + t.number(), subject, now);
		}
	}

	// ---- Closing on its own ----

	/** Closes tickets that have stayed resolved for 5 days. Returns how many. */
	@Transactional
	public int closeStaleResolved() {
		Instant now = Instant.now();
		List<Map<String, Object>> stale = jdbc.sql("""
				SELECT id, organization_id FROM ticket WHERE status = 'RESOLVED' AND resolved_at < :cutoff
				ORDER BY resolved_at LIMIT 500 FOR UPDATE SKIP LOCKED
				""").param("cutoff", Timestamp.from(now.minus(AUTO_CLOSE_AFTER))).query().listOfRows();
		for (Map<String, Object> row : stale) {
			UUID id = (UUID) row.get("id");
			jdbc.sql("""
					UPDATE ticket SET status = 'CLOSED', closed_at = :now, updated_at = :now, version = version + 1 WHERE id = :id
					""").param("now", Timestamp.from(now)).param("id", id).update();
			jdbc.sql("""
					INSERT INTO ticket_event (organization_id, ticket_id, actor_id, kind, from_value, to_value, created_at)
					VALUES (:org, :ticket, NULL, 'STATUS', 'RESOLVED', 'CLOSED', :now)
					""").param("org", row.get("organization_id")).param("ticket", id).param("now", Timestamp.from(now)).update();
		}
		return stale.size();
	}

	// ---- Shared ----

	/** Locks the ticket for a new message: no version needed, since two replies can both be kept. */
	Locked lockForMessage(CurrentMember member, UUID id) {
		return lock(member, id, null, false);
	}

	Locked lock(CurrentMember member, UUID id, Integer version) {
		return lock(member, id, version, true);
	}

	private Locked lock(CurrentMember member, UUID id, Integer version, boolean checkVersion) {
		Locked t = jdbc.sql("""
				SELECT id, number, status, priority, category_id, team_id, assignee_id, version FROM ticket
				WHERE id = :id AND organization_id = :org FOR UPDATE
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query((rs, n) -> new Locked(rs.getObject(1, UUID.class), rs.getString(2), Status.valueOf(rs.getString(3)),
					rs.getString(4), rs.getObject(5, UUID.class), rs.getObject(6, UUID.class), rs.getObject(7, UUID.class),
					rs.getInt(8)))
			.optional()
			.orElseThrow(() -> ApiException.notFound("Ticket"));
		if (t.status() == Status.CLOSED) {
			throw ApiException.conflict("closed", "This ticket is closed and can't be changed. A reply from the customer starts a new one.");
		}
		if (checkVersion && (version == null || version != t.version())) {
			throw ApiException.conflict("stale", "Someone else changed this ticket a moment ago. Reload to see their change.");
		}
		return t;
	}

	/** {@code set} keys are our own column names, never user input. */
	void save(UUID id, Map<String, Object> set, Instant now) {
		set.putIfAbsent("updated_at", Timestamp.from(now));
		StringBuilder sql = new StringBuilder("UPDATE ticket SET version = version + 1");
		set.keySet().forEach(k -> sql.append(", ").append(k).append(" = :").append(k));
		sql.append(" WHERE id = :id");
		var spec = jdbc.sql(sql.toString()).param("id", id);
		for (var e : set.entrySet()) {
			spec = spec.param(e.getKey(), e.getValue());
		}
		spec.update();
	}

	private UUID requester(CurrentMember member, CreateRequest body) {
		if (body.requesterId() != null) {
			boolean ok = jdbc.sql("""
					SELECT count(*) > 0 FROM contact WHERE id = :id AND organization_id = :org AND archived_at IS NULL
					""").param("id", body.requesterId()).param("org", member.organizationId()).query(Boolean.class).single();
			if (!ok) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "unknown_contact", "requesterId",
						"Choose who is asking from the list.");
			}
			return body.requesterId();
		}
		if (body.requesterEmail() == null || body.requesterEmail().isBlank() || body.requesterName() == null
				|| body.requesterName().isBlank()) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "requester_required", "requesterEmail",
					"Choose a contact, or enter the name and email address of who is asking.");
		}
		return customers.findOrCreateContact(member, body.requesterName(), body.requesterEmail());
	}

	private void checkAssignee(CurrentMember member, UUID assigneeId, UUID teamId) {
		boolean staff = jdbc.sql("""
				SELECT count(*) > 0 FROM membership WHERE organization_id = :org AND user_id = :user AND status = 'ACTIVE'
				  AND role IN """ + SupportTeamService.WORKING_ROLES)
			.param("org", member.organizationId())
			.param("user", assigneeId)
			.query(Boolean.class)
			.single();
		if (!staff) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "not_staff", "assigneeId",
					"Choose an active admin, team lead or agent.");
		}
		if (teamId != null && !inTeam(assigneeId, teamId)) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "not_in_team", "assigneeId",
					name(assigneeId) + " isn't in " + teamName(teamId) + ". Add them to the team or move the ticket first.");
		}
	}

	private boolean inTeam(UUID userId, UUID teamId) {
		return jdbc.sql("SELECT count(*) > 0 FROM team_member WHERE team_id = :team AND user_id = :user")
			.param("team", teamId)
			.param("user", userId)
			.query(Boolean.class)
			.single();
	}

	/** Saves the tags, creating any new ones. Returns the names, sorted. */
	private List<String> setTags(CurrentMember member, UUID ticketId, List<String> raw) {
		Set<String> names = new LinkedHashSet<>();
		for (String r : raw) {
			if (r == null || r.isBlank()) {
				continue;
			}
			names.add(tagName(r));
		}
		if (names.size() > MAX_TAGS) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "too_many_tags", "tags", "Use " + MAX_TAGS + " tags or fewer.");
		}
		for (String name : names) {
			jdbc.sql("""
					INSERT INTO tag (id, organization_id, name) VALUES (:id, :org, :name)
					ON CONFLICT (organization_id, name) DO NOTHING
					""").param("id", UUID.randomUUID()).param("org", member.organizationId()).param("name", name).update();
			jdbc.sql("""
					INSERT INTO ticket_tag (organization_id, ticket_id, tag_id)
					SELECT :org, :ticket, id FROM tag WHERE organization_id = :org AND name = :name
					""").param("org", member.organizationId()).param("ticket", ticketId).param("name", name).update();
		}
		return names.stream().sorted().toList();
	}

	/** "Billing Issue" becomes "billing-issue". */
	static String tagName(String raw) {
		String name = raw.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", "-");
		if (!name.matches("[a-z0-9][a-z0-9-]{0,29}")) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_tag", "tags",
					"Tags use letters, digits and dashes, up to 30 characters: \"" + raw.strip() + "\" doesn't.");
		}
		return name;
	}

	List<String> tagNames(UUID ticketId) {
		return jdbc.sql("""
				SELECT g.name FROM ticket_tag tt JOIN tag g ON g.id = tt.tag_id WHERE tt.ticket_id = :id ORDER BY g.name
				""").param("id", ticketId).query(String.class).list();
	}

	void event(CurrentMember member, UUID ticketId, UUID actor, String kind, String from, String to, Instant at) {
		jdbc.sql("""
				INSERT INTO ticket_event (organization_id, ticket_id, actor_id, kind, from_value, to_value, created_at)
				VALUES (:org, :ticket, :actor, :kind, :from, :to, :at)
				""")
			.param("org", member.organizationId())
			.param("ticket", ticketId)
			.param("actor", actor)
			.param("kind", kind)
			.param("from", from)
			.param("to", to)
			.param("at", Timestamp.from(at))
			.update();
	}

	private UUID category(CurrentMember member, UUID id) {
		boolean ok = jdbc.sql("""
				SELECT count(*) > 0 FROM ticket_category WHERE id = :id AND organization_id = :org AND archived_at IS NULL
				""").param("id", id).param("org", member.organizationId()).query(Boolean.class).single();
		if (!ok) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "unknown_category", "categoryId",
					"Choose a category from the list.");
		}
		return id;
	}

	private UUID team(CurrentMember member, UUID id, String field) {
		boolean ok = jdbc.sql("""
				SELECT count(*) > 0 FROM team WHERE id = :id AND organization_id = :org AND archived_at IS NULL
				""").param("id", id).param("org", member.organizationId()).query(Boolean.class).single();
		if (!ok) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "unknown_team", field, "Choose a team from the list.");
		}
		return id;
	}

	String name(UUID userId) {
		return jdbc.sql("SELECT full_name FROM app_user WHERE id = :id").param("id", userId).query(String.class).single();
	}

	private String teamName(UUID teamId) {
		return teamId == null ? null
				: jdbc.sql("SELECT name FROM team WHERE id = :id").param("id", teamId).query(String.class).single();
	}

	private String categoryName(UUID categoryId) {
		return categoryId == null ? null
				: jdbc.sql("SELECT name FROM ticket_category WHERE id = :id").param("id", categoryId).query(String.class).single();
	}

	private static String priority(String value) {
		if (!PRIORITIES.contains(value)) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_priority", "priority", "Choose a priority from the list.");
		}
		return value;
	}

	private static Status status(String value) {
		try {
			return Status.valueOf(value);
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_status", "status", "Choose a status from the list.");
		}
	}

	static String label(Status status) {
		return switch (status) {
			case NEW -> "New";
			case OPEN -> "Open";
			case PENDING -> "Pending";
			case ESCALATED -> "Escalated";
			case RESOLVED -> "Resolved";
			case CLOSED -> "Closed";
		};
	}

	private static String cut(String value) {
		return value == null || value.length() <= 200 ? value : value.substring(0, 199) + "…";
	}

	static List<String> openStatuses() {
		List<String> out = new ArrayList<>();
		for (Status s : Status.values()) {
			if (s.open()) {
				out.add(s.name());
			}
		}
		return out;
	}
}
