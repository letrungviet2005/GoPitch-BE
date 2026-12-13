package com.gopitch.GoPitch.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class PaymentOrderExpiryScheduler {

    private final BookingService bookingService;

    public PaymentOrderExpiryScheduler(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    @Scheduled(fixedDelayString = "${fourstars.payment.expiry-sweep-ms:60000}")
    public void sweepExpiredOrders() {
        bookingService.expirePendingOrders();
    }
}
