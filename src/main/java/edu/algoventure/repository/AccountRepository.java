package edu.algoventure.repository;

import edu.algoventure.enums.UserStatus;

import edu.algoventure.enums.UserRole;
import org.springframework.data.jpa.repository.Query;

import edu.algoventure.model.Account;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;

/**
 * Spring Data access to the existing app_users table.
 */
public interface AccountRepository extends JpaRepository<Account, String> {
    Optional<Account> findByEmail(String email);
    Optional<Account> findByUsername(String username);

    @Query("select account.id from Account account where account.email = :email")
    Optional<String> findIdByEmail(String email);

    boolean existsByEmail(String email);
    @Transactional(readOnly = true)
    boolean existsByIdAndGameIdIsNotNull(String id);
    boolean existsByGoogleSubjectAndIdNot(String googleSubject, String id);

    List<Account> findAllByOrderByJoinedDesc();

    long countByRoleAndStatus(UserRole role, UserStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<Account> findAllByRoleOrderById(UserRole role);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select account from Account account where account.id = :id")
    Optional<Account> lockById(String id);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select account from Account account where account.id = :id and account.role = :role and account.status = :status")
    Optional<Account> lockByIdWithRoleAndStatus(String id, UserRole role, UserStatus status);

    @Query("select account from Account account join Enrollment enrollment on enrollment.userId = account.id where enrollment.classId = :classId and account.role = edu.algoventure.enums.UserRole.LEARNER order by account.name, account.id")
    List<Account> findClassMembers(String classId);

    @Query("select account.role as role, count(account) as total from Account account group by account.role order by account.role")
    List<RoleCount> countByRole();

    @Query("select account.displayName from Account account where account.id = :id and account.gameId is not null")
    Optional<String> findGameDisplayName(String id);

    @Query(value = """
            select id as "userId", game_id as "gameId", display_name as "displayName",
                   avatar, avatar_image as "avatarImage"
              from app_users where id = :id and game_id is not null
            """, nativeQuery = true)
    Optional<GameProfile> findGameProfile(String id);

    @Query(value = """
            select id as "userId", game_id as "gameId", display_name as "displayName",
                   avatar, avatar_image as "avatarImage"
              from app_users where role = :role and status = :status and game_id is not null
            """, nativeQuery = true)
    List<GameProfile> findActiveGameProfiles(int role, int status);

    @Modifying(flushAutomatically = true)
    @Query(value = """
            update app_users set game_id = nextval('app_users_game_id_seq'),
                                 display_name = :displayName, avatar = 'fox'
             where id = :id and game_id is null
            """, nativeQuery = true)
    int initializeGameProfile(String id, String displayName);

    @Modifying(flushAutomatically = true)
    @Query(value = """
            update app_users set display_name = :displayName, avatar = :avatar, avatar_image = :avatarImage
             where id = :id and game_id is not null
            """, nativeQuery = true)
    int updateGameProfile(String id, String displayName, String avatar, String avatarImage);

    @Modifying(flushAutomatically = true)
    @Query(value = """
            update app_users set display_name = :displayName where id = :id and game_id is not null
            """, nativeQuery = true)
    int updateGameDisplayName(String id, String displayName);

    interface GameProfile {
        String getUserId();

        Long getGameId();

        String getDisplayName();

        String getAvatar();

        String getAvatarImage();
    }

    interface RoleCount {
        UserRole getRole();

        long getTotal();
    }
}
