package com.supportpulse.identity;

import static com.supportpulse.identity.Permission.*;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The permission table in docs/PRD.md, section 3, row by row. */
class RoleTest {

	@Test
	void adminsCanDoEverythingOnTheSupportSideButNeverUseThePortal() {
		for (Permission p : Permission.values()) {
			assertThat(Role.ADMIN.can(p)).as(p.name()).isEqualTo(p != USE_PORTAL);
		}
	}

	@Test
	void teamLeadsRunTheirTeamsButNotTheOrganisation() {
		assertThat(Role.TEAM_LEAD.permissions()).containsExactlyInAnyOrder(MANAGE_SUPPORT_SETUP, WORK_TICKETS,
				ASSIGN_TICKETS, WRITE_ARTICLES, PUBLISH_ARTICLES, VIEW_ANALYTICS, VIEW_AUDIT_LOG);
	}

	@Test
	void agentsWorkTicketsAndDraftArticles() {
		assertThat(Role.AGENT.permissions()).containsExactlyInAnyOrder(WORK_TICKETS, WRITE_ARTICLES, VIEW_ANALYTICS);
		assertThat(Role.AGENT.can(ASSIGN_TICKETS)).isFalse();
		assertThat(Role.AGENT.can(PUBLISH_ARTICLES)).isFalse();
	}

	@Test
	void analystsOnlyRead() {
		assertThat(Role.ANALYST.permissions()).containsExactlyInAnyOrder(VIEW_ANALYTICS, VIEW_AUDIT_LOG);
	}

	@Test
	void customersHaveThePortalAndNothingElse() {
		assertThat(Role.CUSTOMER.permissions()).containsExactly(USE_PORTAL);
		assertThat(Role.CUSTOMER.staff()).isFalse();
		for (Role r : Role.values()) {
			assertThat(r.can(USE_PORTAL)).as(r.name()).isEqualTo(r == Role.CUSTOMER);
		}
	}
}
