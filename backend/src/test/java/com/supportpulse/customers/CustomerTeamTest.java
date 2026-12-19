package com.supportpulse.customers;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.supportpulse.IntegrationTest;

import jakarta.servlet.http.Cookie;

class CustomerTeamTest extends IntegrationTest {

	Cookie admin;
	Cookie lead;
	Cookie agent;
	Cookie analyst;

	@BeforeEach
	void setUp() throws Exception {
		admin = register("Acme Support", "Ada Admin", "ada@example.test");
		lead = addMember(admin, "Lee Lead", "lee@example.test", "TEAM_LEAD");
		agent = addMember(admin, "Aga Agent", "aga@example.test", "AGENT");
		analyst = addMember(admin, "Ana Lyst", "ana@example.test", "ANALYST");
	}

	String user(String name) {
		return jdbc.sql("SELECT id FROM app_user WHERE email = :e").param("e", name + "@example.test").query(String.class).single();
	}

	@Test
	void companiesAndContactsAreKeptTidy() throws Exception {
		String company = json(postAs(agent, "/api/v1/companies", """
				{"name": "Lakeside Yoga", "emailDomain": "Lakeside.example", "countryCode": "US"}
				""").andExpect(status().isCreated()).andExpect(jsonPath("$.emailDomain").value("lakeside.example"))
			.andReturn(), "$.id");
		postAs(agent, "/api/v1/companies", "{\"name\": \"lakeside yoga\"}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.errors[0].field").value("name"));
		postAs(agent, "/api/v1/companies", "{\"name\": \"Other\", \"emailDomain\": \"lakeside.example\"}")
			.andExpect(status().isConflict()).andExpect(jsonPath("$.errors[0].field").value("emailDomain"));
		postAs(agent, "/api/v1/companies", "{\"name\": \"Bad\", \"emailDomain\": \"https://x.example\"}")
			.andExpect(status().isBadRequest());

		String contact = json(postAs(agent, "/api/v1/contacts", """
				{"fullName": "Rosa Diaz", "email": "rosa@lakeside.example", "jobTitle": "Studio manager"}
				""").andExpect(status().isCreated()).andExpect(jsonPath("$.companyName").value("Lakeside Yoga"))
			.andReturn(), "$.id");
		postAs(agent, "/api/v1/contacts", "{\"fullName\": \"Rosa D\", \"email\": \"ROSA@lakeside.example\"}")
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("contact_exists"));
		getAs(agent, "/api/v1/companies/" + company).andExpect(jsonPath("$.contacts[0].fullName").value("Rosa Diaz"));
		getAs(analyst, "/api/v1/contacts?q=studio").andExpect(jsonPath("$.totalItems").value(0));
		getAs(analyst, "/api/v1/contacts?q=rosa").andExpect(jsonPath("$.totalItems").value(1));
		putAs(analyst, "/api/v1/contacts/" + contact, "{\"fullName\": \"R\", \"email\": \"r@x.example\"}")
			.andExpect(status().isForbidden());

		// Archiving belongs to team leads and admins.
		postAs(agent, "/api/v1/companies/" + company + "/archive", "{}").andExpect(status().isForbidden());
		postAs(lead, "/api/v1/companies/" + company + "/archive", "{}").andExpect(status().isOk())
			.andExpect(jsonPath("$.archived").value(true));
		getAs(admin, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("company.archived"));

		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/companies/" + company).andExpect(status().isNotFound());
		postAs(rival, "/api/v1/contacts", """
				{"fullName": "X", "email": "x@x.example", "companyId": "%s"}
				""".formatted(company)).andExpect(status().isBadRequest());
	}

	@Test
	void adminsCreateTeamsAndLeadsEditOnlyTheirOwn() throws Exception {
		postAs(lead, "/api/v1/teams", "{\"name\": \"Night shift\"}").andExpect(status().isForbidden());
		String care = json(postAs(admin, "/api/v1/teams", "{\"name\": \"Customer Care\"}").andReturn(), "$.id");
		String tech = json(postAs(admin, "/api/v1/teams", "{\"name\": \"Technical Support\"}").andReturn(), "$.id");
		postAs(admin, "/api/v1/teams", "{\"name\": \"customer care\"}").andExpect(status().isConflict());
		putAs(admin, "/api/v1/teams/" + care + "/members", "{\"userIds\": [\"%s\", \"%s\"]}".formatted(user("lee"), user("aga")))
			.andExpect(status().isOk()).andExpect(jsonPath("$.members.length()").value(2));
		// Analysts don't work tickets, so they can't join a team.
		putAs(admin, "/api/v1/teams/" + tech + "/members", "{\"userIds\": [\"%s\"]}".formatted(user("ana")))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("not_staff"));

		getAs(lead, "/api/v1/teams/" + care).andExpect(jsonPath("$.canEdit").value(true));
		getAs(lead, "/api/v1/teams/" + tech).andExpect(jsonPath("$.canEdit").value(false));
		putAs(lead, "/api/v1/teams/" + care, "{\"name\": \"Customer Care EU\", \"description\": \"London\"}")
			.andExpect(status().isOk());
		putAs(lead, "/api/v1/teams/" + tech, "{\"name\": \"Taken over\"}").andExpect(status().isForbidden());
		putAs(agent, "/api/v1/teams/" + care, "{\"name\": \"Mine now\"}").andExpect(status().isForbidden());
		getAs(admin, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("team.renamed"));

		getAs(agent, "/api/v1/staff").andExpect(jsonPath("$.length()").value(3))
			.andExpect(jsonPath("$[?(@.fullName == 'Aga Agent')].teamIds[0]").value(care));
		postAs(lead, "/api/v1/teams/" + tech + "/archive", "{}").andExpect(status().isForbidden());
		postAs(admin, "/api/v1/teams/" + tech + "/archive", "{}").andExpect(jsonPath("$.archived").value(true));
		// Categories can only send tickets to active teams.
		postAs(lead, "/api/v1/categories", "{\"name\": \"API\", \"teamId\": \"%s\"}".formatted(tech))
			.andExpect(status().isBadRequest());
		postAs(agent, "/api/v1/categories", "{\"name\": \"API\"}").andExpect(status().isForbidden());
	}
}
