package com.propertypro.property_platform.builderteam.event;

/**
 * Published inside the transaction that changes a team membership and delivered after commit.
 *
 * @param builderRecipientId  the builder, when someone else made the change; otherwise {@code null}
 * @param employeeRecipientId the member, when someone else made the change; otherwise {@code null}
 */
public record BuilderTeamChangedEvent(Long memberId, Change change, String builderName, String employeeName,
		Long builderRecipientId, Long employeeRecipientId) {

	public enum Change {

		INVITED, ACCEPTED, REJECTED, ACTIVATED, DEACTIVATED, REVOKED, REMOVED

	}

}
