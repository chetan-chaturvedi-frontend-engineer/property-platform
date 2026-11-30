package com.propertypro.property_platform.transaction.event;

/**
 * Published inside the transaction that first marks a subscription payment paid (by the app's verification or the
 * gateway webhook) and delivered after commit.
 *
 * @param activated false when the money arrived but no subscription could be activated
 */
public record SubscriptionPaymentSettledEvent(Long userId, Long paymentId, String planTitle, boolean activated) {
}
