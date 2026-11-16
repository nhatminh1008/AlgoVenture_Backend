CREATE TABLE bubble_next_actions (
    user_id varchar(36) NOT NULL,
    client_attempt_id varchar(36) NOT NULL,
    action_json text NOT NULL,
    PRIMARY KEY (user_id, client_attempt_id),
    FOREIGN KEY (user_id, client_attempt_id)
        REFERENCES learning_attempts (user_id, client_attempt_id) ON DELETE CASCADE
);
