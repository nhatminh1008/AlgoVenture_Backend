package edu.algoventure.domain.game;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class AchievementCatalog {
    private AchievementCatalog() {}

    public enum Metric {
        ACCOUNT, LESSONS, TOPICS, TOPIC, TRACK, MAP, STREAK,
        ENROLLED, ASSIGNMENTS, QUIZZES, PERFECT_QUIZ, THREE_STARS, EXTRA_PRACTICE, LOCAL_SANDBOX
    }

    public record Definition(String id, String group, String name, String description, String englishName,
                             String englishDescription, Metric metric, int target, String key) {}

    public static final List<Definition> DEFINITIONS = List.of(
            new Definition("first", "journey", "Bước đầu tiên", "Vượt thử thách đầu tiên.", "First Step", "Complete your first challenge.", Metric.LESSONS, 1, ""),
            new Definition("region", "topics", "Người chinh phục", "Hoàn thành tất cả bài học trong một chủ đề.", "Conqueror", "Complete every lesson in a topic.", Metric.TOPICS, 1, ""),
            new Definition("streak", "streaks", "Bền bỉ", "Hoàn thành thử thách trong 3 ngày liên tiếp.", "Persistent", "Complete a challenge on three consecutive days.", Metric.STREAK, 3, ""),
            new Definition("all", "journey", "Nhà khám phá", "Hoàn thành toàn bộ bài học trên bản đồ.", "Explorer", "Complete every lesson on the map.", Metric.MAP, 1, ""),
            new Definition("account", "journey", "Hồ sơ đầu tiên", "Tạo tài khoản và đăng nhập vào game.", "New Adventurer", "Create an account and sign in to the game.", Metric.ACCOUNT, 1, ""),
            new Definition("lessons-5", "journey", "Năm thử thách", "Hoàn thành 5 bài học khác nhau trên bản đồ.", "Five Challenges", "Complete 5 distinct map lessons.", Metric.LESSONS, 5, ""),
            new Definition("lessons-10", "journey", "Mười thử thách", "Hoàn thành 10 bài học khác nhau trên bản đồ.", "Ten Challenges", "Complete 10 distinct map lessons.", Metric.LESSONS, 10, ""),
            new Definition("lessons-20", "journey", "Hai mươi thử thách", "Hoàn thành 20 bài học khác nhau trên bản đồ.", "Twenty Challenges", "Complete 20 distinct map lessons.", Metric.LESSONS, 20, ""),
            new Definition("lessons-30", "journey", "Ba mươi thử thách", "Hoàn thành 30 bài học khác nhau trên bản đồ.", "Thirty Challenges", "Complete 30 distinct map lessons.", Metric.LESSONS, 30, ""),
            new Definition("topics-3", "topics", "Ba vùng tri thức", "Hoàn thành toàn bộ bài học của 3 chủ đề khác nhau.", "Three Regions", "Complete every lesson in 3 different topics.", Metric.TOPICS, 3, ""),
            new Definition("topic-array", "topics", "Bậc thầy Array", "Hoàn thành toàn bộ bài học của chủ đề Array.", "Array Master", "Complete every lesson in the Array topic.", Metric.TOPIC, 0, "array"),
            new Definition("topic-linked", "topics", "Bậc thầy Linked List", "Hoàn thành toàn bộ bài học của chủ đề Linked List.", "Linked List Master", "Complete every lesson in the Linked List topic.", Metric.TOPIC, 0, "linked"),
            new Definition("topic-stack", "topics", "Bậc thầy Stack", "Hoàn thành toàn bộ bài học của chủ đề Stack.", "Stack Master", "Complete every lesson in the Stack topic.", Metric.TOPIC, 0, "stack"),
            new Definition("topic-queue", "topics", "Bậc thầy Queue", "Hoàn thành toàn bộ bài học của chủ đề Queue.", "Queue Master", "Complete every lesson in the Queue topic.", Metric.TOPIC, 0, "queue"),
            new Definition("topic-tree", "topics", "Bậc thầy Tree", "Hoàn thành toàn bộ bài học của chủ đề Tree.", "Tree Master", "Complete every lesson in the Tree topic.", Metric.TOPIC, 0, "tree"),
            new Definition("topic-graph", "topics", "Bậc thầy Graph", "Hoàn thành toàn bộ bài học của chủ đề Graph.", "Graph Master", "Complete every lesson in the Graph topic.", Metric.TOPIC, 0, "graph"),
            new Definition("sorting-master", "topics", "Bậc thầy sắp xếp", "Hoàn thành Bubble, Selection, Insertion, Merge và Quick Sort.", "Sorting Master", "Complete Bubble, Selection, Insertion, Merge, and Quick Sort.", Metric.TRACK, 0, "sort"),
            new Definition("search-master", "topics", "Bậc thầy tìm kiếm", "Hoàn thành Linear Search và Binary Search.", "Search Master", "Complete Linear Search and Binary Search.", Metric.TRACK, 0, "search"),
            new Definition("matrix-master", "topics", "Bậc thầy ma trận", "Hoàn thành cả 5 bài ma trận và duyệt lưới.", "Matrix Master", "Complete all 5 matrix and grid lessons.", Metric.TRACK, 0, "matrix"),
            new Definition("streak-2", "streaks", "Hai ngày liền", "Hoàn thành thử thách trong 2 ngày liên tiếp.", "Two-Day Streak", "Complete a challenge on two consecutive days.", Metric.STREAK, 2, ""),
            new Definition("streak-7", "streaks", "Một tuần bền bỉ", "Hoàn thành thử thách trong 7 ngày liên tiếp.", "One-Week Streak", "Complete a challenge on seven consecutive days.", Metric.STREAK, 7, ""),
            new Definition("streak-14", "streaks", "Hai tuần bền bỉ", "Hoàn thành thử thách trong 14 ngày liên tiếp.", "Two-Week Streak", "Complete a challenge on 14 consecutive days.", Metric.STREAK, 14, ""),
            new Definition("streak-30", "streaks", "Ba mươi ngày liền", "Hoàn thành thử thách trong 30 ngày liên tiếp.", "Thirty-Day Streak", "Complete a challenge on 30 consecutive days.", Metric.STREAK, 30, ""),
            new Definition("class-join", "classroom", "Vào lớp", "Tham gia một lớp học.", "Class Member", "Join a classroom.", Metric.ENROLLED, 1, ""),
            new Definition("assignment-first", "classroom", "Bài giao đầu tiên", "Hoàn thành toàn bộ bài học trong một bộ thử thách được giao.", "First Assignment", "Complete every lesson in an assigned challenge set.", Metric.ASSIGNMENTS, 1, ""),
            new Definition("assignments-5", "classroom", "Năm bộ bài giao", "Hoàn thành 5 bộ thử thách được giao khác nhau.", "Five Assignments", "Complete five distinct assigned challenge sets.", Metric.ASSIGNMENTS, 5, ""),
            new Definition("quiz-first", "classroom", "Nộp quiz đầu tiên", "Nộp một bài trắc nghiệm của lớp.", "First Quiz", "Submit a classroom quiz.", Metric.QUIZZES, 1, ""),
            new Definition("quiz-perfect", "classroom", "Quiz hoàn hảo", "Trả lời đúng tất cả câu hỏi trong một bài trắc nghiệm của lớp.", "Perfect Quiz", "Answer every question correctly on a classroom quiz.", Metric.PERFECT_QUIZ, 1, ""),
            new Definition("three-stars", "practice", "Ba sao", "Đạt 3 sao trong một lượt chơi được máy chủ xác nhận.", "Three Stars", "Earn three stars on a server-confirmed attempt.", Metric.THREE_STARS, 1, ""),
            new Definition("practice-first", "practice", "Luyện thêm", "Hoàn thành một bài luyện bổ sung Bubble Sort được máy chủ xác nhận.", "Extra Practice", "Complete a server-confirmed supplementary Bubble Sort exercise.", Metric.EXTRA_PRACTICE, 1, ""),
            new Definition("sandbox-first", "practice", "Thử tài Sandbox", "Trả lời đủ 10 câu trong một lượt thử thách Sandbox trên thiết bị này.", "Sandbox Challenger", "Answer all 10 questions in a Sandbox challenge on this device.", Metric.LOCAL_SANDBOX, 1, ""),
            new Definition("sandbox-perfect", "practice", "Sandbox hoàn hảo", "Trả lời đúng cả 10 câu trong một lượt thử thách Sandbox trên thiết bị này.", "Sandbox Perfect", "Answer all 10 questions correctly in a Sandbox challenge on this device.", Metric.LOCAL_SANDBOX, 10, ""));

    public static final Map<String, Definition> BY_ID = DEFINITIONS.stream()
            .collect(Collectors.toUnmodifiableMap(Definition::id, Function.identity()));

    public static final Map<String, List<String>> TRACKS = Map.of(
            "sort", List.of("bubble", "selection", "insertion", "merge", "quick"),
            "search", List.of("linear", "binary"),
            "matrix", List.of("matrix", "matrix-transpose", "matrix-spiral", "matrix-bfs", "matrix-dfs"));
}
