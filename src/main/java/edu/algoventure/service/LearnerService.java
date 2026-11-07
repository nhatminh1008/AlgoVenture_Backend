package edu.algoventure.service;

import java.util.Map;
import org.springframework.security.core.Authentication;
import static edu.algoventure.dto.LearnerDtos.*;

public interface LearnerService {
    String user(Authentication a);
    void enrolled(String uid, String cid);
    Object classroom(String uid, String cid);
    Object classes(Authentication a);
    Object join(Authentication a, Join v);
    void leave(Authentication a, String cid);
    String deadline(Object date);
    void beforeDue(Map<String, Object> item);
    Map<String, Object> publicItem(Map<String, Object> item, boolean quiz, boolean reveal);
    Map<String, Object> item(String uid, String id);
    Object assignments(Authentication a, String cid);
    Object assignment(Authentication a, String id);
    Object submit(Authentication a, String id, Submit v);
    Object attempts(Authentication a, String id);
}
