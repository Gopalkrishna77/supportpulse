package com.supportpulse.demo;

import java.time.Duration;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.DemoAccounts;
import com.supportpulse.identity.OrganizationProfile;
import com.supportpulse.identity.Role;

/**
 * Fills a demo sandbox: Cloudharbor, a fictional company that sells online booking software to
 * clinics, gyms and salons, with a Customer Care team in London and Technical Support in Toronto.
 * Every name is invented. Customers, tickets and the rest arrive with later milestones.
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

	private final DemoAccounts accounts;

	DemoSeeder(DemoAccounts accounts) {
		this.accounts = accounts;
	}

	/** Creates and fills a sandbox in one transaction, and returns its admin. */
	@Transactional
	CurrentMember create(Duration lifetime) {
		DemoAccounts.Sandbox sandbox = accounts.create(
				new OrganizationProfile("Cloudharbor", "Cloudharbor Software Ltd", "support@cloudharbor.example",
						"+44 20 7946 0500", "https://cloudharbor.example", null, "18 Wharf Lane", "Floor 4", "London",
						null, "E14 5AB", "GB", "GBP", "Europe/London", "CH-"),
				OWNER_NAME, STAFF, lifetime);
		return sandbox.owner();
	}
}
