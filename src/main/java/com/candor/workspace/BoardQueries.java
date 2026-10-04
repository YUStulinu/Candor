package com.candor.workspace;

import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Read-only queries shaped for the board, one round trip each. */
@Repository
@Transactional(readOnly = true)
class BoardQueries {

    @PersistenceContext
    private EntityManager em;

    private final JdbcClient jdbc;

    BoardQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** All cards with their match score, without loading any job ad or analysis document. */
    List<JobSummary> jobSummaries(UUID userId) {
        return em.createQuery("""
                        SELECT new com.candor.workspace.JobSummary(
                                   j.id, j.company, j.role, j.location, j.workMode, j.salary, j.status, j.sortOrder,
                                   j.appliedOn, j.followUpOn, j.createdAt, a.score, a.band, a.cvLabel)
                          FROM JobApplication j
                          LEFT JOIN JobAnalysis a ON a.jobId = j.id AND a.userId = j.userId
                         WHERE j.userId = :userId
                         ORDER BY j.sortOrder
                        """, JobSummary.class)
                .setParameter("userId", userId)
                .getResultList();
    }

    public record Funnel(int applied, int interviewed) {
    }

    /**
     * How many jobs ever reached "applied", and how many of those ever reached
     * an interview — counting both the current column and the full history, so
     * a rejected-after-interview application still counts as interviewed.
     */
    Funnel funnel(UUID userId) {
        return jdbc.sql("""
                        SELECT count(*) FILTER (WHERE reached_applied)   AS applied,
                               count(*) FILTER (WHERE reached_interview) AS interviewed
                          FROM (SELECT j.id,
                                       bool_or(s.status IN ('applied', 'interview', 'offer', 'rejected')) AS reached_applied,
                                       bool_or(s.status IN ('interview', 'offer'))                       AS reached_interview
                                  FROM job_applications j
                                  CROSS JOIN LATERAL (
                                      SELECT j.status
                                      UNION ALL
                                      SELECT h.status FROM job_status_history h WHERE h.job_id = j.id
                                  ) AS s (status)
                                 WHERE j.user_id = :userId
                                 GROUP BY j.id) AS per_job
                        """)
                .param("userId", userId)
                .query((rs, n) -> new Funnel(rs.getInt("applied"), rs.getInt("interviewed")))
                .single();
    }
}
