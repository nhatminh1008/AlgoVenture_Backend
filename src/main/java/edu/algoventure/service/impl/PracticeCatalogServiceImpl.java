package edu.algoventure.service.impl;

import edu.algoventure.domain.game.bubble.BubbleTrace;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.service.PracticeCatalogService;

import java.util.*;

import org.springframework.stereotype.Service;

@Service
public class PracticeCatalogServiceImpl implements PracticeCatalogService {

    // Keep old definitions immutable so saved recommendations and in-flight logs remain replayable.
    private final List<Exercise> legacyItems = List.of(
            new Exercise("bubble-short-v1", 1, "bubble", BubbleTrace.KNOWLEDGE_COMPONENT, "Đổi chỗ cơ bản",
                    "Luyện chọn phép đổi chỗ kế tiếp với bốn số.", "easy", List.of(4, 1, 3, 2)),
            new Exercise("bubble-duplicates-v1", 1, "bubble", BubbleTrace.KNOWLEDGE_COMPONENT, "Các số bằng nhau",
                    "Luyện đổi chỗ trên mảng có giá trị trùng nhau.", "medium", List.of(3, 1, 3, 2, 1)),
            new Exercise("bubble-mixed-v1", 1, "bubble", BubbleTrace.KNOWLEDGE_COMPONENT, "Thử thách số âm",
                    "Luyện chuỗi đổi chỗ với số âm và số dương.", "hard", List.of(5, -2, 3, 0, -1, 4, 2)));

    private final List<Exercise> activeItems = List.of(
            new Exercise("bubble-5-v2", 2, "bubble", BubbleTrace.KNOWLEDGE_COMPONENT, "Luyện đổi chỗ với 5 số",
                    "Thực hiện từng phép đổi chỗ của Bubble Sort trên năm giá trị khác nhau.", "easy", List.of(5, 1, 4, 2, 3)),
            new Exercise("bubble-7-v2", 2, "bubble", BubbleTrace.KNOWLEDGE_COMPONENT, "Luyện đổi chỗ với 7 số",
                    "Theo dõi các lượt Bubble Sort trên bảy giá trị khác nhau.", "medium", List.of(7, 2, 6, 1, 5, 3, 4)),
            new Exercise("bubble-8-v2", 2, "bubble", BubbleTrace.KNOWLEDGE_COMPONENT, "Luyện đổi chỗ với 8 số",
                    "Luyện chuỗi thao tác Bubble Sort trên tám giá trị khác nhau.", "hard", List.of(8, 3, 7, 2, 6, 1, 5, 4)));

    public List<Exercise> all() {
        return activeItems;
    }

    public Exercise get(String id) {
        return java.util.stream.Stream.concat(activeItems.stream(), legacyItems.stream())
                .filter(e -> e.getId().equals(id)).findFirst().orElseThrow(ResourceNotFoundException::new);
    }

}
