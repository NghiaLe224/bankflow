
package com.bankflow.payment.repository;

import com.bankflow.payment.recovery.RecoveryClaim;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
public class PaymentRecoveryClaimRepository {

    private final NamedParameterJdbcTemplate jdbcTemplate;

    public PaymentRecoveryClaimRepository(
            NamedParameterJdbcTemplate jdbcTemplate
    ) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
    }

    public Optional<RecoveryClaim> tryClaim(
            Long paymentId,
            UUID claimToken,
            Instant now,
            Instant cutoff,
            Instant leaseUntil
    ) {
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(claimToken, "claimToken");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(cutoff, "cutoff");
        Objects.requireNonNull(leaseUntil, "leaseUntil");

        if (!leaseUntil.isAfter(now)) {
            throw new IllegalArgumentException(
                    "leaseUntil must be after now"
            );
        }

        String sql = """
                UPDATE payments
                SET recovery_claim_token = :claimToken,
                    recovery_lease_until = :leaseUntil,
                    version = version + 1
                WHERE id = :paymentId
                  AND status = 'UNKNOWN'
                  AND (
                      recovery_claim_token IS NULL
                      OR recovery_lease_until <= :now
                  )
                  AND (
                      (next_retry_at IS NULL
                          AND updated_at <= :cutoff)
                      OR
                      (next_retry_at IS NOT NULL
                          AND next_retry_at <= :now)
                  )
                RETURNING id, recovery_claim_token,
                          recovery_lease_until
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("paymentId", paymentId)
                .addValue("claimToken", claimToken, Types.OTHER)
                .addValue("leaseUntil", utc(leaseUntil))
                .addValue("now", utc(now))
                .addValue("cutoff", utc(cutoff));

        List<RecoveryClaim> claims = jdbcTemplate.query(
                sql,
                params,
                (rs, rowNum) -> new RecoveryClaim(
                        rs.getLong("id"),
                        rs.getObject("recovery_claim_token", UUID.class),
                        rs.getObject(
                                "recovery_lease_until",
                                OffsetDateTime.class
                        ).toInstant()
                )
        );

        if (claims.size() > 1) {
            throw new IllegalStateException(
                    "Unexpected multiple claims for one payment"
            );
        }

        return claims.stream().findFirst();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(
                instant,
                ZoneOffset.UTC
        );
    }


    public boolean completeUnresolved(
            RecoveryClaim claim,
            Instant nextRetryAt
    ) {
        Objects.requireNonNull(claim, "claim");
        Objects.requireNonNull(nextRetryAt, "nextRetryAt");

        String sql = """
            UPDATE payments
            SET recovery_attempts = recovery_attempts + 1,
                next_retry_at = :nextRetryAt,
                recovery_claim_token = NULL,
                recovery_lease_until = NULL,
                version = version + 1
            WHERE id = :paymentId
              AND status = 'UNKNOWN'
              AND recovery_claim_token = :claimToken
              AND recovery_lease_until > clock_timestamp()
              AND recovery_attempts < 2147483647
              AND (
                  next_retry_at IS NULL
                  OR next_retry_at <= :nextRetryAt
              )
            """;

        MapSqlParameterSource params =
                new MapSqlParameterSource()
                        .addValue("paymentId", claim.paymentId())
                        .addValue(
                                "claimToken",
                                claim.token(),
                                Types.OTHER
                        )
                        .addValue(
                                "nextRetryAt",
                                utc(nextRetryAt)
                        );

        int updatedRows = jdbcTemplate.update(sql, params);

        if (updatedRows > 1) {
            throw new IllegalStateException(
                    "Multiple payments updated unexpectedly"
            );
        }

        return updatedRows == 1;
    }

    public boolean lockIfOwned(RecoveryClaim claim) {
        Objects.requireNonNull(claim, "claim");

        String sql = """
            SELECT id
            FROM payments
            WHERE id = :paymentId
              AND status = 'UNKNOWN'
              AND recovery_claim_token = :claimToken
              AND recovery_lease_until > clock_timestamp()
            FOR UPDATE
            """;

        MapSqlParameterSource params =
                new MapSqlParameterSource()
                        .addValue("paymentId", claim.paymentId())
                        .addValue(
                                "claimToken",
                                claim.token(),
                                Types.OTHER
                        );

        List<Long> ids = jdbcTemplate.query(
                sql,
                params,
                (rs, rowNum) -> rs.getLong("id")
        );

        return !ids.isEmpty();
    }


    public boolean releaseTerminalClaim(RecoveryClaim claim) {
        Objects.requireNonNull(claim, "claim");

        String sql = """
            UPDATE payments
            SET recovery_claim_token = NULL,
                recovery_lease_until = NULL,
                version = version + 1
            WHERE id = :paymentId
              AND recovery_claim_token = :claimToken
              AND recovery_lease_until > clock_timestamp()
              AND status IN ('SUCCESS', 'FAILED')
            """;

        MapSqlParameterSource params =
                new MapSqlParameterSource()
                        .addValue("paymentId", claim.paymentId())
                        .addValue(
                                "claimToken",
                                claim.token(),
                                Types.OTHER
                        );

        int updatedRows = jdbcTemplate.update(sql, params);

        return updatedRows == 1;
    }


    public boolean completeDeferred(
            RecoveryClaim claim,
            Instant nextRetryAt
    ) {
        Objects.requireNonNull(claim, "claim");
        Objects.requireNonNull(nextRetryAt, "nextRetryAt");

        String sql = """
            UPDATE payments
            SET next_retry_at = :nextRetryAt,
                recovery_claim_token = NULL,
                recovery_lease_until = NULL,
                version = version + 1
            WHERE id = :paymentId
              AND status = 'UNKNOWN'
              AND recovery_claim_token = :claimToken
              AND recovery_lease_until > clock_timestamp()
              AND (
                  next_retry_at IS NULL
                  OR next_retry_at <= :nextRetryAt
              )
            """;

        MapSqlParameterSource params =
                new MapSqlParameterSource()
                        .addValue("paymentId", claim.paymentId())
                        .addValue(
                                "claimToken",
                                claim.token(),
                                Types.OTHER
                        )
                        .addValue(
                                "nextRetryAt",
                                utc(nextRetryAt)
                        );

        int updatedRows = jdbcTemplate.update(sql, params);

        if (updatedRows > 1) {
            throw new IllegalStateException(
                    "Multiple payments updated unexpectedly"
            );
        }

        return updatedRows == 1;
    }



}
