-- Appends an event to a finite stream and limits the lifetime of the stream.
-- KEYS[1]: stream, ARGV[1]: lifetime in seconds, ARGV[2]: 'true' for the last event,
-- then the names and values of the fields.
local id = redis.call('XADD', KEYS[1], '*', unpack(ARGV, 3))
if ARGV[2] == 'true' then
  redis.call('EXPIRE', KEYS[1], ARGV[1])
else
  -- Counts from the first event: NX keeps a lifetime that is already set.
  redis.call('EXPIRE', KEYS[1], ARGV[1], 'NX')
end
return id
