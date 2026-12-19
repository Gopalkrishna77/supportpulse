package com.supportpulse.customers;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.supportpulse.identity.CurrentMember;

/** Creates the demo's client companies and contacts through the normal rules. */
@Component
public class DemoCustomers {

	private final CustomerService customers;

	DemoCustomers(CustomerService customers) {
		this.customers = customers;
	}

	public UUID company(CurrentMember member, String name, String domain, String country) {
		return customers.createCompany(member, new CustomerController.CompanyRequest(name, domain, country, null));
	}

	/** The contact joins its company through the email domain. */
	public UUID contact(CurrentMember member, String name, String email, String jobTitle) {
		return customers.createContact(member, new CustomerController.ContactRequest(name, email, null, jobTitle, null, null));
	}
}
