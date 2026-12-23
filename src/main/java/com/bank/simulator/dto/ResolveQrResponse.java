package com.bank.simulator.dto;

import com.bank.simulator.entity.AccountStatus;

public class ResolveQrResponse {

    private String paymentIdentifier;
    private String recipientName;
    private String maskedAccountNumber;
    private AccountStatus accountStatus;

    public ResolveQrResponse() {
    }

    public ResolveQrResponse(String paymentIdentifier, String recipientName, String maskedAccountNumber, AccountStatus accountStatus) {
        this.paymentIdentifier = paymentIdentifier;
        this.recipientName = recipientName;
        this.maskedAccountNumber = maskedAccountNumber;
        this.accountStatus = accountStatus;
    }

    public String getPaymentIdentifier() {
        return paymentIdentifier;
    }

    public void setPaymentIdentifier(String paymentIdentifier) {
        this.paymentIdentifier = paymentIdentifier;
    }

    public String getRecipientName() {
        return recipientName;
    }

    public void setRecipientName(String recipientName) {
        this.recipientName = recipientName;
    }

    public String getMaskedAccountNumber() {
        return maskedAccountNumber;
    }

    public void setMaskedAccountNumber(String maskedAccountNumber) {
        this.maskedAccountNumber = maskedAccountNumber;
    }

    public AccountStatus getAccountStatus() {
        return accountStatus;
    }

    public void setAccountStatus(AccountStatus accountStatus) {
        this.accountStatus = accountStatus;
    }
}
