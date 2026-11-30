package com.propertypro.property_platform.property.event;

/**
 * Published inside the transaction that changes a property's legal approval status and delivered after commit.
 *
 * @param actorUserId who made the change; the owner's own changes are not worth a notification
 */
public record PropertyLegalStatusChangedEvent(Long propertyId, Long ownerId, String projectName, String toStatus,
		String reason, Long actorUserId) {
}
