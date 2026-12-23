package com.bank.simulator.exception;

public class PaymentQrNotFoundException extends RuntimeException {
    public PaymentQrNotFoundException(String message) {
        super(message);
    }
}
