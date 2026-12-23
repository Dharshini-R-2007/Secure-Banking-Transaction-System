package com.bank.simulator.exception;

public class PaymentPinNotConfiguredException extends RuntimeException {
    public PaymentPinNotConfiguredException(String message) {
        super(message);
    }
}
