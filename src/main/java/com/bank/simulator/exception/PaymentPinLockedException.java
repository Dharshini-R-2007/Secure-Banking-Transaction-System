package com.bank.simulator.exception;

public class PaymentPinLockedException extends RuntimeException {
    public PaymentPinLockedException(String message) {
        super(message);
    }
}
