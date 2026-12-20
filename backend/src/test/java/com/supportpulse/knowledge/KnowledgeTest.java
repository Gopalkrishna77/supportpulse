package com.supportpulse.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.supportpulse.IntegrationTest;

import jakarta.servlet.http.Cookie;

class KnowledgeTest extends IntegrationTest {

	Cookie admin;
	Cookie lead;
	Cookie agent;
	Cookie analyst;
	Cookie rosa;
	String care;
	String tech;
	String billing;

	@BeforeEach
	void setUp() throws Exception {
		admin = register("Acme Support", "Ada Admin", "ada@example.test");
		lead = addMember(admin, "Lee Lead", "lee@example.test", "TEAM_LEAD");
		agent = addMember(admin, "Aga Agent", "aga@example.test", "AGENT");
		analyst = addMember(admin, "Ana Lyst", "ana@example.test", "ANALYST");
		care = json(postAs(admin, "/api/v1/teams", "{\"name\": \"Customer Care\"}").andReturn(), "$.id");
		tech = json(postAs(admin, "/api/v1/teams", "{\"name\": \"Technical Support\"}").andReturn(), "$.id");
		putAs(admin, "/api/v1/teams/" + care + "/members", "{\"userIds\": [\"%s\"]}".formatted(user("aga")));
		billing = json(postAs(admin, "/api/v1/categories", "{\"name\": \"Billing\", \"teamId\": \"%s\"}".formatted(tech))
			.andReturn(), "$.id");
		String contact = json(postAs(admin, "/api/v1/contacts",
				"{\"fullName\": \"Rosa Diaz\", \"email\": \"rosa@lakeside.example\"}").andExpect(status().isCreated()).andReturn(), "$.id");
		postAs(admin, "/api/v1/contacts/" + contact + "/portal-invitation", "").andExpect(status().is2xxSuccessful());
		send(post("/api/v1/invitations/accept"), null, """
				{"token": "%s", "fullName": "Rosa Diaz", "password": "%s"}
				""".formatted(lastTokenSentTo("rosa@lakeside.example"), PASSWORD)).andExpect(status().isOk());
		rosa = login("rosa@lakeside.example", PASSWORD);
	}

	String user(String name) {
		return jdbc.sql("SELECT id FROM app_user WHERE email = :e").param("e", name + "@example.test").query(String.class).single();
	}

	String article(String title, String body) throws Exception {
		return json(postAs(agent, "/api/v1/articles", "{\"title\": \"%s\", \"body\": \"%s\", \"categoryId\": \"%s\"}"
			.formatted(title, body, billing)).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	String withVersion(String id) throws Exception {
		return "{\"version\": %s}".formatted(version(id));
	}

	String version(String id) throws Exception {
		return json(getAs(agent, "/api/v1/articles/" + id).andReturn(), "$.version");
	}

	void publish(String id) throws Exception {
		postAs(lead, "/api/v1/articles/" + id + "/publish", withVersion(id)).andExpect(status().isOk());
	}

	String ticket(String subject, String description, String extra) throws Exception {
		return json(postAs(admin, "/api/v1/tickets", """
				{"subject": "%s", "description": "%s", "requesterName": "Rosa Diaz", "requesterEmail": "rosa@lakeside.example",
				 "idempotencyKey": "%s" %s}
				""".formatted(subject, description, UUID.randomUUID(), extra)).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	String ticketVersion(String id) throws Exception {
		return json(getAs(admin, "/api/v1/tickets/" + id).andReturn(), "$.version");
	}

	@Test
	void customersSeeOnlyWhatATeamLeadPublished() throws Exception {
		String id = article("Refund a class pass", "Open **Payments** and choose Refund.");
		getAs(rosa, "/api/v1/portal/articles").andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
		getAs(rosa, "/api/v1/portal/articles/" + id).andExpect(status().isNotFound());
		// Agents write; they don't publish. Analysts only read. Customers have no staff access.
		postAs(agent, "/api/v1/articles/" + id + "/publish", "{\"version\": 0}").andExpect(status().isForbidden());
		postAs(analyst, "/api/v1/articles", "{\"title\": \"x\", \"body\": \"y\"}").andExpect(status().isForbidden());
		getAs(analyst, "/api/v1/articles").andExpect(jsonPath("$.items[0].state").value("DRAFT"))
			.andExpect(jsonPath("$.canWrite").value(false));
		getAs(rosa, "/api/v1/articles").andExpect(status().isForbidden());
		getAs(rosa, "/api/v1/articles/" + id).andExpect(status().isForbidden());

		publish(id);
		getAs(rosa, "/api/v1/portal/articles/" + id).andExpect(jsonPath("$.title").value("Refund a class pass"))
			.andExpect(jsonPath("$.category").value("Billing"));

		// An edit stays with the team until it is published.
		putAs(agent, "/api/v1/articles/" + id,
				"{\"title\": \"SECRET draft\", \"body\": \"Not yet.\", \"version\": %s}".formatted(version(id)))
			.andExpect(jsonPath("$.state").value("CHANGED"));
		getAs(rosa, "/api/v1/portal/articles/" + id).andExpect(jsonPath("$.title").value("Refund a class pass"));
		getAs(rosa, "/api/v1/portal/articles?q=secret").andExpect(jsonPath("$.length()").value(0));
		// Someone who loaded it earlier can't overwrite the edit.
		putAs(agent, "/api/v1/articles/" + id, "{\"title\": \"Old\", \"body\": \"Old\", \"version\": 0}")
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("stale"));
		publish(id);
		postAs(lead, "/api/v1/articles/" + id + "/publish", withVersion(id))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("nothing_to_publish"));
		getAs(agent, "/api/v1/articles/" + id).andExpect(jsonPath("$.versions.length()").value(2))
			.andExpect(jsonPath("$.versions[0].live").value(true)).andExpect(jsonPath("$.versions[1].live").value(false));

		// Taken down at once; what was published is kept for good.
		postAs(lead, "/api/v1/articles/" + id + "/unpublish", withVersion(id)).andExpect(status().isOk());
		getAs(rosa, "/api/v1/portal/articles/" + id).andExpect(status().isNotFound());
		deleteAs(lead, "/api/v1/articles/" + id).andExpect(status().isConflict());
		assertThatThrownBy(() -> jdbc.sql("UPDATE article_version SET title = 'x'").update()).isNotNull();
		String draft = article("Unused", "Never published.");
		deleteAs(agent, "/api/v1/articles/" + draft).andExpect(status().isNoContent());
	}

	@Test
	void searchAndSuggestionsFindPublishedArticles() throws Exception {
		publish(article("Refund a class pass", "Open Payments, pick the payment and choose Refund. 100% of it or part."));
		publish(article("Change when reminders go out", "Reminders can be sent by text or email."));
		article("Refund draft about a class pass", "Draft.");
		getAs(rosa, "/api/v1/portal/articles?q=refunding").andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].title").value("Refund a class pass"));
		getAs(rosa, "/api/v1/portal/articles?q=remin").andExpect(jsonPath("$[0].title").value("Change when reminders go out"));
		// Odd input is searched for, never an error.
		for (String odd : new String[] { "' OR 1=1 --", "(((", "a:*|b&!", "%" }) {
			mvc.perform(get("/api/v1/portal/articles").param("q", odd).cookie(rosa)).andExpect(status().isOk());
			postAs(rosa, "/api/v1/portal/articles/suggest", "{\"subject\": \"%s\"}".formatted(odd)).andExpect(status().isOk());
		}
		postAs(rosa, "/api/v1/portal/articles/suggest",
				"{\"subject\": \"Refund please\", \"description\": \"I bought two passes by mistake, it's for a class\"}")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].title").value("Refund a class pass"));
		// One common word isn't enough.
		postAs(rosa, "/api/v1/portal/articles/suggest", "{\"subject\": \"Change\"}").andExpect(jsonPath("$.length()").value(0));
		String t = ticket("Refund for a class pass", "How?", "");
		getAs(agent, "/api/v1/tickets/" + t + "/suggested-articles")
			.andExpect(jsonPath("$[0].title").value("Refund a class pass"))
			.andExpect(jsonPath("$[0].text").value(containsString("choose Refund")));
		getAs(rosa, "/api/v1/tickets/" + t + "/suggested-articles").andExpect(status().isForbidden());
	}

	@Test
	void weakMatchesAreLeftOutBesideAStrongOne() throws Exception {
		publish(article("When payouts arrive", "Payouts reach your bank in 2 working days. Check your bank details."));
		publish(article("Block closing days", "Choose the days. Payments are not affected by closed days at the bank."));
		postAs(rosa, "/api/v1/portal/articles/suggest",
				"{\"subject\": \"Payouts missing for 3 days\", \"description\": \"Our bank says no payout is arriving\"}")
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].title").value("When payouts arrive"));
		assertThat(ArticleSearch.summary("## Reset it\n\n1. Open **Settings**.\n2. Choose [Reset](https://x.example).\n\n- Done"))
			.isEqualTo("Open Settings. Choose Reset (https://x.example). Done");
	}

	@Test
	void eachCustomerHasOneAnswerAndOrganisationsStayApart() throws Exception {
		String id = article("Refund a class pass", "Choose Refund.");
		String feedback = "/api/v1/portal/articles/" + id + "/feedback";
		putAs(rosa, feedback, "{\"helpful\": true}").andExpect(status().isNotFound());
		publish(id);
		putAs(rosa, feedback, "{\"helpful\": true}").andExpect(status().isNoContent());
		putAs(rosa, feedback, "{\"helpful\": false}").andExpect(status().isNoContent());
		putAs(rosa, feedback, "{}").andExpect(status().isBadRequest());
		getAs(rosa, "/api/v1/portal/articles/" + id).andExpect(jsonPath("$.helpful").value(false));
		getAs(agent, "/api/v1/articles/" + id).andExpect(jsonPath("$.helpful").value(0)).andExpect(jsonPath("$.notHelpful").value(1));

		Cookie other = register("Other Ltd", "Otto Other", "otto@example.test");
		getAs(other, "/api/v1/articles").andExpect(jsonPath("$.items.length()").value(0));
		getAs(other, "/api/v1/articles/" + id).andExpect(status().isNotFound());
		postAs(other, "/api/v1/articles/" + id + "/unpublish", "{\"version\": 1}").andExpect(status().isNotFound());
		postAs(other, "/api/v1/articles", "{\"title\": \"x\", \"body\": \"y\", \"categoryId\": \"%s\"}".formatted(billing))
			.andExpect(status().isBadRequest());
	}

	@Test
	void rulesSuggestAndAgentsDecide() throws Exception {
		String rules = "/api/v1/classification-rules";
		postAs(agent, rules, "{\"name\": \"x\", \"words\": [\"refund\"], \"priority\": \"HIGH\"}").andExpect(status().isForbidden());
		postAs(lead, rules, "{\"name\": \"x\", \"words\": [\"re*fund\"], \"priority\": \"HIGH\"}")
			.andExpect(jsonPath("$.code").value("bad_word"));
		postAs(lead, rules, "{\"name\": \"x\", \"words\": [\"refund\"]}").andExpect(jsonPath("$.code").value("nothing_to_suggest"));
		postAs(lead, rules, """
				{"name": "Money", "words": ["Refund*", " charged  twice "], "categoryId": "%s", "priority": "HIGH", "tags": ["Money Back"]}
				""".formatted(billing)).andExpect(status().isCreated())
			.andExpect(jsonPath("$.words[1]").value("charged twice"))
			.andExpect(jsonPath("$.tags[0]").value("money-back"));
		postAs(lead, rules, "{\"name\": \"Loud\", \"words\": [\"asap\"], \"priority\": \"URGENT\", \"tags\": []}")
			.andExpect(status().isCreated());

		String id = ticket("Refunds", "I was charged twice, fix it ASAP", "");
		String suggestions = "/api/v1/tickets/" + id + "/suggestions";
		getAs(agent, suggestions)
			.andExpect(jsonPath("$.category.name").value("Billing"))
			.andExpect(jsonPath("$.team.name").value("Technical Support"))
			.andExpect(jsonPath("$.priority").value("URGENT"))
			.andExpect(jsonPath("$.tags[0]").value("money-back"))
			.andExpect(jsonPath("$.why.length()").value(2))
			.andExpect(jsonPath("$.why[0].words.length()").value(2));
		// Nothing has changed by itself.
		getAs(agent, "/api/v1/tickets/" + id).andExpect(jsonPath("$.priority").value("NORMAL"))
			.andExpect(jsonPath("$.category").doesNotExist());
		postAs(analyst, suggestions, "{\"version\": 0, \"accept\": []}").andExpect(status().isForbidden());
		postAs(agent, suggestions, "{\"version\": 99, \"accept\": []}").andExpect(status().isConflict());
		// Accept all but the priority.
		postAs(agent, suggestions, "{\"version\": %s, \"accept\": [\"category\", \"team\", \"tags\"]}".formatted(ticketVersion(id)))
			.andExpect(status().isNoContent());
		getAs(agent, "/api/v1/tickets/" + id).andExpect(jsonPath("$.category.name").value("Billing"))
			.andExpect(jsonPath("$.team.name").value("Technical Support"))
			.andExpect(jsonPath("$.priority").value("NORMAL"))
			.andExpect(jsonPath("$.tags[0]").value("money-back"));
		getAs(agent, suggestions).andExpect(jsonPath("$.why.length()").value(0));

		// The assignee isn't in the category's team, so moving isn't offered; a raised priority isn't lowered.
		String mine = ticket("Refund", "please",
				", \"teamId\": \"%s\", \"assigneeId\": \"%s\", \"priority\": \"URGENT\"".formatted(care, user("aga")));
		suggestions = "/api/v1/tickets/" + mine + "/suggestions";
		getAs(agent, suggestions).andExpect(jsonPath("$.category.name").value("Billing"))
			.andExpect(jsonPath("$.team").doesNotExist())
			.andExpect(jsonPath("$.priority").doesNotExist());
		postAs(agent, suggestions, "{\"version\": %s, \"accept\": [\"team\"]}".formatted(ticketVersion(mine)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("suggestions_changed"));
		// Dismissed: they stop showing and nothing changes.
		postAs(agent, suggestions, "{\"version\": %s, \"accept\": []}".formatted(ticketVersion(mine))).andExpect(status().isNoContent());
		getAs(agent, suggestions).andExpect(jsonPath("$.category").doesNotExist());
		getAs(agent, "/api/v1/tickets/" + mine).andExpect(jsonPath("$.category").doesNotExist());
		assertThat(jdbc.sql("SELECT count(*) FROM classification_decision").query(Integer.class).single()).isEqualTo(2);
	}
}
