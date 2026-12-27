package edu.algoventure.leaderboard;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import edu.algoventure.cache.RedisCacheProperties;
import edu.algoventure.dto.response.LeaderboardEntryResponse;
import edu.algoventure.dto.response.LeaderboardResponse;

import lombok.RequiredArgsConstructor;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;

@Component
@RequiredArgsConstructor
public class LeaderboardRedisStore {
    private final StringRedisTemplate redis;
    private final RedisCacheProperties properties;
    private final ObjectMapper json;

    private record Card(String id, String name, String avatar, String avatarImage) {}

    private static final DefaultRedisScript<List> READ =
            new DefaultRedisScript<>(
                    """
if redis.call('GET',KEYS[1]) ~= ARGV[1] or redis.call('EXISTS',KEYS[5])==0 then return {} end
local count=redis.call('HLEN',KEYS[4])
if redis.call('ZCARD',KEYS[2])~=count or redis.call('ZCARD',KEYS[3])~=count then return {} end
local board=KEYS[2]
if ARGV[2]=='weekly' then board=KEYS[3] end
local top=redis.call('ZRANGE',board,0,99,'WITHSCORES')
local result={tostring(#top/2)}
for i=1,#top,2 do
  local card=redis.call('HGET',KEYS[4],top[i])
  if not card then return {} end
  table.insert(result,card)
  table.insert(result,tostring(-tonumber(top[i+1])))
  table.insert(result,tostring((i+1)/2))
end
local rank=redis.call('ZRANK',board,ARGV[3])
if rank then
  table.insert(result,redis.call('HGET',KEYS[4],ARGV[3]))
  table.insert(result,tostring(-tonumber(redis.call('ZSCORE',board,ARGV[3]))))
  table.insert(result,tostring(rank+1))
end
return result
""",
                    List.class);

    private static final DefaultRedisScript<Long> APPLY =
            new DefaultRedisScript<>(
                    """
if redis.call('EXISTS',KEYS[4])==0 then return 0 end
local revision=tonumber(ARGV[1])
for i=4,#ARGV,4 do
  local id,card=ARGV[i],ARGV[i+1]
  local last=tonumber(redis.call('HGET',KEYS[5],id) or ARGV[2])
  if revision>last then
    if card=='' then
      redis.call('ZREM',KEYS[1],id); redis.call('ZREM',KEYS[2],id); redis.call('HDEL',KEYS[3],id)
    else
      redis.call('ZADD',KEYS[1],-tonumber(ARGV[i+2]),id)
      redis.call('ZADD',KEYS[2],-tonumber(ARGV[i+3]),id)
      redis.call('HSET',KEYS[3],id,card)
    end
    redis.call('HSET',KEYS[5],id,ARGV[1])
  end
end
redis.call('PEXPIRE',KEYS[5],ARGV[3])
return 1
""",
                    Long.class);
    private static final DefaultRedisScript<Long> BUILD =
            new DefaultRedisScript<>(
                    """
                    for i=2,#ARGV,4 do
                      redis.call('ZADD',KEYS[1],-tonumber(ARGV[i+2]),ARGV[i])
                      redis.call('ZADD',KEYS[2],-tonumber(ARGV[i+3]),ARGV[i])
                      redis.call('HSET',KEYS[3],ARGV[i],ARGV[i+1])
                    end
                    for i=1,3 do redis.call('PEXPIRE',KEYS[i],ARGV[1]) end
                    return 1
                    """,
                    Long.class);
    private static final DefaultRedisScript<Long> PUBLISH =
            new DefaultRedisScript<>(
                    """
local old=redis.call('GET',KEYS[1])
if old and tonumber(string.match(old,'^(%d+):'))>tonumber(ARGV[2]) then return 0 end
local count=tonumber(ARGV[4])
if redis.call('ZCARD',KEYS[2])~=count or redis.call('ZCARD',KEYS[3])~=count
  or redis.call('HLEN',KEYS[4])~=count then return 0 end
redis.call('SET',KEYS[5],'ready','PX',ARGV[3])
for i=2,6 do redis.call('PEXPIRE',KEYS[i],ARGV[3]) end
redis.call('SET',KEYS[1],ARGV[1],'PX',ARGV[3])
for i=7,#KEYS do redis.call('PEXPIRE',KEYS[i],120000) end
return 1
""",
                    Long.class);

    public String pointer(Instant now) {
        return properties.key("leaderboard") + ":" + LeaderboardPeriod.week(now);
    }

    public String generation(Instant now) {
        return redis.opsForValue().get(pointer(now));
    }

    private List<String> keys(Instant now, String generation) {
        String base = pointer(now) + ":" + generation;
        return List.of(
                base + ":all-time",
                base + ":weekly",
                base + ":cards",
                base + ":ready",
                base + ":versions");
    }

    public void rebuild(List<LeaderboardSource.Player> players, Instant now, long revision) {
        String previous = generation(now);
        String generation = revision + ":" + UUID.randomUUID();
        var keys = keys(now, generation);
        for (int start = 0; start < players.size(); start += 100) {
            var arguments = new ArrayList<String>();
            arguments.add("120000");
            for (var p : players.subList(start, Math.min(start + 100, players.size()))) {
                appendPlayer(arguments, p.id(), p);
            }
            redis.execute(BUILD, keys.subList(0, 3), arguments.toArray());
        }
        var publicationKeys = new ArrayList<String>();
        publicationKeys.add(pointer(now));
        publicationKeys.addAll(keys);
        if (previous != null) publicationKeys.addAll(keys(now, previous));
        Long published =
                redis.execute(
                        PUBLISH,
                        publicationKeys,
                        generation,
                        Long.toString(revision),
                        Long.toString(properties.getRetention().toMillis()),
                        Integer.toString(players.size()));
        if (!Long.valueOf(1).equals(published))
            throw new IllegalStateException("Leaderboard generation was superseded or incomplete");
    }

    public boolean healthy(Instant now, String generation) {
        if (generation == null) return false;
        var k = keys(now, generation);
        var script =
                new DefaultRedisScript<Long>(
                        """
if redis.call('EXISTS',KEYS[4])==0 then return 0 end
local count=redis.call('HLEN',KEYS[3])
if redis.call('ZCARD',KEYS[1])~=count or redis.call('ZCARD',KEYS[2])~=count then return 0 end
return 1
""",
                        Long.class);
        return Long.valueOf(1).equals(redis.execute(script, k.subList(0, 4)));
    }

    public long differences(List<LeaderboardSource.Player> players, Instant now) {
        String gen = generation(now);
        if (!healthy(now, gen)) return Math.max(1, players.size());
        var k = keys(now, gen);
        var all = redis.opsForZSet().rangeWithScores(k.get(0), 0, -1);
        var weekly = redis.opsForZSet().rangeWithScores(k.get(1), 0, -1);
        var cards = redis.opsForHash().entries(k.get(2));
        var actualAll = new HashMap<String, Double>();
        var actualWeekly = new HashMap<String, Double>();
        if (all != null) all.forEach(t -> actualAll.put(t.getValue(), t.getScore()));
        if (weekly != null) weekly.forEach(t -> actualWeekly.put(t.getValue(), t.getScore()));
        long differences = 0;
        for (var p : players) {
            if (!Objects.equals(actualAll.remove(p.id()), -(double) p.allTime())
                    || !Objects.equals(actualWeekly.get(p.id()), -(double) p.weekly())
                    || !Objects.equals(
                            cards.get(p.id()),
                            encode(new Card(p.id(), p.name(), p.avatar(), p.avatarImage()))))
                differences++;
        }
        return differences + actualAll.size();
    }

    public void apply(
            String id, LeaderboardSource.Player p, Instant now, String generation, long revision) {
        applyBatch(Collections.singletonMap(id, p), now, generation, revision);
    }

    private void appendPlayer(List<String> args, String id, LeaderboardSource.Player player) {
        args.add(id);
        args.add(player == null ? "" : encode(new Card(player.id(), player.name(), player.avatar(), player.avatarImage())));
        args.add(Long.toString(player == null ? 0 : player.allTime()));
        args.add(Long.toString(player == null ? 0 : player.weekly()));
    }

    void applyBatch(Map<String, LeaderboardSource.Player> players, Instant now, String generation, long revision) {
        var args = new ArrayList<String>(3 + 4 * players.size());
        args.add(Long.toString(revision));
        args.add(generation.substring(0, generation.indexOf(':')));
        args.add(Long.toString(properties.getRetention().toMillis()));
        players.forEach((id, player) -> appendPlayer(args, id, player));
        Long result = redis.execute(APPLY, keys(now, generation), args.toArray());
        if (!Long.valueOf(1).equals(result))
            throw new IllegalStateException("Leaderboard needs rebuild");
    }

    public LeaderboardResponse read(String id, String period, Instant now) {
        String generation = generation(now);
        if (generation == null) return null;
        var dataKeys = keys(now, generation);
        List<String> readKeys =
                List.of(
                        pointer(now),
                        dataKeys.get(0),
                        dataKeys.get(1),
                        dataKeys.get(2),
                        dataKeys.get(3));
        List<?> raw = redis.execute(READ, readKeys, generation, period, id);
        if (raw == null || raw.isEmpty()) return null;
        int count = Integer.parseInt(raw.get(0).toString());
        var entries = new ArrayList<LeaderboardEntryResponse>();
        for (int i = 0; i < count; i++) entries.add(entry(raw, 1 + i * 3, id));
        var player = raw.size() > 1 + count * 3 ? entry(raw, 1 + count * 3, id) : null;
        return new LeaderboardResponse(List.copyOf(entries), player, period);
    }

    private LeaderboardEntryResponse entry(List<?> raw, int offset, String user) {
        try {
            var card = json.readValue(raw.get(offset).toString(), Card.class);
            return new LeaderboardEntryResponse(
                    card.id(),
                    card.name(),
                    card.avatar(),
                    card.avatarImage(),
                    "#a6e6d1",
                    0,
                    user.equals(card.id()),
                    Long.parseLong(raw.get(offset + 1).toString()),
                    Integer.parseInt(raw.get(offset + 2).toString()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid leaderboard cache schema", e);
        }
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize leaderboard card", e);
        }
    }
}
