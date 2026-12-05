package com.hunt.otziv.c_companies.api;

import java.util.Locale;

/**
 * Names the messenger of a company's client chat for staff notifications, so the owner knows where to look
 * for the client's receipt. It reads the same chat link and the same rules the client message delivery uses
 * to pick WhatsApp, Telegram or MAX.
 */
public final class ClientChatMessenger {

    public static final String MISSING = "ссылка на чат не указана";
    public static final String UNRECOGNIZED = "ссылка на чат не распознана";

    private ClientChatMessenger() {
    }

    public static String label(String chatLink) {
        String value = chatLink == null ? "" : chatLink.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) {
            return MISSING;
        }
        if (value.matches("^(?:https?://)?chat\\.whatsapp\\.com/.+")) {
            return "WhatsApp";
        }
        if (value.matches("^(?:https?://)?(?:t\\.me|telegram\\.me|telegram\\.dog)/.+")
                || value.startsWith("tg://resolve?")) {
            return "Telegram";
        }
        if (value.matches("^(?:https?://)?(?:web\\.)?max\\.ru/.+")) {
            return "MAX";
        }
        return UNRECOGNIZED;
    }
}
