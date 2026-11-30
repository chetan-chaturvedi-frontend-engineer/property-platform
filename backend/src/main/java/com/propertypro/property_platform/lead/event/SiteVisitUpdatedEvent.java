package com.propertypro.property_platform.lead.event;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Map;

/**
 * Published inside the transaction that confirms, cancels, moves or assigns a site visit and delivered after commit.
 * Carries no contact details.
 *
 * @param recipients who should hear about it, with what each is to the visit; never includes the user who made the
 * change
 */
public record SiteVisitUpdatedEvent(Long visitId, Long propertyId, String projectName, Change change,
		LocalDate visitDate, LocalTime visitTime, Map<Long, Relation> recipients) {

	/** Lets the app open the screen that user can actually see the visit on. */
	public enum Relation {

		BUILDER, VISITOR, ASSIGNEE

	}

	public enum Change {

		CONFIRMED, CANCELLED, RESCHEDULED, ASSIGNED

	}

}
