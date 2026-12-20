package com.supportpulse.sla;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import com.supportpulse.IntegrationTest;
import com.supportpulse.sla.SlaService.TimerView;

import jakarta.servlet.http.Cookie;

class SlaTest extends IntegrationTest {

	@Autowired
	SlaService sla;

	@Autowired
	TransactionTemplate tx;

	Cookie admin;
	Cookie lead;
	Cookie agent;
	String care;
	UUID org;

	static final String LONDON = """
			{"name": "London office hours", "timeZone": "Europe/London",
			 "days": [{"weekday": 1, "opens": 480, "closes": 1080}, {"weekday": 2, "opens": 480, "closes": 1080},
			          {"weekday": 3, "opens": 480, "closes": 1080}, {"weekday": 4, "opens": 480, "closes": 1080},
			          {"weekday": 5, "opens": 480, "closes": 1080}],
			 "holidays": [{"day": "2026-12-25", "name": "Christmas Day"}, {"day": "2026-12-26", "name": "Boxing Day"}]}
			""";

	static final String POLICY = """
			{"warnPercent": 75, "targets": [
			  {"priority": "URGENT", "firstResponseMinutes": 60, "resolutionMinutes": 480},
			  {"priority": "HIGH", "firstResponseMinutes": 240, "resolutionMinutes": 1440},
			  {"priority": "NORMAL", "firstResponseMinutes": 480, "resolutionMinutes": 2400},
			  {"priority": "LOW", "firstResponseMinutes": null, "resolutionMinutes": 4800}]}
			""";

	@BeforeEach
	void setUp() throws Exception {
		admin = register("Acme Support", "Ada Admin", "ada@example.test");
		lead = addMember(admin, "Lee Lead", "lee@example.test", "TEAM_LEAD");
		agent = addMember(admin, "Aga Agent", "aga@example.test", "AGENT");
		care = json(postAs(admin, "/api/v1/teams", "{\"name\": \"Customer Care\"}").andExpect(status().isCreated()).andReturn(),
				"$.id");
		putAs(admin, "/api/v1/teams/" + care + "/members", "{\"userIds\": [\"%s\", \"%s\"]}".formatted(user("lee"), user("aga")))
			.andExpect(status().isOk());
		putAs(admin, "/api/v1/sla/policy", POLICY).andExpect(status().isOk());
		org = jdbc.sql("SELECT id FROM organization").query(UUID.class).single();
	}

	String user(String name) {
		return jdbc.sql("SELECT id FROM app_user WHERE email = :e").param("e", name + "@example.test").query(String.class).single();
	}

	String create(Cookie who, String priority, String extra) throws Exception {
		return json(postAs(who, "/api/v1/tickets", """
				{"subject": "Card declined", "description": "My card was declined when upgrading.",
				 "requesterName": "Rosa Diaz", "requesterEmail": "rosa@lakeside.example", "teamId": "%s",
				 "priority": "%s", "idempotencyKey": "%s" %s}
				""".formatted(care, priority, UUID.randomUUID(), extra)).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	/** Starts the ticket's timers again at a fixed moment, so the arithmetic below is exact. */
	UUID restart(String ticket, String priority, String at) {
		UUID id = UUID.fromString(ticket);
		jdbc.sql("DELETE FROM sla_timer WHERE ticket_id = :id").param("id", id).update();
		inTx(() -> {
			sla.start(org, id, priority, Instant.parse(at));
			return null;
		});
		return id;
	}

	<T> T inTx(Supplier<T> work) {
		return tx.execute(s -> work.get());
	}

	TimerView timer(UUID ticket, String kind, String at) {
		return sla.timers(org, ticket, Instant.parse(at)).stream().filter(t -> t.kind().equals(kind)).findFirst().orElseThrow();
	}

	@Test
	void policyAndCalendarsAreSetUpByAdminsOnly() throws Exception {
		getAs(agent, "/api/v1/sla/policy")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.targets[0].priority").value("URGENT"))
			.andExpect(jsonPath("$.targets[0].firstResponseMinutes").value(60))
			.andExpect(jsonPath("$.targets[3].firstResponseMinutes").doesNotExist())
			.andExpect(jsonPath("$.canEdit").value(false));
		putAs(agent, "/api/v1/sla/policy", POLICY).andExpect(status().isForbidden());
		putAs(admin, "/api/v1/sla/policy", POLICY.replace("75", "99")).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("bad_warn_percent"));
		postAs(agent, "/api/v1/calendars", LONDON).andExpect(status().isForbidden());
		postAs(admin, "/api/v1/calendars", LONDON.replace("Europe/London", "Europe/Atlantis"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("bad_time_zone"));
		postAs(admin, "/api/v1/calendars", LONDON.replace("\"closes\": 1080}, {\"weekday\": 2", "\"closes\": 400}, {\"weekday\": 2"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("bad_hours"));
		String calendar = json(postAs(admin, "/api/v1/calendars", LONDON).andExpect(status().isCreated())
			.andExpect(jsonPath("$.days.length()").value(5))
			.andExpect(jsonPath("$.holidays[0].name").value("Christmas Day"))
			.andReturn(), "$.id");
		putAs(admin, "/api/v1/teams/" + care + "/calendar", "{\"calendarId\": \"%s\"}".formatted(calendar))
			.andExpect(status().isOk());
		getAs(agent, "/api/v1/calendars")
			.andExpect(jsonPath("$.calendars[0].teams[0].name").value("Customer Care"))
			.andExpect(jsonPath("$.teams[0].calendarId").value(calendar));
		// A calendar in use can't be deleted.
		deleteAs(admin, "/api/v1/calendars/" + calendar).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("calendar_in_use"));
		assertThat(jdbc.sql("SELECT count(*) FROM audit_event WHERE action IN ('sla.policy_updated', 'calendar.created', 'team.calendar_changed')")
			.query(Integer.class).single()).isEqualTo(3);
	}

	@Test
	void timersStartStopAndFollowPriority() throws Exception {
		String id = create(agent, "NORMAL", "");
		getAs(agent, "/api/v1/tickets/" + id + "/sla")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.timers.length()").value(2))
			.andExpect(jsonPath("$.timers[0].kind").value("FIRST_RESPONSE"))
			.andExpect(jsonPath("$.timers[0].state").value("RUNNING"))
			.andExpect(jsonPath("$.timers[0].targetMinutes").value(480));
		// Raising the priority brings the tighter targets.
		String version = json(getAs(agent, "/api/v1/tickets/" + id).andReturn(), "$.version");
		patchAs(agent, "/api/v1/tickets/" + id, "{\"priority\": \"URGENT\", \"version\": %s}".formatted(version))
			.andExpect(status().isOk());
		getAs(agent, "/api/v1/tickets/" + id + "/sla").andExpect(jsonPath("$.timers[0].targetMinutes").value(60))
			.andExpect(jsonPath("$.timers[1].targetMinutes").value(480));
		// An internal note doesn't stop the first-response timer; a public reply does.
		mvc.perform(multipart("/api/v1/tickets/" + id + "/messages")
			.param("visibility", "INTERNAL").param("body", "Checking the card logs.")
			.with(csrf())
			.cookie(agent)).andExpect(status().isCreated());
		getAs(agent, "/api/v1/tickets/" + id + "/sla").andExpect(jsonPath("$.timers[0].state").value("RUNNING"));
		mvc.perform(multipart("/api/v1/tickets/" + id + "/messages")
			.param("visibility", "PUBLIC").param("body", "Looking into it now.")
			.with(csrf())
			.cookie(agent)).andExpect(status().isCreated());
		getAs(agent, "/api/v1/tickets/" + id + "/sla").andExpect(jsonPath("$.timers[0].state").value("MET"))
			.andExpect(jsonPath("$.timers[1].state").value("RUNNING"));
		// A priority without a first-response target starts only the resolution timer.
		String low = create(agent, "LOW", "");
		getAs(agent, "/api/v1/tickets/" + low + "/sla").andExpect(jsonPath("$.timers.length()").value(1))
			.andExpect(jsonPath("$.timers[0].kind").value("RESOLUTION"));
	}

	@Test
	void businessHoursSkipNightsWeekendsAndHolidays() throws Exception {
		String calendar = json(postAs(admin, "/api/v1/calendars", LONDON).andReturn(), "$.id");
		putAs(admin, "/api/v1/teams/" + care + "/calendar", "{\"calendarId\": \"%s\"}".formatted(calendar));
		// Friday 18 December 2026, 17:00 in London (UTC in winter): one working hour left that day.
		UUID ticket = restart(create(agent, "NORMAL", ""), "NORMAL", "2026-12-18T17:00:00Z");

		TimerView first = timer(ticket, "FIRST_RESPONSE", "2026-12-21T12:00:00Z");
		// Friday 17:00–18:00 and Monday 08:00–12:00.
		assertThat(first.elapsedSeconds()).isEqualTo(5 * 3600);
		assertThat(first.state()).isEqualTo("RUNNING");
		assertThat(first.dueAt()).isEqualTo(Instant.parse("2026-12-21T15:00:00Z"));
		assertThat(first.explanation()).contains("Clock: London office hours, Mon–Fri 08:00–18:00, Europe/London time.",
				"Counted Fri 18 Dec, 17:00–18:00: 1 h", "Counted Mon 21 Dec, 08:00–12:00: 4 h",
				"Not counted, closed: Sat 19 Dec, Sun 20 Dec.", "Used 5 h of 8 h. Due Mon 21 Dec, 15:00.");
		// Six of eight hours is past the 75% warning share.
		assertThat(timer(ticket, "FIRST_RESPONSE", "2026-12-21T13:00:00Z").state()).isEqualTo("WARNING");
		assertThat(timer(ticket, "FIRST_RESPONSE", "2026-12-21T16:30:00Z").state()).isEqualTo("BREACHED");

		// Christmas Day is a Friday; Boxing Day falls on a Saturday, closed anyway.
		UUID urgent = restart(create(agent, "URGENT", ""), "URGENT", "2026-12-24T17:30:00Z");
		TimerView overdue = timer(urgent, "FIRST_RESPONSE", "2026-12-28T08:45:00Z");
		assertThat(overdue.elapsedSeconds()).isEqualTo(75 * 60);
		assertThat(overdue.state()).isEqualTo("BREACHED");
		assertThat(overdue.explanation()).contains("Not counted, closed: Fri 25 Dec (Christmas Day), Sat 26 Dec, Sun 27 Dec.",
				"Used 1 h 15 m of 1 h. Overdue by 15 m.");
	}

	@Test
	void waitingOnTheCustomerAndResolvedTimeDoNotCount() throws Exception {
		String calendar = json(postAs(admin, "/api/v1/calendars", LONDON).andReturn(), "$.id");
		putAs(admin, "/api/v1/teams/" + care + "/calendar", "{\"calendarId\": \"%s\"}".formatted(calendar));
		UUID ticket = restart(create(agent, "NORMAL", ""), "NORMAL", "2026-12-18T17:00:00Z");
		inTx(() -> {
			sla.statusChanged(ticket, "OPEN", "PENDING", Instant.parse("2026-12-21T09:00:00Z"));
			return null;
		});
		TimerView paused = timer(ticket, "RESOLUTION", "2026-12-21T10:00:00Z");
		assertThat(paused.state()).isEqualTo("PAUSED");
		assertThat(paused.elapsedSeconds()).isEqualTo(2 * 3600);
		assertThat(paused.dueAt()).isNull();
		inTx(() -> {
			sla.statusChanged(ticket, "PENDING", "OPEN", Instant.parse("2026-12-21T11:00:00Z"));
			sla.statusChanged(ticket, "OPEN", "RESOLVED", Instant.parse("2026-12-21T13:00:00Z"));
			return null;
		});
		TimerView resolved = timer(ticket, "RESOLUTION", "2026-12-22T09:00:00Z");
		assertThat(resolved.state()).isEqualTo("MET");
		// Friday 1 h and Monday 08:00–13:00, less the two hours waiting on the customer.
		assertThat(resolved.elapsedSeconds()).isEqualTo(4 * 3600);
		// Resolving also stopped the first-response timer, which had no reply before it.
		assertThat(timer(ticket, "FIRST_RESPONSE", "2026-12-22T09:00:00Z").state()).isEqualTo("MET");

		// Reopened on Tuesday at 10:00: the resolved spell becomes a pause, and the clock carries on.
		inTx(() -> {
			sla.statusChanged(ticket, "RESOLVED", "OPEN", Instant.parse("2026-12-22T10:00:00Z"));
			return null;
		});
		TimerView reopened = timer(ticket, "RESOLUTION", "2026-12-22T11:00:00Z");
		assertThat(reopened.state()).isEqualTo("RUNNING");
		assertThat(reopened.elapsedSeconds()).isEqualTo(5 * 3600);
		assertThat(reopened.explanation()).contains(
				"Not counted: waiting on the customer, Mon 21 Dec, 09:00–11:00 (2 h of business time)",
				"Not counted: resolved until reopened, Mon 21 Dec, 13:00 – Tue 22 Dec, 10:00 (7 h of business time)");
	}

	@Test
	void theCheckRecordsBreachesNotifiesAndRunsRulesOnce() throws Exception {
		postAs(admin, "/api/v1/escalation-rules", """
				{"name": "Resolution overdue: escalate", "firesOn": "BREACH", "timerKind": "RESOLUTION",
				 "notifyTeamLeads": true, "markEscalated": true, "raisePriority": false, "active": true}
				""").andExpect(status().isCreated());
		postAs(agent, "/api/v1/escalation-rules", """
				{"name": "Not allowed", "firesOn": "BREACH", "notifyTeamLeads": true, "active": true}
				""").andExpect(status().isForbidden());
		postAs(admin, "/api/v1/escalation-rules", """
				{"name": "Does nothing", "firesOn": "BREACH", "active": true}
				""").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("no_actions"));

		// Assigned by the admin, so the agent is told.
		String id = create(admin, "URGENT", ", \"assigneeId\": \"%s\"".formatted(user("aga")));
		UUID ticket = restart(id, "URGENT", "2026-12-01T09:00:00Z");
		// Around the clock (no calendar): a day later both targets are long past.
		int changes = inTx(() -> sla.check(Instant.parse("2026-12-02T09:00:00Z"), org));
		assertThat(changes).isEqualTo(2);

		getAs(agent, "/api/v1/tickets/" + id)
			.andExpect(jsonPath("$.status").value("ESCALATED"))
			.andExpect(jsonPath("$.events[*].kind", hasItems("SLA_BREACHED", "RULE")))
			.andExpect(jsonPath("$.events[*].to", hasItem("Resolution overdue: escalate")));
		assertThat(jdbc.sql("SELECT count(*) FROM ticket_event WHERE kind = 'SLA_BREACHED'").query(Integer.class).single())
			.isEqualTo(2);
		getAs(agent, "/api/v1/notifications")
			.andExpect(jsonPath("$.unread").value(3))
			.andExpect(jsonPath("$.items[*].kind", contains("ASSIGNED", "SLA_BREACHED", "SLA_BREACHED")))
			.andExpect(jsonPath("$.items[*].title", hasItem("Assigned to you: T-1001")));
		getAs(lead, "/api/v1/notifications")
			.andExpect(jsonPath("$.items[0].kind").value("ESCALATED"))
			.andExpect(jsonPath("$.items[0].title").value("Escalated: T-1001 (Resolution overdue: escalate)"));
		getAs(agent, "/api/v1/tickets?queue=AT_RISK").andExpect(jsonPath("$.items[0].sla").value("BREACHED"));
		getAs(agent, "/api/v1/tickets/queues").andExpect(jsonPath("$.atRisk").value(1));
		assertThat(jdbc.sql("SELECT count(*) FROM audit_event WHERE action = 'sla.rule_applied'").query(Integer.class).single())
			.isEqualTo(1);

		// Running again changes nothing.
		assertThat(inTx(() -> sla.check(Instant.parse("2026-12-02T10:00:00Z"), org))).isZero();
		assertThat(jdbc.sql("SELECT count(*) FROM notification").query(Integer.class).single()).isEqualTo(4);
	}

	@Test
	void theCheckWarnsBeforeTheTarget() throws Exception {
		String id = create(admin, "NORMAL", ", \"assigneeId\": \"%s\"".formatted(user("aga")));
		UUID ticket = restart(id, "NORMAL", "2026-12-01T09:00:00Z");
		// Seven of the first response's eight hours.
		assertThat(inTx(() -> sla.check(Instant.parse("2026-12-01T16:00:00Z"), org))).isEqualTo(1);
		assertThat(jdbc.sql("SELECT warned_at IS NOT NULL AND breached_at IS NULL FROM sla_timer WHERE ticket_id = :id AND kind = 'FIRST_RESPONSE'")
			.param("id", ticket).query(Boolean.class).single()).isTrue();
		getAs(agent, "/api/v1/notifications").andExpect(jsonPath("$.items[*].kind", hasItem("SLA_WARNING")))
			.andExpect(jsonPath("$.items[*].title", hasItem("Due soon: first response on T-1001")));
		getAs(agent, "/api/v1/tickets?queue=AT_RISK").andExpect(jsonPath("$.items[0].sla").value("WARNING"));
	}

	@Test
	void notificationsAreReadAndFollowEachPersonsSettings() throws Exception {
		create(admin, "NORMAL", ", \"assigneeId\": \"%s\"".formatted(user("aga")));
		assertThat(jdbc.sql("SELECT count(*) FROM email_message WHERE kind = 'NOTIFICATION' AND to_address = 'aga@example.test'")
			.query(Integer.class).single()).isEqualTo(1);
		String item = json(getAs(agent, "/api/v1/notifications").andExpect(jsonPath("$.unread").value(1)).andReturn(),
				"$.items[0].id");
		// Nobody else can mark it read.
		postAs(lead, "/api/v1/notifications/" + item + "/read", "").andExpect(status().isNotFound());
		postAs(agent, "/api/v1/notifications/" + item + "/read", "").andExpect(status().isNoContent());
		getAs(agent, "/api/v1/notifications").andExpect(jsonPath("$.unread").value(0))
			.andExpect(jsonPath("$.items[0].read").value(true));

		getAs(agent, "/api/v1/notifications/settings")
			.andExpect(jsonPath("$.settings[0].kind").value("ASSIGNED"))
			.andExpect(jsonPath("$.settings[0].byEmail").value(true))
			.andExpect(jsonPath("$.settings[2].kind").value("SLA_WARNING"))
			.andExpect(jsonPath("$.settings[2].byEmail").value(false));
		putAs(agent, "/api/v1/notifications/settings", """
				{"settings": [{"kind": "ASSIGNED", "inApp": false, "byEmail": false}]}
				""").andExpect(status().isOk())
			.andExpect(jsonPath("$.settings[0].inApp").value(false));
		create(admin, "NORMAL", ", \"assigneeId\": \"%s\"".formatted(user("aga")));
		getAs(agent, "/api/v1/notifications").andExpect(jsonPath("$.items.length()").value(1));
		assertThat(jdbc.sql("SELECT count(*) FROM email_message WHERE kind = 'NOTIFICATION'").query(Integer.class).single())
			.isEqualTo(1);
		// Taking a ticket yourself doesn't notify you.
		create(agent, "NORMAL", ", \"assigneeId\": \"%s\"".formatted(user("aga")));
		assertThat(jdbc.sql("SELECT count(*) FROM notification").query(Integer.class).single()).isEqualTo(1);
	}
}
