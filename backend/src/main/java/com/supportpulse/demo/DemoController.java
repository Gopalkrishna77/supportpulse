package com.supportpulse.demo;

import java.time.Duration;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.supportpulse.identity.CurrentMember;
import com.supportpulse.identity.DemoAccounts;
import com.supportpulse.shared.ApiException;
import com.supportpulse.shared.ClientAddresses;
import com.supportpulse.shared.RateLimiter;

/**
 * "Try the demo": makes a sandbox organisation full of sample data and signs the visitor in as
 * its owner. The sandbox and everything in it is deleted after {@code app.demo.lifetime-hours}.
 */
@RestController
class DemoController {

	private final ClientAddresses addresses;
	private final DemoSeeder seeder;
	private final DemoSandboxes sandboxes;
	private final DemoAccounts accounts;
	private final DemoPool pool;
	private final boolean enabled;
	private final Duration lifetime;
	private final int maxLive;
	private final RateLimiter perAddress;

	/** Faked visitor headers can't get around this one; Netlify's real visitors share it. */
	private final RateLimiter perPeer;

	DemoController(DemoSeeder seeder, DemoSandboxes sandboxes, DemoAccounts accounts, DemoPool pool,
			@Value("${app.demo.enabled}") boolean enabled, @Value("${app.demo.lifetime-hours}") int lifetimeHours,
			@Value("${app.demo.max-live}") int maxLive, @Value("${app.demo.per-address-per-hour}") int perHour,
			ClientAddresses addresses) {
		this.addresses = addresses;
		this.pool = pool;
		this.seeder = seeder;
		this.sandboxes = sandboxes;
		this.accounts = accounts;
		this.enabled = enabled;
		this.lifetime = Duration.ofHours(lifetimeHours);
		this.maxLive = maxLive;
		this.perAddress = new RateLimiter(perHour, Duration.ofHours(1));
		this.perPeer = new RateLimiter(perHour * 6, Duration.ofHours(1));
	}

	/** Signs the visitor in to a demo (204), or says that one is being prepared: ask again shortly (202). */
	@PostMapping("/api/v1/demo/start")
	ResponseEntity<Void> start(HttpServletRequest request, HttpServletResponse response) {
		if (!enabled) {
			throw ApiException.notFound("Page");
		}
		String visitor = addresses.of(request);
		String peer = addresses.peer(request);
		// Asking again while one is prepared doesn't count; getting one does.
		if (perAddress.isLimited(visitor) || perPeer.isLimited(peer)) {
			throw ApiException.tooManyRequests();
		}
		if (pool.ahead()) {
			UUID ready = pool.take(lifetime);
			if (ready != null) {
				perAddress.record(visitor);
				perPeer.record(peer);
				accounts.signInAdmin(ready, request, response);
				pool.prepareSoon(DemoPool.REST);
				return ResponseEntity.noContent().build();
			}
		}
		sandboxes.deleteExpired();
		if (sandboxes.live() >= maxLive) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "demo_full",
					"The demo is very busy right now. Please try again in a few minutes.");
		}
		if (pool.ahead()) {
			pool.prepareSoon(Duration.ZERO);
			return ResponseEntity.accepted().build();
		}
		perAddress.record(visitor);
		perPeer.record(peer);
		CurrentMember owner = seeder.create(lifetime);
		accounts.signIn(owner, request, response);
		return ResponseEntity.noContent().build();
	}

	record SwitchRequest(String to) {
	}

	/** In a demo only: look at the portal as the sample customer, or go back to the admin. */
	@PostMapping("/api/v1/demo/switch")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void switchView(CurrentMember member, @org.springframework.web.bind.annotation.RequestBody SwitchRequest body,
			HttpServletRequest request, HttpServletResponse response) {
		accounts.switchTo(member, body.to() == null ? "" : body.to(), request, response);
	}

	/** Lets tests reset the per-address limit. */
	void resetLimits() {
		perAddress.resetAll();
		perPeer.resetAll();
	}
}
