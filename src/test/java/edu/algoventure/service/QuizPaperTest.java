package edu.algoventure.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.dto.request.QuizAnswerRequest;
import edu.algoventure.dto.response.*;
import edu.algoventure.exception.ApplicationException;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class QuizPaperTest {
    final ObjectMapper json = new ObjectMapper();
    final List<QuizOptionResponse> options = List.of(new QuizOptionResponse("a", "A"),
            new QuizOptionResponse("b", "B"), new QuizOptionResponse("c", "C"));
    final List<QuizQuestionResponse> questions = List.of(
            new QuizQuestionResponse("multi", "Pick A and C", options, null, List.of("a","c"), "explanation", 2),
            new QuizQuestionResponse("single", "Pick B", options, "b", null, "", 1));

    private QuizSubmissionResponse grade(String... choices) {
        var answers = QuizPaper.normalize(questions,
                List.of(new QuizAnswerRequest("multi", null, List.of(choices))));
        return QuizPaper.grade("attempt", "quiz", "2026-01-01T00:00:00Z", "DEVICE_CHANGED", questions, answers);
    }

    @Test void exactUnorderedSetGetsFullWeightAndNothingElseGetsPartialCredit() {
        assertEquals(66.67, grade("c","a").getScore());
        assertEquals(2, grade("a","c").getEarnedPoints());
        assertEquals(0, grade("a").getScore());
        assertEquals(0, grade("a","b","c").getScore());
        assertEquals(0, grade().getScore());
        assertThrows(ApplicationException.class, () -> grade("a","a"));
        assertThrows(ApplicationException.class, () -> grade("x"));
        assertThrows(ApplicationException.class, () -> QuizPaper.normalize(questions,
                List.of(new QuizAnswerRequest("single", 0, null))));
        assertThrows(ApplicationException.class, () -> QuizPaper.normalize(questions,
                List.of(new QuizAnswerRequest("other", null, List.of()))));
    }

    @Test void storedPresentationAndReceiptRoundTripWithoutLeakingAnswers() throws Exception {
        var shown = QuizPaper.shuffled(questions);
        var draft = json.writeValueAsString(shown);
        assertFalse(draft.contains("correctOptionIds"));
        assertFalse(draft.contains("explanation"));
        List<LearnerQuestionResponse> restored = json.readValue(draft, new TypeReference<>() {});
        assertEquals(shown, restored);
        var review = QuizPaper.review(questions, restored);
        for (int i = 0; i < shown.size(); i++) {
            assertEquals(shown.get(i).getOptionIds(), review.get(i).getOptionIds());
            assertEquals(shown.get(i).getId(), review.get(i).getId());
            assertNotNull(review.get(i).getCorrectOptionIds());
        }
        var receipt = grade("c","a");
        var restoredReceipt = json.readValue(json.writeValueAsString(receipt), QuizSubmissionResponse.class);
        assertEquals(receipt, restoredReceipt);
        assertTrue(restoredReceipt.visible(false, false).getAnswers().isEmpty());
        assertEquals(66.67, restoredReceipt.visible(false, false).getScore());
        assertEquals("DEVICE_CHANGED", restoredReceipt.getReason());
        assertEquals(0, restoredReceipt.visible(true, true).getScore());
    }

    @Test void oldKeysAndEmptySelectionsRoundTrip() throws Exception {
        var old = json.readValue("""
                {"id":"q","prompt":"?","options":[{"id":"a","text":"A"},{"id":"b","text":"B"}],
                 "correctOptionId":"b","points":1}
                """, QuizQuestionResponse.class);
        assertEquals(List.of("b"), old.getCorrectOptionIds());
        assertTrue(grade().getAnswers().stream().allMatch(answer -> answer.getSelectedOptionIds().isEmpty()));
        var right = QuizPaper.normalize(List.of(old), List.of(new QuizAnswerRequest("q", null, List.of("b"))));
        assertEquals(1, right.getFirst().getSelectedIndex());
    }
}
