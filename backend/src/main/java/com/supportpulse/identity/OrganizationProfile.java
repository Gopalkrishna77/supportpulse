package com.supportpulse.identity;

/** The organisation's details, used on tickets and emails, and its defaults. */
public record OrganizationProfile(String name, String legalName, String email, String phone, String website,
		String taxNumber, String addressLine1, String addressLine2, String city, String region, String postalCode,
		String countryCode, String defaultCurrency, String timeZone, String ticketPrefix) {
}
