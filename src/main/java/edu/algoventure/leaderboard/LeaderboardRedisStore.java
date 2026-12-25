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
if redis.call('HLEN',KEYS[6])~=2*count then return {} end
local board=KEYS[2]
local field='a:'
if ARGV[2]=='weekly' then board=KEYS[3]; field='w:' end
local top=redis.call('ZRANGE',board,0,99,'WITHSCORES')
local result={tostring(#top/2)}
for i=1,#top,2 do
  local card=redis.call('HGET',KEYS[4],string.sub(top[i],17))
  if not card then return {} end
  table.insert(result,card)
  table.insert(result,tostring(-tonumber(top[i+1])))
  table.insert(result,tostring((i+1)/2))
end
local member=redis.call('HGET',KEYS[6],field..ARGV[3])
local rank=member and redis.call('ZRANK',board,member)
if rank then
  table.insert(result,redis.call('HGET',KEYS[4],ARGV[3]))
  table.insert(result,tostring(-tonumber(redis.call('ZSCORE',board,member))))
  table.insert(result,tostring(rank+1))
end
return result
""",
                    List.class);

    private static final DefaultRedisScript<Long> APPLY =
            new DefaultRedisScript<>(
                    """
if redis.call('EXISTS',KEYS[4])==0 then return 0 end
local last=tonumber(redis.call('HGET',KEYS[5],ARGV[1]) or ARGV[6])
if tonumber(ARGV[5])<=last then return 1 end
local a='a:'..ARGV[1]
local w='w:'..ARGV[1]
local oldAll=redis.call('HGET',KEYS[6],a)
local oldWeek=redis.call('HGET',KEYS[6],w)
if oldAll then redis.call('ZREM',KEYS[1],oldAll) end
if oldWeek then redis.call('ZREM',KEYS[2],oldWeek) end
if ARGV[2]=='' then
  redis.call('HDEL',KEYS[6],a,w)
  redis.call('HDEL',KEYS[3],ARGV[1])
else
  redis.call('ZADD',KEYS[1],-tonumber(ARGV[3]),ARGV[8])
  redis.call('ZADD',KEYS[2],-tonumber(ARGV[4]),ARGV[9])
  redis.call('HSET',KEYS[6],a,ARGV[8],w,ARGV[9])
  redis.call('PEXPIRE',KEYS[6],ARGV[7])
  redis.call('HSET',KEYS[3],ARGV[1],ARGV[2])
end
redis.call('HSET',KEYS[5],ARGV[1],ARGV[5])
redis.call('PEXPIRE',KEYS[5],ARGV[7])
return 1
""",
                    Long.class);
    private static final DefaultRedisScript<Long> BUILD =
            new DefaultRedisScript<>(
                    """
                    for i=2,#ARGV,6 do
                      redis.call('ZADD',KEYS[1],-tonumber(ARGV[i+2]),ARGV[i+4])
                      redis.call('PEXPIRE',KEYS[1],ARGV[1])
                      redis.call('ZADD',KEYS[2],-tonumber(ARGV[i+3]),ARGV[i+5])
                      redis.call('HSET',KEYS[4],'a:'..ARGV[i],ARGV[i+4],'w:'..ARGV[i],ARGV[i+5])
                      redis.call('PEXPIRE',KEYS[4],ARGV[1])
                      redis.call('PEXPIRE',KEYS[2],ARGV[1])
                      redis.call('HSET',KEYS[3],ARGV[i],ARGV[i+1])
                      redis.call('PEXPIRE',KEYS[3],ARGV[1])
                    end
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
  or redis.call('HLEN',KEYS[4])~=count or redis.call('HLEN',KEYS[7])~=2*count then return 0 end
redis.call('SET',KEYS[5],'ready','PX',ARGV[3])
for i=2,7 do redis.call('PEXPIRE',KEYS[i],ARGV[3]) end
redis.call('SET',KEYS[1],ARGV[1],'PX',ARGV[3])
for i=8,#KEYS do redis.call('PEXPIRE',KEYS[i],120000) end
return 1
""",
                    Long.class);

    public String pointer(Instant now) {
        return properties.key("leaderboard") + ":duration-v1:" + LeaderboardPeriod.week(now);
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
                base + ":versions",
                base + ":members");
    }

    // With equal scores Redis compares members bytewise. Fixed-width hex orders
    // nonnegative durations numerically, then IDs, without changing the displayed score.
    private static String member(String id, long activeMs) {
        return HexFormat.of().toHexDigits(activeMs) + id;
    }

    public void rebuild(List<LeaderboardSource.Player> players, Instant now, long revision) {
        String previous = generation(now);
        String generation = revision + ":" + UUID.randomUUID();
        var keys = keys(now, generation);
        for (int start = 0; start < players.size(); start += 100) {
            var arguments = new ArrayList<String>();
            arguments.add("120000");
            for (var p : players.subList(start, Math.min(start + 100, players.size()))) {
                arguments.add(p.id());
                arguments.add(encode(new Card(p.id(), p.name(), p.avatar(), p.avatarImage())));
                arguments.add(Long.toString(p.allTime()));
                arguments.add(Long.toString(p.weekly()));
                arguments.add(member(p.id(), p.allTimeMs()));
                arguments.add(member(p.id(), p.weeklyMs()));
            }
            redis.execute(BUILD, List.of(keys.get(0), keys.get(1), keys.get(2), keys.get(5)), arguments.toArray());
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
if redis.call('ZCARD',KEYS[1])~=count or redis.call('ZCARD',KEYS[2])~=count or redis.call('HLEN',KEYS[5])~=2*count then return 0 end
return 1
""",
                        Long.class);
        return Long.valueOf(1).equals(redis.execute(script, List.of(k.get(0), k.get(1), k.get(2), k.get(3), k.get(5))));
    }

    public long differences(List<LeaderboardSource.Player> players, Instant now) {
        String gen = generation(now);
        if (!healthy(now, gen)) return Math.max(1, players.size());
        var k = keys(now, gen);
        var all = redis.opsForZSet().rangeWithScores(k.get(0), 0, -1);
        var weekly = redis.opsForZSet().rangeWithScores(k.get(1), 0, -1);
        var cards = redis.opsForHash().entries(k.get(2));
        var members = redis.opsForHash().entries(k.get(5));
        var actualAll = new HashMap<String, Double>();
        var actualWeekly = new HashMap<String, Double>();
        if (all != null) all.forEach(t -> actualAll.put(t.getValue(), t.getScore()));
        if (weekly != null) weekly.forEach(t -> actualWeekly.put(t.getValue(), t.getScore()));
        long differences = 0;
        for (var p : players) {
            if (!Objects.equals(actualAll.remove(member(p.id(), p.allTimeMs())), -(double) p.allTime())
                    || !Objects.equals(actualWeekly.remove(member(p.id(), p.weeklyMs())), -(double) p.weekly())
                    || !member(p.id(), p.allTimeMs()).equals(members.get("a:" + p.id()))
                    || !member(p.id(), p.weeklyMs()).equals(members.get("w:" + p.id()))
                    || !Objects.equals(
                            cards.get(p.id()),
                            encode(new Card(p.id(), p.name(), p.avatar(), p.avatarImage()))))
                differences++;
        }
        return differences + actualAll.size();
    }

    public void apply(
            String id, LeaderboardSource.Player p, Instant now, String generation, long revision) {
        Long result =
                redis.execute(
                        APPLY,
                        keys(now, generation),
                        id,
                        p == null
                                ? ""
                                : encode(new Card(p.id(), p.name(), p.avatar(), p.avatarImage())),
                        Long.toString(p == null ? 0 : p.allTime()),
                        Long.toString(p == null ? 0 : p.weekly()),
                        Long.toString(revision),
                        generation.substring(0, generation.indexOf(':')),
                        Long.toString(properties.getRetention().toMillis()),
                        p == null ? "" : member(id, p.allTimeMs()),
                        p == null ? "" : member(id, p.weeklyMs()));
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
                        dataKeys.get(3),
                        dataKeys.get(5));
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
