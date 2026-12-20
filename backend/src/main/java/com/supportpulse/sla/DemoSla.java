package com.supportpulse.sla;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Sets up the demo's calendars, targets and escalation rules, and runs the check once. */
@Component
public class DemoSla {

	private final JdbcClient jdbc;
	private final SlaService sla;

	DemoSla(JdbcClient jdbc, SlaService sla) {
		this.jdbc = jdbc;
		this.sla = sla;
	}

	/**
	 * A Monday-to-Friday calendar, closed on 25 and 26 December and 1 January of last year, this
	 * year and next, and used by {@code teamId}.
	 */
	public UUID weekdays(UUID organizationId, UUID teamId, String name, String zone, int opensHour, int closesHour) {
		UUID id = UUID.randomUUID();
		Timestamp now = Timestamp.from(Instant.now());
		jdbc.sql("""
				INSERT INTO business_calendar (id, organization_id, name, time_zone, created_at, updated_at)
				VALUES (:id, :org, :name, :zone, :now, :now)
				""").param("id", id).param("org", organizationId).param("name", name).param("zone", zone).param("now", now)
			.update();
		for (int weekday = 1; weekday <= 5; weekday++) {
			jdbc.sql("""
					INSERT INTO calendar_day (organization_id, calendar_id, weekday, opens_minute, closes_minute)
					VALUES (:org, :cal, :weekday, :opens, :closes)
					""").param("org", organizationId).param("cal", id).param("weekday", weekday)
				.param("opens", opensHour * 60).param("closes", closesHour * 60).update();
		}
		int year = LocalDate.now(ZoneId.of(zone)).getYear();
		for (int y = year - 1; y <= year + 1; y++) {
			holiday(organizationId, id, LocalDate.of(y, 12, 25), "Christmas Day");
			holiday(organizationId, id, LocalDate.of(y, 12, 26), "Boxing Day");
			holiday(organizationId, id, LocalDate.of(y, 1, 1), "New Year's Day");
		}
		jdbc.sql("UPDATE team SET calendar_id = :cal WHERE id = :team").param("cal", id).param("team", teamId).update();
		return id;
	}

	/** Targets in hours of business time: first response and resolution, per priority. */
	public void targets(UUID organizationId, int warnPercent, Map<String, int[]> hours) {
		jdbc.sql("INSERT INTO sla_settings (organization_id, warn_percent, updated_at) VALUES (:org, :warn, :now)")
			.param("org", organizationId)
			.param("warn", warnPercent)
			.param("now", Timestamp.from(Instant.now()))
			.update();
		hours.forEach((priority, h) -> jdbc.sql("""
				INSERT INTO sla_target (organization_id, priority, first_response_minutes, resolution_minutes)
				VALUES (:org, :p, :fr, :res)
				""").param("org", organizationId).param("p", priority).param("fr", h[0] * 60).param("res", h[1] * 60).update());
	}

	public void rule(UUID organizationId, String name, String firesOn, String timerKind, String onlyPriority,
			boolean notifyLeads, boolean raisePriority, boolean markEscalated) {
		Timestamp now = Timestamp.from(Instant.now());
		jdbc.sql("""
				INSERT INTO escalation_rule (id, organization_id, name, fires_on, timer_kind, only_priority, notify_team_leads,
				                             raise_priority, mark_escalated, created_at, updated_at)
				VALUES (:id, :org, :name, :fires, :kind, :priority, :leads, :raise, :escalate, :now, :now)
				""").param("id", UUID.randomUUID()).param("org", organizationId).param("name", name).param("fires", firesOn)
			.param("kind", timerKind).param("priority", onlyPriority).param("leads", notifyLeads)
			.param("raise", raisePriority).param("escalate", markEscalated).param("now", now).update();
	}

	public int check(UUID organizationId, Instant now) {
		return sla.check(now, organizationId);
	}

	private void holiday(UUID org, UUID calendar, LocalDate day, String name) {
		jdbc.sql("INSERT INTO holiday (id, organization_id, calendar_id, day, name) VALUES (:id, :org, :cal, :day, :name)")
			.param("id", UUID.randomUUID())
			.param("org", org)
			.param("cal", calendar)
			.param("day", day)
			.param("name", name)
			.update();
	}
}
