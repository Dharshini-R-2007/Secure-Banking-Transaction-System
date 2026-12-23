package com.bank.simulator.repository;

import com.bank.simulator.entity.PaymentPin;
import com.bank.simulator.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface PaymentPinRepository extends JpaRepository<PaymentPin, Long> {

    boolean existsByUser(User user);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PaymentPin p WHERE p.user = :user")
    Optional<PaymentPin> findByUserWithLock(@Param("user") User user);
}
