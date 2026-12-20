package com.supportpulse.demo;

import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deletes demo sandboxes once they expire. The database refuses to delete audit events and other
 * permanent records, except for the one organisation a transaction names in
 * {@code app.purge_organization} (see V2). Only organisations marked as demos are ever named.
 */
@Component
class DemoSandboxes {

	private static final Logger log = LoggerFactory.getLogger(DemoSandboxes.class);

	/** Children before parents. Each statement is limited to the one organisation. */
	private static final List<String> DELETES = List.of(
			"DELETE FROM notification WHERE organization_id = :org",
			"DELETE FROM notification_setting WHERE organization_id = :org",
			"DELETE FROM escalation_rule WHERE organization_id = :org",
			"DELETE FROM sla_pause WHERE organization_id = :org",
			"DELETE FROM sla_timer WHERE organization_id = :org",
			"DELETE FROM sla_target WHERE organization_id = :org",
			"DELETE FROM sla_settings WHERE organization_id = :org",
			"UPDATE article SET published_number = NULL WHERE organization_id = :org",
			"DELETE FROM article_feedback WHERE organization_id = :org",
			"DELETE FROM article_version WHERE organization_id = :org",
			"DELETE FROM article WHERE organization_id = :org",
			"DELETE FROM classification_decision WHERE organization_id = :org",
			"DELETE FROM classification_rule WHERE organization_id = :org",
			"DELETE FROM satisfaction WHERE organization_id = :org",
			"DELETE FROM attachment WHERE organization_id = :org",
			"DELETE FROM ticket_message WHERE organization_id = :org",
			"DELETE FROM inbound_email WHERE organization_id = :org",
			"DELETE FROM saved_reply WHERE organization_id = :org",
			"DELETE FROM ticket_event WHERE organization_id = :org",
			"DELETE FROM ticket_tag WHERE organization_id = :org",
			"DELETE FROM ticket WHERE organization_id = :org",
			"DELETE FROM ticket_sequence WHERE organization_id = :org",
			"DELETE FROM tag WHERE organization_id = :org",
			"DELETE FROM ticket_category WHERE organization_id = :org",
			"DELETE FROM inbound_settings WHERE organization_id = :org",
			"DELETE FROM team_member WHERE organization_id = :org",
			"DELETE FROM team WHERE organization_id = :org",
			"DELETE FROM holiday WHERE organization_id = :org",
			"DELETE FROM calendar_day WHERE organization_id = :org",
			"DELETE FROM business_calendar WHERE organization_id = :org",
			"DELETE FROM contact WHERE organization_id = :org",
			"DELETE FROM customer_company WHERE organization_id = :org",
			"DELETE FROM email_message WHERE organization_id = :org",
			"DELETE FROM invitation WHERE organization_id = :org",
			"DELETE FROM audit_event WHERE organization_id = :org",
			"DELETE FROM organization_logo WHERE organization_id = :org",
			"DELETE FROM membership WHERE organization_id = :org",
			"DELETE FROM organization WHERE id = :org AND is_demo");

	private final JdbcClient jdbc;
	private final TransactionTemplate transactions;

	DemoSandboxes(JdbcClient jdbc, TransactionTemplate transactions) {
		this.jdbc = jdbc;
		this.transactions = transactions;
	}

	int live() {
		return jdbc.sql("SELECT count(*) FROM organization WHERE is_demo AND demo_expires_at > now()")
			.query(Integer.class)
			.single();
	}

	/** Deletes every expired sandbox, each in its own transaction. Returns how many went. */
	@Scheduled(cron = "${app.demo.cleanup-cron:0 */20 * * * *}")
	int deleteExpired() {
		List<UUID> expired = jdbc
			.sql("SELECT id FROM organization WHERE is_demo AND demo_expires_at <= now() ORDER BY demo_expires_at LIMIT 200")
			.query(UUID.class)
			.list();
		int deleted = 0;
		for (UUID org : expired) {
			try {
				transactions.executeWithoutResult(status -> delete(org));
				deleted++;
			}
			catch (RuntimeException ex) {
				log.warn("Could not delete demo organisation {}", org, ex);
			}
		}
		if (deleted > 0) {
			log.info("Deleted {} expired demo organisations", deleted);
		}
		return deleted;
	}

	/** Call inside a transaction. */
	void delete(UUID org) {
		Boolean demo = jdbc.sql("SELECT is_demo FROM organization WHERE id = :org FOR UPDATE")
			.param("org", org)
			.query(Boolean.class)
			.optional()
			.orElse(false);
		if (!demo) {
			throw new IllegalArgumentException("Not a demo organisation: " + org);
		}
		// Ends the transaction's permission along with it.
		jdbc.sql("SELECT set_config('app.purge_organization', :org, true)").param("org", org.toString()).query().singleRow();

		// People who belong to no other organisation go too, with their sessions.
		List<UUID> people = jdbc.sql("""
				SELECT m.user_id FROM membership m
				WHERE m.organization_id = :org
				  AND NOT EXISTS (SELECT 1 FROM membership o WHERE o.user_id = m.user_id AND o.organization_id <> :org)
				""").param("org", org).query(UUID.class).list();

		for (String sql : DELETES) {
			jdbc.sql(sql).param("org", org).update();
		}
		for (UUID person : people) {
			jdbc.sql("DELETE FROM spring_session WHERE principal_name = :p").param("p", person.toString()).update();
			jdbc.sql("DELETE FROM password_reset_token WHERE user_id = :p").param("p", person).update();
			jdbc.sql("DELETE FROM invitation WHERE invited_by = :p").param("p", person).update();
			jdbc.sql("""
					DELETE FROM app_user u WHERE u.id = :p
					  AND NOT EXISTS (SELECT 1 FROM membership m WHERE m.user_id = u.id)
					""").param("p", person).update();
		}
	}
}
