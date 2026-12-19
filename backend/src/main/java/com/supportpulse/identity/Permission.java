package com.supportpulse.identity;

/** What a role may do. The table in docs/PRD.md, section 3, is the source. */
public enum Permission {
	MANAGE_TEAM,
	MANAGE_SETTINGS,
	/** Teams, assignment rules, business calendars, SLA policies and escalation rules. */
	MANAGE_SUPPORT_SETUP,
	/** Reply, add internal notes, change status and priority, merge. */
	WORK_TICKETS,
	/** Assign and reassign tickets to anyone. Agents without it can only take or hand back. */
	ASSIGN_TICKETS,
	WRITE_ARTICLES,
	PUBLISH_ARTICLES,
	VIEW_ANALYTICS,
	VIEW_AUDIT_LOG,
	/** The customer portal: own tickets only. No other permission goes with it. */
	USE_PORTAL
}
