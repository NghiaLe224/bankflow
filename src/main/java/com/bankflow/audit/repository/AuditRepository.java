package com.bankflow.audit.repository;

import com.bankflow.audit.model.AuditRecordDraft;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.util.Objects;

@Repository
public class AuditRepository {

    private final NamedParameterJdbcTemplate jdbcTemplate;

    public AuditRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
    }

    public void insert(AuditRecordDraft audit) {
        Objects.requireNonNull(audit, "Audit must not be null");

        String sql = """
                insert into audit_records (
                event_type, aggregate_type, aggregate_id, actor_type, actor_user_id, metadata
                ) values (
                :eventType, :aggregateType, :aggregateId, :actorType, :actorUserId, cast(:metadata as jsonb)
                )
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("eventType", audit.eventType().name())
                .addValue("aggregateType", audit.aggregateType().name())
                .addValue("aggregateId", audit.aggregateId())
                .addValue("actorType", audit.actorType().name())
                .addValue("actorUserId", audit.actorUserId(), Types.BIGINT)
                .addValue("metadata", audit.metadata());

        int affectedRows = jdbcTemplate.update(sql, params);

        if (affectedRows != 1) {
            throw new IllegalStateException(
                    "Expected to insert exactly one audit record, but inserted "
                            + affectedRows
            );
        }
    }
}
