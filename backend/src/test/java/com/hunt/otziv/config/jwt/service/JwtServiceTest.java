package com.hunt.otziv.config.jwt.service;

import com.hunt.otziv.l_lead.dto.LeadDtoTransfer;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.Instant;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtServiceTest {

    private static final String SECRET = "01234567890123456789012345678901";

    private final JwtService jwtService = new JwtService();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(jwtService, "secret", SECRET);
    }

    @Test
    void generateChecksumCoversTheCompleteCanonicalPayload() {
        LeadDtoTransfer dto = leadTransfer();
        String original = jwtService.generateChecksum(dto);
        dto.setCompanyName("Changed company");

        assertNotEquals(original, jwtService.generateChecksum(dto));
    }

    @Test
    void generateTokenEmbedsTransferSubjectAndChecksum() throws Exception {
        LeadDtoTransfer dto = leadTransfer();

        JWTClaimsSet claims = parse(jwtService.generateToken(dto));

        assertEquals("lead-transfer", claims.getSubject());
        assertEquals(JwtService.ISSUER, claims.getIssuer());
        assertEquals(JwtService.IMPORT_SCOPE, claims.getStringClaim("scope"));
        assertNotNull(claims.getJWTID());
        assertNotNull(claims.getExpirationTime());
        assertTrue(claims.getAudience().contains(JwtService.AUDIENCE));
        assertEquals(jwtService.generateChecksum(dto), claims.getStringClaim("checksum"));
        assertFalse(claims.getExpirationTime().before(claims.getIssueTime()));
    }

    @Test
    void generateSyncTokenUsesSyncSubjectWithoutLeadChecksum() throws Exception {
        JWTClaimsSet claims = parse(jwtService.generateSyncToken("GET:/api/leads/modified"));

        assertEquals("lead-sync", claims.getSubject());
        assertEquals("GET:/api/leads/modified", claims.getStringClaim("scope"));
        assertNull(claims.getStringClaim("checksum"));
        assertFalse(claims.getExpirationTime().before(claims.getIssueTime()));
    }

    private JWTClaimsSet parse(String token) throws Exception {
        SignedJWT jwt = SignedJWT.parse(token);
        assertEquals(JWSAlgorithm.HS256, jwt.getHeader().getAlgorithm());
        assertTrue(jwt.verify(new MACVerifier(SECRET.getBytes(StandardCharsets.UTF_8))));
        return jwt.getJWTClaimsSet();
    }

    @Test
    void rejectsMissingOrInvalidTimesInBothTokenFormats() throws Exception {
        Instant now = Instant.now();
        for (var builder : java.util.List.of(new JWTClaimsSet.Builder(),
                new JWTClaimsSet.Builder().expirationTime(Date.from(now.minusSeconds(30))),
                new JWTClaimsSet.Builder().expirationTime(Date.from(now.plusSeconds(300)))
                        .notBeforeTime(Date.from(now.plusSeconds(120))))) {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), builder.subject(JwtService.LEAD_SYNC_SUBJECT)
                    .issuer(JwtService.ISSUER).audience(JwtService.AUDIENCE).jwtID("test").claim("scope", "sync").build());
            jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
            assertThrows(IllegalArgumentException.class, () ->
                    jwtService.parseAndValidate(jwt.serialize(), JwtService.LEAD_SYNC_SUBJECT, "sync"));
            assertThrows(IllegalArgumentException.class, () ->
                    jwtService.parseLegacyAndValidate(jwt.serialize(), JwtService.LEAD_SYNC_SUBJECT));
        }
    }

    @Test
    void rejectsWrongScopeAndUntrustedSignature() {
        String token = jwtService.generateSyncToken("sync");
        assertThrows(IllegalArgumentException.class, () ->
                jwtService.parseAndValidate(token, JwtService.LEAD_SYNC_SUBJECT, "other"));
        ReflectionTestUtils.setField(jwtService, "secret", SECRET + "-other");
        assertThrows(IllegalArgumentException.class, () ->
                jwtService.parseAndValidate(token, JwtService.LEAD_SYNC_SUBJECT, "sync"));
        assertThrows(IllegalArgumentException.class, () ->
                jwtService.parseLegacyAndValidate(token, JwtService.LEAD_SYNC_SUBJECT));
    }

    private LeadDtoTransfer leadTransfer() {
        return LeadDtoTransfer.builder()
                .telephoneLead("79001234567")
                .cityLead("Irkutsk")
                .createDate(LocalDate.of(2026, 5, 4))
                .build();
    }
}
