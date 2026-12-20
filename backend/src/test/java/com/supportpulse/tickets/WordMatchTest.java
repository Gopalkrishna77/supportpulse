package com.supportpulse.tickets;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class WordMatchTest {

	@Test
	void wordsMatchWholeAndAnyCase() {
		assertThat(WordMatch.found(List.of("pay", "refund"), "Please REFUND my payment on the display")).containsExactly("refund");
		assertThat(WordMatch.found(List.of("pay*"), "my Payment")).containsExactly("payment");
		assertThat(WordMatch.found(List.of("pay*"), "the display")).isEmpty();
		assertThat(WordMatch.found(List.of("charged twice"), "I was charged\n  twice.")).containsExactly("charged twice");
		assertThat(WordMatch.found(List.of("\u00e9cole"), "L'\u00c9COLE est ferm\u00e9e")).containsExactly("\u00e9cole");
		// Symbols are ordinary characters, never patterns.
		assertThat(WordMatch.found(List.of("c++", "a.b"), "we use C++ and axb")).containsExactly("c++");
	}
}
