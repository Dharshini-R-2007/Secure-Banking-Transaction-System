package com.bank.simulator.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public class ChangePaymentPinRequest {

    @NotBlank(message = "Current payment PIN is required")
    @Pattern(regexp = "^\\d{4}$", message = "Current payment PIN must be exactly 4 digits")
    private String currentPin;

    @NotBlank(message = "New payment PIN is required")
    @Pattern(regexp = "^\\d{4}$", message = "New payment PIN must be exactly 4 digits")
    private String newPin;

    @NotBlank(message = "Confirmation PIN is required")
    @Pattern(regexp = "^\\d{4}$", message = "Confirmation PIN must be exactly 4 digits")
    private String confirmPin;

    public ChangePaymentPinRequest() {
    }

    public String getCurrentPin() {
        return currentPin;
    }

    public void setCurrentPin(String currentPin) {
        this.currentPin = currentPin;
    }

    public String getNewPin() {
        return newPin;
    }

    public void setNewPin(String newPin) {
        this.newPin = newPin;
    }

    public String getConfirmPin() {
        return confirmPin;
    }

    public void setConfirmPin(String confirmPin) {
        this.confirmPin = confirmPin;
    }
}
