-- Changes a field of an order summary, unless the summary has expired. Writing to a missing one
-- would create an incomplete summary that never expires.
-- KEYS[1]: summary, ARGV[1]: name of the field, ARGV[2]: value,
-- ARGV[3]: new lifetime in seconds, missing to keep the current one.
if redis.call('EXISTS', KEYS[1]) == 0 then
  return 0
end
redis.call('HSET', KEYS[1], ARGV[1], ARGV[2])
if ARGV[3] then
  redis.call('EXPIRE', KEYS[1], ARGV[3])
end
return 1
