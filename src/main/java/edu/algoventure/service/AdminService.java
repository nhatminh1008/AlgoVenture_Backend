package edu.algoventure.service;

import org.springframework.security.core.Authentication;
import static edu.algoventure.dto.AdminDtos.*;
import static edu.algoventure.dto.PortalDtos.CreateUser;
import static edu.algoventure.dto.PortalDtos.UpdateUser;

public interface AdminService {
    String actor(Authentication a);
    Object allUsers();
    Object createUser(Authentication a, CreateUser v);
    Object updateUser(Authentication a, String id, UpdateUser v);
    void deactivateUser(Authentication a, String id);
    Object updateMyProfile(Authentication a, PersonalProfile v);
    Object updateLearnerProfile(Authentication a, String learnerId, PersonalProfile v);
    Object algorithms();
    Object configure(Authentication a, String id, Algorithm v);
    Object features();
    Object toggle(Authentication a, String id, Feature v);
    Object settings();
    Object settings(Authentication a, Settings v);
    Object analytics();
    long count(String table);
    Object export();
    Object classes();
    Object assignInstructor(Authentication a, String id, AssignInstructor v);
    Object enroll(Authentication a, String id, Enrollment v);
    Object members(String id);
    void unenroll(Authentication a, String id, String uid);
}
