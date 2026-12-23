package com.bank.simulator.controller;

import com.bank.simulator.dto.QrCodeResponse;
import com.bank.simulator.dto.QrPaymentRequest;
import com.bank.simulator.dto.ResolveQrRequest;
import com.bank.simulator.dto.ResolveQrResponse;
import com.bank.simulator.dto.TransactionResponse;
import com.bank.simulator.service.PaymentQrCodeService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/client/qr")
public class PaymentQrCodeController {

    private final PaymentQrCodeService paymentQrCodeService;

    public PaymentQrCodeController(PaymentQrCodeService paymentQrCodeService) {
        this.paymentQrCodeService = paymentQrCodeService;
    }

    @GetMapping
    public ResponseEntity<QrCodeResponse> getOwnQrCode(Authentication authentication) {
        return ResponseEntity.ok(paymentQrCodeService.getOwnQrCode(authentication.getName()));
    }

    @PostMapping("/resolve")
    public ResponseEntity<ResolveQrResponse> resolveQrCode(
            Authentication authentication,
            @Valid @RequestBody ResolveQrRequest request
    ) {
        return ResponseEntity.ok(paymentQrCodeService.resolveQrCode(authentication.getName(), request));
    }

    @PostMapping("/pay")
    public ResponseEntity<TransactionResponse> payByQr(
            Authentication authentication,
            @Valid @RequestBody QrPaymentRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        TransactionResponse response = paymentQrCodeService.payByQr(authentication.getName(), request, idempotencyKey);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}
