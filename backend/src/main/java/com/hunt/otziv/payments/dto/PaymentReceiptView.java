package com.hunt.otziv.payments.dto;

import java.time.LocalDateTime;

/**
 * What is known about the receipt of one payment, for the staff «Банк» page. It replaces the manual receipt mark:
 * the bank issues the receipt of a bank payment itself, and a card transfer has only the file the client sent to
 * the chat. Never a proof of payment.
 */
public record PaymentReceiptView(String kind, String email, LocalDateTime fileAt, String platform) {

    /** A paid bank payment: the bank's cash register sends the fiscal receipt to {@code email}. */
    public static final String BANK_EMAIL = "BANK_EMAIL";
    /** A card transfer: the client sent a picture or a document to the recorded chat at {@code fileAt}. */
    public static final String CLIENT_FILE = "CLIENT_FILE";
    /** A card transfer: the recorded chat of the period has no picture or document from the client. */
    public static final String CLIENT_NO_FILE = "CLIENT_NO_FILE";

    public static PaymentReceiptView bankEmail(String email) {
        return new PaymentReceiptView(BANK_EMAIL, email, null, null);
    }

    public static PaymentReceiptView clientFile(LocalDateTime fileAt, String platform) {
        return new PaymentReceiptView(CLIENT_FILE, null, fileAt, platform);
    }

    public static PaymentReceiptView clientNoFile() {
        return new PaymentReceiptView(CLIENT_NO_FILE, null, null, null);
    }
}
