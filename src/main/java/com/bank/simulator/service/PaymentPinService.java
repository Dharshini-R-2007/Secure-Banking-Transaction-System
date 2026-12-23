package com.bank.simulator.service;

import com.bank.simulator.dto.ChangePaymentPinRequest;
import com.bank.simulator.dto.PaymentPinStatusResponse;
import com.bank.simulator.dto.SetPaymentPinRequest;
import com.bank.simulator.entity.AuditAction;
import com.bank.simulator.entity.PaymentPin;
import com.bank.simulator.entity.Role;
import com.bank.simulator.entity.User;
import com.bank.simulator.entity.UserStatus;
import com.bank.simulator.exception.ClientNotFoundException;
import com.bank.simulator.exception.InvalidPaymentPinException;
import com.bank.simulator.exception.PaymentPinAlreadyConfiguredException;
import com.bank.simulator.exception.PaymentPinLockedException;
import com.bank.simulator.exception.PaymentPinNotConfiguredException;
import com.bank.simulator.exception.UnauthorizedOperationException;
import com.bank.simulator.repository.PaymentPinRepository;
import com.bank.simulator.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
public class PaymentPinService {

    public static final int MAX_FAILED_ATTEMPTS = 5;
    public static final long LOCK_DURATION_MINUTES = 15;

    private final PaymentPinRepository paymentPinRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogService auditLogService;
    private final EntityManager entityManager;

    public PaymentPinService(
            PaymentPinRepository paymentPinRepository,
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            AuditLogService auditLogService,
            EntityManager entityManager
    ) {
        this.paymentPinRepository = paymentPinRepository;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditLogService = auditLogService;
        this.entityManager = entityManager;
    }

    @Transactional
    public void setPin(String username, SetPaymentPinRequest request) {
        User user = loadActiveClient(username);

        if (!request.getPin().equals(request.getConfirmPin())) {
            throw new IllegalArgumentException("Payment PIN and confirmation PIN do not match");
        }
        if (passwordEncoder.matches(request.getPin(), user.getPassword())) {
            throw new IllegalArgumentException("Payment PIN must be different from your login password");
        }
        if (paymentPinRepository.existsByUser(user)) {
            throw new PaymentPinAlreadyConfiguredException("Payment PIN is already configured. Use the change PIN endpoint instead.");
        }

        try {
            PaymentPin paymentPin = new PaymentPin(user, passwordEncoder.encode(request.getPin()));
            paymentPinRepository.saveAndFlush(paymentPin);
        } catch (DataIntegrityViolationException ex) {
            throw new PaymentPinAlreadyConfiguredException("Payment PIN is already configured. Use the change PIN endpoint instead.");
        }

        auditLogService.logEvent(
                user.getUsername(),
                AuditAction.PAYMENT_PIN_SET,
                "USER",
                String.valueOf(user.getId()),
                "Payment PIN configured",
                "SUCCESS"
        );
    }

    @Transactional(noRollbackFor = {InvalidPaymentPinException.class, PaymentPinLockedException.class})
    public void changePin(String username, ChangePaymentPinRequest request) {
        User user = loadActiveClient(username);

        if (!request.getNewPin().equals(request.getConfirmPin())) {
            throw new IllegalArgumentException("New payment PIN and confirmation PIN do not match");
        }

        PaymentPin paymentPin = verifyPinLocked(user, request.getCurrentPin());

        if (passwordEncoder.matches(request.getNewPin(), user.getPassword())) {
            throw new IllegalArgumentException("Payment PIN must be different from your login password");
        }

        paymentPin.setPinHash(passwordEncoder.encode(request.getNewPin()));
        paymentPin.setFailedAttempts(0);
        paymentPin.setLockedUntil(null);
        paymentPinRepository.saveAndFlush(paymentPin);

        auditLogService.logEvent(
                user.getUsername(),
                AuditAction.PAYMENT_PIN_CHANGED,
                "USER",
                String.valueOf(user.getId()),
                "Payment PIN changed",
                "SUCCESS"
        );
    }

    @Transactional(readOnly = true)
    public PaymentPinStatusResponse getStatus(String username) {
        User user = loadClient(username);
        return new PaymentPinStatusResponse(paymentPinRepository.existsByUser(user));
    }

    @Transactional(noRollbackFor = {InvalidPaymentPinException.class, PaymentPinLockedException.class})
    public void verifyPinForTransfer(User senderUser, String rawPin) {
        if (senderUser.getRole() != Role.CLIENT) {
            throw new UnauthorizedOperationException("Only CLIENT users can verify a payment PIN");
        }
        verifyPinLocked(senderUser, rawPin);
    }

    private PaymentPin verifyPinLocked(User user, String rawPin) {
        PaymentPin paymentPin = paymentPinRepository.findByUserWithLock(user)
                .orElseThrow(() -> new PaymentPinNotConfiguredException("Payment PIN is not configured. Please set your payment PIN first."));

        entityManager.refresh(paymentPin);

        LocalDateTime now = LocalDateTime.now();
        if (paymentPin.getLockedUntil() != null) {
            if (paymentPin.getLockedUntil().isAfter(now)) {
                auditLogService.logEvent(
                        user.getUsername(),
                        AuditAction.PAYMENT_PIN_LOCKED,
                        "USER",
                        String.valueOf(user.getId()),
                        "Payment PIN verification rejected: PIN is temporarily locked",
                        "BLOCKED"
                );
                throw new PaymentPinLockedException("Payment PIN is temporarily locked due to multiple incorrect attempts. Please try again after 15 minutes.");
            }
            paymentPin.setLockedUntil(null);
            paymentPin.setFailedAttempts(0);
        }

        if (!passwordEncoder.matches(rawPin, paymentPin.getPinHash())) {
            int attempts = paymentPin.getFailedAttempts() + 1;
            paymentPin.setFailedAttempts(attempts);

            if (attempts >= MAX_FAILED_ATTEMPTS) {
                paymentPin.setLockedUntil(now.plusMinutes(LOCK_DURATION_MINUTES));
                paymentPinRepository.saveAndFlush(paymentPin);
                auditLogService.logEvent(
                        user.getUsername(),
                        AuditAction.PAYMENT_PIN_LOCKED,
                        "USER",
                        String.valueOf(user.getId()),
                        "Payment PIN locked after " + attempts + " consecutive incorrect attempts",
                        "BLOCKED"
                );
                throw new PaymentPinLockedException("Payment PIN is temporarily locked due to multiple incorrect attempts. Please try again after 15 minutes.");
            }

            paymentPinRepository.saveAndFlush(paymentPin);
            auditLogService.logEvent(
                    user.getUsername(),
                    AuditAction.PAYMENT_PIN_FAILED,
                    "USER",
                    String.valueOf(user.getId()),
                    "Incorrect payment PIN attempt " + attempts + " of " + MAX_FAILED_ATTEMPTS,
                    "FAILED"
            );
            throw new InvalidPaymentPinException("Invalid payment PIN. Remaining attempts: " + (MAX_FAILED_ATTEMPTS - attempts));
        }

        if (paymentPin.getFailedAttempts() > 0 || paymentPin.getLockedUntil() != null) {
            paymentPin.setFailedAttempts(0);
            paymentPin.setLockedUntil(null);
            paymentPinRepository.saveAndFlush(paymentPin);
        }

        return paymentPin;
    }

    private User loadClient(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ClientNotFoundException("Client profile not found for username: " + username));
        if (user.getRole() != Role.CLIENT) {
            throw new UnauthorizedOperationException("Only CLIENT users can manage a payment PIN");
        }
        return user;
    }

    private User loadActiveClient(String username) {
        User user = loadClient(username);
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new UnauthorizedOperationException("User account is " + user.getStatus() + ". Operation denied.");
        }
        return user;
    }
}
