package com.bank.simulator.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

@Entity
@Table(name = "payment_qr_codes")
public class PaymentQrCode {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "bank_account_id", nullable = false, unique = true, updatable = false)
    private BankAccount bankAccount;

    @Column(name = "payment_identifier", nullable = false, unique = true, updatable = false, length = 64)
    private String paymentIdentifier;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public PaymentQrCode() {
    }

    public PaymentQrCode(BankAccount bankAccount, String paymentIdentifier) {
        this.bankAccount = bankAccount;
        this.paymentIdentifier = paymentIdentifier;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }

    public Long getId() {
        return id;
    }

    public BankAccount getBankAccount() {
        return bankAccount;
    }

    public String getPaymentIdentifier() {
        return paymentIdentifier;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
