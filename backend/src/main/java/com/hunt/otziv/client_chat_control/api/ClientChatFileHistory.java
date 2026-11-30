package com.hunt.otziv.client_chat_control.api;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Read-only: did the client send a file to the recorded chats of a company in a period.
 * A file is evidence to look at (a transfer receipt is sent as a photo or a document), never a proof of payment.
 * Missing, unrecorded or erased history never proves that there was no file.
 */
public interface ClientChatFileHistory {

    enum Outcome { FILE_FOUND, NO_FILE, UNKNOWN }

    /** One company and the inclusive period to look at. */
    record Period(Long companyId, LocalDateTime from, LocalDateTime to) { }

    /** {@code fileAt} and {@code platform} describe the latest file of the period and are set only for FILE_FOUND. */
    record Check(Outcome outcome, LocalDateTime fileAt, String platform) {
        public static Check unknown() {
            return new Check(Outcome.UNKNOWN, null, null);
        }

        public static Check noFile() {
            return new Check(Outcome.NO_FILE, null, null);
        }

        public static Check file(LocalDateTime fileAt, String platform) {
            return new Check(Outcome.FILE_FOUND, fileAt, platform);
        }
    }

    /**
     * One answer per period, in the same order. Runs in its own read-only transaction, so a failed read
     * cannot mark the caller's transaction for rollback; the caller still has to catch the exception.
     */
    List<Check> latestClientFiles(List<Period> periods);
}
