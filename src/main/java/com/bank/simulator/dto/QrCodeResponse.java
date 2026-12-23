package com.bank.simulator.dto;

public class QrCodeResponse {

    private String paymentIdentifier;
    private String qrPayload;
    private String qrImageBase64;
    private String mimeType;

    public QrCodeResponse() {
    }

    public QrCodeResponse(String paymentIdentifier, String qrPayload, String qrImageBase64, String mimeType) {
        this.paymentIdentifier = paymentIdentifier;
        this.qrPayload = qrPayload;
        this.qrImageBase64 = qrImageBase64;
        this.mimeType = mimeType;
    }

    public String getPaymentIdentifier() {
        return paymentIdentifier;
    }

    public void setPaymentIdentifier(String paymentIdentifier) {
        this.paymentIdentifier = paymentIdentifier;
    }

    public String getQrPayload() {
        return qrPayload;
    }

    public void setQrPayload(String qrPayload) {
        this.qrPayload = qrPayload;
    }

    public String getQrImageBase64() {
        return qrImageBase64;
    }

    public void setQrImageBase64(String qrImageBase64) {
        this.qrImageBase64 = qrImageBase64;
    }

    public String getMimeType() {
        return mimeType;
    }

    public void setMimeType(String mimeType) {
        this.mimeType = mimeType;
    }
}
