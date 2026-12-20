package com.supportpulse.demo;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.supportpulse.sla.BusinessTime;
import com.supportpulse.sla.BusinessTime.Calendar;
import com.supportpulse.sla.SlaService;

/**
 * Six months of finished tickets behind the demo's story, so the analytics have something
 * to show. Written in batches rather than one action at a time, to keep opening a demo quick, but
 * with the same rows the app would have left: events, messages, timers, pauses and ratings. The
 * same every time (a fixed seed), apart from the dates.
 */
@Component
class DemoHistory {

	/** A support team, its business hours and who answered. */
	record Team(UUID id, UUID calendarId, List<UUID> agents) {
	}

	record Person(UUID contactId, UUID companyId, String firstName) {
	}

	record Setup(UUID org, String prefix, Map<String, UUID> categories, Map<String, Team> teamOf, List<Person> people,
			Map<String, int[]> targetHours) {
	}

	private record Topic(String category, int weight, String[][] questions) {
	}

	private static final List<Topic> TOPICS = List.of(
			new Topic("Bookings & calendar", 22, new String[][] {
					{ "Move a block of appointments", "One of our therapists is ill tomorrow. Can we move all her appointments at once?" },
					{ "Client can't see free slots", "A client says our page shows no free times next week, but we have plenty." },
					{ "Two rooms for one class", "We split a big class over two rooms. How do we set that up?" },
					{ "Set different hours in summer", "We open earlier in July and August. Can opening hours change by season?" },
					{ "Appointment vanished from the calendar", "An appointment I made this morning isn't on the calendar any more." } }),
			new Topic("Billing & plans", 16, new String[][] {
					{ "Change our billing email", "Invoices go to someone who left. Please send them to our office address." },
					{ "What happens if we downgrade?", "We have fewer staff in winter. What do we lose on the smaller plan?" },
					{ "Need a copy of an old invoice", "Our accountant needs the invoice from three months ago." },
					{ "Card payment for the plan failed", "We got an email that our payment failed, but the card works elsewhere." } }),
			new Topic("SMS & email reminders", 15, new String[][] {
					{ "Reminders sent twice", "Several clients got the same reminder two times yesterday." },
					{ "Client didn't get a reminder", "A client missed her appointment and says no reminder came." },
					{ "Change the wording of reminders", "Can we add our parking instructions to the reminder text?" },
					{ "Stop reminders for one client", "One client doesn't want any texts. How do I switch them off for her?" } }),
			new Topic("Account & login", 14, new String[][] {
					{ "New manager needs access", "Our new manager starts on Monday and needs to see reports." },
					{ "Can't change my email address", "The page says my new address is already in use." },
					{ "Signed out all the time", "The front desk computer asks us to sign in every hour." },
					{ "Remove a former colleague", "Someone left last week. How do I remove their access?" } }),
			new Topic("Integrations & API", 12, new String[][] {
					{ "Calendar sync is slow", "New appointments take half an hour to show in our calendar app." },
					{ "API returns error 429", "Our script gets error 429 when it reads all bookings. What is the limit?" },
					{ "Connect our accounting software", "Can sales go to our accounting software every day?" },
					{ "Webhook for cancelled bookings", "Is there a webhook when a client cancels?" } }),
			new Topic("Bug report", 10, new String[][] {
					{ "Report shows the wrong month", "The sales report for last month shows figures from the month before." },
					{ "Save button does nothing", "When I edit a service and press Save, nothing happens." },
					{ "Photos upload sideways", "Photos I take on my phone appear rotated on our page." },
					{ "Search doesn't find clients", "Searching by phone number finds nobody, even clients I can see." } }),
			new Topic("Payments & payouts", 7, new String[][] {
					{ "Payout smaller than expected", "Our last payout is lower than the sales in the report." },
					{ "Client charged the wrong amount", "A client paid the full price although she had a discount." },
					{ "Turn on payment when booking", "We'd like clients to pay when they book. How do we start?" } }),
			new Topic("Feature request", 4, new String[][] {
					{ "Gift vouchers", "Clients keep asking for gift vouchers. Are they planned?" },
					{ "Colours for staff on the calendar", "It would be great if each person had their own colour." } }));

	private static final String[] PRIORITIES = { "NORMAL", "NORMAL", "NORMAL", "NORMAL", "NORMAL", "NORMAL", "HIGH", "HIGH",
			"LOW", "LOW", "URGENT" };
	private static final String[] GOOD = { "Quick and clear, thank you.", "Solved in one go.", null, null, null };
	private static final String[] POOR = { "Took too long.", "I had to explain it twice.", null };

	private static final String TICKETS = """
			INSERT INTO ticket (id, organization_id, number, subject, description, status, priority, channel, requester_id,
			                    company_id, category_id, team_id, assignee_id, idempotency_key, created_at, updated_at,
			                    resolved_at, closed_at, first_responded_at)
			VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
			""";
	private static final String EVENTS = """
			INSERT INTO ticket_event (organization_id, ticket_id, actor_id, kind, from_value, to_value, created_at)
			VALUES (?, ?, ?, ?, ?, ?, ?)
			""";
	private static final String MESSAGES = """
			INSERT INTO ticket_message (id, organization_id, ticket_id, visibility, author_kind, author_user_id, author_contact_id,
			                            body, created_at)
			VALUES (?, ?, ?, 'PUBLIC', ?, ?, ?, ?, ?)
			""";
	private static final String TIMERS = """
			INSERT INTO sla_timer (id, organization_id, ticket_id, kind, target_minutes, started_at, stopped_at, warned_at,
			                       breached_at)
			VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
			""";
	private static final String PAUSES = """
			INSERT INTO sla_pause (id, organization_id, timer_id, reason, started_at, ended_at) VALUES (?, ?, ?, ?, ?, ?)
			""";
	private static final String RATINGS = """
			INSERT INTO satisfaction (ticket_id, organization_id, contact_id, score, comment, created_at) VALUES (?, ?, ?, ?, ?, ?)
			""";

	private final JdbcTemplate batch;
	private final JdbcClient jdbc;
	private final SlaService sla;

	DemoHistory(JdbcTemplate batch, JdbcClient jdbc, SlaService sla) {
		this.batch = batch;
		this.jdbc = jdbc;
		this.sla = sla;
	}

	/** Everyone who may have written in. Rosa's own requests are part of the story, so she is left out. */
	List<Person> people(UUID org, UUID except) {
		return jdbc.sql("SELECT id, company_id, full_name FROM contact WHERE organization_id = :org AND id <> :except ORDER BY email")
			.param("org", org)
			.param("except", except)
			.query((rs, n) -> new Person(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
					rs.getString(3).split(" ")[0]))
			.list();
	}

	private static final class Rows {

		final List<Object[]> tickets = new ArrayList<>();
		final List<Object[]> events = new ArrayList<>();
		final List<Object[]> messages = new ArrayList<>();
		final List<Object[]> timers = new ArrayList<>();
		final List<Object[]> pauses = new ArrayList<>();
		final List<Object[]> ratings = new ArrayList<>();
		final Map<UUID, String> names = new HashMap<>();
	}

	private record Start(Instant at, Topic topic) {
	}

	/** Writes the finished tickets created from 26 weeks until a week before {@code now}. Returns how many. */
	int write(Setup setup, Instant now) {
		Random random = new Random(20_261_221);
		Map<UUID, Calendar> calendars = new HashMap<>();
		setup.teamOf().values().forEach(t -> calendars.computeIfAbsent(t.calendarId(), sla::calendar));
		List<Start> starts = new ArrayList<>();
		for (int daysAgo = 182; daysAgo >= 7; daysAgo--) {
			double progress = (182 - daysAgo) / 175.0;
			LocalDate day = now.atZone(ZoneOffset.UTC).toLocalDate().minusDays(daysAgo);
			boolean weekend = day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY;
			// The story has its own tickets in the last three weeks, so fewer are needed there.
			double share = daysAgo < 19 ? 0.65 : 1;
			// A growing company: about 8 requests a week at first, 13 by now.
			double expected = weekend ? 0.3 : 1.5 + progress + (random.nextDouble() - 0.5) * 1.6;
			int count = (int) Math.floor(Math.max(0, expected) * share + random.nextDouble());
			for (int i = 0; i < count; i++) {
				Topic topic = pick(random);
				Calendar calendar = calendars.get(setup.teamOf().get(topic.category()).calendarId());
				LocalTime time = LocalTime.of(7 + random.nextInt(12), random.nextInt(60), random.nextInt(60));
				starts.add(new Start(day.atTime(time).atZone(calendar.zone()).toInstant(), topic));
			}
		}
		starts.sort(Comparator.comparing(Start::at));
		Rows rows = new Rows();
		jdbc.sql("SELECT u.id, u.full_name FROM membership m JOIN app_user u ON u.id = m.user_id WHERE m.organization_id = :org")
			.param("org", setup.org())
			.query((rs, n) -> rows.names.put(rs.getObject(1, UUID.class), rs.getString(2)))
			.list();
		for (Start s : starts) {
			one(setup, calendars.get(setup.teamOf().get(s.topic().category()).calendarId()), s, random, now, rows);
		}
		batch.batchUpdate(TICKETS, rows.tickets);
		batch.batchUpdate(EVENTS, rows.events);
		batch.batchUpdate(MESSAGES, rows.messages);
		batch.batchUpdate(TIMERS, rows.timers);
		batch.batchUpdate(PAUSES, rows.pauses);
		batch.batchUpdate(RATINGS, rows.ratings);
		// The story's tickets carry on from here.
		jdbc.sql("INSERT INTO ticket_sequence (organization_id, next_value) VALUES (:org, :next)")
			.param("org", setup.org())
			.param("next", 1001 + rows.tickets.size())
			.update();
		return rows.tickets.size();
	}

	private void one(Setup setup, Calendar calendar, Start start, Random random, Instant now, Rows rows) {
		Topic topic = start.topic();
		Team team = setup.teamOf().get(topic.category());
		String priority = topic.category().equals("Feature request") ? "LOW" : PRIORITIES[random.nextInt(PRIORITIES.length)];
		int[] target = setup.targetHours().get(priority);
		// The teams got better at it: one in five late at first, one in twelve by now.
		double late = 0.20 - 0.12 * Math.min(1, (182 - Duration.between(start.at(), now).toDays()) / 163.0);
		long first = seconds(target[0], random, late);
		long work = Math.max(first + 900, seconds(target[1], random, late));

		Instant created = start.at();
		Instant replied = BusinessTime.add(calendar, created, first);
		boolean asked = random.nextDouble() < 0.45;
		Instant carriedOn = asked ? BusinessTime.add(calendar, replied, 3600L * (1 + random.nextInt(10))) : replied;
		Instant resolved = BusinessTime.add(calendar, carriedOn, work - first);
		boolean reopened = random.nextDouble() < 0.07;
		Instant back = reopened ? BusinessTime.add(calendar, resolved, 3600L * (2 + random.nextInt(8))) : null;
		Instant done = reopened ? BusinessTime.add(calendar, back, 1800L * (2 + random.nextInt(8))) : resolved;
		Instant closed = done.plusSeconds(5 * 86_400);
		// Only finished tickets: anything that would still be open now is left to the story.
		if (!done.isBefore(now)) {
			return;
		}
		// Resolved in the last five days, so not closed yet.
		boolean waiting = !closed.isBefore(now);

		UUID id = UUID.randomUUID();
		UUID org = setup.org();
		UUID agent = team.agents().get(random.nextInt(team.agents().size()));
		Person person = setup.people().get(random.nextInt(setup.people().size()));
		String[] question = topic.questions()[random.nextInt(topic.questions().length)];
		String channel = random.nextInt(10) < 5 ? "EMAIL" : random.nextInt(10) < 7 ? "PORTAL" : "AGENT";
		rows.tickets.add(new Object[] { id, org, setup.prefix() + (1001 + rows.tickets.size()), question[0], question[1],
				waiting ? "RESOLVED" : "CLOSED", priority, channel, person.contactId(), person.companyId(), setup.categories().get(topic.category()), team.id(),
				agent, "history-" + id, ts(created), ts(waiting ? done : closed), ts(done),
				waiting ? null : ts(closed), ts(replied) });

		UUID firstTimer = UUID.randomUUID();
		UUID workTimer = UUID.randomUUID();
		Instant firstDue = first > target[0] * 3600L ? BusinessTime.add(calendar, created, target[0] * 3600L) : null;
		long total = work + (reopened ? BusinessTime.count(calendar, back, done).seconds() : 0);
		Instant workDue = work > target[1] * 3600L ? BusinessTime.add(calendar, carriedOn, Math.max(0, target[1] * 3600L - first))
				: total > target[1] * 3600L ? BusinessTime.add(calendar, back, target[1] * 3600L - work) : null;
		rows.timers.add(new Object[] { firstTimer, org, id, "FIRST_RESPONSE", target[0] * 60, ts(created), ts(replied),
				ts(firstDue), ts(firstDue) });
		rows.timers.add(new Object[] { workTimer, org, id, "RESOLUTION", target[1] * 60, ts(created), ts(done), ts(workDue),
				ts(workDue) });

		List<Object[]> events = new ArrayList<>();
		// The agent took it on the way to the first reply.
		Instant taken = created.plusSeconds(Duration.between(created, replied).getSeconds() / 2);
		event(events, org, id, null, "CREATED", null, channel, created);
		event(events, org, id, agent, "ASSIGNEE", null, rows.names.get(agent), taken);
		event(events, org, id, agent, "STATUS", "NEW", "OPEN", taken);
		if (firstDue != null) {
			event(events, org, id, null, "SLA_BREACHED", null, "FIRST_RESPONSE", firstDue);
		}
		if (workDue != null) {
			event(events, org, id, null, "SLA_BREACHED", null, "RESOLUTION", workDue);
		}
		String hi = "Hi " + person.firstName() + ",\n\n";
		if (asked) {
			message(rows, org, id, agent, null, hi + "Thanks for getting in touch. Which location is this for?", replied);
			message(rows, org, id, null, person.contactId(), "It's for our main location. Thanks!", carriedOn);
			event(events, org, id, agent, "STATUS", "OPEN", "PENDING", replied);
			event(events, org, id, null, "STATUS", "PENDING", "OPEN", carriedOn);
			rows.pauses.add(new Object[] { UUID.randomUUID(), org, workTimer, "PENDING", ts(replied), ts(carriedOn) });
		}
		else {
			message(rows, org, id, agent, null, hi + "Thanks for getting in touch. I'm looking into this now.", replied);
		}
		message(rows, org, id, agent, null, hi + "This is sorted now. Let me know if anything else comes up.", resolved);
		event(events, org, id, agent, "STATUS", "OPEN", "RESOLVED", resolved);
		if (reopened) {
			message(rows, org, id, null, person.contactId(), "Sorry, it's happening again.", back);
			message(rows, org, id, agent, null, hi + "Thanks for telling us. We found what was left and fixed it.", done);
			event(events, org, id, null, "STATUS", "RESOLVED", "OPEN", back);
			event(events, org, id, agent, "STATUS", "OPEN", "RESOLVED", done);
			rows.pauses.add(new Object[] { UUID.randomUUID(), org, workTimer, "RESOLVED", ts(resolved), ts(back) });
		}
		if (!waiting) {
			event(events, org, id, null, "STATUS", "RESOLVED", "CLOSED", closed);
		}
		events.sort(Comparator.comparing(e -> (Timestamp) e[6]));
		rows.events.addAll(events);

		Instant rated = done.plusSeconds(600 + random.nextInt(86_400));
		if (random.nextDouble() < 0.42 && rated.isBefore(now)) {
			double mood = random.nextDouble() + (total > target[1] * 3600L ? 0.35 : 0) + (reopened ? 0.2 : 0);
			String score = mood < 0.82 ? "GOOD" : mood < 1.0 ? "OKAY" : "POOR";
			String comment = score.equals("GOOD") ? GOOD[random.nextInt(GOOD.length)]
					: score.equals("POOR") ? POOR[random.nextInt(POOR.length)] : null;
			rows.ratings.add(new Object[] { id, org, person.contactId(), score, comment, ts(rated) });
		}
	}

	/** Business seconds used: usually well inside the target, sometimes past it. */
	private static long seconds(int targetHours, Random random, double late) {
		double share = random.nextDouble() < late ? 1.05 + random.nextDouble() * 0.6 : 0.08 + random.nextDouble() * 0.8;
		return (long) (targetHours * 3600L * share);
	}

	private static Topic pick(Random random) {
		int at = random.nextInt(TOPICS.stream().mapToInt(Topic::weight).sum());
		for (Topic t : TOPICS) {
			at -= t.weight();
			if (at < 0) {
				return t;
			}
		}
		throw new IllegalStateException();
	}

	private static void event(List<Object[]> events, UUID org, UUID ticket, UUID actor, String kind, String from, String to,
			Instant at) {
		events.add(new Object[] { org, ticket, actor, kind, from, to, ts(at) });
	}

	private static void message(Rows rows, UUID org, UUID ticket, UUID agent, UUID contact, String body, Instant at) {
		rows.messages.add(new Object[] { UUID.randomUUID(), org, ticket, agent != null ? "AGENT" : "CUSTOMER", agent, contact,
				body, ts(at) });
	}

	private static Timestamp ts(Instant at) {
		return at == null ? null : Timestamp.from(at);
	}
}
