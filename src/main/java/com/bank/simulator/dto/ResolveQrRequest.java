package com.bank.simulator.dto;

import jakarta.validation.constraints.NotBlank;

public class ResolveQrRequest {

    @NotBlank(message = "QR payload is required")
    private String qrPayload;

    public ResolveQrRequest() {
    }

    public String getQrPayload() {
        return qrPayload;
    }

    public void setQrPayload(String qrPayload) {
        this.qrPayload = qrPayload;
    }
}
