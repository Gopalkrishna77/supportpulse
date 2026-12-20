package com.supportpulse.tickets;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Whole-word matching for classification rules. Pure, so it is tested on its own. */
final class WordMatch {

	private WordMatch() {
	}

	/**
	 * What {@code words} find in {@code text}, as it is written there, in lower case. "pay" doesn't match "display"
	 * or "payment"; "pay*" matches "payment". Phrases match across any spacing.
	 */
	static List<String> found(List<String> words, String text) {
		List<String> out = new ArrayList<>();
		for (String word : words) {
			Matcher m = pattern(word).matcher(text);
			if (m.find()) {
				out.add(m.group().toLowerCase(Locale.ROOT).replaceAll("\\s+", " "));
			}
		}
		return out;
	}

	private static Pattern pattern(String word) {
		boolean anyEnding = word.endsWith("*");
		String[] parts = (anyEnding ? word.substring(0, word.length() - 1) : word).strip().split("\\s+");
		StringBuilder regex = new StringBuilder("(?<![\\p{L}\\p{N}])");
		for (int i = 0; i < parts.length; i++) {
			regex.append(i > 0 ? "\\s+" : "").append(Pattern.quote(parts[i]));
		}
		regex.append(anyEnding ? "[\\p{L}\\p{N}]*" : "(?![\\p{L}\\p{N}])");
		return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	}
}
