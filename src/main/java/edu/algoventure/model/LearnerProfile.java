package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

@Entity
@Table(name = "learner_profiles")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LearnerProfile {
  @Id
  @Column(name = "user_id", nullable = false, length = 36)
  private String userId;

  @Generated(event = EventType.INSERT)
  @Column(name = "game_id", nullable = false, insertable = false, updatable = false)
  private Long gameId;

  @Column(name = "display_name", nullable = false, length = 24)
  private String displayName;

  @Column(name = "avatar", nullable = false, length = 10)
  private String avatar;

  @Column(name = "avatar_image", nullable = true, columnDefinition = "text")
  private String avatarImage;

  @OneToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "user_id", insertable = false, updatable = false)
  private Account account;

  public LearnerProfile(String userId, String displayName) {
    this.userId = userId;
    update(displayName, "fox", null);
  }

  public void update(String displayName, String avatar, String avatarImage) {
    this.displayName = displayName;
    this.avatar = avatar;
    this.avatarImage = avatarImage;
  }
}
