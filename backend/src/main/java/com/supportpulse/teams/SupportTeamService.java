package com.supportpulse.teams;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.supportpulse.audit.AuditLog;
import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.Permission;
import com.supportpulse.identity.Role;
import com.supportpulse.shared.ApiException;
import com.supportpulse.shared.Text;
import com.supportpulse.teams.SupportTeamController.Availability;
import com.supportpulse.tickets.AutoAssignment;
import com.supportpulse.teams.SupportTeamController.Person;
import com.supportpulse.teams.SupportTeamController.StaffMember;
import com.supportpulse.teams.SupportTeamController.TeamRequest;
import com.supportpulse.teams.SupportTeamController.TeamView;
import com.supportpulse.teams.SupportTeamController.Teams;

/**
 * Admins create and archive teams. Team leads edit the teams they belong to. Members are active
 * staff who can work tickets; nobody leaves a team while tickets in it are still assigned to them.
 */
@Service
public class SupportTeamService {

	/** Roles that can be on a team and be assigned tickets. */
	public static final String WORKING_ROLES = "('ADMIN', 'TEAM_LEAD', 'AGENT')";

	private final JdbcClient jdbc;
	private final AuditLog audit;

	SupportTeamService(JdbcClient jdbc, AuditLog audit) {
		this.jdbc = jdbc;
		this.audit = audit;
	}

	@Transactional(readOnly = true)
	Teams list(CurrentMember member) {
		member.requireStaff();
		List<UUID> ids = jdbc.sql("""
				SELECT id FROM team WHERE organization_id = :org ORDER BY archived_at IS NOT NULL, lower(name)
				""").param("org", member.organizationId()).query(UUID.class).list();
		return new Teams(ids.stream().map(id -> view(member, id)).toList(), member.can(Permission.MANAGE_SETTINGS));
	}

	@Transactional(readOnly = true)
	TeamView view(CurrentMember member, UUID id) {
		member.requireStaff();
		Map<String, Object> t = team(member, id);
		List<Person> members = jdbc.sql("""
				SELECT u.id, u.full_name, m.role, m.away_since IS NOT NULL FROM team_member tm
				JOIN app_user u ON u.id = tm.user_id
				JOIN membership m ON m.user_id = tm.user_id AND m.organization_id = tm.organization_id
				WHERE tm.team_id = :id ORDER BY lower(u.full_name)
				""")
			.param("id", id)
			.query((rs, n) -> new Person(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBoolean(4)))
			.list();
		long open = jdbc.sql("""
				SELECT count(*) FROM ticket WHERE team_id = :id AND status IN ('NEW', 'OPEN', 'PENDING', 'ESCALATED')
				""").param("id", id).query(Long.class).single();
		return new TeamView(id, (String) t.get("name"), (String) t.get("description"), t.get("archived_at") != null,
				members, open, canEdit(member, id), (String) t.get("assignment_mode"));
	}

	@Transactional
	UUID create(CurrentMember member, TeamRequest body) {
		member.require(Permission.MANAGE_SETTINGS);
		UUID id = UUID.randomUUID();
		Instant now = Instant.now();
		try {
			jdbc.sql("""
					INSERT INTO team (id, organization_id, name, description, created_at, updated_at)
					VALUES (:id, :org, :name, :description, :now, :now)
					""")
				.param("id", id)
				.param("org", member.organizationId())
				.param("name", body.name().strip())
				.param("description", Text.clean(body.description()))
				.param("now", Timestamp.from(now))
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw nameTaken();
		}
		audit.record(member.organizationId(), member.userId(), "team.created", "team", id, Map.of("name", body.name().strip()));
		return id;
	}

	@Transactional
	void update(CurrentMember member, UUID id, TeamRequest body) {
		requireEdit(member, id);
		Map<String, Object> before = team(member, id);
		try {
			jdbc.sql("UPDATE team SET name = :name, description = :description, updated_at = now() WHERE id = :id")
				.param("name", body.name().strip())
				.param("description", Text.clean(body.description()))
				.param("id", id)
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw nameTaken();
		}
		if (!before.get("name").equals(body.name().strip())) {
			audit.record(member.organizationId(), member.userId(), "team.renamed", "team", id,
					Map.of("from", before.get("name"), "to", body.name().strip()));
		}
	}

	/** Replaces the team's members. Everyone must be active staff who can work tickets. */
	@Transactional
	void setMembers(CurrentMember member, UUID id, List<UUID> userIds) {
		requireEdit(member, id);
		Map<String, Object> t = team(member, id);
		Set<UUID> wanted = new LinkedHashSet<>(userIds);
		Map<UUID, String> names = new HashMap<>();
		if (!wanted.isEmpty()) {
			jdbc.sql("""
					SELECT u.id, u.full_name FROM membership m JOIN app_user u ON u.id = m.user_id
					WHERE m.organization_id = :org AND m.user_id IN (:ids) AND m.status = 'ACTIVE' AND m.role IN """
					+ WORKING_ROLES)
				.param("org", member.organizationId())
				.param("ids", wanted)
				.query((rs, n) -> names.put(rs.getObject(1, UUID.class), rs.getString(2)))
				.list();
			if (names.size() != wanted.size()) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "not_staff", "userIds",
						"Choose active admins, team leads or agents. Analysts and customers can't join a team.");
			}
		}
		Map<UUID, String> current = new LinkedHashMap<>();
		jdbc.sql("""
				SELECT u.id, u.full_name FROM team_member tm JOIN app_user u ON u.id = tm.user_id WHERE tm.team_id = :id
				""").param("id", id).query((rs, n) -> current.put(rs.getObject(1, UUID.class), rs.getString(2))).list();
		List<String> added = new ArrayList<>();
		List<String> removed = new ArrayList<>();
		for (var leaving : current.entrySet()) {
			if (wanted.contains(leaving.getKey())) {
				continue;
			}
			long assigned = jdbc.sql("""
					SELECT count(*) FROM ticket WHERE team_id = :team AND assignee_id = :user
					  AND status IN ('NEW', 'OPEN', 'PENDING', 'ESCALATED')
					""").param("team", id).param("user", leaving.getKey()).query(Long.class).single();
			if (assigned > 0) {
				throw ApiException.conflict("has_open_tickets", leaving.getValue() + " still has " + assigned + " open "
						+ (assigned == 1 ? "ticket" : "tickets") + " in this team. Reassign them first.");
			}
			jdbc.sql("DELETE FROM team_member WHERE team_id = :team AND user_id = :user")
				.param("team", id)
				.param("user", leaving.getKey())
				.update();
			removed.add(leaving.getValue());
		}
		for (UUID user : wanted) {
			if (current.containsKey(user)) {
				continue;
			}
			jdbc.sql("""
					INSERT INTO team_member (organization_id, team_id, user_id, added_at) VALUES (:org, :team, :user, now())
					""").param("org", member.organizationId()).param("team", id).param("user", user).update();
			added.add(names.get(user));
		}
		if (!added.isEmpty() || !removed.isEmpty()) {
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("team", t.get("name"));
			details.put("added", added);
			details.put("removed", removed);
			audit.record(member.organizationId(), member.userId(), "team.members_changed", "team", id, details);
		}
	}

	@Transactional
	void archive(CurrentMember member, UUID id, boolean archive) {
		member.require(Permission.MANAGE_SETTINGS);
		Map<String, Object> t = team(member, id);
		if ((t.get("archived_at") != null) == archive) {
			return;
		}
		if (archive) {
			long open = jdbc.sql("""
					SELECT count(*) FROM ticket WHERE team_id = :id AND status IN ('NEW', 'OPEN', 'PENDING', 'ESCALATED')
					""").param("id", id).query(Long.class).single();
			if (open > 0) {
				throw ApiException.conflict("has_open_tickets",
						"This team still has " + open + " open tickets. Move them to another team first.");
			}
		}
		jdbc.sql("UPDATE team SET archived_at = " + (archive ? "now()" : "NULL") + ", updated_at = now() WHERE id = :id")
			.param("id", id)
			.update();
		audit.record(member.organizationId(), member.userId(), archive ? "team.archived" : "team.restored", "team", id,
				Map.of("name", t.get("name")));
	}

	@Transactional(readOnly = true)
	List<StaffMember> staff(CurrentMember member) {
		member.requireStaff();
		Map<UUID, List<UUID>> teams = new HashMap<>();
		jdbc.sql("""
				SELECT tm.user_id, tm.team_id FROM team_member tm JOIN team t ON t.id = tm.team_id
				WHERE tm.organization_id = :org AND t.archived_at IS NULL
				""")
			.param("org", member.organizationId())
			.query((rs, n) -> teams.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
				.add(rs.getObject(2, UUID.class)))
			.list();
		return jdbc.sql("""
				SELECT u.id, u.full_name, u.email, m.role, m.away_since IS NOT NULL,
				       (SELECT count(*) FROM ticket k WHERE k.organization_id = m.organization_id AND k.assignee_id = u.id
				          AND k.status IN ('NEW', 'OPEN', 'PENDING', 'ESCALATED'))
				FROM membership m JOIN app_user u ON u.id = m.user_id
				WHERE m.organization_id = :org AND m.status = 'ACTIVE' AND m.role IN """ + WORKING_ROLES + """
				 ORDER BY lower(u.full_name)
				""")
			.param("org", member.organizationId())
			.query((rs, n) -> {
				UUID id = rs.getObject(1, UUID.class);
				return new StaffMember(id, rs.getString(2), rs.getString(3), rs.getString(4),
						teams.getOrDefault(id, List.of()), rs.getBoolean(5), rs.getLong(6));
			})
			.list();
	}

	@Transactional
	void setAssignment(CurrentMember member, UUID id, String mode) {
		requireEdit(member, id);
		if (!AutoAssignment.MODES.contains(mode)) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_mode", "mode", "Choose how tickets are given out.");
		}
		Map<String, Object> t = team(member, id);
		if (mode.equals(t.get("assignment_mode"))) {
			return;
		}
		jdbc.sql("UPDATE team SET assignment_mode = :mode, updated_at = now() WHERE id = :id")
			.param("mode", mode)
			.param("id", id)
			.update();
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("team", t.get("name"));
		details.put("from", t.get("assignment_mode"));
		details.put("to", mode);
		audit.record(member.organizationId(), member.userId(), "team.assignment_changed", "team", id, details);
	}

	@Transactional(readOnly = true)
	Availability availability(CurrentMember member, UUID userId) {
		member.requireStaff();
		return jdbc.sql("SELECT away_since FROM membership WHERE organization_id = :org AND user_id = :user")
			.param("org", member.organizationId())
			.param("user", userId)
			.query((rs, n) -> {
				Timestamp away = rs.getTimestamp(1);
				return new Availability(userId, away != null, away == null ? null : away.toInstant());
			})
			.optional()
			.orElseThrow(() -> ApiException.notFound("Person"));
	}

	/**
	 * Marks someone away or back. Anyone who works tickets sets their own; team leads and admins
	 * set anyone's who works tickets.
	 */
	@Transactional
	void setAvailability(CurrentMember member, UUID userId, boolean away) {
		member.require(Permission.WORK_TICKETS);
		boolean self = member.userId().equals(userId);
		if (!self && !member.can(Permission.ASSIGN_TICKETS)) {
			throw ApiException.forbidden();
		}
		Map<String, Object> m = jdbc.sql("""
				SELECT u.full_name, m.away_since FROM membership m JOIN app_user u ON u.id = m.user_id
				WHERE m.organization_id = :org AND m.user_id = :user AND m.status = 'ACTIVE' AND m.role IN """ + WORKING_ROLES + """
				""").param("org", member.organizationId()).param("user", userId).query().listOfRows().stream().findFirst()
			.orElseThrow(() -> ApiException.notFound("Person"));
		if ((m.get("away_since") != null) == away) {
			return;
		}
		jdbc.sql("UPDATE membership SET away_since = " + (away ? "now()" : "NULL")
				+ ", updated_at = now() WHERE organization_id = :org AND user_id = :user")
			.param("org", member.organizationId())
			.param("user", userId)
			.update();
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("member", m.get("full_name"));
		details.put("away", away);
		audit.record(member.organizationId(), member.userId(), "member.availability_changed", "membership", userId,
				details);
	}

	/** Admins edit any team; team leads edit the teams they are on. */
	boolean canEdit(CurrentMember member, UUID teamId) {
		if (member.role() == Role.ADMIN) {
			return true;
		}
		return member.can(Permission.MANAGE_SUPPORT_SETUP) && jdbc.sql("""
				SELECT count(*) > 0 FROM team_member WHERE team_id = :team AND user_id = :user
				""").param("team", teamId).param("user", member.userId()).query(Boolean.class).single();
	}

	private void requireEdit(CurrentMember member, UUID id) {
		team(member, id);
		if (!canEdit(member, id)) {
			throw ApiException.forbidden();
		}
	}

	private Map<String, Object> team(CurrentMember member, UUID id) {
		return jdbc.sql("SELECT * FROM team WHERE id = :id AND organization_id = :org")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Team"));
	}

	private static ApiException nameTaken() {
		return ApiException.field(HttpStatus.CONFLICT, "team_exists", "name", "There is already a team with this name.");
	}
}
