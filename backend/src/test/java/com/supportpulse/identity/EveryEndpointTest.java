package com.supportpulse.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.supportpulse.IntegrationTest;

import jakarta.servlet.http.Cookie;

/** Walks every endpoint the app really has, so one added later can't be forgotten. */
class EveryEndpointTest extends IntegrationTest {

	/** Open to anyone, on purpose. */
	private static final Set<String> PUBLIC = Set.of("GET /health", "GET /api/v1/status", "GET /api/v1/dev/mailbox",
			"POST /api/v1/auth/register", "POST /api/v1/auth/login", "POST /api/v1/auth/forgot-password",
			"POST /api/v1/auth/reset-password", "POST /api/v1/invitations/lookup", "POST /api/v1/invitations/accept",
			"POST /api/v1/demo/start",
			// Refuses anything without a valid signature.
			"POST /api/v1/inbound/email/{organizationId}");

	/** What a customer may read besides the portal: who they are, and lists of countries and time zones. */
	private static final Set<String> CUSTOMERS_TOO = Set.of("GET /api/v1/auth/me", "GET /api/v1/reference",
			"GET /api/v1/organization", "GET /api/v1/organization/logo");

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping mappings;

	List<String> endpoints() {
		Set<String> out = new TreeSet<>();
		mappings.getHandlerMethods().forEach((info, method) -> {
			if (method.getBeanType().getPackageName().startsWith("com.supportpulse")) {
				for (String path : info.getPatternValues()) {
					for (RequestMethod m : info.getMethodsCondition().getMethods()) {
						out.add(m + " " + path);
					}
				}
			}
		});
		assertThat(out).hasSizeGreaterThan(100);
		return new ArrayList<>(out);
	}

	int call(String endpoint, Cookie session) throws Exception {
		String[] parts = endpoint.split(" ");
		String path = parts[1].replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
		var request = request(HttpMethod.valueOf(parts[0]), path).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}");
		if (session != null) {
			request.cookie(session);
		}
		return mvc.perform(request).andReturn().getResponse().getStatus();
	}

	@Test
	void strangersGetNothing() throws Exception {
		List<String> open = new ArrayList<>();
		for (String endpoint : endpoints()) {
			if (call(endpoint, null) != 401 && !PUBLIC.contains(endpoint)) {
				open.add(endpoint);
			}
		}
		assertThat(open).as("endpoints open to anyone").isEmpty();
	}

	@Test
	void customersReadOnlyThePortal() throws Exception {
		Cookie admin = register("Acme Support", "Ada Admin", "ada@example.test");
		String contact = json(postAs(admin, "/api/v1/contacts",
				"{\"fullName\": \"Rosa Diaz\", \"email\": \"rosa@lakeside.example\"}").andReturn(), "$.id");
		postAs(admin, "/api/v1/contacts/" + contact + "/portal-invitation", "").andExpect(status().is2xxSuccessful());
		send(post("/api/v1/invitations/accept"), null, """
				{"token": "%s", "fullName": "Rosa Diaz", "password": "%s"}
				""".formatted(lastTokenSentTo("rosa@lakeside.example"), PASSWORD)).andExpect(status().isOk());
		Cookie rosa = login("rosa@lakeside.example", PASSWORD);
		List<String> readable = new ArrayList<>();
		for (String endpoint : endpoints()) {
			if (endpoint.startsWith("GET ") && !endpoint.contains("/portal/") && !PUBLIC.contains(endpoint)
					&& !CUSTOMERS_TOO.contains(endpoint)) {
				int code = call(endpoint, rosa);
				if (code != 403) {
					readable.add(endpoint + " -> " + code);
				}
			}
		}
		assertThat(readable).as("staff endpoints that don't refuse customers").isEmpty();
	}
}
