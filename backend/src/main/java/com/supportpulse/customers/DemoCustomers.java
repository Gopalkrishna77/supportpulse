package com.supportpulse.customers;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.supportpulse.identity.CurrentMember;

/** Creates the demo's client companies and contacts through the normal rules. */
@Component
public class DemoCustomers {

	private final CustomerService customers;
	private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

	DemoCustomers(CustomerService customers, org.springframework.jdbc.core.simple.JdbcClient jdbc) {
		this.customers = customers;
		this.jdbc = jdbc;
	}

	public UUID company(CurrentMember member, String name, String domain, String country) {
		return customers.createCompany(member, new CustomerController.CompanyRequest(name, domain, country, null));
	}

	/** Gives the contact the demo's portal account, so the visitor can see the portal as them. */
	public void linkPortal(UUID contact, UUID userId) {
		jdbc.sql("UPDATE contact SET user_id = :user WHERE id = :id").param("user", userId).param("id", contact).update();
	}

	/** The contact joins its company through the email domain. */
	public UUID contact(CurrentMember member, String name, String email, String jobTitle) {
		return customers.createContact(member, new CustomerController.ContactRequest(name, email, null, jobTitle, null, null));
	}
}
