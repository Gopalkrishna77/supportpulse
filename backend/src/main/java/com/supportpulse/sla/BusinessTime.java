package com.supportpulse.sla;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Business-hours arithmetic. Pure: no database, no clock. Works day by day in the calendar's own
 * time zone, so daylight-saving days (23 or 25 hours long) and holidays need no special cases,
 * and every counted or skipped day can be written out in the explanation.
 */
public final class BusinessTime {

	/** Opening hours as minutes from midnight; 1440 closes at the end of the day. */
	public record Hours(int opens, int closes) {
	}

	/**
	 * A business calendar. {@code hours} has an entry for each open weekday; {@code holidays}
	 * maps closed dates to their names. {@code aroundTheClock} ignores both.
	 */
	public record Calendar(String name, ZoneId zone, Map<DayOfWeek, Hours> hours, Map<LocalDate, String> holidays,
			boolean aroundTheClock) {

		public static Calendar aroundTheClock(ZoneId zone) {
			return new Calendar("Around the clock", zone, Map.of(), Map.of(), true);
		}
	}

	/** A stretch of business time that counted. */
	public record Span(LocalDate day, Instant from, Instant to) {

		public long seconds() {
			return Duration.between(from, to).getSeconds();
		}
	}

	/** A day inside the period that would have counted but didn't: closed, or a holiday. */
	public record Skipped(LocalDate day, String holiday) {
	}

	public record Count(long seconds, List<Span> spans, List<Skipped> skipped) {
	}

	/** Longest period worked through, as a guard against bad data. */
	static final int MAX_DAYS = 3700;

	private BusinessTime() {
	}

	/** The business time between two moments, with each counted span and each skipped day. */
	public static Count count(Calendar calendar, Instant from, Instant to) {
		List<Span> spans = new ArrayList<>();
		List<Skipped> skipped = new ArrayList<>();
		if (!to.isAfter(from)) {
			return new Count(0, spans, skipped);
		}
		LocalDate day = from.atZone(calendar.zone()).toLocalDate();
		LocalDate last = to.atZone(calendar.zone()).toLocalDate();
		long seconds = 0;
		for (int i = 0; !day.isAfter(last) && i < MAX_DAYS; i++, day = day.plusDays(1)) {
			Instant[] window = window(calendar, day);
			if (window == null) {
				// A holiday is named only when it fell on a working day; otherwise the day was simply closed.
				boolean open = calendar.hours().containsKey(day.getDayOfWeek());
				skipped.add(new Skipped(day, open ? calendar.holidays().get(day) : null));
				continue;
			}
			Instant start = window[0].isAfter(from) ? window[0] : from;
			Instant end = window[1].isBefore(to) ? window[1] : to;
			if (end.isAfter(start)) {
				Span span = new Span(day, start, end);
				spans.add(span);
				seconds += span.seconds();
			}
		}
		return new Count(seconds, spans, skipped);
	}

	/** The moment {@code seconds} of business time will have passed after {@code from}. */
	public static Instant add(Calendar calendar, Instant from, long seconds) {
		if (seconds <= 0) {
			return from;
		}
		long left = seconds;
		LocalDate day = from.atZone(calendar.zone()).toLocalDate();
		for (int i = 0; i < MAX_DAYS; i++, day = day.plusDays(1)) {
			Instant[] window = window(calendar, day);
			if (window == null || !window[1].isAfter(from)) {
				continue;
			}
			Instant start = window[0].isAfter(from) ? window[0] : from;
			long available = Duration.between(start, window[1]).getSeconds();
			if (available >= left) {
				return start.plusSeconds(left);
			}
			left -= available;
		}
		throw new IllegalStateException("The calendar has no working time in the next ten years.");
	}

	/** The day's working hours as two moments, or null when closed. */
	static Instant[] window(Calendar calendar, LocalDate day) {
		if (calendar.aroundTheClock()) {
			return new Instant[] { day.atStartOfDay(calendar.zone()).toInstant(),
					day.plusDays(1).atStartOfDay(calendar.zone()).toInstant() };
		}
		Hours hours = calendar.hours().get(day.getDayOfWeek());
		if (hours == null || calendar.holidays().containsKey(day)) {
			return null;
		}
		return new Instant[] { at(calendar.zone(), day, hours.opens()), at(calendar.zone(), day, hours.closes()) };
	}

	/** A wall-clock time on a day: 08:00 is 08:00 whether or not the clocks changed overnight. */
	private static Instant at(ZoneId zone, LocalDate day, int minute) {
		if (minute >= 1440) {
			return day.plusDays(1).atStartOfDay(zone).toInstant();
		}
		return ZonedDateTime.of(day, LocalTime.of(minute / 60, minute % 60), zone).toInstant();
	}
}
