package com.supportpulse.sla;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.supportpulse.audit.AuditLog;
import com.supportpulse.notifications.NotificationService;
import com.supportpulse.notifications.NotificationService.Kind;
import com.supportpulse.sla.BusinessTime.Calendar;
import com.supportpulse.sla.BusinessTime.Count;
import com.supportpulse.sla.BusinessTime.Hours;
import com.supportpulse.tickets.AutoAssignment;

/**
 * Service-level timers. Elapsed time is always worked out from stored timestamps in the ticket's
 * team calendar, so it is right whenever anyone looks, even after the server has slept. The
 * background check only records warnings and breaches, notifies people and runs escalation rules.
 * See docs/SLA.md.
 */
@Service
public class SlaService {

	/** One timer as people see it. Times in seconds; the target in minutes, as it is set. */
	public record TimerView(String kind, int targetMinutes, long elapsedSeconds, String state, Instant dueAt,
			Instant stoppedAt, String calendar, String timeZone, List<String> explanation) {
	}

	private record Timer(UUID id, UUID organizationId, UUID ticketId, String kind, int targetMinutes, Instant startedAt,
			Instant stoppedAt, Instant warnedAt, Instant breachedAt) {
	}

	private record Pause(String reason, Instant startedAt, Instant endedAt) {
	}

	private final JdbcClient jdbc;
	private final NotificationService notifications;
	private final AuditLog audit;

	private final AutoAssignment autoAssignment;

	SlaService(JdbcClient jdbc, NotificationService notifications, AuditLog audit, AutoAssignment autoAssignment) {
		this.autoAssignment = autoAssignment;
		this.jdbc = jdbc;
		this.notifications = notifications;
		this.audit = audit;
	}

	// ---- Changes from tickets ----

	/** Starts the first-response and resolution timers for a new ticket, as far as targets exist. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void start(UUID organizationId, UUID ticketId, String priority, Instant at) {
		Map<String, Integer> targets = targets(organizationId, priority);
		for (var target : targets.entrySet()) {
			jdbc.sql("""
					INSERT INTO sla_timer (id, organization_id, ticket_id, kind, target_minutes, started_at)
					VALUES (:id, :org, :ticket, :kind, :target, :at)
					""")
				.param("id", UUID.randomUUID())
				.param("org", organizationId)
				.param("ticket", ticketId)
				.param("kind", target.getKey())
				.param("target", target.getValue())
				.param("at", Timestamp.from(at))
				.update();
		}
	}

	/** The first public reply stops the first-response timer. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void firstResponse(UUID ticketId, Instant at) {
		jdbc.sql("""
				UPDATE sla_timer SET stopped_at = :at WHERE ticket_id = :ticket AND kind = 'FIRST_RESPONSE' AND stopped_at IS NULL
				""").param("at", Timestamp.from(at)).param("ticket", ticketId).update();
	}

	/**
	 * Follows a status change: waiting on the customer pauses resolution; resolving stops both
	 * timers; reopening carries on, without counting the time it spent resolved.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void statusChanged(UUID ticketId, String from, String to, Instant at) {
		Timestamp ts = Timestamp.from(at);
		if ("PENDING".equals(from)) {
			jdbc.sql("""
					UPDATE sla_pause SET ended_at = :at WHERE ended_at IS NULL
					  AND timer_id IN (SELECT id FROM sla_timer WHERE ticket_id = :ticket)
					""").param("at", ts).param("ticket", ticketId).update();
		}
		if ("PENDING".equals(to)) {
			jdbc.sql("""
					INSERT INTO sla_pause (id, organization_id, timer_id, reason, started_at)
					SELECT gen_random_uuid(), organization_id, id, 'PENDING', :at FROM sla_timer
					WHERE ticket_id = :ticket AND kind = 'RESOLUTION' AND stopped_at IS NULL
					  AND NOT EXISTS (SELECT 1 FROM sla_pause p WHERE p.timer_id = sla_timer.id AND p.ended_at IS NULL)
					""").param("at", ts).param("ticket", ticketId).update();
		}
		if ("RESOLVED".equals(to) || "CLOSED".equals(to)) {
			jdbc.sql("UPDATE sla_timer SET stopped_at = :at WHERE ticket_id = :ticket AND stopped_at IS NULL")
				.param("at", ts)
				.param("ticket", ticketId)
				.update();
		}
		if ("RESOLVED".equals(from) && !"CLOSED".equals(to)) {
			// Reopened: the resolution timer carries on, and the resolved spell becomes a pause.
			jdbc.sql("""
					INSERT INTO sla_pause (id, organization_id, timer_id, reason, started_at, ended_at)
					SELECT gen_random_uuid(), organization_id, id, 'RESOLVED', stopped_at, :at FROM sla_timer
					WHERE ticket_id = :ticket AND kind = 'RESOLUTION' AND stopped_at IS NOT NULL
					""").param("at", ts).param("ticket", ticketId).update();
			jdbc.sql("UPDATE sla_timer SET stopped_at = NULL WHERE ticket_id = :ticket AND kind = 'RESOLUTION'")
				.param("ticket", ticketId)
				.update();
		}
	}

	/** A new priority brings its own targets, measured from the start as before. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void priorityChanged(UUID organizationId, UUID ticketId, String priority) {
		Map<String, Integer> targets = targets(organizationId, priority);
		for (String kind : List.of("FIRST_RESPONSE", "RESOLUTION")) {
			Integer target = targets.get(kind);
			if (target == null) {
				continue;
			}
			// Warnings and breaches are worked out again against the new target.
			jdbc.sql("""
					UPDATE sla_timer SET target_minutes = :target, warned_at = NULL, breached_at = NULL
					WHERE ticket_id = :ticket AND kind = :kind AND stopped_at IS NULL
					""").param("target", target).param("ticket", ticketId).param("kind", kind).update();
		}
	}

	// ---- Reading ----

	/** A ticket's timers, worked out at {@code now}. */
	@Transactional(readOnly = true)
	public List<TimerView> timers(UUID organizationId, UUID ticketId, Instant now) {
		Calendar calendar = calendarFor(organizationId, ticketId, new HashMap<>());
		int warnPercent = warnPercent(organizationId);
		List<TimerView> out = new ArrayList<>();
		for (Timer t : load("WHERE ticket_id = :ticket ORDER BY kind", Map.of("ticket", ticketId))) {
			out.add(view(t, calendar, pauses(t.id()), warnPercent, now));
		}
		return out;
	}

	private TimerView view(Timer t, Calendar calendar, List<Pause> pauses, int warnPercent, Instant now) {
		Instant end = t.stoppedAt() != null ? t.stoppedAt() : now;
		Count counted = BusinessTime.count(calendar, t.startedAt(), end);
		long paused = 0;
		List<String> pauseLines = new ArrayList<>();
		for (Pause p : pauses) {
			Instant pauseEnd = p.endedAt() == null ? end : (p.endedAt().isBefore(end) ? p.endedAt() : end);
			if (!pauseEnd.isAfter(p.startedAt())) {
				continue;
			}
			long seconds = BusinessTime.count(calendar, p.startedAt(), pauseEnd).seconds();
			paused += seconds;
			pauseLines.add("Not counted: " + (p.reason().equals("PENDING") ? "waiting on the customer" : "resolved until reopened")
					+ ", " + span(calendar.zone(), p.startedAt(), p.endedAt() == null ? null : pauseEnd) + " ("
					+ duration(seconds) + " of business time)");
		}
		long elapsed = Math.max(0, counted.seconds() - paused);
		long target = t.targetMinutes() * 60L;
		boolean pausedNow = t.stoppedAt() == null && pauses.stream().anyMatch(p -> p.endedAt() == null);
		String state;
		Instant due = null;
		if (t.stoppedAt() != null) {
			state = elapsed <= target ? "MET" : "MISSED";
		}
		else if (elapsed >= target) {
			state = "BREACHED";
		}
		else {
			state = pausedNow ? "PAUSED" : elapsed * 100 >= target * warnPercent ? "WARNING" : "RUNNING";
			if (!pausedNow) {
				due = BusinessTime.add(calendar, now, target - elapsed);
			}
		}

		List<String> lines = new ArrayList<>();
		lines.add("Clock: " + describe(calendar) + ".");
		lines.add("Started " + moment(calendar.zone(), t.startedAt()) + ".");
		List<BusinessTime.Span> spans = counted.spans();
		int shown = 0;
		for (BusinessTime.Span s : spans) {
			if (spans.size() > 14 && shown == 6) {
				long middle = spans.subList(6, spans.size() - 6).stream().mapToLong(BusinessTime.Span::seconds).sum();
				lines.add("Counted " + (spans.size() - 12) + " more working days in between: " + duration(middle));
			}
			if (spans.size() > 14 && shown >= 6 && shown < spans.size() - 6) {
				shown++;
				continue;
			}
			lines.add("Counted " + span(calendar.zone(), s.from(), s.to()) + ": " + duration(s.seconds()));
			shown++;
		}
		List<BusinessTime.Skipped> skipped = counted.skipped();
		if (!skipped.isEmpty()) {
			List<String> closed = new ArrayList<>();
			for (BusinessTime.Skipped k : skipped) {
				closed.add(day(k.day()) + (k.holiday() != null ? " (" + k.holiday() + ")" : ""));
			}
			lines.add("Not counted, closed: " + (closed.size() > 8 ? closed.size() + " days" : String.join(", ", closed)) + ".");
		}
		lines.addAll(pauseLines);
		String total = "Used " + duration(elapsed) + " of " + duration(target) + ".";
		lines.add(switch (state) {
			case "MET" -> total + " Met at " + moment(calendar.zone(), t.stoppedAt()) + ".";
			case "MISSED" -> total + " Missed by " + duration(elapsed - target) + ".";
			case "BREACHED" -> total + " Overdue by " + duration(elapsed - target) + ".";
			case "PAUSED" -> total + " Paused while waiting on the customer.";
			default -> total + " Due " + moment(calendar.zone(), due) + ".";
		});
		return new TimerView(t.kind(), t.targetMinutes(), elapsed, state, due, t.stoppedAt(), calendar.name(),
				calendar.zone().getId(), lines);
	}

	// ---- The background check ----

	/** Records warnings and breaches reached by {@code now}, notifies people and runs escalation rules. */
	@Transactional
	public int check(Instant now) {
		return check(now, null);
	}

	/** As {@link #check(Instant)}, for one organisation only, or all with {@code null}. */
	@Transactional
	public int check(Instant now, UUID organizationId) {
		int changes = 0;
		Map<Object, Calendar> calendars = new HashMap<>();
		Map<UUID, Integer> warnPercents = new HashMap<>();
		Map<String, Object> params = new HashMap<>();
		String only = "";
		if (organizationId != null) {
			only = " AND organization_id = :org";
			params.put("org", organizationId);
		}
		for (Timer t : load("WHERE stopped_at IS NULL AND breached_at IS NULL" + only + " ORDER BY started_at LIMIT 2000",
				params)) {
			Calendar calendar = calendarFor(t.organizationId(), t.ticketId(), calendars);
			int warnPercent = warnPercents.computeIfAbsent(t.organizationId(), this::warnPercent);
			TimerView v = view(t, calendar, pauses(t.id()), warnPercent, now);
			if (v.state().equals("BREACHED")) {
				mark(t, "breached_at", now);
				if (t.warnedAt() == null) {
					mark(t, "warned_at", now);
				}
				announce(t, "SLA_BREACHED", Kind.SLA_BREACHED, now);
				runRules(t, "BREACH", now);
				changes++;
			}
			else if (v.state().equals("WARNING") && t.warnedAt() == null) {
				mark(t, "warned_at", now);
				announce(t, "SLA_WARNING", Kind.SLA_WARNING, now);
				runRules(t, "WARNING", now);
				changes++;
			}
		}
		return changes;
	}

	/** {@code column} is one of our own column names, never user input. */
	private void mark(Timer t, String column, Instant now) {
		jdbc.sql("UPDATE sla_timer SET " + column + " = :now WHERE id = :id")
			.param("now", Timestamp.from(now))
			.param("id", t.id())
			.update();
	}

	private void announce(Timer t, String eventKind, Kind kind, Instant now) {
		Map<String, Object> ticket = ticket(t.ticketId());
		String what = t.kind().equals("FIRST_RESPONSE") ? "first response" : "resolution";
		jdbc.sql("""
				INSERT INTO ticket_event (organization_id, ticket_id, actor_id, kind, from_value, to_value, created_at)
				VALUES (:org, :ticket, NULL, :kind, NULL, :what, :now)
				""").param("org", t.organizationId()).param("ticket", t.ticketId()).param("kind", eventKind)
			.param("what", t.kind()).param("now", Timestamp.from(now)).update();
		UUID assignee = (UUID) ticket.get("assignee_id");
		List<UUID> who = assignee != null ? List.of(assignee) : notifications.leadsOf((UUID) ticket.get("team_id"));
		String title = (kind == Kind.SLA_BREACHED ? "Overdue: " : "Due soon: ") + what + " on " + ticket.get("number");
		notifications.notify(t.organizationId(), who, null, kind, t.ticketId(), title, (String) ticket.get("subject"), now);
	}

	// ---- Escalation rules ----

	private void runRules(Timer t, String firesOn, Instant now) {
		List<Map<String, Object>> rules = jdbc.sql("""
				SELECT * FROM escalation_rule WHERE organization_id = :org AND active AND fires_on = :fires
				  AND (timer_kind IS NULL OR timer_kind = :kind) ORDER BY created_at
				""").param("org", t.organizationId()).param("fires", firesOn).param("kind", t.kind()).query().listOfRows();
		for (Map<String, Object> rule : rules) {
			Map<String, Object> ticket = ticket(t.ticketId());
			if (rule.get("only_priority") != null && !rule.get("only_priority").equals(ticket.get("priority"))) {
				continue;
			}
			if (rule.get("only_team_id") != null && !rule.get("only_team_id").equals(ticket.get("team_id"))) {
				continue;
			}
			apply(t, rule, ticket, now);
		}
	}

	private static final List<String> PRIORITIES = List.of("LOW", "NORMAL", "HIGH", "URGENT");
	private static final List<String> CAN_ESCALATE = List.of("NEW", "OPEN", "PENDING");

	private void apply(Timer t, Map<String, Object> rule, Map<String, Object> ticket, Instant now) {
		UUID ticketId = t.ticketId();
		String name = (String) rule.get("name");
		List<String> done = new ArrayList<>();
		event(t, "RULE", null, name, now);
		if ((Boolean) rule.get("raise_priority")) {
			String priority = (String) ticket.get("priority");
			int i = PRIORITIES.indexOf(priority);
			if (i < PRIORITIES.size() - 1) {
				String next = PRIORITIES.get(i + 1);
				jdbc.sql("UPDATE ticket SET priority = :p, updated_at = :now, version = version + 1 WHERE id = :id")
					.param("p", next).param("now", Timestamp.from(now)).param("id", ticketId).update();
				event(t, "PRIORITY", priority, next, now);
				done.add("priority " + next.toLowerCase(Locale.ROOT));
			}
		}
		if ((Boolean) rule.get("mark_escalated") && CAN_ESCALATE.contains(ticket.get("status"))) {
			String status = (String) ticket.get("status");
			jdbc.sql("UPDATE ticket SET status = 'ESCALATED', updated_at = :now, version = version + 1 WHERE id = :id")
				.param("now", Timestamp.from(now)).param("id", ticketId).update();
			event(t, "STATUS", status, "ESCALATED", now);
			statusChanged(ticketId, status, "ESCALATED", now);
			done.add("escalated");
		}
		UUID move = (UUID) rule.get("move_to_team_id");
		if (move != null && !move.equals(ticket.get("team_id"))) {
			Map<String, Object> target = jdbc.sql("SELECT name, archived_at FROM team WHERE id = :id").param("id", move)
				.query().singleRow();
			if (target.get("archived_at") == null) {
				UUID assignee = (UUID) ticket.get("assignee_id");
				boolean stays = assignee != null && jdbc.sql("SELECT count(*) > 0 FROM team_member WHERE team_id = :t AND user_id = :u")
					.param("t", move).param("u", assignee).query(Boolean.class).single();
				jdbc.sql("""
						UPDATE ticket SET team_id = :team, assignee_id = CASE WHEN :stays THEN assignee_id END, updated_at = :now,
						       version = version + 1 WHERE id = :id
						""").param("team", move).param("stays", stays).param("now", Timestamp.from(now)).param("id", ticketId)
					.update();
				event(t, "TEAM", (String) ticket.get("team_name"), (String) target.get("name"), now);
				if (assignee != null && !stays) {
					event(t, "ASSIGNEE", (String) ticket.get("assignee_name"), null, now);
				}
				done.add("moved to " + target.get("name"));
				if (!stays) {
					// The new team's assignment rule, if it has one, picks someone there.
					autoAssignment.assign(ticketId, now);
				}
			}
		}
		if ((Boolean) rule.get("notify_team_leads")) {
			UUID team = (UUID) ticket(ticketId).get("team_id");
			notifications.notify(t.organizationId(), notifications.leadsOf(team), null, Kind.ESCALATED, ticketId,
					"Escalated: " + ticket.get("number") + " (" + name + ")", (String) ticket.get("subject"), now);
			done.add("team leads told");
		}
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("number", ticket.get("number"));
		details.put("rule", name);
		details.put("actions", String.join(", ", done));
		audit.record(t.organizationId(), null, "sla.rule_applied", "ticket", ticketId, details);
	}

	private void event(Timer t, String kind, String from, String to, Instant now) {
		jdbc.sql("""
				INSERT INTO ticket_event (organization_id, ticket_id, actor_id, kind, from_value, to_value, created_at)
				VALUES (:org, :ticket, NULL, :kind, :from, :to, :now)
				""").param("org", t.organizationId()).param("ticket", t.ticketId()).param("kind", kind).param("from", from)
			.param("to", to).param("now", Timestamp.from(now)).update();
	}

	// ---- Loading ----

	/** The ticket's team calendar, or around the clock in the organisation's time zone. */
	Calendar calendarFor(UUID organizationId, UUID ticketId, Map<Object, Calendar> cache) {
		UUID calendarId = jdbc.sql("""
				SELECT tm.calendar_id FROM ticket t LEFT JOIN team tm ON tm.id = t.team_id WHERE t.id = :id
				""").param("id", ticketId).query(UUID.class).optional().orElse(null);
		return calendarId == null ? cache.computeIfAbsent("org:" + organizationId, k -> aroundTheClock(organizationId))
				: cache.computeIfAbsent(calendarId, k -> calendar(calendarId));
	}

	Calendar aroundTheClock(UUID organizationId) {
		String zone = jdbc.sql("SELECT time_zone FROM organization WHERE id = :org").param("org", organizationId)
			.query(String.class).single();
		return Calendar.aroundTheClock(ZoneId.of(zone));
	}

	public Calendar calendar(UUID calendarId) {
		Map<String, Object> c = jdbc.sql("SELECT name, time_zone FROM business_calendar WHERE id = :id").param("id", calendarId)
			.query().singleRow();
		Map<DayOfWeek, Hours> hours = new EnumMap<>(DayOfWeek.class);
		jdbc.sql("SELECT weekday, opens_minute, closes_minute FROM calendar_day WHERE calendar_id = :id")
			.param("id", calendarId)
			.query((rs, n) -> hours.put(DayOfWeek.of(rs.getInt(1)), new Hours(rs.getInt(2), rs.getInt(3))))
			.list();
		Map<LocalDate, String> holidays = new LinkedHashMap<>();
		jdbc.sql("SELECT day, name FROM holiday WHERE calendar_id = :id")
			.param("id", calendarId)
			.query((rs, n) -> holidays.put(rs.getObject(1, LocalDate.class), rs.getString(2)))
			.list();
		return new Calendar((String) c.get("name"), ZoneId.of((String) c.get("time_zone")), hours, holidays, false);
	}

	private Map<String, Integer> targets(UUID organizationId, String priority) {
		Map<String, Integer> out = new LinkedHashMap<>();
		jdbc.sql("""
				SELECT first_response_minutes, resolution_minutes FROM sla_target WHERE organization_id = :org AND priority = :p
				""").param("org", organizationId).param("p", priority).query((rs, n) -> {
			if (rs.getObject(1) != null) {
				out.put("FIRST_RESPONSE", rs.getInt(1));
			}
			if (rs.getObject(2) != null) {
				out.put("RESOLUTION", rs.getInt(2));
			}
			return null;
		}).list();
		return out;
	}

	int warnPercent(UUID organizationId) {
		return jdbc.sql("SELECT warn_percent FROM sla_settings WHERE organization_id = :org").param("org", organizationId)
			.query(Integer.class).optional().orElse(75);
	}

	private List<Timer> load(String where, Map<String, Object> params) {
		var spec = jdbc.sql("SELECT * FROM sla_timer " + where);
		for (var e : params.entrySet()) {
			spec = spec.param(e.getKey(), e.getValue());
		}
		return spec.query((rs, n) -> new Timer(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
				rs.getObject("ticket_id", UUID.class), rs.getString("kind"), rs.getInt("target_minutes"),
				rs.getTimestamp("started_at").toInstant(), instant(rs.getTimestamp("stopped_at")),
				instant(rs.getTimestamp("warned_at")), instant(rs.getTimestamp("breached_at")))).list();
	}

	private List<Pause> pauses(UUID timerId) {
		return jdbc.sql("SELECT reason, started_at, ended_at FROM sla_pause WHERE timer_id = :id ORDER BY started_at")
			.param("id", timerId)
			.query((rs, n) -> new Pause(rs.getString(1), rs.getTimestamp(2).toInstant(), instant(rs.getTimestamp(3))))
			.list();
	}

	private Map<String, Object> ticket(UUID ticketId) {
		return jdbc.sql("""
				SELECT t.number, t.subject, t.priority, t.status, t.team_id, t.assignee_id, tm.name AS team_name,
				       u.full_name AS assignee_name
				FROM ticket t LEFT JOIN team tm ON tm.id = t.team_id LEFT JOIN app_user u ON u.id = t.assignee_id
				WHERE t.id = :id
				""").param("id", ticketId).query().singleRow();
	}

	// ---- Wording ----

	private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.UK);
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK);

	static String moment(ZoneId zone, Instant at) {
		return at.atZone(zone).format(MOMENT);
	}

	static String day(LocalDate day) {
		return day.format(DAY);
	}

	/** "Fri 18 Dec, 16:30–18:00", or across days "Fri 18 Dec, 16:30 – Mon 21 Dec, 09:15". */
	static String span(ZoneId zone, Instant from, Instant to) {
		if (to == null) {
			return "since " + moment(zone, from);
		}
		var a = from.atZone(zone);
		var b = to.atZone(zone);
		if (a.toLocalDate().equals(b.toLocalDate()) || b.toLocalTime().toSecondOfDay() == 0
				&& a.toLocalDate().plusDays(1).equals(b.toLocalDate())) {
			String end = b.toLocalTime().toSecondOfDay() == 0 && !a.toLocalDate().equals(b.toLocalDate()) ? "24:00"
					: b.format(TIME);
			return a.format(MOMENT) + "–" + end;
		}
		return a.format(MOMENT) + " – " + b.format(MOMENT);
	}

	/** "1 h 30 m", "45 m", "2 h". */
	static String duration(long seconds) {
		long minutes = Math.round(seconds / 60.0);
		long h = minutes / 60;
		long m = minutes % 60;
		if (h == 0) {
			return m + " m";
		}
		return m == 0 ? h + " h" : h + " h " + m + " m";
	}

	static String describe(Calendar calendar) {
		String zone = calendar.zone().getId();
		if (calendar.aroundTheClock()) {
			return "around the clock (" + zone + ")";
		}
		List<String> parts = new ArrayList<>();
		DayOfWeek[] days = DayOfWeek.values();
		int i = 0;
		while (i < days.length) {
			Hours h = calendar.hours().get(days[i]);
			if (h == null) {
				i++;
				continue;
			}
			int j = i;
			while (j + 1 < days.length && h.equals(calendar.hours().get(days[j + 1]))) {
				j++;
			}
			String range = short3(days[i]) + (j > i ? "–" + short3(days[j]) : "");
			parts.add(range + " " + clock(h.opens()) + "–" + clock(h.closes()));
			i = j + 1;
		}
		return calendar.name() + ", " + (parts.isEmpty() ? "never open" : String.join(", ", parts)) + ", " + zone + " time";
	}

	private static String short3(DayOfWeek d) {
		String name = d.name();
		return name.charAt(0) + name.substring(1, 3).toLowerCase(Locale.ROOT);
	}

	static String clock(int minute) {
		return "%02d:%02d".formatted(minute / 60, minute % 60);
	}

	private static Instant instant(Timestamp ts) {
		return ts == null ? null : ts.toInstant();
	}
}
