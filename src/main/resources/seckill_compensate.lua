local stock, owners, done = KEYS[1], KEYS[2], KEYS[3]
local user, order = ARGV[1], ARGV[2]
if not user or not order then return -1 end
local t = redis.call('TYPE', done).ok
if t ~= 'none' and t ~= 'set' then return -1 end
if redis.call('SISMEMBER', done, order) == 1 then return 1 end
if redis.call('TYPE', stock).ok ~= 'string' or redis.call('TYPE', owners).ok ~= 'hash' then return -1 end
local n = redis.call('GET', stock)
if not (n == '0' or n:match('^[1-9]%d*$')) or #n > 10 or tonumber(n) >= 2147483647 then return -1 end
if redis.call('HGET', owners, user) ~= order then return -1 end
redis.call('INCR', stock)
redis.call('HDEL', owners, user)
redis.call('SADD', done, order)
return 0
