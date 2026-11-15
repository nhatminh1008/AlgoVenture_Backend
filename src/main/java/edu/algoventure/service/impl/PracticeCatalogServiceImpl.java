package edu.algoventure.service.impl;

import edu.algoventure.domain.game.bubble.BubbleTrace;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.service.PracticeCatalogService;

import java.util.*;

import org.springframework.stereotype.Service;

@Service
public class PracticeCatalogServiceImpl implements PracticeCatalogService {

    private final List<Exercise> items = List.of(
            new Exercise("bubble-short-v1", 1, "bubble", BubbleTrace.KNOWLEDGE_COMPONENT, "Đổi chỗ cơ bản",
                    "Luyện chọn phép đổi chỗ kế tiếp với bốn số.", "easy", List.of(4, 1, 3, 2)),
            new Exercise("bubble-duplicates-v1", 1, "bubble", BubbleTrace.KNOWLEDGE_COMPONENT, "Các số bằng nhau",
                    "Luyện đổi chỗ trên mảng có giá trị trùng nhau.", "medium", List.of(3, 1, 3, 2, 1)),
            new Exercise("bubble-mixed-v1", 1, "bubble", BubbleTrace.KNOWLEDGE_COMPONENT, "Thử thách số âm",
                    "Luyện chuỗi đổi chỗ với số âm và số dương.", "hard", List.of(5, -2, 3, 0, -1, 4, 2)));

    public List<Exercise> all() {
        return items;
    }

    public Exercise get(String id) {
        return items.stream().filter(e -> e.getId().equals(id)).findFirst().orElseThrow(ResourceNotFoundException::new);
    }

}
