package com.hunt.otziv.whatsapp.dto;

/** Provider metadata, never inferred from message text or a nearby timestamp. */
public record WhatsAppMessageControl(Kind kind, String sourceId, String originalId) {
    public enum Kind { REVOKED, ALBUM_HEADER }
}
