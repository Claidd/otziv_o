package com.hunt.otziv.u_users.repository;

import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PasskeyOfferRepository {
    private final JdbcTemplate jdbc;

    public record Account(String subject, LocalDate dismissedMonth) {}

    public Optional<Account> activeAccount(String subject) {
        return jdbc.query("""
                SELECT keycloak_id, passkey_offer_dismissed_month FROM users
                WHERE keycloak_id = CAST(? AS BINARY) AND active = TRUE
                """, (rs, row) -> new Account(rs.getString(1), rs.getObject(2, LocalDate.class)), subject)
                .stream().findFirst();
    }

    public void dismiss(String subject, LocalDate month) {
        // Concurrent clicks from different devices must never move the decision to an older month.
        jdbc.update("""
                UPDATE users SET passkey_offer_dismissed_month = ?
                WHERE keycloak_id = CAST(? AS BINARY) AND active = TRUE
                  AND (passkey_offer_dismissed_month IS NULL OR passkey_offer_dismissed_month < ?)
                """, month, subject, month);
    }
}
