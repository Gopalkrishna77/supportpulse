package com.supportpulse.teams;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.supportpulse.identity.CurrentMember;

/** Creates the demo's support teams through the normal rules. */
@Component
public class DemoTeams {

	private final SupportTeamService teams;

	DemoTeams(SupportTeamService teams) {
		this.teams = teams;
	}

	public void assignment(CurrentMember admin, UUID teamId, String mode) {
		teams.setAssignment(admin, teamId, mode);
	}

	public void away(CurrentMember admin, UUID userId) {
		teams.setAvailability(admin, userId, true);
	}

	public UUID team(CurrentMember admin, String name, String description, List<UUID> members) {
		UUID id = teams.create(admin, new SupportTeamController.TeamRequest(name, description));
		teams.setMembers(admin, id, members);
		return id;
	}
}
