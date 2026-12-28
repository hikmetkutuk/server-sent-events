-- Stores the summary of an order and adds it to the list of the newest orders.
-- KEYS[1]: summary, KEYS[2]: list, ARGV[1]: id of the order, ARGV[2]: size of the list,
-- ARGV[3]: lifetime of the summary in seconds, then the names and values of its fields.
redis.call('HSET', KEYS[1], unpack(ARGV, 4))
redis.call('EXPIRE', KEYS[1], ARGV[3])
-- The clock of Redis sorts the list, because those of the instances may differ. NX keeps the
-- position when the call is repeated.
local now = redis.call('TIME')
local score = now[1] * 1000000 + now[2]
redis.call('ZADD', KEYS[2], 'NX', score, ARGV[1])
return redis.call('ZREMRANGEBYRANK', KEYS[2], 0, -(ARGV[2] + 1))
