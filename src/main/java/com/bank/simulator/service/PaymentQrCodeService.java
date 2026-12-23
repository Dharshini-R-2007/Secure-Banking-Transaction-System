package com.bank.simulator.service;

import com.bank.simulator.dto.QrCodeResponse;
import com.bank.simulator.dto.QrPaymentRequest;
import com.bank.simulator.dto.ResolveQrRequest;
import com.bank.simulator.dto.ResolveQrResponse;
import com.bank.simulator.dto.TransactionResponse;
import com.bank.simulator.dto.TransferRequest;
import com.bank.simulator.entity.AccountStatus;
import com.bank.simulator.entity.BankAccount;
import com.bank.simulator.entity.PaymentQrCode;
import com.bank.simulator.entity.Role;
import com.bank.simulator.entity.User;
import com.bank.simulator.entity.UserStatus;
import com.bank.simulator.exception.AccountNotFoundException;
import com.bank.simulator.exception.ClientNotFoundException;
import com.bank.simulator.exception.InvalidAccountStatusException;
import com.bank.simulator.exception.InvalidQrCodeException;
import com.bank.simulator.exception.PaymentQrNotFoundException;
import com.bank.simulator.exception.UnauthorizedOperationException;
import com.bank.simulator.repository.BankAccountRepository;
import com.bank.simulator.repository.PaymentQrCodeRepository;
import com.bank.simulator.repository.UserRepository;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class PaymentQrCodeService {

    private static final String QR_VERSION_PREFIX = "BANKPAY:V1:";
    private static final Pattern PAYMENT_ID_PATTERN = Pattern.compile("^PAY-[0-9A-F]{32}$");
    private static final int QR_IMAGE_SIZE = 300;
    private static final String PNG_MIME_TYPE = "image/png";

    private final PaymentQrCodeRepository paymentQrCodeRepository;
    private final UserRepository userRepository;
    private final BankAccountRepository bankAccountRepository;
    private final TransferService transferService;

    public PaymentQrCodeService(
            PaymentQrCodeRepository paymentQrCodeRepository,
            UserRepository userRepository,
            BankAccountRepository bankAccountRepository,
            TransferService transferService
    ) {
        this.paymentQrCodeRepository = paymentQrCodeRepository;
        this.userRepository = userRepository;
        this.bankAccountRepository = bankAccountRepository;
        this.transferService = transferService;
    }

    @Transactional
    public PaymentQrCode createPermanentQrCode(BankAccount bankAccount) {
        if (bankAccount == null || bankAccount.getUser() == null || bankAccount.getUser().getRole() != Role.CLIENT) {
            throw new UnauthorizedOperationException("Permanent QR codes can only be created for CLIENT bank accounts");
        }

        return paymentQrCodeRepository.findByBankAccount(bankAccount)
                .orElseGet(() -> paymentQrCodeRepository.save(
                        new PaymentQrCode(bankAccount, generateUniquePaymentIdentifier())
                ));
    }

    @Transactional(readOnly = true)
    public QrCodeResponse getOwnQrCode(String username) {
        User user = loadClient(username);
        BankAccount account = bankAccountRepository.findByUser(user)
                .orElseThrow(() -> new AccountNotFoundException("Bank account not found for client: " + username));
        PaymentQrCode qrCode = paymentQrCodeRepository.findByBankAccount(account)
                .orElseThrow(() -> new PaymentQrNotFoundException("Permanent QR code not found for this account"));

        String payload = QR_VERSION_PREFIX + qrCode.getPaymentIdentifier();
        String base64Png = generateQrImageBase64(payload);

        return new QrCodeResponse(qrCode.getPaymentIdentifier(), payload, base64Png, PNG_MIME_TYPE);
    }

    @Transactional(readOnly = true)
    public ResolveQrResponse resolveQrCode(String callerUsername, ResolveQrRequest request) {
        loadClient(callerUsername);

        String paymentIdentifier = extractAndValidatePaymentIdentifier(request.getQrPayload());
        PaymentQrCode qrCode = paymentQrCodeRepository.findByPaymentIdentifier(paymentIdentifier)
                .orElseThrow(() -> new PaymentQrNotFoundException("Unknown payment identifier"));

        BankAccount recipientAccount = validateEligibleRecipient(qrCode);
        User recipientUser = recipientAccount.getUser();

        return new ResolveQrResponse(
                qrCode.getPaymentIdentifier(),
                recipientUser.getUsername(),
                maskAccountNumber(recipientAccount.getAccountNumber()),
                recipientAccount.getStatus()
        );
    }

    public TransactionResponse payByQr(String senderUsername, QrPaymentRequest request, String idempotencyKey) {
        String paymentIdentifier = request.getPaymentIdentifier().trim();
        if (!PAYMENT_ID_PATTERN.matcher(paymentIdentifier).matches()) {
            throw new InvalidQrCodeException("Invalid payment identifier format");
        }

        PaymentQrCode qrCode = paymentQrCodeRepository.findByPaymentIdentifier(paymentIdentifier)
                .orElseThrow(() -> new PaymentQrNotFoundException("Unknown payment identifier"));

        BankAccount recipientAccount = validateEligibleRecipient(qrCode);

        TransferRequest transferRequest = TransferRequest.builder()
                .receiverAccountNumber(recipientAccount.getAccountNumber())
                .amount(request.getAmount())
                .description(request.getDescription() != null ? request.getDescription() : "QR Payment")
                .paymentPin(request.getPaymentPin())
                .build();

        return transferService.processTransfer(senderUsername, transferRequest, idempotencyKey);
    }

    private User loadClient(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ClientNotFoundException("Client profile not found for username: " + username));
        if (user.getRole() != Role.CLIENT) {
            throw new UnauthorizedOperationException("Only CLIENT users can access QR payment features");
        }
        return user;
    }

    private BankAccount validateEligibleRecipient(PaymentQrCode qrCode) {
        BankAccount recipientAccount = qrCode.getBankAccount();
        User recipientUser = recipientAccount != null ? recipientAccount.getUser() : null;

        if (recipientAccount == null || recipientUser == null || recipientUser.getRole() != Role.CLIENT) {
            throw new UnauthorizedOperationException("Recipient is not eligible to receive QR payments");
        }
        if (recipientUser.getStatus() != UserStatus.ACTIVE) {
            throw new InvalidAccountStatusException("Recipient account is " + recipientUser.getStatus() + " and cannot receive payments");
        }
        if (recipientAccount.getStatus() != AccountStatus.ACTIVE) {
            throw new InvalidAccountStatusException("Recipient bank account is " + recipientAccount.getStatus() + " and cannot receive payments");
        }
        return recipientAccount;
    }

    private String extractAndValidatePaymentIdentifier(String qrPayload) {
        if (qrPayload == null || qrPayload.isBlank()) {
            throw new InvalidQrCodeException("QR payload cannot be blank");
        }
        String trimmed = qrPayload.trim();
        if (!trimmed.startsWith(QR_VERSION_PREFIX)) {
            throw new InvalidQrCodeException("Invalid or unsupported QR payload format");
        }
        String paymentIdentifier = trimmed.substring(QR_VERSION_PREFIX.length());
        if (!PAYMENT_ID_PATTERN.matcher(paymentIdentifier).matches()) {
            throw new InvalidQrCodeException("Malformed QR payment identifier");
        }
        return paymentIdentifier;
    }

    private String generateUniquePaymentIdentifier() {
        String candidate;
        do {
            candidate = "PAY-" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
        } while (paymentQrCodeRepository.existsByPaymentIdentifier(candidate));
        return candidate;
    }

    private String generateQrImageBase64(String payload) {
        try {
            QRCodeWriter qrCodeWriter = new QRCodeWriter();
            BitMatrix bitMatrix = qrCodeWriter.encode(payload, BarcodeFormat.QR_CODE, QR_IMAGE_SIZE, QR_IMAGE_SIZE);
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            MatrixToImageWriter.writeToStream(bitMatrix, "PNG", outputStream);
            return Base64.getEncoder().encodeToString(outputStream.toByteArray());
        } catch (WriterException | IOException ex) {
            throw new IllegalStateException("Failed to generate QR code image", ex);
        }
    }

    private String maskAccountNumber(String accountNumber) {
        if (accountNumber == null || accountNumber.length() <= 4) {
            return "****";
        }
        return "****" + accountNumber.substring(accountNumber.length() - 4);
    }
}
