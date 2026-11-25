LOCK TABLE google_account_links, google_oidc_challenges, achievement_rule_clock IN ACCESS EXCLUSIVE MODE;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM google_account_links) THEN
        DROP TABLE google_account_links;
    END IF;

    IF NOT EXISTS (SELECT 1 FROM google_oidc_challenges) THEN
        DROP TABLE google_oidc_challenges;
    END IF;

    -- The original singleton starts at zero, before any custom rule was published.
    IF NOT EXISTS (SELECT 1 FROM achievement_rule_clock WHERE revision <> 0) THEN
        DROP TABLE achievement_rule_clock;
    END IF;
END;
$$;
