package com.propertypro.property_platform.lead.event;

/**
 * Published inside the transaction that gives a lead to someone other than the user making the change, and delivered
 * after commit. Carries no customer details.
 */
public record LeadAssignedEvent(Long leadId, Long assigneeId) {
}
