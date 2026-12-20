package com.supportpulse.identity;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.supportpulse.audit.AuditLog;
import com.supportpulse.shared.SecureTokens;

/**
 * The accounts behind the public demo. Each visitor gets an organisation of their own with a few
 * fictional teammates. Demo people have no usable password, so the only way in is the demo button,
 * and their email addresses use the reserved {@code .invalid} domain, so nothing can reach anyone.
 */
@Component
public class DemoAccounts {

	/** Teammates added to every sandbox, so roles and account managers have something to show. */
	public record Teammate(String fullName, Role role) {
	}

	public record Sandbox(CurrentMember owner, Map<String, CurrentMember> teammates) {
	}

	/**
	 * Not a valid hash, so no password can ever match it. Hashing a random password instead would
	 * add seconds to every demo start on a small server.
	 */
	private static final String NO_PASSWORD = "demo-account-without-a-password";

	private final OrganizationRepository organizations;
	private final AppUserRepository users;
	private final MembershipRepository memberships;
	private final AuditLog audit;
	private final Sessions sessions;
	private final JdbcClient jdbc;
	private final EntityManager entityManager;

	DemoAccounts(OrganizationRepository organizations, AppUserRepository users, MembershipRepository memberships,
			AuditLog audit, Sessions sessions, JdbcClient jdbc,
			EntityManager entityManager) {
		this.organizations = organizations;
		this.users = users;
		this.memberships = memberships;
		this.audit = audit;
		this.sessions = sessions;
		this.jdbc = jdbc;
		this.entityManager = entityManager;
	}

	@Transactional
	public Sandbox create(OrganizationProfile profile, String ownerName, List<Teammate> teammates,
			Duration lifetime) {
		Organization organization = new Organization(profile.name());
		organization.updateProfile(profile);
		organizations.save(organization);
		entityManager.flush();
		Instant expires = Instant.now().plus(lifetime);
		jdbc.sql("UPDATE organization SET is_demo = true, demo_expires_at = :expires WHERE id = :id")
			.param("expires", java.sql.Timestamp.from(expires))
			.param("id", organization.getId())
			.update();

		CurrentMember owner = addPerson(organization, ownerName, Role.ADMIN, expires);
		audit.record(organization.getId(), owner.userId(), "organization.created", "organization",
				organization.getId(), Map.of("name", organization.getName(), "demo", true));
		Map<String, CurrentMember> people = new java.util.LinkedHashMap<>();
		for (Teammate teammate : teammates) {
			people.put(teammate.fullName(), addPerson(organization, teammate.fullName(), teammate.role(), expires));
		}
		return new Sandbox(owner, people);
	}

	private CurrentMember addPerson(Organization organization, String fullName, Role role, Instant expires) {
		String local = fullName.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z]+", ".");
		String email = local + "." + SecureTokens.newToken().substring(0, 10).toLowerCase(java.util.Locale.ROOT)
				+ "@demo.supportpulse.invalid";
		AppUser user = users.save(new AppUser(email, fullName, NO_PASSWORD));
		Membership membership = memberships.save(new Membership(organization.getId(), user.getId(), role));
		entityManager.flush();
		jdbc.sql("UPDATE app_user SET is_demo = true WHERE id = :id").param("id", user.getId()).update();
		audit.record(organization.getId(), user.getId(), "member.joined", "membership", membership.getId(),
				Map.of("role", role));
		return new CurrentMember(user.getId(), fullName, email, organization.getId(), organization.getName(),
				membership.getId(), role, expires);
	}

	/**
	 * Lets a demo visitor look at the sandbox as another of its people: the admin or the sample
	 * customer. Refused unless the signed-in person and the target are both demo people of the
	 * same demo organisation, and the target is one of those two.
	 */
	@Transactional(readOnly = true)
	public void switchTo(CurrentMember member, String to, HttpServletRequest request, HttpServletResponse response) {
		if (!member.inDemo()) {
			throw com.supportpulse.shared.ApiException.notFound("Page");
		}
		String role = switch (to) {
			case "customer" -> "CUSTOMER";
			case "admin" -> "ADMIN";
			default -> throw com.supportpulse.shared.ApiException.badRequest("bad_target", "Choose the customer or the admin.");
		};
		signInAs(role, member.organizationId(), request, response);
	}

	/** Signs a visitor in as the admin of a demo prepared earlier. */
	@Transactional(readOnly = true)
	public void signInAdmin(UUID demoOrganizationId, HttpServletRequest request, HttpServletResponse response) {
		signInAs("ADMIN", demoOrganizationId, request, response);
	}

	private void signInAs(String role, UUID organizationId, HttpServletRequest request, HttpServletResponse response) {
		UUID target = jdbc.sql("""
				SELECT u.id FROM membership m JOIN app_user u ON u.id = m.user_id JOIN organization o ON o.id = m.organization_id
				WHERE m.organization_id = :org AND m.role = :role AND m.status = 'ACTIVE' AND u.is_demo AND o.is_demo
				ORDER BY m.created_at LIMIT 1
				""")
			.param("org", organizationId)
			.param("role", role)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> com.supportpulse.shared.ApiException.notFound("Demo person"));
		sessions.signIn(target, organizationId, request, response);
	}

	public void signIn(CurrentMember member, HttpServletRequest request, HttpServletResponse response) {
		sessions.signIn(member.userId(), member.organizationId(), request, response);
	}
}
