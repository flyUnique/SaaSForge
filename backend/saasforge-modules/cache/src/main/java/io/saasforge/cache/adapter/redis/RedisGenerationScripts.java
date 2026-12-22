package io.saasforge.cache.adapter.redis;

public final class RedisGenerationScripts {
    private RedisGenerationScripts() { }
    public static final String READ = """
            local generation = redis.call('GET', KEYS[1])
            if not generation then
                redis.call('DEL', KEYS[2])
                generation = ARGV[1]
                redis.call('SET', KEYS[1], generation, 'PX', ARGV[2])
            end
            if redis.call('STRLEN', KEYS[2]) > tonumber(ARGV[3]) then
                redis.call('DEL', KEYS[2])
            end
            return {generation, redis.call('GET', KEYS[2]) or ''}
            """;
    public static final String PUT = """
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            redis.call('SET', KEYS[2], ARGV[2], 'PX', ARGV[3])
            redis.call('PEXPIRE', KEYS[1], ARGV[4])
            return 1
            """;
    public static final String INVALIDATE = """
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
            redis.call('DEL', KEYS[2])
            return 1
            """;
}
