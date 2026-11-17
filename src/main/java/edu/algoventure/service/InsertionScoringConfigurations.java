package edu.algoventure.service;

import edu.algoventure.dto.request.InsertionScoringRequest;
import edu.algoventure.dto.response.InsertionScoringVersion;
import edu.algoventure.exception.ApplicationException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class InsertionScoringConfigurations {
    public static final String LESSON = "insertion";
    static final String FORMULA = "insertion_moves_v1";
    private static final int MAX_THRESHOLD = 1280000;

    private static final String SELECT_VERSIONS = """
            select version, formula, points_per_step, penalty_per_error, star_one, star_two, star_three,
                   updated_at, updated_by
            from lesson_scoring_versions where lesson_id = ?
            """;

    private final JdbcTemplate jdbc;

    public Optional<InsertionScoringVersion> current() {
        return jdbc.query(SELECT_VERSIONS + " order by version desc limit 1",
                InsertionScoringConfigurations::mapVersion, LESSON).stream().findFirst();
    }

    // The caller holds the algorithm row lock through challenge creation.
    public InsertionScoringVersion.Snapshot forIssue(List<Integer> stars) {
        var version = forEditor(stars);
        if (version.version() == null) {
            recordIfChanged(new InsertionScoringRequest(version.pointsPerStep(), version.penaltyPerError()), stars, null);
            version = current().orElseThrow();
        }
        return version.snapshot();
    }

    public List<InsertionScoringVersion> history(Long beforeVersion) {
        if (beforeVersion == null) {
            return jdbc.query(SELECT_VERSIONS + " order by version desc limit 50",
                    InsertionScoringConfigurations::mapVersion, LESSON);
        }
        if (beforeVersion < 1) throw ApplicationException.validationFailed("Phiên bản phải là số nguyên dương.");
        return jdbc.query(SELECT_VERSIONS + " and version < ? order by version desc limit 50",
                InsertionScoringConfigurations::mapVersion, LESSON, beforeVersion);
    }

    private static InsertionScoringVersion mapVersion(ResultSet row, int rowNumber) throws SQLException {
        return new InsertionScoringVersion(row.getLong("version"), row.getString("formula"),
                row.getInt("points_per_step"), row.getInt("penalty_per_error"),
                List.of(row.getInt("star_one"), row.getInt("star_two"), row.getInt("star_three")),
                row.getObject("updated_at", OffsetDateTime.class), row.getString("updated_by"));
    }

    public InsertionScoringVersion forEditor(List<Integer> stars) {
        return current().orElseGet(() -> new InsertionScoringVersion(
                null, FORMULA, 100, 25, stars, null, null));
    }

    // Called inside the existing admin transaction after obtaining the algorithm write lock.
    public void recordIfChanged(InsertionScoringRequest requested, List<Integer> stars, String actor) {
        var previous = current().orElse(null);
        if (previous == null && requested == null) return;
        int points = requested == null ? previous.pointsPerStep() : requested.pointsPerStep();
        int penalty = requested == null ? previous.penaltyPerError() : requested.penaltyPerError();
        if (stars.get(2) > MAX_THRESHOLD) {
            throw ApplicationException.validationFailed("Ngưỡng sao Insertion không thể vượt quá 1.280.000 điểm.");
        }
        if (previous != null && previous.pointsPerStep() == points && previous.penaltyPerError() == penalty
                && previous.starThresholds().equals(stars)) return;
        jdbc.update("""
                insert into lesson_scoring_versions
                    (lesson_id, formula, points_per_step, penalty_per_error, star_one, star_two, star_three, updated_by)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                """, LESSON, FORMULA, points, penalty, stars.get(0), stars.get(1), stars.get(2), actor);
    }
}
