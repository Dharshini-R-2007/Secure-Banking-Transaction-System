package com.bank.simulator.exception;

public class InvalidPaymentPinException extends RuntimeException {
    public InvalidPaymentPinException(String message) {
        super(message);
    }
}
