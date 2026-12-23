package com.bank.simulator.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public class SetPaymentPinRequest {

    @NotBlank(message = "Payment PIN is required")
    @Pattern(regexp = "^\\d{4}$", message = "Payment PIN must be exactly 4 digits")
    private String pin;

    @NotBlank(message = "Confirmation PIN is required")
    @Pattern(regexp = "^\\d{4}$", message = "Confirmation PIN must be exactly 4 digits")
    private String confirmPin;

    public SetPaymentPinRequest() {
    }

    public String getPin() {
        return pin;
    }

    public void setPin(String pin) {
        this.pin = pin;
    }

    public String getConfirmPin() {
        return confirmPin;
    }

    public void setConfirmPin(String confirmPin) {
        this.confirmPin = confirmPin;
    }
}
