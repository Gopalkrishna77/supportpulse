package com.supportpulse.tickets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Background ticket housekeeping. Runs while the server is awake and catches up after it wakes. */
@Component
class TicketJobs {

	private static final Logger log = LoggerFactory.getLogger(TicketJobs.class);

	private final TicketService tickets;

	TicketJobs(TicketService tickets) {
		this.tickets = tickets;
	}

	@Scheduled(cron = "${app.jobs.auto-close-cron:0 5 * * * *}")
	void closeStaleResolved() {
		int closed = tickets.closeStaleResolved();
		if (closed > 0) {
			log.info("Closed {} tickets resolved more than 5 days ago", closed);
		}
	}
}
