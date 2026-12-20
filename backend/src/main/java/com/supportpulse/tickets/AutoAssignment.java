package com.supportpulse.tickets;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.supportpulse.audit.AuditLog;
import com.supportpulse.notifications.NotificationService;
import com.supportpulse.notifications.NotificationService.Kind;

/**
 * A team's assignment rule, applied when an unassigned ticket arrives in the team.
 * <ul>
 * <li>MANUAL: tickets wait in the Unassigned queue.</li>
 * <li>ROUND_ROBIN: each available member in turn.</li>
 * <li>FEWEST_OPEN: the available member with the fewest open tickets; ties go round in turn.</li>
 * </ul>
 * Available means an active admin, team lead or agent in the team who isn't marked away.
 * The team row is locked while choosing, so two tickets arriving at once go to different people.
 */
@Component
public class AutoAssignment {

	public static final List<String> MODES = List.of("MANUAL", "ROUND_ROBIN", "FEWEST_OPEN");

	private record Candidate(UUID userId, String name, long open) {
	}

	private final JdbcClient jdbc;
	private final AuditLog audit;
	private final NotificationService notifications;

	AutoAssignment(JdbcClient jdbc, AuditLog audit, NotificationService notifications) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.notifications = notifications;
	}

	/** Assigns the ticket by its team's rule, if it is open, unassigned and the team has one. Returns who, or null. */
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID assign(UUID ticketId, Instant now) {
		Map<String, Object> t = jdbc.sql("""
				SELECT organization_id, number, subject, status, team_id, assignee_id FROM ticket WHERE id = :id FOR UPDATE
				""").param("id", ticketId).query().singleRow();
		UUID teamId = (UUID) t.get("team_id");
		if (t.get("assignee_id") != null || teamId == null
				|| !List.of("NEW", "OPEN", "PENDING", "ESCALATED").contains(t.get("status"))) {
			return null;
		}
		Map<String, Object> team = jdbc.sql("""
				SELECT assignment_mode, last_assigned_user_id FROM team WHERE id = :id AND archived_at IS NULL FOR UPDATE
				""").param("id", teamId).query().listOfRows().stream().findFirst().orElse(null);
		if (team == null || "MANUAL".equals(team.get("assignment_mode"))) {
			return null;
		}
		UUID org = (UUID) t.get("organization_id");
		List<Candidate> candidates = jdbc.sql("""
				SELECT u.id, u.full_name,
				       (SELECT count(*) FROM ticket k WHERE k.organization_id = :org AND k.assignee_id = u.id
				          AND k.status IN ('NEW', 'OPEN', 'PENDING', 'ESCALATED')) AS open
				FROM team_member tm
				JOIN membership m ON m.user_id = tm.user_id AND m.organization_id = tm.organization_id
				JOIN app_user u ON u.id = tm.user_id
				WHERE tm.team_id = :team AND m.status = 'ACTIVE' AND m.role IN ('ADMIN', 'TEAM_LEAD', 'AGENT')
				  AND m.away_since IS NULL
				ORDER BY u.id
				""").param("org", org).param("team", teamId)
			.query((rs, n) -> new Candidate(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3)))
			.list();
		if (candidates.isEmpty()) {
			return null;
		}
		// Round-robin order: everyone after the last person assigned, then from the start.
		UUID last = (UUID) team.get("last_assigned_user_id");
		int start = 0;
		if (last != null) {
			start = candidates.size();
			for (int i = 0; i < candidates.size(); i++) {
				if (candidates.get(i).userId().compareTo(last) > 0) {
					start = i;
					break;
				}
			}
			start = start % candidates.size();
		}
		List<Candidate> inTurn = new java.util.ArrayList<>(candidates.subList(start, candidates.size()));
		inTurn.addAll(candidates.subList(0, start));
		String mode = (String) team.get("assignment_mode");
		Candidate chosen = mode.equals("FEWEST_OPEN") ? inTurn.stream().min(Comparator.comparingLong(Candidate::open)).orElseThrow()
				: inTurn.get(0);

		Timestamp at = Timestamp.from(now);
		boolean opens = "NEW".equals(t.get("status"));
		jdbc.sql("""
				UPDATE ticket SET assignee_id = :user, status = CASE WHEN status = 'NEW' THEN 'OPEN' ELSE status END,
				       updated_at = :now, version = version + 1
				WHERE id = :id
				""").param("user", chosen.userId()).param("now", at).param("id", ticketId).update();
		jdbc.sql("UPDATE team SET last_assigned_user_id = :user WHERE id = :id")
			.param("user", chosen.userId())
			.param("id", teamId)
			.update();
		event(org, ticketId, "ASSIGNEE", null, chosen.name(), at);
		if (opens) {
			event(org, ticketId, "STATUS", "NEW", "OPEN", at);
		}
		String rule = mode.equals("FEWEST_OPEN") ? "fewest open tickets" : "round robin";
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("number", t.get("number"));
		details.put("to", chosen.name());
		details.put("rule", rule);
		audit.record(org, null, "ticket.assigned", "ticket", ticketId, details);
		notifications.notify(org, List.of(chosen.userId()), null, Kind.ASSIGNED, ticketId,
				"Assigned to you: " + t.get("number"), (String) t.get("subject"), now);
		return chosen.userId();
	}

	private void event(UUID org, UUID ticketId, String kind, String from, String to, Timestamp at) {
		jdbc.sql("""
				INSERT INTO ticket_event (organization_id, ticket_id, actor_id, kind, from_value, to_value, created_at)
				VALUES (:org, :ticket, NULL, :kind, :from, :to, :now)
				""").param("org", org).param("ticket", ticketId).param("kind", kind).param("from", from).param("to", to)
			.param("now", at).update();
	}
}
