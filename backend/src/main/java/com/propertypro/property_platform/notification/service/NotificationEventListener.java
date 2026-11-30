package com.propertypro.property_platform.notification.service;

import com.propertypro.property_platform.transaction.event.SubscriptionPaymentSettledEvent;
import com.propertypro.property_platform.property.event.PropertyLegalStatusChangedEvent;
import com.propertypro.property_platform.lead.event.SiteVisitUpdatedEvent;
import com.propertypro.property_platform.lead.event.LeadAssignedEvent;
import com.propertypro.property_platform.builderteam.event.BuilderTeamChangedEvent;
import com.propertypro.property_platform.conversation.event.MessageSentEvent;
import com.propertypro.property_platform.lead.event.SiteVisitBookedEvent;
import com.propertypro.property_platform.notification.config.NotificationAsyncConfig;
import com.propertypro.property_platform.notification.domain.NotificationType;
import com.propertypro.property_platform.property.event.PropertyStatusChangedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

/**
 * Turns domain events into notifications. Runs after the originating transaction committed and off the request
 * thread, so a failing notification can never undo or slow down a booking or a review decision.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationEventListener {

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

	private final NotificationService notifications;

	@Async(NotificationAsyncConfig.EXECUTOR)
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onSiteVisitBooked(SiteVisitBookedEvent event) {
		String when = event.visitDate().format(DATE) + " at " + event.visitTime().format(TIME);
		safely(() -> {
			if (event.builderId() != null) {
				notifications.notify(event.builderId(), NotificationType.SITE_VISIT_BOOKED, "New site visit booked",
						"%s booked a visit to %s on %s.".formatted(event.visitorName(), event.projectName(), when),
						visitData(event.propertyId(), event.visitId(), "builder"));
			}
		});
		// Separately, so a failure for one side never silences the other.
		safely(() -> {
			if (event.visitorId() != null) {
				notifications.notify(event.visitorId(), NotificationType.SITE_VISIT_BOOKED, "Site visit booked",
						"Your visit to %s on %s is booked (%s).".formatted(event.projectName(), when, event.visitCode()),
						visitData(event.propertyId(), event.visitId(), "visitor"));
			}
		});
	}

	@Async(NotificationAsyncConfig.EXECUTOR)
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onSiteVisitUpdated(SiteVisitUpdatedEvent event) {
		String when = event.visitDate().format(DATE) + " at " + event.visitTime().format(TIME);
		String title;
		String body;
		switch (event.change()) {
			case CONFIRMED -> {
				title = "Site visit confirmed";
				body = "The visit to %s on %s is confirmed.".formatted(event.projectName(), when);
			}
			case CANCELLED -> {
				title = "Site visit cancelled";
				body = "The visit to %s on %s was cancelled.".formatted(event.projectName(), when);
			}
			case RESCHEDULED -> {
				title = "Site visit rescheduled";
				body = "The visit to %s is now on %s.".formatted(event.projectName(), when);
			}
			default -> {
				title = "Site visit assigned to you";
				body = "You were assigned the visit to %s on %s.".formatted(event.projectName(), when);
			}
		}
		event.recipients().forEach((recipient, relation) -> safely(() -> notifications.notify(recipient,
				NotificationType.SITE_VISIT_UPDATED, title, body, visitData(event.propertyId(), event.visitId(),
						relation.name().toLowerCase(Locale.ROOT)))));
	}

	@Async(NotificationAsyncConfig.EXECUTOR)
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onLeadAssigned(LeadAssignedEvent event) {
		safely(() -> notifications.notify(event.assigneeId(), NotificationType.LEAD_ASSIGNED, "Lead assigned to you",
				"A lead was assigned to you.", Map.of("leadId", event.leadId())));
	}

	@Async(NotificationAsyncConfig.EXECUTOR)
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onBuilderTeamChanged(BuilderTeamChangedEvent event) {
		Map<String, Object> data = Map.of("teamMemberId", event.memberId());
		if (event.employeeRecipientId() != null) {
			String builder = event.builderName();
			String[] text = switch (event.change()) {
				case INVITED -> new String[] { "Team invitation", "%s invited you to join their team." };
				case ACTIVATED -> new String[] { "Team membership active", "You are an active member of %s's team." };
				case DEACTIVATED -> new String[] { "Team membership paused", "Your membership of %s's team was deactivated." };
				case REVOKED -> new String[] { "Team access revoked", "Your access to %s's team was revoked." };
				case REMOVED -> new String[] { "Removed from team", "You were removed from %s's team." };
				// Accepting and rejecting are the member's own actions.
				case ACCEPTED, REJECTED -> null;
			};
			if (text != null) {
				safely(() -> notifications.notify(event.employeeRecipientId(), NotificationType.BUILDER_TEAM_UPDATED,
						text[0], text[1].formatted(builder), data));
			}
		}
		if (event.builderRecipientId() != null) {
			String[] text = switch (event.change()) {
				case INVITED -> new String[] { "Team invitation sent", "%s was invited to your team." };
				case ACCEPTED -> new String[] { "Invitation accepted", "%s joined your team." };
				case REJECTED -> new String[] { "Invitation declined", "%s declined your team invitation." };
				case ACTIVATED -> new String[] { "Team member active", "%s is an active member of your team." };
				case DEACTIVATED -> new String[] { "Team member deactivated", "%s was deactivated in your team." };
				case REVOKED -> new String[] { "Team access revoked", "%s no longer has access to your team." };
				case REMOVED -> new String[] { "Team member removed", "%s was removed from your team." };
			};
			safely(() -> notifications.notify(event.builderRecipientId(), NotificationType.BUILDER_TEAM_UPDATED,
					text[0], text[1].formatted(event.employeeName()), data));
		}
	}

	@Async(NotificationAsyncConfig.EXECUTOR)
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onSubscriptionPaymentSettled(SubscriptionPaymentSettledEvent event) {
		String title = event.activated() ? "Payment successful" : "Payment received, plan not active";
		String body = event.activated() ? "Your %s plan is now active.".formatted(event.planTitle())
				: "We received your payment for the %s plan but could not activate it. Please contact support."
					.formatted(event.planTitle());
		safely(() -> notifications.notify(event.userId(), NotificationType.SUBSCRIPTION_UPDATED, title, body,
				Map.of("paymentId", event.paymentId())));
	}

	@Async(NotificationAsyncConfig.EXECUTOR)
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onPropertyLegalStatusChanged(PropertyLegalStatusChangedEvent event) {
		if (event.actorUserId().equals(event.ownerId())) {
			return;
		}
		String title;
		switch (event.toStatus()) {
			case "approved" -> title = "Legal approval granted";
			case "rejected" -> title = "Legal approval rejected";
			default -> {
				return;
			}
		}
		String body = event.projectName() + (event.reason() == null ? "" : ": " + event.reason());
		safely(() -> notifications.notify(event.ownerId(), NotificationType.PROPERTY_STATUS_CHANGED, title, body,
				Map.of("propertyId", event.propertyId())));
	}

	@Async(NotificationAsyncConfig.EXECUTOR)
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onPropertyStatusChanged(PropertyStatusChangedEvent event) {
		if (event.actorUserId().equals(event.ownerId())) {
			return;
		}
		String title;
		switch (event.toStatus()) {
			case "approved" -> title = "Your property was approved";
			case "rejected" -> title = "Your property was rejected";
			case "published" -> title = "Your property is live";
			case "suspended" -> title = "Your property was suspended";
			default -> {
				return;
			}
		}
		String body = event.projectName() + (event.reason() == null ? "" : ": " + event.reason());
		safely(() -> notifications.notify(event.ownerId(), NotificationType.PROPERTY_STATUS_CHANGED, title, body,
				Map.of("propertyId", event.propertyId())));
	}

	@Async(NotificationAsyncConfig.EXECUTOR)
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onMessageSent(MessageSentEvent event) {
		safely(() -> notifications.notify(event.recipientId(), NotificationType.NEW_MESSAGE, "New message",
				"%s (%s): %s".formatted(event.senderName(), event.projectName(), event.preview()),
				Map.of("conversationId", event.conversationId(), "propertyId", event.propertyId())));
	}

	/** {@code relation} (builder, visitor or assignee) decides which screen the app opens. */
	private static Map<String, Object> visitData(Long propertyId, Long visitId, String relation) {
		return Map.of("propertyId", propertyId, "visitId", visitId, "relation", relation);
	}

	private static void safely(Runnable action) {
		try {
			action.run();
		}
		catch (RuntimeException ex) {
			log.warn("Notification could not be created", ex);
		}
	}

}
