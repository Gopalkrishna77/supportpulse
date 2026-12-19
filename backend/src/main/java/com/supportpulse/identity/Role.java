package com.supportpulse.identity;

import static com.supportpulse.identity.Permission.*;

import java.util.EnumSet;
import java.util.Set;

/** Roles and what each may do. This is the permission table in docs/PRD.md, section 3. */
public enum Role {

	/** Everything on the support side, including the team and settings. Never the portal. */
	ADMIN(EnumSet.complementOf(EnumSet.of(USE_PORTAL))),

	TEAM_LEAD(EnumSet.of(MANAGE_SUPPORT_SETUP, WORK_TICKETS, ASSIGN_TICKETS, WRITE_ARTICLES, PUBLISH_ARTICLES,
			VIEW_ANALYTICS, VIEW_AUDIT_LOG)),

	AGENT(EnumSet.of(WORK_TICKETS, WRITE_ARTICLES, VIEW_ANALYTICS)),

	/** Sees everything on the support side, changes nothing. */
	ANALYST(EnumSet.of(VIEW_ANALYTICS, VIEW_AUDIT_LOG)),

	/** A person at a client company: the customer portal and nothing else. */
	CUSTOMER(EnumSet.of(USE_PORTAL));

	private final Set<Permission> permissions;

	Role(Set<Permission> permissions) {
		this.permissions = Set.copyOf(permissions);
	}

	public Set<Permission> permissions() {
		return permissions;
	}

	public boolean can(Permission permission) {
		return permissions.contains(permission);
	}

	/** Roles for people on the support side, as opposed to customers. */
	public boolean staff() {
		return this != CUSTOMER;
	}
}
