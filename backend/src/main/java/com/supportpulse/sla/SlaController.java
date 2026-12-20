package com.supportpulse.sla;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
import com.supportpulse.sla.SlaService.TimerView;

/** The SLA policy (targets per priority), escalation rules, and a ticket's timers. */
@RestController
class SlaController {

	static final List<String> PRIORITIES = List.of("URGENT", "HIGH", "NORMAL", "LOW");

	/** Minutes of business time; empty means no target. */
	record Target(String priority, Integer firstResponseMinutes, Integer resolutionMinutes) {
	}

	record Policy(int warnPercent, List<Target> targets, boolean canEdit) {
	}

	record PolicyRequest(int warnPercent, @NotNull @Size(min = 4, max = 4) List<Target> targets) {
	}

	record RuleRequest(@NotBlank(message = "Enter a name.") @Size(max = 80, message = "Use 80 characters or fewer.") String name,
			@NotBlank String firesOn, String timerKind, String onlyPriority, UUID onlyTeamId, Boolean notifyTeamLeads,
			Boolean raisePriority, Boolean markEscalated, UUID moveToTeamId, Boolean active) {

		/** Missing switches are off, except {@code active}, which is on. */
		RuleRequest {
			notifyTeamLeads = Boolean.TRUE.equals(notifyTeamLeads);
			raisePriority = Boolean.TRUE.equals(raisePriority);
			markEscalated = Boolean.TRUE.equals(markEscalated);
			active = active == null || active;
		}
	}

	record RuleView(UUID id, String name, String firesOn, String timerKind, String onlyPriority, UUID onlyTeamId,
			String onlyTeamName, boolean notifyTeamLeads, boolean raisePriority, boolean markEscalated, UUID moveToTeamId,
			String moveToTeamName, boolean active) {
	}

	record Rules(List<RuleView> rules, boolean canEdit) {
	}

	record Timers(List<TimerView> timers) {
	}

	private final JdbcClient jdbc;
	private final AuditLog audit;
	private final SlaService sla;

	SlaController(JdbcClient jdbc, AuditLog audit, SlaService sla) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.sla = sla;
	}

	// ---- Policy ----

	@GetMapping("/api/v1/sla/policy")
	Policy policy(CurrentMember member) {
		member.requireStaff();
		Map<String, Target> found = new LinkedHashMap<>();
		jdbc.sql("""
				SELECT priority, first_response_minutes, resolution_minutes FROM sla_target WHERE organization_id = :org
				""").param("org", member.organizationId()).query((rs, n) -> found.put(rs.getString(1),
				new Target(rs.getString(1), (Integer) rs.getObject(2), (Integer) rs.getObject(3)))).list();
		List<Target> targets = PRIORITIES.stream().map(p -> found.getOrDefault(p, new Target(p, null, null))).toList();
		return new Policy(sla.warnPercent(member.organizationId()), targets, member.can(Permission.MANAGE_SUPPORT_SETUP));
	}

	/** New targets apply to tickets created or reprioritised from now on; running timers keep theirs. */
	@PutMapping("/api/v1/sla/policy")
	@Transactional
	Policy update(CurrentMember member, @Valid @RequestBody PolicyRequest body) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		if (body.warnPercent() < 10 || body.warnPercent() > 95) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_warn_percent", "warnPercent", "Use a share from 10% to 95%.");
		}
		Set<String> seen = new java.util.HashSet<>();
		for (Target t : body.targets()) {
			if (t.priority() == null || !PRIORITIES.contains(t.priority()) || !seen.add(t.priority())) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_targets", "targets", "Give one target for each priority.");
			}
			for (Integer minutes : new Integer[] { t.firstResponseMinutes(), t.resolutionMinutes() }) {
				if (minutes != null && (minutes < 1 || minutes > 525_600)) {
					throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_minutes", "targets",
							"Targets run from 1 minute to 365 days of business time.");
				}
			}
		}
		UUID org = member.organizationId();
		Policy before = policy(member);
		jdbc.sql("""
				INSERT INTO sla_settings (organization_id, warn_percent, updated_at) VALUES (:org, :warn, :now)
				ON CONFLICT (organization_id) DO UPDATE SET warn_percent = :warn, updated_at = :now
				""").param("org", org).param("warn", body.warnPercent()).param("now", Timestamp.from(Instant.now())).update();
		for (Target t : body.targets()) {
			jdbc.sql("""
					INSERT INTO sla_target (organization_id, priority, first_response_minutes, resolution_minutes)
					VALUES (:org, :p, :fr, :res)
					ON CONFLICT (organization_id, priority) DO UPDATE SET first_response_minutes = :fr, resolution_minutes = :res
					""").param("org", org).param("p", t.priority()).param("fr", t.firstResponseMinutes())
				.param("res", t.resolutionMinutes()).update();
		}
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("warnPercent", body.warnPercent());
		List<String> changed = new ArrayList<>();
		for (Target t : body.targets()) {
			Target old = before.targets().stream().filter(o -> o.priority().equals(t.priority())).findFirst().orElseThrow();
			if (!old.equals(t)) {
				changed.add(t.priority().toLowerCase());
			}
		}
		details.put("changed", changed.isEmpty() ? "none" : String.join(", ", changed));
		audit.record(org, member.userId(), "sla.policy_updated", "organization", org, details);
		return policy(member);
	}

	// ---- Escalation rules ----

	@GetMapping("/api/v1/escalation-rules")
	Rules rules(CurrentMember member) {
		member.requireStaff();
		return new Rules(jdbc.sql("""
				SELECT r.*, a.name AS only_team_name, b.name AS move_team_name FROM escalation_rule r
				LEFT JOIN team a ON a.id = r.only_team_id LEFT JOIN team b ON b.id = r.move_to_team_id
				WHERE r.organization_id = :org ORDER BY r.created_at
				""").param("org", member.organizationId()).query((rs, n) -> new RuleView(rs.getObject("id", UUID.class),
				rs.getString("name"), rs.getString("fires_on"), rs.getString("timer_kind"), rs.getString("only_priority"),
				rs.getObject("only_team_id", UUID.class), rs.getString("only_team_name"), rs.getBoolean("notify_team_leads"),
				rs.getBoolean("raise_priority"), rs.getBoolean("mark_escalated"), rs.getObject("move_to_team_id", UUID.class),
				rs.getString("move_team_name"), rs.getBoolean("active"))).list(), member.can(Permission.MANAGE_SUPPORT_SETUP));
	}

	@PostMapping("/api/v1/escalation-rules")
	@ResponseStatus(HttpStatus.CREATED)
	@Transactional
	RuleView createRule(CurrentMember member, @Valid @RequestBody RuleRequest body) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		check(member, body);
		UUID id = UUID.randomUUID();
		Timestamp now = Timestamp.from(Instant.now());
		jdbc.sql("""
				INSERT INTO escalation_rule (id, organization_id, name, fires_on, timer_kind, only_priority, only_team_id,
				                             notify_team_leads, raise_priority, mark_escalated, move_to_team_id, active,
				                             created_at, updated_at)
				VALUES (:id, :org, :name, :fires, :kind, :priority, :team, :leads, :raise, :escalate, :move, :active, :now, :now)
				""").param("id", id).param("org", member.organizationId()).params(params(body)).param("now", now).update();
		audit.record(member.organizationId(), member.userId(), "sla.rule_created", "escalation_rule", id,
				Map.of("name", body.name().strip()));
		return rule(member, id);
	}

	@PutMapping("/api/v1/escalation-rules/{id}")
	@Transactional
	RuleView updateRule(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody RuleRequest body) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		RuleView before = rule(member, id);
		check(member, body);
		jdbc.sql("""
				UPDATE escalation_rule SET name = :name, fires_on = :fires, timer_kind = :kind, only_priority = :priority,
				       only_team_id = :team, notify_team_leads = :leads, raise_priority = :raise, mark_escalated = :escalate,
				       move_to_team_id = :move, active = :active, updated_at = :now
				WHERE id = :id
				""").params(params(body)).param("now", Timestamp.from(Instant.now())).param("id", id).update();
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("name", body.name().strip());
		if (before.active() != body.active()) {
			details.put("active", body.active());
		}
		audit.record(member.organizationId(), member.userId(), "sla.rule_updated", "escalation_rule", id, details);
		return rule(member, id);
	}

	@DeleteMapping("/api/v1/escalation-rules/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	void deleteRule(CurrentMember member, @PathVariable UUID id) {
		member.require(Permission.MANAGE_SUPPORT_SETUP);
		RuleView before = rule(member, id);
		jdbc.sql("DELETE FROM escalation_rule WHERE id = :id").param("id", id).update();
		audit.record(member.organizationId(), member.userId(), "sla.rule_deleted", "escalation_rule", id,
				Map.of("name", before.name()));
	}

	// ---- A ticket's timers ----

	@GetMapping("/api/v1/tickets/{id}/sla")
	Timers timers(CurrentMember member, @PathVariable UUID id) {
		member.requireStaff();
		boolean found = jdbc.sql("SELECT count(*) > 0 FROM ticket WHERE id = :id AND organization_id = :org")
			.param("id", id)
			.param("org", member.organizationId())
			.query(Boolean.class)
			.single();
		if (!found) {
			throw ApiException.notFound("Ticket");
		}
		return new Timers(sla.timers(member.organizationId(), id, Instant.now()));
	}

	// ---- Helpers ----

	private void check(CurrentMember member, RuleRequest body) {
		if (!Set.of("WARNING", "BREACH").contains(body.firesOn())) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_fires_on", "firesOn", "Choose when the rule runs.");
		}
		if (body.timerKind() != null && !Set.of("FIRST_RESPONSE", "RESOLUTION").contains(body.timerKind())) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_timer", "timerKind", "Choose which target the rule watches.");
		}
		if (body.onlyPriority() != null && !PRIORITIES.contains(body.onlyPriority())) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "bad_priority", "onlyPriority", "Choose a priority from the list.");
		}
		if (!body.notifyTeamLeads() && !body.raisePriority() && !body.markEscalated() && body.moveToTeamId() == null) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "no_actions", "actions", "Choose at least one thing for the rule to do.");
		}
		for (Map.Entry<String, UUID> team : teams(body).entrySet()) {
			boolean ok = jdbc.sql("""
					SELECT count(*) > 0 FROM team WHERE id = :id AND organization_id = :org AND archived_at IS NULL
					""").param("id", team.getValue()).param("org", member.organizationId()).query(Boolean.class).single();
			if (!ok) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "unknown_team", team.getKey(), "Choose a team from the list.");
			}
		}
	}

	private static Map<String, UUID> teams(RuleRequest body) {
		Map<String, UUID> teams = new LinkedHashMap<>();
		if (body.onlyTeamId() != null) {
			teams.put("onlyTeamId", body.onlyTeamId());
		}
		if (body.moveToTeamId() != null) {
			teams.put("moveToTeamId", body.moveToTeamId());
		}
		return teams;
	}

	private static Map<String, Object> params(RuleRequest body) {
		Map<String, Object> p = new LinkedHashMap<>();
		p.put("name", body.name().strip());
		p.put("fires", body.firesOn());
		p.put("kind", body.timerKind());
		p.put("priority", body.onlyPriority());
		p.put("team", body.onlyTeamId());
		p.put("leads", body.notifyTeamLeads());
		p.put("raise", body.raisePriority());
		p.put("escalate", body.markEscalated());
		p.put("move", body.moveToTeamId());
		p.put("active", body.active());
		return p;
	}

	private RuleView rule(CurrentMember member, UUID id) {
		return rules(member).rules().stream().filter(r -> r.id().equals(id)).findFirst()
			.orElseThrow(() -> ApiException.notFound("Rule"));
	}
}
