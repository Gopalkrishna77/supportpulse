package com.supportpulse.analytics;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.supportpulse.analytics.AnalyticsService.Report;
import com.supportpulse.analytics.AnalyticsService.TicketLine;
import com.supportpulse.analytics.AnalyticsService.Timing;
import com.supportpulse.analytics.AnalyticsService.Week;
import com.supportpulse.audit.AuditLog;
import com.supportpulse.identity.CurrentMember;
import com.supportpulse.shared.Csv;

/** Analytics and its CSV exports. Exports hold the same figures as the page, for the same tickets. */
@RestController
class AnalyticsController {

	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

	private final AnalyticsService analytics;
	private final AuditLog audit;

	AnalyticsController(AnalyticsService analytics, AuditLog audit) {
		this.analytics = analytics;
		this.audit = audit;
	}

	@GetMapping("/api/v1/analytics")
	Report report(CurrentMember member, @RequestParam(defaultValue = "12") int weeks,
			@RequestParam(required = false) UUID team) {
		return analytics.report(member, weeks, team, Instant.now());
	}

	@GetMapping("/api/v1/analytics/weeks.csv")
	@Transactional
	ResponseEntity<byte[]> weeksCsv(CurrentMember member, @RequestParam(defaultValue = "12") int weeks,
			@RequestParam(required = false) UUID team) {
		Report r = analytics.report(member, weeks, team, Instant.now());
		Csv csv = new Csv().row("Week starting", "Week complete", "Created", "Resolved", "Open at the end",
				"First replies", "First replies in time", "First reply median (business hours)", "Resolutions",
				"Resolutions in time", "Resolution median (business hours)");
		for (Week w : r.byWeek()) {
			Timing f = w.firstResponse();
			Timing d = w.resolution();
			csv.row(w.start(), w.partial() ? "No" : "Yes", w.created(), w.resolved(), w.backlog(), f.count(), f.met(),
					f.medianHours(), d.count(), d.met(), d.medianHours());
		}
		return file(member, "supportpulse-weeks.csv", "weeks", weeks, csv);
	}

	/** One line per ticket created in the period. No customer names and no text customers wrote. */
	@GetMapping("/api/v1/analytics/tickets.csv")
	@Transactional
	ResponseEntity<byte[]> ticketsCsv(CurrentMember member, @RequestParam(defaultValue = "12") int weeks,
			@RequestParam(required = false) UUID team) {
		Instant now = Instant.now();
		ZoneId zone = analytics.zone(member);
		Csv csv = new Csv().row("Ticket", "Created (" + zone + ")", "Resolved (" + zone + ")", "Status", "Priority",
				"Category", "Team", "Channel", "First reply (business hours)", "First reply in time",
				"Resolution (business hours)", "Resolved in time", "Reopened", "Rating");
		for (TicketLine t : analytics.tickets(member, weeks, team, now)) {
			csv.row(t.number(), WHEN.format(t.createdAt().atZone(zone)),
					t.resolvedAt() == null ? null : WHEN.format(t.resolvedAt().atZone(zone)), t.status(), t.priority(),
					t.category(), t.team(), t.channel(), t.firstResponseHours(), yesNo(t.firstResponseMet()),
					t.resolutionHours(), yesNo(t.resolutionMet()), yesNo(t.reopened()), t.rating());
		}
		return file(member, "supportpulse-tickets.csv", "tickets", weeks, csv);
	}

	private static String yesNo(Boolean value) {
		return value == null ? null : value ? "Yes" : "No";
	}

	private ResponseEntity<byte[]> file(CurrentMember member, String name, String what, int weeks, Csv csv) {
		audit.record(member.organizationId(), member.userId(), "analytics.exported", "organization", member.organizationId(),
				Map.of("what", what, "weeks", weeks));
		return ResponseEntity.ok()
			.contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
			.header("X-Content-Type-Options", "nosniff")
			.cacheControl(CacheControl.noStore())
			.body(csv.toString().getBytes(StandardCharsets.UTF_8));
	}
}
