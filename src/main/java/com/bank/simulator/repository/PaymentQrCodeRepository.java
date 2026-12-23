package com.bank.simulator.repository;

import com.bank.simulator.entity.BankAccount;
import com.bank.simulator.entity.PaymentQrCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface PaymentQrCodeRepository extends JpaRepository<PaymentQrCode, Long> {

    Optional<PaymentQrCode> findByBankAccount(BankAccount bankAccount);

    @Query("SELECT q FROM PaymentQrCode q JOIN FETCH q.bankAccount a JOIN FETCH a.user WHERE q.paymentIdentifier = :paymentIdentifier")
    Optional<PaymentQrCode> findByPaymentIdentifier(@Param("paymentIdentifier") String paymentIdentifier);

    boolean existsByPaymentIdentifier(String paymentIdentifier);
}
