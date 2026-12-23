package com.bank.simulator.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;

public class QrPaymentRequest {

    @NotBlank(message = "Recipient payment identifier is required")
    @Pattern(regexp = "^PAY-[0-9A-F]{32}$", message = "Invalid payment identifier format")
    private String paymentIdentifier;

    @NotNull(message = "Amount is required")
    @DecimalMin(value = "0.01", message = "Payment amount must be greater than 0")
    private BigDecimal amount;

    private String description;

    @NotBlank(message = "Payment PIN is required")
    @Pattern(regexp = "^\\d{4}$", message = "Payment PIN must be exactly 4 digits")
    private String paymentPin;

    public QrPaymentRequest() {
    }

    public String getPaymentIdentifier() {
        return paymentIdentifier;
    }

    public void setPaymentIdentifier(String paymentIdentifier) {
        this.paymentIdentifier = paymentIdentifier;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getPaymentPin() {
        return paymentPin;
    }

    public void setPaymentPin(String paymentPin) {
        this.paymentPin = paymentPin;
    }
}
