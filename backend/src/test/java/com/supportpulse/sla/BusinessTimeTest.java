package com.supportpulse.sla;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.supportpulse.sla.BusinessTime.Calendar;
import com.supportpulse.sla.BusinessTime.Hours;

/** Worked examples, checked by hand. December 2026: the 18th is a Friday. */
class BusinessTimeTest {

	static final ZoneId LONDON = ZoneId.of("Europe/London");
	static final ZoneId TORONTO = ZoneId.of("America/Toronto");

	static Calendar weekdays(String name, ZoneId zone, int opens, int closes, Map<LocalDate, String> holidays) {
		Map<DayOfWeek, Hours> hours = new EnumMap<>(DayOfWeek.class);
		for (DayOfWeek d : new DayOfWeek[] { DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
				DayOfWeek.FRIDAY }) {
			hours.put(d, new Hours(opens, closes));
		}
		return new Calendar(name, zone, hours, holidays, false);
	}

	static final Calendar LONDON_OFFICE = weekdays("London", LONDON, 8 * 60, 18 * 60,
			Map.of(LocalDate.of(2026, 12, 25), "Christmas Day"));
	static final Calendar TORONTO_OFFICE = weekdays("Toronto", TORONTO, 9 * 60, 17 * 60, Map.of());

	@Test
	void theWeekendDoesNotCount() {
		// Friday 16:30 to Monday 09:15, London (GMT in December): 1 h 30 m + 1 h 15 m.
		var count = BusinessTime.count(LONDON_OFFICE, Instant.parse("2026-12-18T16:30:00Z"), Instant.parse("2026-12-21T09:15:00Z"));
		assertThat(count.seconds()).isEqualTo((90 + 75) * 60);
		assertThat(count.spans()).hasSize(2);
		assertThat(count.skipped()).extracting(BusinessTime.Skipped::day)
			.containsExactly(LocalDate.of(2026, 12, 19), LocalDate.of(2026, 12, 20));
	}

	@Test
	void holidaysDoNotCountAndAreNamed() {
		// Thursday 24th 17:00 to Monday 28th 09:00: an hour on Thursday, Christmas Day off, the weekend, an hour on Monday.
		var count = BusinessTime.count(LONDON_OFFICE, Instant.parse("2026-12-24T17:00:00Z"), Instant.parse("2026-12-28T09:00:00Z"));
		assertThat(count.seconds()).isEqualTo(2 * 3600);
		assertThat(count.skipped()).extracting(BusinessTime.Skipped::holiday).containsExactly("Christmas Day", null, null);
	}

	@Test
	void hoursAreTheCalendarsOwnLocalTime() {
		// 14:00 to 22:00 UTC is 09:00 to 17:00 in Toronto (EST, UTC−5): a full working day.
		assertThat(BusinessTime.count(TORONTO_OFFICE, Instant.parse("2026-12-21T14:00:00Z"), Instant.parse("2026-12-21T22:00:00Z"))
			.seconds()).isEqualTo(8 * 3600);
		// The same eight hours in London are 14:00 to 22:00: only four of them are working hours.
		assertThat(BusinessTime.count(LONDON_OFFICE, Instant.parse("2026-12-21T14:00:00Z"), Instant.parse("2026-12-21T22:00:00Z"))
			.seconds()).isEqualTo(4 * 3600);
	}

	@Test
	void aTicketRaisedAfterHoursStartsCountingAtTheNextOpening() {
		// Monday 20:00 to Tuesday 10:00, London: from Tuesday 08:00.
		assertThat(BusinessTime.count(LONDON_OFFICE, Instant.parse("2026-12-21T20:00:00Z"), Instant.parse("2026-12-22T10:00:00Z"))
			.seconds()).isEqualTo(2 * 3600);
	}

	@Test
	void theDayTheClocksGoForwardHasTwentyThreeHours() {
		// London moves to summer time on Sunday 28 March 2027: midnight to midnight is 23 hours.
		Calendar always = Calendar.aroundTheClock(LONDON);
		assertThat(BusinessTime.count(always, Instant.parse("2027-03-28T00:00:00Z"), Instant.parse("2027-03-28T23:00:00Z"))
			.seconds()).isEqualTo(23 * 3600);
		// Working hours stay on the wall clock: 08:00 on Monday 29 March is 07:00 UTC.
		assertThat(BusinessTime.count(LONDON_OFFICE, Instant.parse("2027-03-29T07:00:00Z"), Instant.parse("2027-03-29T08:00:00Z"))
			.seconds()).isEqualTo(3600);
	}

	@Test
	void dueTimesSkipClosedTimeAndFollowClockChanges() {
		// Four business hours from Friday 16:30 London: 1 h 30 m on Friday, 2 h 30 m on Monday, so 10:30 Monday.
		assertThat(BusinessTime.add(LONDON_OFFICE, Instant.parse("2026-12-18T16:30:00Z"), 4 * 3600))
			.isEqualTo(Instant.parse("2026-12-21T10:30:00Z"));
		// Two hours from Friday 12 March 2027 16:00 in Toronto (EST): one hour on Friday, then Monday 15 March,
		// after the clocks went forward on the 14th, opens at 09:00 EDT = 13:00 UTC. Due 14:00 UTC.
		assertThat(BusinessTime.add(TORONTO_OFFICE, Instant.parse("2027-03-12T21:00:00Z"), 2 * 3600))
			.isEqualTo(Instant.parse("2027-03-15T14:00:00Z"));
		assertThat(BusinessTime.add(LONDON_OFFICE, Instant.parse("2026-12-18T16:30:00Z"), 0))
			.isEqualTo(Instant.parse("2026-12-18T16:30:00Z"));
	}
}
