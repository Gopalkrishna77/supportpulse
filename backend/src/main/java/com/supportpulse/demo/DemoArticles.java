package com.supportpulse.demo;

import java.util.List;

/** The help articles in the demo. Fictional, like everything about Cloudharbor. */
final class DemoArticles {

	/** Written by {@code author}, published by {@code lead} a day later. */
	record Article(String author, String lead, int daysAgo, String category, String title, String body) {
	}

	private DemoArticles() {
	}

	static final List<Article> PUBLISHED = List.of(
			new Article("Grace Liu", "Amelia Hart", 60, "Account & login", "Give each person their own sign-in", """
					Everyone on your team should have their own sign-in. It keeps your account safe and shows who changed what.

					## Add someone

					1. Go to **Settings > Team**.
					2. Choose **Invite** and enter their email address.
					3. Pick a role: **Staff** for the front desk, **Manager** for people who change prices and opening hours.

					They get an email with a link to choose a password. The link works for 7 days.

					## When someone leaves

					Open their name under **Settings > Team** and choose **Remove access**. They are signed out at once, and their past bookings stay.
					"""),
			new Article("Sofia Rossi", "Amelia Hart", 55, "Account & login", "Locked out or forgot your password", """
					## Reset your password

					1. On the sign-in page, choose **Forgot password**.
					2. Open the email we send you. If it isn't there after a few minutes, look in spam.
					3. Choose a new password of at least 12 characters.

					## Account locked

					Five wrong passwords lock an account for 30 minutes. Waiting unlocks it. Another manager can unlock you sooner under **Settings > Team**.

					If you're the only manager and still can't sign in, send us a request and we'll check who you are before unlocking it.
					"""),
			new Article("Lucas Moreau", "Amelia Hart", 50, "Payments & payouts", "Refund a class pass or a payment", """
					You can refund a payment for up to 120 days.

					1. Go to **Payments** and open the payment.
					2. Choose **Refund**, then all of it or part of it.
					3. Say whether the pass should stop working.

					The money reaches your client in 5 to 10 working days, depending on their bank. A refund is taken from your next payout.
					"""),
			new Article("Lucas Moreau", "Amelia Hart", 48, "Payments & payouts", "When payouts arrive", """
					We pay out card payments every working day. The money usually reaches your bank 2 working days later, and 7 days later for your first payout.

					## If a payout is late

					- Check for a public holiday in your country.
					- Check that your bank details are right under **Settings > Payouts**.
					- Look for a message there asking for more details about your business. Payouts wait until you answer it.

					Still missing after 3 working days? Send us a request with the payout's date and amount.
					"""),
			new Article("Ethan Clarke", "Marcus Webb", 45, "SMS & email reminders", "Change when reminders go out", """
					Reminders go out 24 hours before each appointment unless you change it.

					1. Go to **Settings > Reminders**.
					2. Choose text, email or both.
					3. Set the time, from 1 hour to 7 days before. You can add a second reminder.

					Changes apply to reminders that haven't gone out yet. To change the language, edit the reminder's text on the same page.
					"""),
			new Article("Hana Sato", "Marcus Webb", 40, "Integrations & API", "Google Calendar stopped syncing", """
					If appointments stop appearing in Google Calendar, the connection has usually expired.

					1. Go to **Settings > Integrations**.
					2. Next to Google Calendar, choose **Disconnect**, then **Connect** again.
					3. Sign in to the same Google account and allow access.

					Appointments from the last 30 days sync again within a few minutes. Changing your Google password also ends the connection.
					"""),
			new Article("Sofia Rossi", "Amelia Hart", 35, "Bookings & calendar", "Block holidays and closing days", """
					1. Go to **Calendar** and choose **Close days**.
					2. Pick the dates, for everyone or for one person.
					3. Decide what happens to appointments already booked: keep them, or ask clients to choose another time.

					Clients can't book on closed days. To close every year on the same date, tick **Repeat yearly**.
					"""));
}
