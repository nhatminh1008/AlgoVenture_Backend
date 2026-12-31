package edu.algoventure.service.impl;

import edu.algoventure.service.AttemptOutcome;
import edu.algoventure.service.GameStageScores;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.LessonTiming;
import edu.algoventure.domain.game.SortOrder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.algoventure.domain.game.bubble.BubbleAttemptMetadata;
import edu.algoventure.domain.game.bubble.BubbleTrace;
import edu.algoventure.domain.game.MatrixTrace;
import edu.algoventure.dto.request.UploadBubbleAttemptRequest;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.GameplayEventRequest;
import edu.algoventure.dto.request.UploadGameplayAttemptRequest;
import edu.algoventure.dto.response.KnowledgeComponentResponse;
import edu.algoventure.dto.response.LearningAttemptResponse;
import edu.algoventure.dto.response.LearningEventResponse;
import edu.algoventure.dto.response.LearningObservationResponse;
import edu.algoventure.dto.response.LearningObservationsResponse;
import edu.algoventure.dto.response.LearningUploadResponse;
import edu.algoventure.dto.response.ObservationSupportResponse;
import edu.algoventure.enums.AttemptStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.enums.PracticeSource;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.LearningAttempt;
import edu.algoventure.model.LearningAttemptId;
import edu.algoventure.model.LearningInteraction;
import edu.algoventure.repository.AdaptiveRecommendationRepository;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.repository.LearningEventWriter;
import edu.algoventure.repository.LearningInteractionRepository;
import edu.algoventure.repository.LearningInteractionRepository.SavedEvent;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AdminInteractionLog;
import edu.algoventure.service.CatalogService;
import edu.algoventure.service.LearningLogService;
import edu.algoventure.service.LessonCompletionService;
import edu.algoventure.service.MapCourseService;
import edu.algoventure.service.GuestBubbleTransferService;
import edu.algoventure.service.PortalService;
import edu.algoventure.service.PendingAttemptGrading;
import edu.algoventure.service.PracticeCatalogService;
import edu.algoventure.model.GameChallenge;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class LearningLogServiceImpl implements LearningLogService {

    public static final String KC = BubbleTrace.KNOWLEDGE_COMPONENT;

    private final PortalService s;

    private final AccountService users;

    private final PracticeCatalogService catalog;
    private final CatalogService lessons;

    private final LearningEventWriter eventWriter;
    private final AdaptiveRecommendationRepository recommendations;
    private final GameChallengeRepository gameChallenges;
    private final GameplayObservationEvaluator gameplayEvaluator;
    private final GuestBubbleTransferService guestBubble;
    private final LearningAttemptRepository attempts;
    private final LearningInteractionRepository interactions;
    private final edu.algoventure.service.ClassroomGames classroomGames;

    private void checkClassroomUpload(GameChallenge challenge, Instant effectiveAt, AttemptStatus status) {
        if (challenge.getAssignmentId() == null) return;
        if (status == AttemptStatus.COMPLETED && challenge.getTimeLimitSeconds() != null &&
                !challenge.acceptsSubmissionAt(effectiveAt))
            throw ApplicationException.validationFailed("Lượt chơi đã hết thời gian. Hãy bắt đầu lượt mới.");
    }
    private final GameStageScores stageScores;
    private final LessonCompletionService completions;
    private final PendingAttemptGrading pendingScores;
    private final AdminInteractionLog adminInteractionLog;
    private final TopicEntryService topicEntries;

    public String owner(Authentication auth) {
        return users.idByEmail(auth.getName());
    }

    private String lockOwner(Authentication auth) {
        return attempts.lockUploadOwner(auth.getName().toLowerCase(Locale.ROOT))
                .orElseThrow(ResourceNotFoundException::new);
    }

    private boolean sameMetadata(String saved, String incoming) {
        if (saved.equals(incoming)) return true;
        // Older clients attached a difficulty suggestion ID before the first upload.
        // Allow a resumed attempt to omit it, retaining all other immutable fields.
        if (!saved.contains("\"difficultyRecommendationId\"")) return false;
        var legacy = s.decode(saved, ObjectNode.class);
        legacy.remove("difficultyRecommendationId");
        return legacy.equals(s.decode(incoming, JsonNode.class));
    }

    private List<SavedEvent> prefix(String uid, String aid, Optional<LearningAttempt> previous) {
        // The interaction FK cannot exist before its parent. A retry still checks every saved event.
        return previous.isEmpty() ? List.of() : interactions.savedPrefix(uid, aid);
    }

//  Hàm nhận nhật ký của một lượt Bubble Sort và trả lại kết quả tiếp nhận.
    public LearningUploadResponse upload(Authentication auth, UUID id, UploadBubbleAttemptRequest v) {
        Instant arrivedAt = classroomGames.writeTime();
        String uid = lockOwner(auth), aid = id.toString();
        var issued = gameChallenges.findById(aid);
        boolean importedGuest = v.getGuestTrialId() != null;
        if (importedGuest && guestBubble.find(uid).filter(transfer -> transfer.trialId().equals(v.getGuestTrialId())).isEmpty())
            throw new ResourceNotFoundException();
        if (importedGuest && (issued.isPresent() || v.getSource() != PracticeSource.MAP || v.getAssignmentId() != null
                || v.getActivity() != null || v.getExerciseId() != null || v.getRecommendationId() != null))
            throw ApplicationException.validationFailed("Nhật ký chơi thử chỉ áp dụng cho Bubble Sort trên bản đồ.");
        if (issued.isPresent() && !"bubble".equals(issued.get().getLessonId()))
            throw ApplicationException.resourceConflict("Mã lượt chơi đã dùng cho game khác.");
        if (issued.isPresent()) {
            var challenge = issued.get();
            if (!uid.equals(challenge.getUserId())) throw new ResourceNotFoundException();
            if (!challenge.getDifficulty().equals(v.getDifficulty().value()) || v.getActivity() != null || !Objects.equals(challenge.getAssignmentId(), Objects.toString(v.getAssignmentId(), null)) || !v.getInput().equals(SortOrder.values(s.decode(challenge.getInputJson(), JsonNode.class)))
                    || !SortOrder.issued(s.decode(challenge.getInputJson(), JsonNode.class)).equals(Objects.toString(v.getSortOrder(), "ascending")))
                throw ApplicationException.validationFailed("Nhật ký Bubble Sort không khớp đề máy chủ đã cấp.");
        }
        if ((v.getSource() == PracticeSource.CLASSROOM) != (v.getAssignmentId() != null))
            throw ApplicationException.validationFailed("Nguồn bài chơi không khớp bài giao.");
        if ((v.getActivity() != null) != (v.getExerciseId() != null) || (v.getRecommendationId() != null && v.getExerciseId() == null))
            throw ApplicationException.validationFailed("Thông tin bài luyện bổ trợ chưa đầy đủ.");
        var previous = attempts.findById(new LearningAttemptId(uid, aid));
        String metadata = s.encode(new BubbleAttemptMetadata(v));
        if (previous.isPresent() && !sameMetadata(previous.get().getMetadata(), metadata))
            throw ApplicationException.resourceConflict("Mã lượt chơi đã dùng với cấu hình khác.");
        if (previous.isEmpty() && v.getExerciseId() != null) {
            var exercise = catalog.get(v.getExerciseId());
            if (!exercise.getInput().equals(v.getInput()) || !exercise.getDifficulty().equals(v.getDifficulty().value()))
                throw ApplicationException.validationFailed("Cấu hình không khớp bài luyện.");
            if (v.getRecommendationId() != null) {
                var record = recommendations.findByIdAndUserId(v.getRecommendationId().toString(), uid).orElseThrow(ResourceNotFoundException::new);
                var response = (Map<?, ?>) s.decode(record.getResponseJson());
                var context = (Map<?, ?>) s.decode(record.getContextJson());
                if (!"ready".equals(response.get("status")) || !v.getExerciseId().equals(response.get("exerciseId")) || !Objects.equals(Objects.toString(v.getAssignmentId(), null), context.get("assignmentId")))
                    throw ApplicationException.validationFailed("Bài luyện không khớp đề xuất.");
            }
        }
        var old = prefix(uid, aid, previous);
        boolean addsEvents = previous.isEmpty() || v.getEvents().size() > old.size();
        Instant receivedAt = addsEvents ? arrivedAt : null;
        int timeLimitSeconds = LessonConfiguration.DEFAULT_TIME_SECONDS;
        if (v.getAssignmentId() != null) {
            var item = s.learnerAssignment(uid, v.getAssignmentId().toString(), "bubble", addsEvents,receivedAt);
            if (addsEvents) issued.ifPresent(board -> classroomGames.checkIssued(board,receivedAt));
            var config = v.getActivity() == null ? item.getLessonConfigs().get("bubble") : null;
            timeLimitSeconds = LessonConfiguration.assignmentTimeLimit(config).orElse(timeLimitSeconds);
        }
        var issuedLimit = issued.map(challenge -> challenge.getTimeLimitSeconds()).orElse(null);
        if (issuedLimit != null) {
            if (v.getTimeLimitSeconds() != null && !issuedLimit.equals(v.getTimeLimitSeconds()))
                throw ApplicationException.validationFailed("Giới hạn thời gian không khớp đề máy chủ đã cấp.");
            timeLimitSeconds = issuedLimit;
        } else if (issued.isEmpty() && (v.getAssignmentId() == null || v.getActivity() != null) && v.getTimeLimitSeconds() != null) {
            timeLimitSeconds = v.getTimeLimitSeconds();
        }
        int timeLimitMs = timeLimitSeconds * 1000;
        for (int i = 0; i < Math.min(old.size(), v.getEvents().size()); i++)
            if (!old.get(i).rawEvent().equals(s.encode(v.getEvents().get(i))))
                throw ApplicationException.resourceConflict("Không được thay đổi sự kiện đã ghi nhận.");
        String sortOrder = Objects.toString(v.getSortOrder(), "ascending");
        if (v.getActivity() != null && !"ascending".equals(sortOrder))
            throw ApplicationException.validationFailed("Bài bổ trợ này chỉ hỗ trợ sắp xếp tăng dần.");
        var trace = new BubbleTrace(v.getInput(), sortOrder);
        var evaluations = new ArrayList<Map<String, Object>>();
        Set<UUID> seen = new HashSet<>();
        AttemptStatus status = AttemptStatus.IN_PROGRESS;
        Integer clientTimeScore = null;
        int lastElapsed = 0, lastMoveMs = 0, opportunity = 1, mistakes = 0;
        boolean chargedTiming = v.getTimingRulesVersion() != null;
        boolean first = true, paused = false;
        boolean pauseClockConsistent = true;
        for (int i = 0; i < v.getEvents().size(); i++) {
            var e = v.getEvents().get(i);
            validateClientTimeScore(e.getKind(), e.getClientTimeScore());
            validateBoardClock(e.getKind(), e.getRawElapsedSinceIssueMs(), lastMoveMs, v.getAssignmentId(), issued);
            if (e.getSequence() != i + 1 || !seen.add(e.getEventId()) || e.getElapsedMs() < lastElapsed || e.getElapsedMs() > timeLimitMs || status != AttemptStatus.IN_PROGRESS)
                throw ApplicationException.validationFailed("Chuỗi sự kiện không liên tục, bị trùng hoặc đã kết thúc.");
            if (paused && e.getElapsedMs() != lastElapsed) pauseClockConsistent = false;
            lastElapsed = e.getElapsedMs();
            boolean expired = chargedTiming ? LessonTiming.stars(lastElapsed, timeLimitMs, mistakes) == 0
                    : lastElapsed >= timeLimitMs;
            var before = trace.snapshot();
            Map<String, Object> evaluation = s.map("sequence", e.getSequence(), "eventId", e.getEventId(), "kind", e.getKind());
            if (e.getKind().equals("move")) {
                lastMoveMs = lastElapsed;
                if ((chargedTiming && expired) || paused || e.getItemId() == null || e.getTargetIndex() == null || e.getInputMethod() == null || e.getReason() != null || !before.equals(e.getBefore()))
                    throw ApplicationException.validationFailed("Trạng thái trước thao tác không khớp engine Bubble Sort.");
                int comparisons = trace.comparisons();
                boolean correct = trace.move(e.getItemId(), e.getTargetIndex());
                evaluation.putAll(s.map("kcId", KC, "correct", correct, "opportunity", opportunity, "firstResponse", first, "before", before, "after", trace.snapshot(), "automaticComparisons", trace.comparisons() - comparisons - (correct ? 1 : 0)));
                evaluation.putAll(s.map("lessonId", "bubble", "questionId", PracticeCatalogService.questionId(before),
                        "encodingVersion", "descending".equals(sortOrder) ? "bubble-board-descending-v1" : "bubble-board-v1", "predictionTarget", "first_swap_opportunity",
                        "serverVerified", true, "inputVerified", issued.isPresent(),
                        "inputProvenance", importedGuest ? "guest_import"
                                : issued.isPresent() ? "server_challenge" : "validated_client_snapshot"));
                first = false;
                if (correct) {
                    opportunity++;
                    first = true;
                } else mistakes++;
            } else {
                if (e.getItemId() != null || e.getTargetIndex() != null || e.getInputMethod() != null || e.getBefore() != null)
                    throw ApplicationException.validationFailed("Sự kiện vòng đời không được mang thao tác đổi chỗ.");
                switch (e.getKind()) {
                    case "pause" -> {
                        if (paused || !Set.of("settings", "hidden").contains(Objects.toString(e.getReason(), "")))
                            throw ApplicationException.validationFailed("Tạm dừng không hợp lệ.");
                        paused = true;
                    }
                    case "resume" -> {
                        if (!paused || e.getReason() != null)
                            throw ApplicationException.validationFailed("Tiếp tục không hợp lệ.");
                        paused = false;
                    }
                    case "completed" -> {
                        if (!trace.done() || expired || e.getReason() != null)
                            throw ApplicationException.validationFailed("Chưa hoàn thành Bubble Sort.");
                        status = AttemptStatus.COMPLETED;
                        clientTimeScore = e.getClientTimeScore();
                    }
                    case "timed_out" -> {
                        if (trace.done() || (chargedTiming ? !expired : e.getElapsedMs() != timeLimitMs) || !"timeout".equals(e.getReason()))
                            throw ApplicationException.validationFailed("Hết giờ không hợp lệ.");
                        status = AttemptStatus.TIMED_OUT;
                    }
                    case "abandoned" -> {
                        if (!Set.of("leave", "restart", "harder").contains(Objects.toString(e.getReason(), "")))
                            throw ApplicationException.validationFailed("Lý do kết thúc không hợp lệ.");
                        status = AttemptStatus.ABANDONED;
                    }
                    default -> throw ApplicationException.validationFailed("Sự kiện không hỗ trợ.");
                }
            }
            if (status != AttemptStatus.IN_PROGRESS) {
                var outcome = AttemptOutcome.reported(status, "missing_issued_time_limit");
                if (status != AttemptStatus.ABANDONED && issuedLimit != null) {
                    if (!chargedTiming && status == AttemptStatus.COMPLETED && LessonTiming.stars(lastElapsed, timeLimitMs, mistakes) == 0)
                        outcome = AttemptOutcome.reported(status, "unknown_timing_rules");
                    else if (paused || (!pauseClockConsistent && v.getAssignmentId() == null)
                            || !GameStageScores.withinIssuedTime(issued.orElseThrow().getIssuedAt(), receivedAt, lastElapsed))
                        outcome = AttemptOutcome.reported(status, "unverified_clock");
                    else outcome = AttemptOutcome.verified(status);
                }
                evaluation.put("attemptOutcome", outcome);
            }
            evaluations.add(evaluation);
        }
        long scoredElapsed = lastElapsed;
        if (addsEvents && issued.isPresent() && (status == AttemptStatus.COMPLETED || status == AttemptStatus.TIMED_OUT)) {
            var board = issued.get();
            var effective = classroomGames.effectiveTime(board, receivedAt);
            checkClassroomUpload(board, effective, status);
            if (board.getAssignmentId() != null && chargedTiming) {
                var raw = v.getEvents().getLast().getRawElapsedSinceIssueMs();
                scoredElapsed = classroomGames.scoredElapsed(board, raw, lastElapsed, lastElapsed, receivedAt, effective, null);
                evaluations.getLast().put("classroomElapsedMs", scoredElapsed);
                if (status == AttemptStatus.COMPLETED && LessonTiming.score(scoredElapsed, timeLimitSeconds, mistakes) < 0)
                    throw ApplicationException.validationFailed("Lượt chơi đã hết thời gian sau khi tính lỗi.");
            }
        }
        var attempt = previous.orElseGet(() -> eventWriter.create(new LearningAttempt(uid, aid, "bubble", metadata, v.getStartedAt())));
        var additions = new ArrayList<LearningInteraction>();
        for (int i = old.size(); i < v.getEvents().size(); i++) {
            var e = v.getEvents().get(i);
            additions.add(new LearningInteraction(uid, aid, e.getSequence(), e.getEventId().toString(), e.getKind(), e.getOccurredAt(), s.encode(e), s.encode(evaluations.get(i)), receivedAt));
        }
        eventWriter.append(additions);
        if (addsEvents) {
            adminInteractionLog.registerPlayer(uid);
            attempt.acknowledge(status, v.getEvents().size(), clientTimeScore);
            if (status == AttemptStatus.COMPLETED && chargedTiming && !paused && v.getActivity() == null
                    && issued.isPresent()) {
                var challenge = issued.get();
                stageScores.record(challenge, v.getDifficulty().ordinal() + 1, challenge.getTimeLimitSeconds(), scoredElapsed, scoredElapsed,
                        opportunity - 1, mistakes, true, receivedAt);
            }
            if (status == AttemptStatus.COMPLETED && clientTimeScore == null && !importedGuest && issued.isPresent()) {
                finalizePendingScore(attempt, issued.get(), v.getEvents().stream().map(s::encode).toList(),
                        evaluations.stream().map(s::encode).toList(), old, receivedAt);
            }
            // Commit the verified terminal log, receipt, gradebook and notification together.
            // A slow or missing completion POST must not lose a fully verified on-time result.
            if (status == AttemptStatus.COMPLETED && v.getAssignmentId() != null && issued.isPresent()
                    && v.getActivity() == null && stageScores.terminal(uid, aid).filter(score -> score.stars() > 0).isPresent()) {
                attempts.flush();
                completions.completeFromUpload(uid, CompleteLessonRequest.builder().clientAttemptId(id)
                        .lessonId("bubble").assignmentId(v.getAssignmentId().toString()).stage(1).build(), receivedAt);
            }
        }
        boolean checkEntry = status == AttemptStatus.COMPLETED
                && v.getSource() == PracticeSource.MAP && v.getActivity() == null && issued.isPresent() && !importedGuest;
        return acknowledge(uid, id, attempt, checkEntry);
    }

    public LearningUploadResponse uploadGameplay(Authentication auth, UUID id, UploadGameplayAttemptRequest upload) {
        if ("bubble".equals(upload.getLessonId()) || !lessons.isCurrent(upload.getLessonId()))
            throw new ResourceNotFoundException();
        if ((upload.getSource() == PracticeSource.CLASSROOM) != (upload.getAssignmentId() != null))
            throw ApplicationException.validationFailed("Nguồn bài chơi không khớp bài giao.");
        if ((upload.getActivity() != null) != (upload.getExerciseId() != null) || (upload.getRecommendationId() != null && upload.getExerciseId() == null))
            throw ApplicationException.validationFailed("Thông tin bài luyện bổ trợ chưa đầy đủ.");

        Instant arrivedAt = classroomGames.writeTime();
        String uid = lockOwner(auth), aid = id.toString();
        String challengeId = upload.getServerChallengeId() == null ? aid : upload.getServerChallengeId().toString();
        var issued = gameChallenges.findById(challengeId);
        if (upload.getCompletion() != null && (upload.getAssignmentId() == null || !id.equals(upload.getServerChallengeId())
                || upload.getActivity() != null || upload.getEvents().isEmpty()
                || !"completed".equals(upload.getEvents().getLast().getKind())))
            throw ApplicationException.validationFailed("Chỉ gửi bằng chứng hoàn thành cùng nhật ký cuối của bài giao.");
        // A retry may attach a different log ID to an existing board. The collision check
        // is always against the log ID, reusing the issued row only when the IDs coincide.
        if (aid.equals(challengeId) ? issued.filter(c -> "bubble".equals(c.getLessonId())).isPresent()
                : gameChallenges.existsByIdAndLessonId(aid, "bubble"))
            throw ApplicationException.resourceConflict("Mã lượt chơi đã dùng cho Bubble Sort.");
        var previous = attempts.findById(new LearningAttemptId(uid, aid));
        var metadataValues = s.map("schemaVersion", upload.getSchemaVersion(), "engineVersion", upload.getEngineVersion(), "lessonId", upload.getLessonId(), "mode", upload.getMode(), "source", upload.getSource(), "assignmentId", upload.getAssignmentId(), "difficulty", upload.getDifficulty(), "stage", upload.getStage(), "startedAt", upload.getStartedAt());
        if (upload.getActivity() != null) metadataValues.put("activity", upload.getActivity());
        if (upload.getExerciseId() != null) metadataValues.put("exerciseId", upload.getExerciseId());
        issued.filter(challenge -> uid.equals(challenge.getUserId())).map(GameChallenge::getMapExerciseId)
                .ifPresent(exercise -> metadataValues.put("mapExerciseId", exercise));
        if (upload.getRecommendationId() != null) metadataValues.put("recommendationId", upload.getRecommendationId());
        if (upload.getTimingRulesVersion() != null) metadataValues.put("timingRulesVersion", upload.getTimingRulesVersion());
        validateSnapshot(upload.getInputSnapshot());
        if (upload.getInputSnapshot() != null) metadataValues.put("inputSnapshot", upload.getInputSnapshot());
        if (upload.getServerChallengeId() != null)
            metadataValues.put("serverChallengeId", upload.getServerChallengeId());
        String metadata = s.encode(metadataValues);
        if (previous.isPresent() && !sameMetadata(previous.get().getMetadata(), metadata))
            throw ApplicationException.resourceConflict("Mã lượt chơi đã dùng với cấu hình khác.");
        if (previous.isEmpty() && upload.getExerciseId() != null) {
            var exercise = catalog.get(upload.getExerciseId());
            if (!exercise.getLessonId().equals(upload.getLessonId()) || !exercise.getDifficulty().equals(upload.getDifficulty().value()))
                throw ApplicationException.validationFailed("Cấu hình không khớp bài luyện.");
            if (upload.getRecommendationId() != null) {
                var record = recommendations.findByIdAndUserId(upload.getRecommendationId().toString(), uid).orElseThrow(ResourceNotFoundException::new);
                var response = (Map<?, ?>) s.decode(record.getResponseJson());
                var context = (Map<?, ?>) s.decode(record.getContextJson());
                if (!"ready".equals(response.get("status")) || !upload.getExerciseId().equals(response.get("exerciseId")) || !Objects.equals(Objects.toString(upload.getAssignmentId(), null), context.get("assignmentId")))
                    throw ApplicationException.validationFailed("Bài luyện không khớp đề xuất.");
            }
        }
        var old = prefix(uid, aid, previous);
        boolean addsEvents = previous.isEmpty() || upload.getEvents().size() > old.size();
        Instant receivedAt = addsEvents ? arrivedAt : null;
        if (upload.getAssignmentId() != null) {
            s.learnerAssignment(uid, upload.getAssignmentId().toString(), upload.getLessonId(), addsEvents,receivedAt);
        }
        if (MatrixTrace.supports(upload.getLessonId()) && upload.getServerChallengeId() != null
                && !id.equals(upload.getServerChallengeId())) {
            throw ApplicationException.validationFailed("Mã nhật ký Matrix phải trùng mã đề máy chủ.");
        }
        if (upload.getServerChallengeId() != null && issued.isEmpty()) throw new ResourceNotFoundException();
        JsonNode initialState = upload.getInputSnapshot();
        MapCourseService.Stage mapStage = null;
        if (issued.isPresent()) {
            var challenge = issued.get();
            if (!uid.equals(challenge.getUserId())) throw new ResourceNotFoundException();
            if (!upload.getLessonId().equals(challenge.getLessonId())
                    || !upload.getDifficulty().value().equals(challenge.getDifficulty())
                    || !Objects.equals(Objects.toString(upload.getAssignmentId(), null), challenge.getAssignmentId()))
                throw ApplicationException.validationFailed("Nhật ký không khớp đề máy chủ đã cấp.");
            if (addsEvents) classroomGames.checkIssued(challenge,receivedAt);
            initialState = s.decode(challenge.getInputJson(), JsonNode.class);
            if (initialState.hasNonNull("classroomStage") && (upload.getStage() != initialState.path("classroomStage").asInt()
                    || upload.getSource() != PracticeSource.CLASSROOM || upload.getActivity() != null
                    || !id.equals(upload.getServerChallengeId())))
                throw ApplicationException.validationFailed("Nhật ký không khớp chặng được giao.");
            mapStage = MapCourseService.stageOf(initialState);
            if (mapStage != null && (upload.getStage() != mapStage.number() || upload.getSource() != PracticeSource.MAP
                    || upload.getActivity() != null || !id.equals(upload.getServerChallengeId()))) {
                throw ApplicationException.validationFailed("Nhật ký không khớp chặng bản đồ đã cấp.");
            }
        }
        var replayChallenge = issued.filter(challenge -> challenge.getTimeLimitSeconds() != null && challenge.getTimeLimitSeconds() > 0
                && upload.getActivity() == null).orElse(null);
        boolean insertion = "insertion".equals(upload.getLessonId());
        boolean currentInsertion = insertion && !upload.getEvents().isEmpty()
                && upload.getEvents().getLast().getClientTimeScore() != null;
        var stageReplay = replayChallenge == null ? null
                : new GameStageScores.Replay(upload.getDifficulty(), replayChallenge.getTimeLimitSeconds(), initialState,
                        replayChallenge.getAssignmentId() != null);
        Instant effectiveAt = receivedAt;
        var evaluator = gameplayEvaluator.start(upload.getLessonId(), upload.getStage(), initialState, issued.isPresent());
        evaluator.checkReportedInput(upload.getInputSnapshot());
        var encoded = new ArrayList<String>();
        var evaluations = new ArrayList<String>();
        var ids = new HashSet<UUID>();
        AttemptStatus status = AttemptStatus.IN_PROGRESS;
        Integer clientTimeScore = null;
        int elapsed = 0;
        GameplayEventRequest lastAction = null;
        boolean paused = false;
        for (var event : upload.getEvents()) {
            validateClientTimeScore(event.getKind(), event.getClientTimeScore());
            validateBoardClock(event.getKind(), event.getRawElapsedSinceIssueMs(),
                    lastAction == null ? 0 : lastAction.getElapsedMs(), upload.getAssignmentId(), issued);
            int index = encoded.size();
            if (event.getSequence() != index + 1 || !ids.add(event.getEventId()) || event.getElapsedMs() < elapsed || status != AttemptStatus.IN_PROGRESS)
                throw ApplicationException.validationFailed("Chuỗi sự kiện không liên tục, bị trùng hoặc đã kết thúc.");
            elapsed = event.getElapsedMs();
            if ("action".equals(event.getKind()) != (event.getAction() != null) || (event.getDetails() != null && event.getDetails().values().stream().anyMatch(value -> value == null || !value.isValueNode() || (value.isTextual() && value.textValue().length() > 240))))
                throw ApplicationException.validationFailed("Dữ liệu thao tác không hợp lệ.");
            validateSnapshot(event.getInputSnapshot());
            if (event.getInputSnapshot() != null && !Set.of("started", "stage").contains(event.getKind())
                    || "started".equals(event.getKind()) && index != 0)
                throw ApplicationException.validationFailed("Trạng thái đầu vào chỉ được gửi ở sự kiện bắt đầu hoặc chuyển màn.");
            switch (event.getKind()) {
                case "action" -> lastAction = event;
                case "pause", "resume" -> {
                    boolean nextPaused = event.getKind().equals("pause");
                    if (nextPaused == paused)
                        throw ApplicationException.validationFailed("Trạng thái tạm dừng không hợp lệ.");
                    paused = nextPaused;
                }
                case "completed", "abandoned", "timed_out" -> {
                    status = AttemptStatus.fromValue(event.getKind());
                    clientTimeScore = event.getClientTimeScore();
                }
                default -> {
                }
            }
            String raw = s.encode(event);
            if (index < old.size() && !old.get(index).rawEvent().equals(raw))
                throw ApplicationException.resourceConflict("Không được thay đổi sự kiện đã ghi nhận.");
            encoded.add(raw);
            var grade = evaluator.evaluate(event);
            var active = event.getDetails() == null ? null : event.getDetails().get("activePlayMs");
            long activeMs = active != null && active.isIntegralNumber() && active.canConvertToInt() ? active.longValue() : -1;
            if (status != AttemptStatus.IN_PROGRESS) {
                if (addsEvents && issued.isPresent() && status != AttemptStatus.ABANDONED)
                    effectiveAt = classroomGames.effectiveTime(issued.get(), receivedAt);
                var outcome = AttemptOutcome.reported(status, "missing_issued_time_limit");
                if (stageReplay != null && status != AttemptStatus.ABANDONED) {
                    if (addsEvents && replayChallenge.getAssignmentId() != null
                            && (activeMs >= 0 || event.getRawElapsedSinceIssueMs() != null)) {
                        var rawMs = event.getRawElapsedSinceIssueMs();
                        var end = rawMs == null && status == AttemptStatus.COMPLETED && lastAction != null
                                ? lastAction : event;
                        var legacySpan = rawMs == null && !receivedAt.equals(effectiveAt)
                                ? Duration.between(upload.getStartedAt(), end.getOccurredAt()) : null;
                        activeMs = classroomGames.scoredElapsed(replayChallenge, rawMs, activeMs, end.getElapsedMs(),
                                receivedAt, effectiveAt, legacySpan);
                        grade.put("classroomElapsedMs", activeMs);
                    }
                    boolean matchesGoal = status == AttemptStatus.COMPLETED
                            ? grade.containsKey("clearedStage") : evaluator.hasUnfinishedIssuedStage();
                    outcome = stageReplay.terminalOutcome(status, upload.getTimingRulesVersion(), matchesGoal,
                            paused, activeMs, elapsed, replayChallenge.getIssuedAt(), receivedAt);
                }
                grade.put("attemptOutcome", outcome);
            }
            if (stageReplay != null) {
                stageReplay.accept(event.getKind(), grade, activeMs, elapsed, index, paused);
            }
            evaluations.add(s.encode(grade));
        }
        if(addsEvents && issued.isPresent())
            checkClassroomUpload(issued.get(),effectiveAt,status);
        var attempt = previous.orElseGet(() -> eventWriter.create(new LearningAttempt(uid, aid, upload.getLessonId(), metadata, upload.getStartedAt())));
        var additions = new ArrayList<LearningInteraction>();
        for (int i = old.size(); i < encoded.size(); i++) {
            var event = upload.getEvents().get(i);
            additions.add(new LearningInteraction(uid, aid, event.getSequence(), event.getEventId().toString(), event.getKind(), event.getOccurredAt(), encoded.get(i), evaluations.get(i), receivedAt));
        }
        eventWriter.append(additions);
        if (addsEvents) {
            adminInteractionLog.registerPlayer(uid);
            attempt.acknowledge(status, encoded.size(), clientTimeScore);
            if (stageReplay != null && aid.equals(replayChallenge.getId()) && !currentInsertion) {
                for (var score : stageReplay.cleared()) {
                    if (score.eventIndex() >= old.size()) stageScores.record(replayChallenge, score.number(), score.limitSeconds(), score.activeMs(),
                            score.totalActiveMs(), score.moves(), score.mistakes(), score.terminal(), receivedAt);
                }
            }
            if (mapStage == null && status == AttemptStatus.COMPLETED && (insertion || clientTimeScore == null)) {
                issued.filter(challenge -> aid.equals(challenge.getId()) && upload.getActivity() == null)
                        .ifPresent(challenge -> finalizePendingScore(attempt, challenge, encoded, evaluations, old, receivedAt));
            }
            // A separate proof sent later cannot backdate a submission to an earlier log.
            if (upload.getCompletion() != null) {
                attempts.flush();
                completions.completeFromUpload(uid, CompleteLessonRequest.builder().clientAttemptId(id)
                        .lessonId(upload.getLessonId()).stage(upload.getStage()).assignmentId(upload.getAssignmentId().toString())
                        .actions(upload.getCompletion().actions()).build(), receivedAt);
            }
        }
        boolean selectable = LessonConfiguration.hasDifficultyPresets(upload.getLessonId());
        boolean checkEntry = issued.isPresent() && upload.getSource() == PracticeSource.MAP && upload.getActivity() == null
                && "play".equals(upload.getMode()) && (selectable ? status == AttemptStatus.COMPLETED
                    : (mapStage == null || mapStage.number() == 1)
                    && (status == AttemptStatus.COMPLETED || stageReplay != null && stageReplay.cleared().stream()
                        .anyMatch(stage -> stage.number() == 1 && (stage.eventIndex() >= old.size()
                            || stage.eventIndex() == encoded.size() - 1))));
        return acknowledge(uid, id, attempt, checkEntry);
    }

    private LearningUploadResponse acknowledge(String uid, UUID id, LearningAttempt attempt, boolean checkEntry) {
        if (checkEntry) {
            // The JDBC projection must see this transaction's new terminal event and acknowledged prefix.
            attempts.flush();
            var entry = topicEntries.entries(uid, id.toString());
            return new LearningUploadResponse(id, attempt.getEventCount(), attempt.getStatus(), attempt.getClientTimeScore(),
                    entry.passedLessons(), entry.passedDifficulties(), stageScores.mapBestStars(uid, attempt.getLessonId()),
                    entry.unlockedLessons(), entry.unlockedTopics(),
                    entry.newLesson(), entry.newTopic());
        }
        return new LearningUploadResponse(id, attempt.getEventCount(), attempt.getStatus(), attempt.getClientTimeScore(),
                null, null, null, null, null, null, null);
    }

    private void finalizePendingScore(LearningAttempt attempt, GameChallenge challenge, List<String> events,
                                      List<String> evaluations, List<SavedEvent> previous, Instant receivedAt) {
        if (stageScores.terminal(challenge.getUserId(), challenge.getId()).isPresent()) return;
        var issued = new PendingAttemptGrading.Issued(challenge, s.decode(challenge.getInputJson(), JsonNode.class),
                challenge.getResultConfig() == null ? null : s.decode(challenge.getResultConfig(), JsonNode.class));
        var evidence = new ArrayList<PendingAttemptGrading.Event>(events.size());
        for (int i = 0; i < events.size(); i++) {
            evidence.add(new PendingAttemptGrading.Event(s.decode(events.get(i), JsonNode.class),
                    s.decode(evaluations.get(i), JsonNode.class), i < previous.size() ? previous.get(i).receivedAt() : receivedAt));
        }
        var score = pendingScores.finalizeUpload(issued, s.decode(attempt.getMetadata(), JsonNode.class), evidence);
        if (score != null) attempt.finalizeLegacyScore(s.encode(score));
    }

    private void validateBoardClock(String kind, Long raw, int lastMoveMs, UUID assignment, Optional<GameChallenge> issued) {
        if (raw == null) return;
        if (assignment == null || issued.isEmpty() || issued.get().getAssignmentId() == null
                || !("completed".equals(kind) || "timed_out".equals(kind)))
            throw ApplicationException.validationFailed("Đồng hồ chốt lượt chỉ dùng khi kết thúc bài giao.");
        // Recording a pause or flushing the journal after the winning move may take time.
        if (raw < lastMoveMs - 1000L)
            throw ApplicationException.validationFailed("Mốc kết thúc sớm hơn thao tác đã ghi nhận.");
    }

    private void validateClientTimeScore(String kind, Integer score) {
        if (score != null && !Set.of("completed", "stage_completed").contains(kind))
            throw ApplicationException.validationFailed("Điểm thời gian chỉ được gửi khi hoàn thành chặng.");
    }

    private void validateSnapshot(JsonNode snapshot) {
        if (snapshot != null && (!snapshot.isObject() || s.encode(snapshot).length() > 32768))
            throw ApplicationException.validationFailed("Trạng thái đầu vào phải là đối tượng JSON giới hạn 32 KB.");
    }

    @Transactional(readOnly = true)
    public LearningAttemptResponse read(String uid, UUID id) {
        var attempt = attempts.findById(new LearningAttemptId(uid, id.toString())).orElseThrow(ResourceNotFoundException::new);
        var events = interactions.findAllByUserIdAndClientAttemptIdOrderBySequenceNo(uid, id.toString()).stream().map(event -> new LearningEventResponse(s.decode(event.getRawEvent(), JsonNode.class), s.decode(event.getEvaluation(), JsonNode.class), event.getReceivedAt().toString())).toList();
        return new LearningAttemptResponse(id, s.decode(attempt.getMetadata(), JsonNode.class), attempt.getStatus(),
                attempt.getClientTimeScore(), attempt.getEventCount(), attempt.getReceivedAt().toString(), attempt.getUpdatedAt().toString(), events);
    }

    @Transactional(readOnly = true)
    public LearningAttemptResponse get(Authentication auth, UUID id) {
        return read(owner(auth), id);
    }


    @Transactional(readOnly = true)
    public LearningObservationsResponse observations(Authentication auth, UUID id) {
        var attempt = read(owner(auth), id);
        var metadata = attempt.getMetadata();
        if ("gameplay-v1".equals(metadata.path("engineVersion").asText())) {
            var observations = new ArrayList<LearningObservationResponse>();
            var reasons = new TreeSet<String>();
            int decisions = 0, correct = 0;
            for (var row : attempt.getEvents()) {
                var event = row.getEvent();
                var evaluation = row.getEvaluation();
                if (!"action".equals(event.path("kind").asText())) continue;
                if (!evaluation.path("serverVerified").asBoolean()) {
                    reasons.add(evaluation.path("reason").asText("legacy_ungraded_event"));
                    continue;
                }
                decisions++;
                if (evaluation.path("correct").asBoolean()) correct++;
                if (evaluation.path("firstResponse").asBoolean())
                    observations.add(observation(row, evaluation.path("kcId").asText()));
            }
            String lesson = metadata.path("lessonId").asText();
            var limitations = new ArrayList<String>(List.of("Correctness is independently replayed; clientOutcome is never evidence of correctness.",
                    "Client-created initial boards retain validated_client_snapshot provenance and are not server-issued challenges.",
                    "Only first responses are model observations; retries, controls and ungraded events remain in raw logs.",
                    "This endpoint returns replayed observations without model inference or mastery; model readiness is checked by the adaptive recommendation endpoint."));
            if (!reasons.isEmpty()) limitations.add("Excluded event reasons: " + String.join(", ", reasons));
            return new LearningObservationsResponse(1, id, metadata, decisions == 0 ? "not_available" : "not_requested", null,
                    new KnowledgeComponentResponse(GameplayObservationEvaluator.kcId(lesson), "Next valid action in " + lesson),
                    null, decisions, correct, decisions - observations.size(), observations, limitations);
        }

        var observations = new ArrayList<LearningObservationResponse>();
        int decisions = 0;
        int correct = 0;
        for (var row : attempt.getEvents()) {
            var event = row.getEvent();
            var evaluation = row.getEvaluation();
            if (!"move".equals(event.path("kind").asText())) continue;
            decisions++;
            boolean correctMove = evaluation.path("correct").asBoolean();
            if (correctMove) correct++;
            if (evaluation.path("firstResponse").asBoolean()) {
                observations.add(observation(row, KC));
            }
        }
        return new LearningObservationsResponse(1, id, metadata, "not_requested", null, new KnowledgeComponentResponse(KC, "Thực hiện phép đổi chỗ kế tiếp hợp lệ trong Bubble Sort"), new ObservationSupportResponse(true, true, true, false), decisions, correct, decisions - observations.size(), observations, List.of("Only first responses per swap opportunity are model observations; retries stay in raw logs.", "Automatic keeps, pass changes and completion are not learner answers.", "This task does not measure an explicit keep/no-swap decision or unassisted mastery.", "This raw-observation endpoint does not invoke a model. Use /api/game/me/knowledge-state for current evidence and reference-exercise predictions."));
    }

    private LearningObservationResponse observation(LearningEventResponse row, String kc) {
        var event = row.getEvent();
        var evaluation = row.getEvaluation();
        return new LearningObservationResponse(event.path("eventId").asText(), event.path("sequence").asInt(), event.path("occurredAt").asText(), row.getReceivedAt(),
                event.path("elapsedMs").asInt(), kc, evaluation.path("correct").asBoolean() ? 1 : 0, evaluation.path("opportunity").asInt(),
                evaluation.path("questionId").asText(null), evaluation.path("encodingVersion").asText(null), evaluation.path("predictionTarget").asText(null),
                evaluation.has("serverVerified") ? evaluation.path("serverVerified").asBoolean() : null,
                evaluation.has("inputVerified") ? evaluation.path("inputVerified").asBoolean() : null, evaluation.path("inputProvenance").asText(null));
    }
}
