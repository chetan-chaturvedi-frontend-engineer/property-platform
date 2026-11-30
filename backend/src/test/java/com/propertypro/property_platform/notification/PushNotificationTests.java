package com.propertypro.property_platform.notification;

import com.propertypro.property_platform.builderteam.event.BuilderTeamChangedEvent;
import com.propertypro.property_platform.conversation.event.MessageSentEvent;
import com.propertypro.property_platform.lead.event.LeadAssignedEvent;
import com.propertypro.property_platform.lead.event.SiteVisitBookedEvent;
import com.propertypro.property_platform.lead.event.SiteVisitUpdatedEvent;
import com.propertypro.property_platform.notification.service.PushMessage;
import com.propertypro.property_platform.property.event.PropertyLegalStatusChangedEvent;
import com.propertypro.property_platform.property.event.PropertyStatusChangedEvent;
import com.propertypro.property_platform.support.AbstractIntegrationTest;
import com.propertypro.property_platform.support.FakePushSender;
import com.propertypro.property_platform.transaction.event.SubscriptionPaymentSettledEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Device registration, and which domain events reach whose devices. */
class PushNotificationTests extends AbstractIntegrationTest {

	private static final String DEVICES = "/api/v1/device-tokens";
	private static final LocalDate DATE = LocalDate.of(2026, 12, 24);
	private static final LocalTime TIME = LocalTime.of(14, 0);

	@Autowired
	private PasswordEncoder passwordEncoder;
	@Autowired
	private ApplicationEventPublisher publisher;
	@Autowired
	private TransactionTemplate transactions;

	private long aliceId;
	private long bobId;
	private String alice;
	private String bob;

	@BeforeEach
	void setUp() throws Exception {
		aliceId = account("alice@example.com");
		bobId = account("bob@example.com");
		alice = signIn("alice@example.com");
		bob = signIn("bob@example.com");
	}

	@AfterEach
	void cleanUp() {
		jdbc.execute("TRUNCATE system_logs, users RESTART IDENTITY CASCADE");
	}

	// ---- Registration ----

	@Test
	void registeringNeedsAuthenticationAndAValidBody() throws Exception {
		postJson(DEVICES, "{\"token\":\"t1\",\"platform\":\"android\"}").andExpect(status().isUnauthorized());
		postJson(DEVICES + "/unregister", "{\"token\":\"t1\"}").andExpect(status().isUnauthorized());

		register(alice, "", "android").andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.token").exists());
		register(alice, "has space", "android").andExpect(status().isBadRequest());
		register(alice, "x".repeat(513), "android").andExpect(status().isBadRequest());
		register(alice, "t1", "windows").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors.platform").exists());
		send(alice, DEVICES, "{\"token\":\"t1\"}").andExpect(status().isBadRequest());
		assertThat(devices()).isZero();
	}

	@Test
	void registeringWithoutTheNotificationPermissionIsForbidden() throws Exception {
		String permissions = jdbc.queryForObject("SELECT permissions::text FROM roles WHERE slug = 'user'",
				String.class);
		try {
			jdbc.update("UPDATE roles SET permissions = permissions - 'notification' WHERE slug = 'user'");
			register(alice, "t1", "android").andExpect(status().isForbidden());
		}
		finally {
			jdbc.update("UPDATE roles SET permissions = ?::jsonb WHERE slug = 'user'", permissions);
		}
	}

	@Test
	void registrationIsIdempotentAndOneLoginKeepsOneToken() throws Exception {
		register(alice, "first", "android").andExpect(status().isNoContent());
		register(alice, "first", "android").andExpect(status().isNoContent());
		assertThat(tokensOf(aliceId)).containsExactly("first");

		register(alice, "rotated", "android").andExpect(status().isNoContent());
		assertThat(tokensOf(aliceId)).containsExactly("rotated");

		register(signIn("alice@example.com"), "second-phone", "ios").andExpect(status().isNoContent());
		assertThat(tokensOf(aliceId)).containsExactlyInAnyOrder("rotated", "second-phone");
	}

	@Test
	void aTokenMovesToWhoeverSignedInLast() throws Exception {
		register(alice, "shared-phone", "android").andExpect(status().isNoContent());
		register(bob, "shared-phone", "android").andExpect(status().isNoContent());

		assertThat(tokensOf(aliceId)).isEmpty();
		assertThat(tokensOf(bobId)).containsExactly("shared-phone");
	}

	@Test
	void onlyTheNewestTenDevicesAreKept() throws Exception {
		for (int i = 1; i <= 11; i++) {
			register(signIn("alice@example.com"), "device-" + i, "android").andExpect(status().isNoContent());
			rateLimiter.reset();
		}
		assertThat(tokensOf(aliceId)).hasSize(10).doesNotContain("device-1");
	}

	@Test
	void unregisteringRemovesOnlyTheCallersToken() throws Exception {
		register(alice, "alice-phone", "android");

		send(bob, DEVICES + "/unregister", "{\"token\":\"alice-phone\"}").andExpect(status().isNoContent());
		assertThat(tokensOf(aliceId)).containsExactly("alice-phone");

		send(alice, DEVICES + "/unregister", "{\"token\":\"alice-phone\"}").andExpect(status().isNoContent());
		send(alice, DEVICES + "/unregister", "{\"token\":\"alice-phone\"}").andExpect(status().isNoContent());
		assertThat(devices()).isZero();
	}

	// ---- Delivery ----

	@Test
	void aPushCarriesTheTextAndTheIdsForRouting() throws Exception {
		register(alice, "alice-phone", "android");

		publish(new PropertyStatusChangedEvent(25L, aliceId, "Green Acres", "approved", null, bobId));

		assertThat(pushes.sent).singleElement().satisfies(push -> {
			assertThat(push.token()).isEqualTo("alice-phone");
			assertThat(push.message().title()).isEqualTo("Your property was approved");
			assertThat(push.message().body()).isEqualTo("Green Acres");
			assertThat(push.message().data()).containsEntry("type", "property_status_changed")
				.containsEntry("propertyId", "25")
				.containsEntry("userId", String.valueOf(aliceId))
				.containsKey("notificationId");
		});
	}

	@Test
	void everyImportantEventReachesTheRightDevices() throws Exception {
		register(alice, "alice-phone", "android");
		register(bob, "bob-phone", "ios");

		publish(new PropertyStatusChangedEvent(1L, aliceId, "Green Acres", "rejected", "Blurry.", bobId));
		expect("alice-phone", "property_status_changed", "Your property was rejected");

		publish(new PropertyLegalStatusChangedEvent(1L, aliceId, "Green Acres", "approved", null, bobId));
		expect("alice-phone", "property_status_changed", "Legal approval granted");

		publish(new MessageSentEvent(3L, 1L, "Green Acres", bobId, "Alice", "Is it available?"));
		expect("bob-phone", "new_message", "New message");

		publish(new SiteVisitUpdatedEvent(7L, 1L, "Green Acres", SiteVisitUpdatedEvent.Change.CANCELLED, DATE, TIME,
				Map.of(bobId, SiteVisitUpdatedEvent.Relation.VISITOR)));
		expect("bob-phone", "site_visit_updated", "Site visit cancelled");

		publish(new SiteVisitUpdatedEvent(7L, 1L, "Green Acres", SiteVisitUpdatedEvent.Change.CONFIRMED, DATE, TIME,
				Map.of(aliceId, SiteVisitUpdatedEvent.Relation.BUILDER)));
		expect("alice-phone", "site_visit_updated", "Site visit confirmed");

		publish(new SiteVisitUpdatedEvent(7L, 1L, "Green Acres", SiteVisitUpdatedEvent.Change.RESCHEDULED, DATE, TIME,
				Map.of(aliceId, SiteVisitUpdatedEvent.Relation.BUILDER)));
		expect("alice-phone", "site_visit_updated", "Site visit rescheduled");

		publish(new SiteVisitUpdatedEvent(7L, 1L, "Green Acres", SiteVisitUpdatedEvent.Change.ASSIGNED, DATE, TIME,
				Map.of(bobId, SiteVisitUpdatedEvent.Relation.VISITOR)));
		expect("bob-phone", "site_visit_updated", "Site visit assigned to you");

		publish(new SiteVisitBookedEvent(7L, "SV-100007", 1L, "Green Acres", bobId, null, "Walk In", DATE, TIME));
		expect("bob-phone", "site_visit_booked", "New site visit booked");

		publish(new BuilderTeamChangedEvent(4L, BuilderTeamChangedEvent.Change.INVITED, "Bob", "Alice", null, aliceId));
		expect("alice-phone", "builder_team_updated", "Team invitation");

		publish(new BuilderTeamChangedEvent(4L, BuilderTeamChangedEvent.Change.ACCEPTED, "Bob", "Alice", bobId, null));
		expect("bob-phone", "builder_team_updated", "Invitation accepted");

		publish(new SubscriptionPaymentSettledEvent(aliceId, 9L, "Premium", true));
		expect("alice-phone", "subscription_updated", "Payment successful");

		publish(new SubscriptionPaymentSettledEvent(aliceId, 9L, "Premium", false));
		expect("alice-phone", "subscription_updated", "Payment received, plan not active");

		publish(new LeadAssignedEvent(12L, bobId));
		expect("bob-phone", "lead_assigned", "Lead assigned to you");
	}

	@Test
	void ownChangesAndUnimportantStatusesAreNotPushed() throws Exception {
		register(alice, "alice-phone", "android");

		publish(new PropertyStatusChangedEvent(1L, aliceId, "Green Acres", "rejected", "Blurry.", aliceId));
		publish(new PropertyStatusChangedEvent(1L, aliceId, "Green Acres", "pending_review", null, bobId));
		publish(new PropertyLegalStatusChangedEvent(1L, aliceId, "Green Acres", "pending", null, bobId));

		assertThat(pushes.sent).isEmpty();
	}

	@Test
	void nothingIsPushedWhenTheTransactionRollsBack() throws Exception {
		register(alice, "alice-phone", "android");

		transactions.executeWithoutResult(status -> {
			publisher.publishEvent(new LeadAssignedEvent(12L, aliceId));
			status.setRollbackOnly();
		});

		assertThat(pushes.sent).isEmpty();
	}

	@Test
	void switchingPushOffKeepsTheInAppNotification() throws Exception {
		register(alice, "alice-phone", "android");
		jdbc.update("INSERT INTO user_settings (user_id, push_notifications) VALUES (?, false)", aliceId);

		publish(new LeadAssignedEvent(12L, aliceId));

		assertThat(pushes.sent).isEmpty();
		assertThat(notificationsOf(aliceId)).isOne();
	}

	@Test
	void theMasterSwitchStopsPushesToo() throws Exception {
		register(alice, "alice-phone", "android");
		jdbc.update("INSERT INTO user_settings (user_id, notification_enabled) VALUES (?, false)", aliceId);

		publish(new LeadAssignedEvent(12L, aliceId));

		assertThat(pushes.sent).isEmpty();
		assertThat(notificationsOf(aliceId)).isZero();
	}

	@Test
	void loggedOutAndBlockedSessionsGetNothing() throws Exception {
		register(alice, "alice-phone", "android");
		register(signIn("alice@example.com"), "alice-tablet", "android");

		send(alice, "/api/v1/auth/logout", "{}").andExpect(status().isOk());
		publish(new LeadAssignedEvent(12L, aliceId));
		assertThat(pushes.sent).extracting(FakePushSender.Sent::token).containsExactly("alice-tablet");

		pushes.clear();
		jdbc.update("UPDATE users SET status = 'inactive' WHERE id = ?", aliceId);
		publish(new LeadAssignedEvent(13L, aliceId));
		assertThat(pushes.sent).isEmpty();
	}

	@Test
	void tokensTheProviderRejectsAreRemoved() throws Exception {
		register(alice, "dead", "android");
		register(signIn("alice@example.com"), "alive", "android");
		pushes.invalidTokens.add("dead");

		publish(new LeadAssignedEvent(12L, aliceId));

		assertThat(tokensOf(aliceId)).containsExactly("alive");
		assertThat(pushes.sent).extracting(FakePushSender.Sent::token).containsExactly("alive");
	}

	// ---- Real endpoints publish the events ----

	@Test
	void confirmingAndCancellingAVisitTellsTheOtherSide() throws Exception {
		register(alice, "alice-phone", "android");
		register(bob, "bob-phone", "ios");
		long property = property(bobId, "green-acres");
		String booked = send(alice, "/api/v1/site-visits", """
				{"propertyId": %d, "visitDate": "%s", "visitTime": "14:00", "name": "Alice Kumar",
				 "mobile": "9876543210"}""".formatted(property, LocalDate.now().plusDays(2)))
			.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		String visit = "/api/v1/site-visits/" + json(booked, "$.id");
		pushes.clear();

		mvc.perform(patch(visit + "/status").header(HttpHeaders.AUTHORIZATION, "Bearer " + bob)
				.contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"confirmed\"}"))
			.andExpect(status().isOk());
		assertThat(pushes.sent).singleElement()
			.satisfies(push -> assertThat(push.message().data()).containsEntry("relation", "visitor"));
		expect("alice-phone", "site_visit_updated", "Site visit confirmed");

		mvc.perform(patch(visit + "/status").header(HttpHeaders.AUTHORIZATION, "Bearer " + alice)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"status\":\"cancelled\",\"cancellationReason\":\"Busy\"}"))
			.andExpect(status().isOk());
		expect("bob-phone", "site_visit_updated", "Site visit cancelled");
	}

	// ---- Helpers ----

	/** Exactly one push since the last call, to this device. */
	private void expect(String token, String type, String title) {
		assertThat(pushes.sent).as(title).singleElement().satisfies(push -> {
			assertThat(push.token()).isEqualTo(token);
			PushMessage message = push.message();
			assertThat(message.title()).isEqualTo(title);
			assertThat(message.data()).containsEntry("type", type);
		});
		pushes.clear();
	}

	private ResultActions register(String accessToken, String token, String platform) throws Exception {
		return send(accessToken, DEVICES, "{\"token\":\"%s\",\"platform\":\"%s\"}".formatted(token, platform));
	}

	private ResultActions send(String accessToken, String path, String body) throws Exception {
		return mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
			.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private void publish(Object event) {
		transactions.executeWithoutResult(status -> publisher.publishEvent(event));
	}

	private long account(String email) {
		return jdbc.queryForObject("""
				INSERT INTO users (email, password_hash, full_name, status, user_type, email_verified)
				VALUES (?, ?, 'Test', 'active', 'user', now()) RETURNING id""", Long.class, email,
				passwordEncoder.encode(PASSWORD));
	}

	private String signIn(String email) throws Exception {
		rateLimiter.reset();
		return accessToken(login(email, PASSWORD));
	}

	private long property(long ownerId, String slug) {
		return jdbc.queryForObject("""
				INSERT INTO property_projects (user_id, slug, property_type, project_name, builder_company_name,
					project_email, project_phone, city, publication_status, published_at)
				VALUES (?, ?, 'apartment', ?, 'Builder', 'sales@example.com', '+919999999999', 'Pune', 'published',
					now()) RETURNING id""", Long.class, ownerId, slug, slug);
	}

	private List<String> tokensOf(long userId) {
		return jdbc.queryForList("SELECT token FROM device_tokens WHERE user_id = ?", String.class, userId);
	}

	private int devices() {
		return jdbc.queryForObject("SELECT count(*) FROM device_tokens", Integer.class);
	}

	private int notificationsOf(long userId) {
		return jdbc.queryForObject("SELECT count(*) FROM notifications WHERE user_id = ?", Integer.class, userId);
	}

}
