package com.bank.simulator.dto;

public class PaymentPinStatusResponse {

    private boolean configured;

    public PaymentPinStatusResponse() {
    }

    public PaymentPinStatusResponse(boolean configured) {
        this.configured = configured;
    }

    public boolean isConfigured() {
        return configured;
    }

    public void setConfigured(boolean configured) {
        this.configured = configured;
    }
}
