package com.candor.task;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.candor.ai.AiGateway.AiUsage;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SQL access to the ai_tasks queue. Plain SQL rather than JPA, because the
 * queue lives on PostgreSQL features an ORM hides: FOR UPDATE SKIP LOCKED,
 * UPDATE ... RETURNING, ON CONFLICT against a partial index, advisory locks.
 *
 * <p>All times come from the database clock (now()), never from the app
 * servers: leases are compared across instances, whose clocks may drift.
 *
 * <p>Every method runs in a transaction, so row-level security applies; the
 * caller sets the tenant scope (one user, or the system for cross-user work).
 */
@Repository
@Transactional
public class AiTaskStore {

    private static final String COLUMNS = """
            id, type, status, job_id, attempts, max_attempts, error_code, error_message, result::text AS result,
            created_at, started_at, finished_at, run_after
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public AiTaskStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /**
     * Serializes quota checks per user for the rest of the transaction, so two
     * simultaneous requests cannot both pass a "fewer than N active" check.
     */
    public void lockUserQueue(UUID userId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", "ai-queue:" + userId)
                .query()
                .singleRow();
    }

    /** Inserts a queued task. Empty when an active task of this type already exists for the job. */
    public Optional<UUID> insert(UUID id, UUID userId, UUID jobId, AiTaskType type, String payloadJson,
                                 int maxAttempts) {
        return jdbc.sql("""
                        INSERT INTO ai_tasks (id, user_id, job_id, type, status, payload, max_attempts, run_after, created_at)
                        VALUES (:id, :userId, :jobId, :type, 'queued', CAST(:payload AS jsonb), :maxAttempts, now(), now())
                        ON CONFLICT (job_id, type) WHERE status IN ('queued', 'running') AND job_id IS NOT NULL
                        DO NOTHING
                        RETURNING id
                        """)
                .param("id", id)
                .param("userId", userId)
                .param("jobId", jobId)
                .param("type", type.code())
                .param("payload", payloadJson)
                .param("maxAttempts", maxAttempts)
                .query(UUID.class)
                .optional();
    }

    /**
     * Claims up to {@code limit} runnable tasks for this worker: queued ones that
     * are due, plus running ones whose worker's lease expired (it crashed or hung).
     * SKIP LOCKED lets concurrent workers each take different rows without waiting.
     */
    public List<ClaimedTask> claim(String workerId, int limit, Duration lease) {
        return jdbc.sql("""
                        WITH next AS (
                            SELECT id FROM ai_tasks
                             WHERE (status = 'queued' AND run_after <= now())
                                OR (status = 'running' AND locked_until < now() AND attempts < max_attempts)
                             ORDER BY run_after, created_at
                             LIMIT :limit
                             FOR UPDATE SKIP LOCKED
                        )
                        UPDATE ai_tasks t
                           SET status = 'running',
                               attempts = t.attempts + 1,
                               locked_by = :worker,
                               locked_until = now() + make_interval(secs => :leaseSeconds),
                               started_at = coalesce(t.started_at, now())
                          FROM next
                         WHERE t.id = next.id
                        RETURNING t.id, t.user_id, t.job_id, t.type, t.payload::text AS payload, t.attempts, t.max_attempts
                        """)
                .param("limit", limit)
                .param("worker", workerId)
                .param("leaseSeconds", (double) lease.toSeconds())
                .query((rs, n) -> new ClaimedTask(
                        rs.getObject("id", UUID.class),
                        rs.getObject("user_id", UUID.class),
                        rs.getObject("job_id", UUID.class),
                        AiTaskType.fromCode(rs.getString("type")),
                        rs.getString("payload"),
                        rs.getInt("attempts"),
                        rs.getInt("max_attempts")))
                .list();
    }

    /**
     * Marks the task succeeded — only if this worker still holds it (fencing).
     * Returns false when the lease was lost and another worker took the task over.
     */
    public boolean complete(UUID id, String workerId, String resultJson, AiUsage usage) {
        return jdbc.sql("""
                        UPDATE ai_tasks
                           SET status = 'succeeded', result = CAST(:result AS jsonb), finished_at = now(),
                               locked_by = NULL, locked_until = NULL, error_code = NULL, error_message = NULL,
                               model = :model, input_tokens = :inputTokens, output_tokens = :outputTokens
                         WHERE id = :id AND status = 'running' AND locked_by = :worker
                        """)
                .param("id", id)
                .param("worker", workerId)
                .param("result", resultJson)
                .param("model", usage == null ? null : usage.model())
                .param("inputTokens", usage == null ? null : (int) usage.inputTokens())
                .param("outputTokens", usage == null ? null : (int) usage.outputTokens())
                .update() == 1;
    }

    /** Puts the task back in the queue to run again after {@code delay}, keeping the last error visible. */
    public boolean reschedule(UUID id, String workerId, Duration delay, String errorCode, String errorMessage) {
        return jdbc.sql("""
                        UPDATE ai_tasks
                           SET status = 'queued', run_after = now() + make_interval(secs => :delaySeconds),
                               locked_by = NULL, locked_until = NULL,
                               error_code = :code, error_message = :message
                         WHERE id = :id AND status = 'running' AND locked_by = :worker
                        """)
                .param("id", id)
                .param("worker", workerId)
                .param("delaySeconds", delay.toMillis() / 1000.0)
                .param("code", errorCode)
                .param("message", truncate(errorMessage))
                .update() == 1;
    }

    public boolean fail(UUID id, String workerId, String errorCode, String errorMessage) {
        return jdbc.sql("""
                        UPDATE ai_tasks
                           SET status = 'failed', finished_at = now(), locked_by = NULL, locked_until = NULL,
                               error_code = :code, error_message = :message
                         WHERE id = :id AND status = 'running' AND locked_by = :worker
                        """)
                .param("id", id)
                .param("worker", workerId)
                .param("code", errorCode)
                .param("message", truncate(errorMessage))
                .update() == 1;
    }

    /** Only a task still waiting in the queue can be cancelled; a running AI call cannot be recalled. */
    public boolean cancel(UUID userId, UUID id) {
        return jdbc.sql("""
                        UPDATE ai_tasks SET status = 'cancelled', finished_at = now()
                         WHERE id = :id AND user_id = :userId AND status = 'queued'
                        """)
                .param("id", id)
                .param("userId", userId)
                .update() == 1;
    }

    /** Running tasks whose lease expired with no attempts left: their workers died for good. */
    public int failAbandoned() {
        return jdbc.sql("""
                        UPDATE ai_tasks
                           SET status = 'failed', finished_at = now(), locked_by = NULL, locked_until = NULL,
                               error_code = 'abandoned',
                               error_message = 'The request stopped responding and could not be completed. Please try again.'
                         WHERE status = 'running' AND locked_until < now() AND attempts >= max_attempts
                        """)
                .update();
    }

    public int deleteFinishedBefore(Duration age) {
        return jdbc.sql("DELETE FROM ai_tasks WHERE finished_at < now() - make_interval(secs => :seconds)")
                .param("seconds", (double) age.toSeconds())
                .update();
    }

    @Transactional(readOnly = true)
    public long countQueued() {
        return jdbc.sql("SELECT count(*) FROM ai_tasks WHERE status = 'queued'").query(Long.class).single();
    }

    @Transactional(readOnly = true)
    public Optional<AiTaskView> find(UUID userId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM ai_tasks WHERE id = :id AND user_id = :userId")
                .param("id", id)
                .param("userId", userId)
                .query(this::toView)
                .optional();
    }

    @Transactional(readOnly = true)
    public Optional<AiTaskView> findActive(UUID userId, UUID jobId, AiTaskType type) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM ai_tasks
                        WHERE user_id = :userId AND job_id = :jobId AND type = :type
                          AND status IN ('queued', 'running')
                        """)
                .param("userId", userId)
                .param("jobId", jobId)
                .param("type", type.code())
                .query(this::toView)
                .optional();
    }

    @Transactional(readOnly = true)
    public List<AiTaskView> findActive(UUID userId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM ai_tasks
                        WHERE user_id = :userId AND status IN ('queued', 'running')
                        ORDER BY created_at
                        """)
                .param("userId", userId)
                .query(this::toView)
                .list();
    }

    @Transactional(readOnly = true)
    public int countActive(UUID userId) {
        return jdbc.sql("SELECT count(*) FROM ai_tasks WHERE user_id = :userId AND status IN ('queued', 'running')")
                .param("userId", userId)
                .query(Integer.class)
                .single();
    }

    /** Tasks started in the last 24 hours, and when the oldest of them leaves that window. */
    @Transactional(readOnly = true)
    public DailyCount countLastDay(UUID userId) {
        return jdbc.sql("""
                        SELECT count(*) AS n, min(created_at) + interval '24 hours' AS frees_at
                          FROM ai_tasks
                         WHERE user_id = :userId AND created_at > now() - interval '24 hours'
                           AND status <> 'cancelled'
                        """)
                .param("userId", userId)
                .query((rs, n) -> new DailyCount(rs.getInt("n"), instant(rs, "frees_at")))
                .single();
    }

    @Transactional(readOnly = true)
    public Usage usage(UUID userId) {
        return jdbc.sql("""
                        SELECT count(*) FILTER (WHERE created_at > now() - interval '24 hours' AND status <> 'cancelled') AS last_day,
                               coalesce(sum(input_tokens) FILTER (WHERE created_at > now() - interval '30 days'), 0) AS input_tokens,
                               coalesce(sum(output_tokens) FILTER (WHERE created_at > now() - interval '30 days'), 0) AS output_tokens
                          FROM ai_tasks WHERE user_id = :userId
                        """)
                .param("userId", userId)
                .query((rs, n) -> new Usage(rs.getInt("last_day"), rs.getLong("input_tokens"), rs.getLong("output_tokens")))
                .single();
    }

    public record DailyCount(int count, Instant oldestExpiresAt) {
    }

    public record Usage(int tasksLastDay, long inputTokensLast30Days, long outputTokensLast30Days) {
    }

    private AiTaskView toView(ResultSet rs, int rowNum) throws SQLException {
        String code = rs.getString("error_code");
        String result = rs.getString("result");
        JsonNode resultNode = result == null ? null : json.readTree(result);
        return new AiTaskView(
                rs.getObject("id", UUID.class),
                AiTaskType.fromCode(rs.getString("type")),
                AiTaskStatus.fromCode(rs.getString("status")),
                rs.getObject("job_id", UUID.class),
                rs.getInt("attempts"),
                rs.getInt("max_attempts"),
                code == null ? null : new AiTaskView.Error(code, rs.getString("error_message")),
                resultNode,
                instant(rs, "created_at"),
                instant(rs, "started_at"),
                instant(rs, "finished_at"),
                instant(rs, "run_after"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }

    private static String truncate(String message) {
        if (message == null) {
            return null;
        }
        return message.length() <= 500 ? message : message.substring(0, 497) + "...";
    }
}
