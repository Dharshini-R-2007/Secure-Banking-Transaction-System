package com.bank.simulator.controller;

import com.bank.simulator.dto.ChangePaymentPinRequest;
import com.bank.simulator.dto.PaymentPinStatusResponse;
import com.bank.simulator.dto.SetPaymentPinRequest;
import com.bank.simulator.service.PaymentPinService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/client/payment-pin")
public class PaymentPinController {

    private final PaymentPinService paymentPinService;

    public PaymentPinController(PaymentPinService paymentPinService) {
        this.paymentPinService = paymentPinService;
    }

    @PostMapping("/set")
    public ResponseEntity<Map<String, String>> setPin(
            Authentication authentication,
            @Valid @RequestBody SetPaymentPinRequest request
    ) {
        paymentPinService.setPin(authentication.getName(), request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Map.of("message", "Payment PIN set successfully"));
    }

    @PostMapping("/change")
    public ResponseEntity<Map<String, String>> changePin(
            Authentication authentication,
            @Valid @RequestBody ChangePaymentPinRequest request
    ) {
        paymentPinService.changePin(authentication.getName(), request);
        return ResponseEntity.ok(Map.of("message", "Payment PIN changed successfully"));
    }

    @GetMapping("/status")
    public ResponseEntity<PaymentPinStatusResponse> getStatus(Authentication authentication) {
        return ResponseEntity.ok(paymentPinService.getStatus(authentication.getName()));
    }
}
