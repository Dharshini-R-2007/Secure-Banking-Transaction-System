package com.bank.simulator.exception;

public class PaymentPinAlreadyConfiguredException extends RuntimeException {
    public PaymentPinAlreadyConfiguredException(String message) {
        super(message);
    }
}
