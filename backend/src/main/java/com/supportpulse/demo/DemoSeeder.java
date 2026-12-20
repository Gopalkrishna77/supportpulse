package com.supportpulse.demo;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.supportpulse.customers.DemoCustomers;
import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.DemoAccounts;
import com.supportpulse.identity.OrganizationProfile;
import com.supportpulse.identity.Role;
import com.supportpulse.inbound.DemoInbound;
import com.supportpulse.knowledge.DemoKnowledge;
import com.supportpulse.sla.DemoSla;
import com.supportpulse.teams.DemoTeams;
import com.supportpulse.tickets.DemoTickets;

/**
 * Fills a demo sandbox: Cloudharbor, a fictional company that sells online booking software to
 * clinics, gyms and salons, with a Customer Care team in London and Technical Support in Toronto.
 * Every name, company and address is invented; email addresses use the reserved .example domain.
 */
@Component
class DemoSeeder {

	static final String OWNER_NAME = "Demo Visitor";

	/** The support staff, by role. Leads first; the analyst only reads. */
	static final List<DemoAccounts.Teammate> STAFF = List.of(
			new DemoAccounts.Teammate("Amelia Hart", Role.TEAM_LEAD),
			new DemoAccounts.Teammate("Marcus Webb", Role.TEAM_LEAD),
			new DemoAccounts.Teammate("Sofia Rossi", Role.AGENT),
			new DemoAccounts.Teammate("Lucas Moreau", Role.AGENT),
			new DemoAccounts.Teammate("Hana Sato", Role.AGENT),
			new DemoAccounts.Teammate("Ethan Clarke", Role.AGENT),
			new DemoAccounts.Teammate("Grace Liu", Role.AGENT),
			new DemoAccounts.Teammate("Oliver Brandt", Role.ANALYST));

	/** Everyone with an account: the staff, and one customer for the portal. */
	static final List<DemoAccounts.Teammate> PEOPLE = java.util.stream.Stream
		.concat(STAFF.stream(), java.util.stream.Stream.of(new DemoAccounts.Teammate("Rosa Diaz", Role.CUSTOMER)))
		.toList();

	/** Ratings customers gave, by ticket subject. */
	private static final Map<String, String[]> RATINGS = Map.of(
			"Add a second front desk login", new String[] { "GOOD", "Quick and clear, thank you!" },
			"Change appointment length", new String[] { "GOOD", null },
			"Webhook retries", new String[] { "OKAY", "Took a while, but it works now." },
			"App crashes when opening the schedule", new String[] { "GOOD", "Fixed the same day." },
			"Deposit for long appointments", new String[] { "GOOD", null },
			"Two-factor sign-in", new String[] { "GOOD", null },
			"Charged twice this month", new String[] { "POOR", "I had to ask twice before the refund came through." },
			"Online booking page down", new String[] { "OKAY", "Glad it's back, but we lost a morning of bookings." },
			"Holiday closing dates", new String[] { "GOOD", "Exactly what I needed." },
			"Former employee still has access", new String[] { "GOOD", "Thanks for acting so fast." });

	private record Company(String name, String domain, String country, String[][] people) {
	}

	private static final List<Company> COMPANIES = List.of(
			new Company("Maple Grove Dental", "maplegrovedental.example", "CA",
					new String[][] { { "Claire Dubois", "claire", "Practice manager" }, { "Ravi Mehta", "ravi", "Receptionist" } }),
			new Company("Northshore Fitness", "northshorefitness.example", "AU",
					new String[][] { { "Jack Thompson", "jack", "Owner" }, { "Mia Nguyen", "mia", "Front desk" } }),
			new Company("Bella Forma Salon", "bellaforma.example", "IT",
					new String[][] { { "Giulia Bianchi", "giulia", "Owner" } }),
			new Company("Kensington Physio", "kensingtonphysio.example", "GB",
					new String[][] { { "Henry Walsh", "henry", "Clinic director" }, { "Priya Shah", "priya", "Physiotherapist" } }),
			new Company("Lakeside Yoga", "lakesideyoga.example", "US",
					new String[][] { { "Rosa Diaz", "rosa", "Studio manager" }, { "Ben Carter", "ben", "Instructor" } }),
			new Company("Harbourview Vets", "harbourviewvets.example", "NZ",
					new String[][] { { "Aroha Wilson", "aroha", "Practice manager" } }),
			new Company("Fjord Massage Studio", "fjordmassage.example", "NO",
					new String[][] { { "Ingrid Larsen", "ingrid", "Owner" } }),
			new Company("Sunset Pilates", "sunsetpilates.example", "US",
					new String[][] { { "Kayla Brooks", "kayla", "Owner" }, { "Diego Alvarez", "diego", "Studio assistant" } }),
			new Company("Rue Verte Coiffure", "rueverte.example", "FR",
					new String[][] { { "Camille Laurent", "camille", "Manager" } }),
			new Company("Alpine Physio Clinic", "alpinephysio.example", "CH",
					new String[][] { { "Lukas Meier", "lukas", "IT contact" }, { "Elena Weber", "elena", "Office manager" } }));

	/**
	 * One ticket: who asked, what about, how long ago (hours), who works it, and where it ended up.
	 * {@code end} is NEW, OPEN, PENDING, ESCALATED, RESOLVED or CLOSED.
	 */
	private record T(String requester, String category, String priority, double hoursAgo, String assignee, String end,
			String subject, String description, List<String> tags) {

		/** Contacts' email names are their first names. */
		String requesterFirstName() {
			return Character.toUpperCase(requester.charAt(0)) + requester.substring(1);
		}
	}

	private static final List<T> TICKETS = List.of(
			new T("claire", "Bookings & calendar", "HIGH", 2, null, "NEW", "Double bookings since this morning",
					"Two patients were booked into the same 9:30 slot with Dr Patel today. This has happened three times since 8am.",
					List.of("double-booking")),
			new T("jack", "Payments & payouts", "URGENT", 3, "Amelia Hart", "ESCALATED", "Payouts missing for 3 days",
					"We haven't received our card payouts since Monday. Our bank says nothing is pending from you.",
					List.of("payouts")),
			new T("giulia", "SMS & email reminders", "NORMAL", 5, null, "NEW", "Reminder texts arrive in English",
					"Our clients get their reminder text in English even though the salon language is set to Italian.",
					List.of("sms", "language")),
			new T("henry", "Account & login", "HIGH", 6, "Sofia Rossi", "OPEN", "Locked out after password reset",
					"I reset my password and now the sign-in page says my account is locked. I'm the only admin.",
					List.of("login")),
			new T("rosa", "Billing & plans", "NORMAL", 9, "Demo Visitor", "OPEN", "Upgrade to the Studio plan",
					"We'd like to move from Starter to Studio before our new instructors join next month. What changes?",
					List.of("upgrade")),
			new T("aroha", "Integrations & API", "HIGH", 11, "Hana Sato", "OPEN", "Google Calendar sync stopped",
					"Appointments stopped appearing in our vets' Google calendars yesterday afternoon.",
					List.of("google-calendar", "sync")),
			new T("ingrid", "Bookings & calendar", "LOW", 20, null, "NEW", "Can clients book two services at once?",
					"Some clients want a massage and a sauna session back to back. Is there a way to book both together?",
					List.of()),
			new T("kayla", "Bug report", "NORMAL", 26, "Ethan Clarke", "PENDING", "Class list shows wrong capacity",
					"The reformer class shows 12 places but we only have 8 machines. Changing it doesn't save.",
					List.of("classes")),
			new T("camille", "Billing & plans", "NORMAL", 30, "Lucas Moreau", "PENDING", "VAT number missing on invoice",
					"Our December invoice doesn't show our VAT number, so our accountant can't claim it back.",
					List.of("invoice", "vat")),
			new T("lukas", "Integrations & API", "NORMAL", 34, "Marcus Webb", "OPEN", "API key permissions",
					"Can we create an API key that can read bookings but not change them? Our reporting tool only needs to read.",
					List.of("api")),
			new T("mia", "Account & login", "NORMAL", 40, "Grace Liu", "RESOLVED", "Add a second front desk login",
					"We hired a second receptionist. How do I give her her own login without sharing mine?",
					List.of("users")),
			new T("ravi", "SMS & email reminders", "HIGH", 46, "Hana Sato", "ESCALATED", "Reminder emails going to spam",
					"Several patients say our reminder emails land in their spam folder since last week.",
					List.of("email-delivery")),
			new T("diego", "Feature request", "LOW", 52, null, "NEW", "Waitlist for full classes",
					"It would be great if clients could join a waitlist when a class is full and get notified.",
					List.of("waitlist")),
			new T("priya", "Bookings & calendar", "NORMAL", 60, "Sofia Rossi", "RESOLVED", "Change appointment length",
					"Follow-up appointments should be 30 minutes, not 45. Where do I change this?", List.of()),
			new T("rosa", "Payments & payouts", "NORMAL", 70, "Lucas Moreau", "RESOLVED", "Refund a class pass",
					"A client bought a 10-class pass by mistake. How do I refund it?", List.of("refund")),
			new T("elena", "Billing & plans", "LOW", 76, "Grace Liu", "OPEN", "Annual billing discount",
					"Is there a discount if we pay for the year instead of monthly?", List.of("pricing")),
			new T("claire", "Integrations & API", "NORMAL", 90, "Ethan Clarke", "RESOLVED", "Webhook retries",
					"Our practice system missed a webhook during an outage. Do you retry failed webhooks?",
					List.of("api", "webhooks")),
			new T("jack", "Bug report", "HIGH", 100, "Hana Sato", "RESOLVED", "App crashes when opening the schedule",
					"The iPad app closes as soon as I open the week view. Reinstalling didn't help.",
					List.of("ios", "crash")),
			new T("rosa", "SMS & email reminders", "NORMAL", 110, "Demo Visitor", "PENDING", "Reminder timing",
					"Can reminders go out 48 hours before instead of 24? Some clients need more notice.", List.of("sms")),
			new T("henry", "Feature request", "LOW", 130, null, "OPEN", "Export notes to PDF",
					"Our physios want to export treatment notes as PDFs to share with GPs.", List.of("export")),
			new T("giulia", "Payments & payouts", "NORMAL", 150, "Lucas Moreau", "CLOSED", "Deposit for long appointments",
					"Can I ask for a deposit when someone books a colour appointment longer than two hours?",
					List.of("deposits")),
			new T("aroha", "Account & login", "NORMAL", 170, "Sofia Rossi", "CLOSED", "Two-factor sign-in",
					"Does Cloudharbor support two-factor sign-in? Our insurer asks us to turn it on.", List.of("security")),
			new T("kayla", "Billing & plans", "NORMAL", 200, "Grace Liu", "CLOSED", "Charged twice this month",
					"I see two charges for our subscription on the 1st. Please refund one.", List.of("refund", "invoice")),
			new T("lukas", "Bug report", "URGENT", 230, "Marcus Webb", "CLOSED", "Online booking page down",
					"Our booking page shows an error for every visitor. We are losing bookings.",
					List.of("outage", "booking-page")),
			new T("ingrid", "SMS & email reminders", "LOW", 260, "Ethan Clarke", "CLOSED", "Sender name on texts",
					"Can the reminder text come from 'Fjord Massage' instead of a number?", List.of("sms")),
			new T("mia", "Bookings & calendar", "NORMAL", 300, "Grace Liu", "CLOSED", "Holiday closing dates",
					"How do I block the studio's calendar for the public holidays?", List.of()),
			new T("camille", "Integrations & API", "NORMAL", 340, "Hana Sato", "CLOSED", "Connect Instagram booking button",
					"We want a 'Book now' button on our Instagram profile. Is that possible?", List.of("instagram")),
			new T("elena", "Account & login", "HIGH", 400, "Sofia Rossi", "CLOSED", "Former employee still has access",
					"Someone who left last month can still sign in. Please remove her access urgently.",
					List.of("security", "users")),
			new T("ben", "Feature request", "LOW", 450, null, "CLOSED", "Dark mode for the app",
					"Many instructors check the schedule late at night. A dark mode would be easier on the eyes.",
					List.of()));

	private final DemoAccounts accounts;
	private final DemoCustomers customers;
	private final DemoTeams teams;
	private final DemoTickets tickets;
	private final DemoSla sla;
	private final DemoInbound inbound;
	private final DemoHistory history;
	private final DemoKnowledge knowledge;

	DemoSeeder(DemoAccounts accounts, DemoCustomers customers, DemoTeams teams, DemoTickets tickets, DemoSla sla,
			DemoInbound inbound, DemoKnowledge knowledge, DemoHistory history) {
		this.history = history;
		this.knowledge = knowledge;
		this.inbound = inbound;
		this.accounts = accounts;
		this.customers = customers;
		this.teams = teams;
		this.tickets = tickets;
		this.sla = sla;
	}

	/** Creates and fills a sandbox in one transaction, and returns its admin. */
	@Transactional
	CurrentMember create(Duration lifetime) {
		DemoAccounts.Sandbox sandbox = accounts.create(
				new OrganizationProfile("Cloudharbor", "Cloudharbor Software Ltd", "support@cloudharbor.example",
						"+44 20 7946 0500", "https://cloudharbor.example", null, "18 Wharf Lane", "Floor 4", "London",
						null, "E14 5AB", "GB", "GBP", "Europe/London", "CH-"),
				OWNER_NAME, PEOPLE, lifetime);
		CurrentMember admin = sandbox.owner();
		Map<String, CurrentMember> people = new HashMap<>(sandbox.teammates());
		people.put(OWNER_NAME, admin);

		// ---- Teams: London and Toronto; the visitor is on both ----
		UUID care = teams.team(admin, "Customer Care", "London. Accounts, billing, bookings and how-to questions.",
				List.of(id(people, "Amelia Hart"), id(people, "Sofia Rossi"), id(people, "Lucas Moreau"),
						id(people, "Grace Liu"), admin.userId()));
		UUID tech = teams.team(admin, "Technical Support", "Toronto. Integrations, the API, reminders and bugs.",
				List.of(id(people, "Marcus Webb"), id(people, "Hana Sato"), id(people, "Ethan Clarke"), admin.userId()));

		// ---- Service levels: each team's business hours, targets and escalation rules ----
		UUID org = admin.organizationId();
		UUID london = sla.weekdays(org, care, "London office hours", "Europe/London", 8, 18);
		UUID toronto = sla.weekdays(org, tech, "Toronto office hours", "America/Toronto", 9, 17);
		Map<String, int[]> targets = Map.of("URGENT", new int[] { 1, 8 }, "HIGH", new int[] { 4, 24 }, "NORMAL",
				new int[] { 8, 40 }, "LOW", new int[] { 24, 80 });
		sla.targets(org, 75, targets);
		sla.rule(org, "Urgent first reply overdue: tell the team leads", "BREACH", "FIRST_RESPONSE", "URGENT", true, false,
				false);
		sla.rule(org, "Resolution overdue: escalate", "BREACH", "RESOLUTION", null, true, false, true);
		sla.rule(org, "High priority nearly due: raise to urgent", "WARNING", "RESOLUTION", "HIGH", false, true, false);

		// ---- Categories, each routed to a team ----
		Map<String, UUID> categories = new HashMap<>();
		Map<String, CurrentMember> leads = new HashMap<>();
		for (String name : List.of("Account & login", "Billing & plans", "Bookings & calendar", "Payments & payouts",
				"Feature request")) {
			categories.put(name, tickets.category(admin, name, care));
			leads.put(name, people.get("Amelia Hart"));
		}
		for (String name : List.of("Integrations & API", "SMS & email reminders", "Bug report")) {
			categories.put(name, tickets.category(admin, name, tech));
			leads.put(name, people.get("Marcus Webb"));
		}

		// ---- Client companies and their people ----
		Map<String, UUID> contacts = new HashMap<>();
		for (Company c : COMPANIES) {
			customers.company(admin, c.name(), c.domain(), c.country());
			for (String[] p : c.people()) {
				contacts.put(p[1], customers.contact(admin, p[0], p[1] + "@" + c.domain(), p[2]));
			}
		}

		// ---- Saved replies everyone can use ----
		CurrentMember amelia = people.get("Amelia Hart");
		tickets.savedReply(amelia, "Thanks for your patience",
				"Hi {{customer.firstName}},\n\nThanks for your patience while we looked into this.\n\n{{agent.firstName}}");
		tickets.savedReply(amelia, "How to add a team member",
				"Hi {{customer.firstName}},\n\nGo to Settings > Team > Invite, enter their email address and choose a role. They get an email with a link to set their password.\n\n{{agent.firstName}}");
		tickets.savedReply(people.get("Marcus Webb"), "Ask for a screenshot",
				"Hi {{customer.firstName}},\n\nCould you send a screenshot of what you see, and the time it happened? That helps us find it in our logs.\n\n{{agent.firstName}}");
		tickets.savedReply(people.get("Marcus Webb"), "Calendar sync: reconnect",
				"Hi {{customer.firstName}},\n\nPlease go to Settings > Integrations, choose Disconnect next to Google Calendar, then Connect again. Appointments from the last 30 days sync again within a few minutes.\n\n{{agent.firstName}}");

		// ---- Rosa Diaz of Lakeside Yoga can sign in to the portal ----
		customers.linkPortal(contacts.get("rosa"), sandbox.teammates().get("Rosa Diaz").userId());

		// ---- Three weeks of tickets, each step at its own time ----
		Instant now = Instant.now();
		DemoHistory.Team careTeam = new DemoHistory.Team(care, london, List.of(id(people, "Amelia Hart"),
				id(people, "Sofia Rossi"), id(people, "Lucas Moreau"), id(people, "Grace Liu")));
		DemoHistory.Team techTeam = new DemoHistory.Team(tech, toronto,
				List.of(id(people, "Marcus Webb"), id(people, "Hana Sato"), id(people, "Ethan Clarke")));
		Map<String, DemoHistory.Team> teamOf = new HashMap<>();
		leads.forEach((category, lead) -> teamOf.put(category, lead == people.get("Amelia Hart") ? careTeam : techTeam));
		history.write(new DemoHistory.Setup(org, "CH-", categories, teamOf, history.people(org, contacts.get("rosa")),
				targets), now);
		Map<String, UUID> bySubject = new HashMap<>();
		for (T t : TICKETS) {
			CurrentMember lead = leads.get(t.category());
			Instant at = now.minusSeconds((long) (t.hoursAgo() * 3600));
			UUID ticket = tickets.ticket(lead, at, t.subject(), t.description(), contacts.get(t.requester()),
					categories.get(t.category()), t.priority(), null, t.tags());
			bySubject.put(t.subject(), ticket);
			if (t.assignee() == null) {
				if (!t.end().equals("NEW") && !t.end().equals("OPEN")) {
					// Answered by the lead without assigning it to anyone.
					finish(lead, ticket, contacts.get(t.requester()), at.plusSeconds(1800), t, now);
				}
				continue;
			}
			CurrentMember worker = people.get(t.assignee());
			tickets.assign(lead, at.plusSeconds(600), ticket, worker.userId());
			finish(worker, ticket, contacts.get(t.requester()), at.plusSeconds(1800), t, now);
			String[] rating = RATINGS.get(t.subject());
			if (rating != null) {
				tickets.rating(admin, earlier(at.plusSeconds(20 * 3600), now), ticket, contacts.get(t.requester()), rating[0],
						rating[1]);
			}
		}
		// ---- Help articles: written by agents, published by their team leads ----
		Map<String, UUID> articles = new HashMap<>();
		for (DemoArticles.Article a : DemoArticles.PUBLISHED) {
			articles.put(a.title(), knowledge.article(people.get(a.author()), people.get(a.lead()),
					now.minusSeconds(a.daysAgo() * 86_400L), categories.get(a.category()), a.title(), a.body()));
		}
		// One with an edit customers don't see yet, and one that is still a draft.
		knowledge.edit(people.get("Ethan Clarke"), articles.get("Change when reminders go out"), now.minusSeconds(3 * 86_400),
				"## Reminders in spam\n\nAsk clients to add **reminders@cloudharbor.example** to their contacts.");
		knowledge.article(people.get("Grace Liu"), null, now.minusSeconds(86_400), categories.get("Account & login"),
				"Import clients from a spreadsheet",
				"Save your spreadsheet as a CSV file with one client per row:\n\n- First name and last name\n- Email address or "
						+ "phone number\n\nNext: add screenshots of the import page.");

		// ---- Classification rules: suggestions an agent can accept ----
		tickets.classificationRule(amelia, "Service is down", List.of("outage", "is down", "page down", "error for every visitor"),
				categories.get("Bug report"), "URGENT", List.of("outage"));
		tickets.classificationRule(amelia, "Money is missing", List.of("payout*", "charged twice", "refund*"),
				categories.get("Payments & payouts"), "HIGH", List.of("payments"));
		tickets.classificationRule(amelia, "Can't sign in", List.of("locked out", "can't sign in", "password reset"),
				categories.get("Account & login"), "HIGH", List.of("login"));
		tickets.classificationRule(amelia, "Moving data in", List.of("import*", "spreadsheet", "csv"),
				categories.get("Account & login"), null, List.of("import"));
		tickets.classificationRule(amelia, "Ideas", List.of("it would be great if", "feature request", "dark mode"),
				categories.get("Feature request"), "LOW", List.of("idea"));

		// ---- Email and assignment: new tickets from here on are given out automatically ----
		inbound.setUp(org, care);
		teams.assignment(admin, care, "FEWEST_OPEN");
		teams.assignment(admin, tech, "ROUND_ROBIN");
		teams.away(admin, id(people, "Lucas Moreau"));
		inbound.email(org, "Ben Carter", "ben@lakesideyoga.example", "Re: [{number}] Dark mode for the app",
				"Hi again,\n\nAny news on a dark mode? Two more instructors asked me this week.\n\nBen\n\n"
						+ "On Tue, Sofia wrote:\n> We've passed it to the product team.",
				bySubject.get("Dark mode for the app"), false, now.minusSeconds(2 * 3600));
		inbound.email(org, "Noah Fischer", "noah@brightsmiles.example", "Importing patients from a spreadsheet",
				"Hello,\n\nWe're moving to Cloudharbor next month. Can we import our 900 patients from a spreadsheet, "
						+ "or do they have to be added one by one?\n\nThanks,\nNoah Fischer\nBright Smiles Orthodontics",
				null, false, now.minusSeconds(45 * 60));
		inbound.email(org, "Kayla Brooks", "kayla@sunsetpilates.example", "Re: Class list",
				"Here's the screenshot you asked for: the reformer class still says 12 places after I change it to 8 and "
						+ "press Save. It happened at 9:40 this morning.\n\nKayla",
				bySubject.get("Class list shows wrong capacity"), false, now.minusSeconds(30 * 60));
		inbound.email(org, "Henry Walsh", "henry@kensingtonphysio.example", "Automatic reply: [{number}] Export notes to PDF",
				"I'm out of the clinic until Monday with limited access to email. For urgent matters call reception.",
				bySubject.get("Export notes to PDF"), true, now.minusSeconds(10 * 60));

		// Records the warnings and breaches the history above has reached, as the minute job would.
		sla.check(org, now);
		return admin;
	}

	/**
	 * Writes the conversation and moves the ticket to its final status in plausible steps, never
	 * later than now: a first answer, sometimes a question to the customer and their reply, notes
	 * between colleagues, and the answer that resolves it.
	 */
	private void finish(CurrentMember worker, UUID ticket, UUID customer, Instant start, T t, Instant now) {
		String hi = "Hi " + t.requesterFirstName() + ",\n\n";
		String sign = "\n\n" + worker.fullName().split(" ")[0];
		switch (t.end()) {
			case "OPEN" -> tickets.reply(worker, start, ticket, false,
					hi + "Thanks for getting in touch. I'm looking into this now and will update you today." + sign, null);
			case "PENDING" -> tickets.reply(worker, start, ticket, false, hi
					+ "Could you send a screenshot of what you see, and the time it happened? That helps us find it in our logs."
					+ sign, "PENDING");
			case "ESCALATED" -> {
				tickets.reply(worker, start, ticket, true,
						"Several customers report this since this morning. Escalating so the team lead can check with engineering.",
						null);
				tickets.status(worker, earlier(start.plusSeconds(600), now), ticket, "ESCALATED");
				tickets.reply(worker, earlier(start.plusSeconds(900), now), ticket, false, hi
						+ "I'm sorry about this. I've raised it with our specialists as a priority and will update you within the hour."
						+ sign, null);
			}
			case "RESOLVED" -> {
				tickets.reply(worker, start, ticket, false,
						hi + "Happy to help. Could you confirm which location this is for?" + sign, "PENDING");
				tickets.customerReply(worker, earlier(start.plusSeconds(3 * 3600), now), ticket, customer,
						"It's for our main location. Thanks!");
				tickets.reply(worker, earlier(start.plusSeconds(4 * 3600), now), ticket, true,
						"Checked the account settings; the main location is the only one with online booking on.", null);
				tickets.reply(worker, earlier(start.plusSeconds(6 * 3600), now), ticket, false,
						hi + "All done: it's set up for your main location now. Let me know if anything else comes up." + sign,
						"RESOLVED");
			}
			case "CLOSED" -> {
				Instant resolved = start.plusSeconds(10 * 3600);
				tickets.reply(worker, start, ticket, false,
						hi + "Thanks for letting us know. I'm on it." + sign, null);
				tickets.reply(worker, resolved, ticket, false,
						hi + "This is sorted now. I'll close the request in a few days unless you need anything else." + sign,
						"RESOLVED");
				tickets.status(worker, earlier(resolved.plus(Duration.ofDays(5)), now), ticket, "CLOSED");
			}
			default -> {
			}
		}
	}

	private static Instant earlier(Instant a, Instant b) {
		return a.isBefore(b) ? a : b.minusSeconds(60);
	}

	private static UUID id(Map<String, CurrentMember> people, String name) {
		return people.get(name).userId();
	}
}
