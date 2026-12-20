package com.supportpulse.sla;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Looks for timers that reached their warning share or their target. Timers are always worked
 * out from timestamps, so a server that slept catches up on waking: the warning and breach are
 * recorded then, at the moment the check ran.
 */
@Component
class SlaJob {

	private static final Logger log = LoggerFactory.getLogger(SlaJob.class);

	private final SlaService sla;

	SlaJob(SlaService sla) {
		this.sla = sla;
	}

	@Scheduled(cron = "${app.jobs.sla-cron:30 * * * * *}")
	void check() {
		int changes = sla.check(Instant.now());
		if (changes > 0) {
			log.info("Recorded {} SLA warnings or breaches", changes);
		}
	}
}
