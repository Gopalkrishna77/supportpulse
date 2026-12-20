package com.supportpulse.demo;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps one demo ready, because filling a sandbox takes longer on a small free server than a
 * visitor (or the proxy in front of it) will wait. One is prepared when the server starts, and
 * the next a little after a visitor takes it, so preparing doesn't slow down their first pages.
 */
@Component
class DemoPool {

	/** An unused demo is thrown away after this, because "2 hours ago" would stop being true. */
	static final Duration KEEP_WAITING = Duration.ofHours(3);
	static final Duration REST = Duration.ofSeconds(90);

	private static final Logger log = LoggerFactory.getLogger(DemoPool.class);

	private final DemoSeeder seeder;
	private final DemoSandboxes sandboxes;
	private final JdbcClient jdbc;
	private final TransactionTemplate transactions;
	private final boolean ahead;
	private final int maxLive;

	/** One thread, so demos are prepared one at a time. */
	private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "demo-pool");
		t.setDaemon(true);
		return t;
	});
	private final AtomicBoolean preparing = new AtomicBoolean();

	DemoPool(DemoSeeder seeder, DemoSandboxes sandboxes, JdbcClient jdbc, TransactionTemplate transactions,
			@Value("${app.demo.enabled}") boolean enabled, @Value("${app.demo.prepare-ahead}") boolean ahead,
			@Value("${app.demo.max-live}") int maxLive) {
		this.seeder = seeder;
		this.sandboxes = sandboxes;
		this.jdbc = jdbc;
		this.transactions = transactions;
		this.ahead = enabled && ahead;
		this.maxLive = maxLive;
	}

	/** False in tests, where each demo is made when asked for. */
	boolean ahead() {
		return ahead;
	}

	@EventListener(ApplicationReadyEvent.class)
	void started() {
		prepareSoon(Duration.ZERO);
	}

	/** Prepares a demo in the background unless one is ready or on its way. */
	void prepareSoon(Duration delay) {
		if (ahead) {
			worker.schedule(this::prepareOne, delay.toMillis(), TimeUnit.MILLISECONDS);
		}
	}

	private void prepareOne() {
		if (!preparing.compareAndSet(false, true)) {
			return;
		}
		try {
			prepare();
		}
		catch (RuntimeException ex) {
			log.warn("Could not prepare a demo", ex);
		}
		finally {
			preparing.set(false);
		}
	}

	/** Fills a sandbox and leaves it waiting. Does nothing when one is waiting or there is no room. */
	boolean prepare() {
		sandboxes.deleteExpired();
		if (waiting() > 0 || sandboxes.live() >= maxLive) {
			return false;
		}
		long start = System.nanoTime();
		transactions.executeWithoutResult(status -> {
			UUID org = seeder.create(KEEP_WAITING).organizationId();
			jdbc.sql("UPDATE organization SET demo_waiting = true WHERE id = :id").param("id", org).update();
		});
		log.info("Prepared a demo in {} ms", (System.nanoTime() - start) / 1_000_000);
		return true;
	}

	private int waiting() {
		return jdbc.sql("SELECT count(*) FROM organization WHERE demo_waiting AND demo_expires_at > now()")
			.query(Integer.class)
			.single();
	}

	/** Hands the waiting demo to a visitor for {@code lifetime}. Returns its organisation, or null if none is ready. */
	UUID take(Duration lifetime) {
		return jdbc.sql("""
				UPDATE organization SET demo_waiting = false, demo_expires_at = :until
				WHERE id = (SELECT id FROM organization WHERE demo_waiting AND demo_expires_at > now()
				            ORDER BY demo_expires_at DESC LIMIT 1 FOR UPDATE SKIP LOCKED)
				RETURNING id
				""")
			.param("until", Timestamp.from(Instant.now().plus(lifetime)))
			.query(UUID.class)
			.optional()
			.orElse(null);
	}

	@PreDestroy
	void stop() {
		worker.shutdownNow();
	}
}
