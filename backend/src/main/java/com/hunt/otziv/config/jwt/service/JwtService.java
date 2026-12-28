package com.hunt.otziv.config.jwt.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.hunt.otziv.l_lead.dto.LeadDtoTransfer;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.UUID;

@Service
public class JwtService {

    public static final String ISSUER = "otziv-lead-integration";
    public static final String AUDIENCE = "otziv-backend";
    public static final String LEAD_TRANSFER_SUBJECT = "lead-transfer";
    public static final String LEAD_SYNC_SUBJECT = "lead-sync";
    public static final String IMPORT_SCOPE = "POST:/api/leads/import";

    private static final long TOKEN_TTL_SECONDS = 300;

    @Value("${jwt.secret}")
    private String secret;

    private final ObjectMapper canonicalMapper = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    @PostConstruct
    void validateSecret() {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("jwt.secret must contain at least 32 UTF-8 bytes");
        }
    }

    public String generateToken(LeadDtoTransfer dto) {
        return generate(LEAD_TRANSFER_SUBJECT, IMPORT_SCOPE, generateChecksum(dto));
    }

    public String generateSyncToken(String scope) {
        return generate(LEAD_SYNC_SUBJECT, scope, null);
    }

    public String generateSyncToken(String scope, Object payload) {
        return generate(LEAD_SYNC_SUBJECT, scope, generateChecksum(payload));
    }

    public record IntegrationClaims(String subject, String id, Instant expiresAt, String checksum) {}

    public IntegrationClaims parseAndValidate(String token, String expectedSubject, String expectedScope) {
        JWTClaimsSet claims = verify(token, expectedSubject);
        if (!ISSUER.equals(claims.getIssuer()) || !expectedScope.equals(claims.getClaim("scope"))
                || claims.getJWTID() == null || claims.getJWTID().isBlank()
                || !claims.getAudience().contains(AUDIENCE)) {
            throw new IllegalArgumentException("Invalid integration token claims");
        }
        return integrationClaims(claims);
    }

    public IntegrationClaims parseLegacyAndValidate(String token, String expectedSubject) {
        return integrationClaims(verify(token, expectedSubject));
    }

    private JWTClaimsSet verify(String token, String expectedSubject) {
        if (token == null || token.isBlank()) throw new IllegalArgumentException("Missing integration token");
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())
                    || !jwt.getHeader().isBase64URLEncodePayload()
                    || !jwt.verify(new MACVerifier(secret.getBytes(StandardCharsets.UTF_8)))) {
                throw new IllegalArgumentException("Invalid integration signature");
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Date now = new Date();
            if (!expectedSubject.equals(claims.getSubject()) || claims.getExpirationTime() == null
                    || !claims.getExpirationTime().after(now)
                    || (claims.getNotBeforeTime() != null && claims.getNotBeforeTime().after(now))) {
                throw new IllegalArgumentException("Invalid integration token claims");
            }
            return claims;
        } catch (ParseException | JOSEException e) {
            throw new IllegalArgumentException("Invalid integration token", e);
        }
    }

    private IntegrationClaims integrationClaims(JWTClaimsSet claims) {
        Object checksum = claims.getClaim("checksum");
        if (checksum != null && !(checksum instanceof String)) throw new IllegalArgumentException("Invalid checksum");
        return new IntegrationClaims(claims.getSubject(), claims.getJWTID(),
                claims.getExpirationTime().toInstant(), (String) checksum);
    }

    public String generateChecksum(Object payload) {
        if (payload == null) {
            throw new IllegalArgumentException("Payload is required");
        }
        try {
            JsonNode canonical = canonicalize(canonicalMapper.valueToTree(payload));
            return sha256Hex(canonicalMapper.writeValueAsBytes(canonical));
        } catch (Exception exception) {
            throw new IllegalArgumentException("Cannot canonicalize integration payload", exception);
        }
    }

    public String generateLegacyChecksum(LeadDtoTransfer payload) {
        String data = String.valueOf(payload.getTelephoneLead())
                + payload.getCityLead()
                + payload.getCreateDate();
        return sha256Hex(data.getBytes(StandardCharsets.UTF_8));
    }

    public String tokenFingerprint(String token) {
        return sha256Hex((token == null ? "" : token).getBytes(StandardCharsets.UTF_8));
    }

    private String generate(String subject, String scope, String checksum) {
        if (scope == null || scope.isBlank()) {
            throw new IllegalArgumentException("Integration token scope is required");
        }
        Instant now = Instant.now();
        var builder = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience(AUDIENCE)
                .subject(subject)
                .jwtID(UUID.randomUUID().toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(TOKEN_TTL_SECONDS)))
                .claim("scope", scope);
        if (checksum != null) {
            builder.claim("checksum", checksum);
        }
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), builder.build());
            jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Cannot sign integration token", e);
        }
    }

    private JsonNode canonicalize(JsonNode node) {
        if (node == null || node.isNull() || node.isValueNode()) {
            return node;
        }
        if (node.isArray()) {
            ArrayNode result = canonicalMapper.createArrayNode();
            node.forEach(child -> result.add(canonicalize(child)));
            return result;
        }
        ObjectNode result = canonicalMapper.createObjectNode();
        List<String> fields = new ArrayList<>();
        node.fieldNames().forEachRemaining(fields::add);
        fields.sort(Comparator.naturalOrder());
        fields.forEach(field -> result.set(field, canonicalize(node.get(field))));
        return result;
    }

    private String sha256Hex(byte[] data) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(data);
            return java.util.HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

}
