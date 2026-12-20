package com.supportpulse.shared;

import java.math.BigDecimal;

/** Builds CSV files that spreadsheets open safely. */
public final class Csv {

	private final StringBuilder out = new StringBuilder("\uFEFF");

	/** Adds one line. Null is an empty cell; numbers are written plainly. */
	public Csv row(Object... cells) {
		for (int i = 0; i < cells.length; i++) {
			if (i > 0) {
				out.append(',');
			}
			out.append(cell(cells[i]));
		}
		out.append("\r\n");
		return this;
	}

	private static String cell(Object value) {
		if (value == null) {
			return "";
		}
		if (value instanceof Double d) {
			return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
		}
		if (value instanceof Number) {
			return value.toString();
		}
		String text = value.toString();
		// Text starting with one of these would run as a formula in a spreadsheet.
		if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
			text = "'" + text;
		}
		return text.matches("(?s).*[\",\r\n].*") ? "\"" + text.replace("\"", "\"\"") + "\"" : text;
	}

	@Override
	public String toString() {
		return out.toString();
	}
}
